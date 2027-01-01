package com.kei.pulse.data

import android.content.Context
import android.content.SharedPreferences
import com.kei.pulse.model.AyaneoLightPlan
import com.kei.pulse.model.AyaneoLightPlan.State
import com.kei.pulse.root.RootSupport

/**
 * The AYANEO side of [RgbController]: PULSE's Battery / Heat / Manual / Off on the Pocket FIT Elite, through AYANEO's own
 * light settings ([AyaneoLightPlan] has the rules and the evidence). Both sticks share one color there.
 *
 * Writes go through root (`settings put`, the same as AYANEO's own app does); reads use the app's own Settings.System
 * access when it answers, so the 8 s check costs no root call. The user's lights as they were before PULSE first lit them
 * are persisted, so Off restores them even after PULSE restarted.
 */
class AyaneoLights(
    private val context: Context?,
    private val prefs: SharedPreferences?,
    /** The root channel. Parameters only so a test can make a write fail; the app always uses the defaults. */
    private val statements: (List<String>) -> Result<Unit> = RootSupport::runRootStatements,
    private val rootRead: (String) -> String? = RootSupport::runRootCommand,
) {
    @Volatile private var availableCached: Boolean? = null
    @Volatile private var written: State? = null
    @Volatile private var lastCheckMs = 0L
    @Volatile private var lastWriteMs = 0L

    fun available(): Boolean {
        availableCached?.let { return it }
        val state = read() ?: return false // no answer yet: try again next time
        val ok = state.open != null || state.color != null
        availableCached = ok
        PulseLog.d(TAG, "available=$ok (${state.serialize()})")
        return ok
    }

    /** Light both sticks in (r,g,b) at [brightness] 0..1. Writes only what changed; re-checks every [RECHECK_MS]. */
    fun show(r: Int, g: Int, b: Int, brightness: Float) {
        if (!available()) return
        captureOriginal()
        val asked = AyaneoLightPlan.lit(r, g, b, brightness)
        // A small color drift (Heat following the temperature) keeps the color already shown: every write makes AYANEO
        // re-apply the light, which pulses.
        val want = if (AyaneoLightPlan.isSmallDrift(written, asked)) written!! else asked
        val now = System.currentTimeMillis()
        val current = if (want == written && now - lastCheckMs < RECHECK_MS) {
            return
        } else if (want == written) {
            // Unchanged: confirm AYANEO still shows it (the user may have changed the lights in AYANEO's own menu).
            lastCheckMs = now
            read() ?: return
        } else {
            written
        }
        val cmds = AyaneoLightPlan.showWrites(current, want)
        if (cmds.isNotEmpty()) {
            // Recorded only when the write worked, so a failed one is retried on the next update (2.0.5 recorded it).
            if (statements(cmds).isFailure) return
            lastWriteMs = System.currentTimeMillis()
            prefs?.edit()?.putString(PREF_LAST, want.serialize())?.apply()
            PulseLog.d(TAG, "show ${want.color} bright=${want.bright} (${cmds.size} writes)")
        }
        written = want
        lastCheckMs = now
    }

    /** A lit mode was picked: remember the user's lights first (show() switches them on). */
    fun switchLightsOnForPick() {
        if (!available()) return
        captureOriginal()
    }

    /** Hand the lights back as they were before PULSE lit them. */
    fun off() {
        if (!available()) return
        val original = State.parse(prefs?.getString(PREF_ORIG, null)) ?: return // PULSE never lit them
        val current = read()
        val (first, second) = AyaneoLightPlan.restoreWrites(current, original)
        if (first.isNotEmpty()) {
            RootSupport.runRootStatements(first)
            // AYANEO's app answers a color change by switching the lights on; let it finish before the switch goes back.
            Thread.sleep(AyaneoLightPlan.APPLY_SETTLE_MS)
        }
        if (second.isNotEmpty()) RootSupport.runRootStatements(second)
        // One confirm: AYANEO's app answers a color write by switching the lights on ~1 s later, so a pick made just before
        // Off can re-open them after our off. Wait out what is left of that window (nothing when the last write is old),
        // then switch them off again if they came back on.
        if (original.open != "true") {
            val left = AyaneoLightPlan.APPLY_SETTLE_MS - (System.currentTimeMillis() - lastWriteMs)
            if (left > 0) Thread.sleep(left)
            if (read()?.open == "true") RootSupport.runRootStatements(listOf("settings put system ${AyaneoLightPlan.KEY_OPEN} 'false'"))
        }
        prefs?.edit()?.remove(PREF_ORIG)?.remove(PREF_LAST)?.apply()
        written = null
        PulseLog.d(TAG, "off -> ${original.serialize()}")
    }

    /** The user's lights before PULSE first lit them, persisted once (PULSE's own leftover is never taken for theirs). */
    private fun captureOriginal() {
        if (prefs?.getString(PREF_ORIG, null) != null) return
        val current = read() ?: return
        if (current.serialize() == prefs?.getString(PREF_LAST, null)) return // our own leftover from a crash
        prefs?.edit()?.putString(PREF_ORIG, current.serialize())?.apply()
        PulseLog.d(TAG, "captured the user's lights: ${current.serialize()}")
    }

    private fun read(): State? {
        val cr = context?.contentResolver
        if (cr != null) {
            val inApp = runCatching {
                State(
                    android.provider.Settings.System.getString(cr, AyaneoLightPlan.KEY_OPEN),
                    android.provider.Settings.System.getString(cr, AyaneoLightPlan.KEY_MODE),
                    android.provider.Settings.System.getString(cr, AyaneoLightPlan.KEY_COLOR),
                    android.provider.Settings.System.getString(cr, AyaneoLightPlan.KEY_BRIGHT),
                )
            }.getOrNull()
            if (inApp != null && (inApp.open != null || inApp.color != null)) return inApp
        }
        return State.parse(rootRead(AyaneoLightPlan.READ_COMMAND))
    }

    companion object {
        private const val TAG = "PulseRgb"
        private const val RECHECK_MS = 8_000L
        private const val PREF_ORIG = "aya_orig_lights"
        private const val PREF_LAST = "aya_pulse_lights"
    }
}
