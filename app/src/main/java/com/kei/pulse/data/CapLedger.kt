package com.kei.pulse.data

import android.content.Context

/**
 * The list of packages PULSE currently holds a frame cap on — so a cap can never be ORPHANED.
 *
 * A per-app fps cap is **persistent system state**: it lives in the framework (`device_config` /
 * game-mode), survives PULSE's process death, survives an uninstall, and there is nobody but PULSE to
 * remove it. The clear path runs at game exit, which covers the normal case and nothing else. It does not
 * cover the case this ledger exists for, observed in the field:
 *
 * > A 2026-07-11 dev build wrote an A13 `game_overlay` cap. The tree was rolled back, and the build that
 * > followed shipped `cmd game set --mode 1` as its clear — invalid syntax on A13. The only code that knew
 * > how to remove that cap no longer existed, so the intervention pinned GameNative to 60 fps for thirteen
 * > days across reboots, reinstalls and a rollback, with no UI anywhere admitting it was there.
 *
 * That is a CROSS-VERSION bug: process death, a crash, a force-stop or a downgrade can all strand a cap
 * between "written" and "cleared". Recording the package **before** the device write means the next start
 * of any build can find and clear it. The ledger only ever names packages PULSE itself capped — a blanket
 * `device_config delete game_overlay` would trample entries a user, a vendor tool or another app owns.
 *
 * SharedPreferences rather than DataStore for the same reasons as [LatestAnomalyStore]: it is a volatile
 * cross-process breadcrumb rather than a user setting, and it is readable synchronously from the apply
 * path (which must record before it writes, not after). Never throws — bookkeeping must not break tuning.
 */
object CapLedger {

    private const val PREFS = "pulse_frame_caps"
    private const val KEY = "capped_packages"

    /** Packages that need clearing right now: everything recorded except the one still legitimately bound. */
    fun orphans(recorded: Set<String>, boundPackage: String?): List<String> =
        (recorded - setOfNotNull(boundPackage)).filter { it.isNotBlank() }.sorted()

    /**
     * Record [pkg] as capped. Call BEFORE the device write, so a crash mid-write still leaves a trace. `commit()`, not
     * `apply()`: apply saves in the background, so a process that died right after the cap write could lose the record
     * (2.0.5; 2026-12-21 review). One tiny file write per game entry.
     */
    fun note(context: Context, pkg: String) {
        if (pkg.isBlank()) return
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val current = read(prefs)
            if (pkg in current) return
            prefs.edit().putStringSet(KEY, current + pkg).commit()
        }
    }

    /** Drop [pkg] from the ledger. Call AFTER a successful clear — an unconfirmed clear must stay recorded. */
    fun forget(context: Context, pkg: String) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val current = read(prefs)
            if (pkg !in current) return
            prefs.edit().putStringSet(KEY, current - pkg).apply()
        }
    }

    fun recorded(context: Context): Set<String> = runCatching {
        read(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }.getOrDefault(emptySet())

    /** `getStringSet` hands back live storage that must not be mutated — always copy. */
    private fun read(prefs: android.content.SharedPreferences): Set<String> =
        prefs.getStringSet(KEY, emptySet())?.toSet().orEmpty()
}
