package com.kei.pulse.model

/**
 * Pure command plan for refresh-rate writes — the Thor Screen-2 fix (1.19.7).
 *
 * On a device with TWO INTERNAL displays (AYN Thor: "Built-in Screen" + "Screen-2"), ANY change to the
 * global `peak_refresh_rate`/`min_refresh_rate` settings makes the vendor framework recompute BOTH
 * displays' policies and request a mode id that doesn't exist on Screen-2 (`E/DisplayDevice: … invalid
 * mode 0|1`) — the panel freezes/blanks, and a later suspend/resume can wedge both panels until reboot.
 * Hardware-proven 2026-07-05: two 120↔60 global transitions produced invalid-mode errors and killed the
 * bottom screen twice, and `min_refresh_rate=120` is the ONLY lever that reaches 120 (a per-display
 * preferred mode alone cannot outvote the framework's default-60 vote). There is therefore NO safe
 * per-target >60 path, so the dual-internal policy is **never-touch**:
 *  1. PULSE NEVER writes the global refresh settings — they are vendor-QS-tile-owned territory. The one
 *     exception is [migrationCommand], run ONCE per install to delete the stale residue that pre-fix
 *     PULSE versions left behind (a leftover `min_refresh_rate=120` OUTVOTES everything and pins the
 *     panel at 120 — observed live).
 *  2. Every per-target write is `cmd display set-user-preferred-display-mode <w> <h> <hz> 0` — a REQUEST
 *     pinned to the MAIN panel only, which can never recompute Screen-2's policy. On stock globals the
 *     framework's default vote caps the panel at 60 (so AutoTDP's 60 target genuinely pins); a manual 120
 *     request takes effect only when the user's vendor tile already allows 120.
 * Single-internal devices (Odin 3 / RP6 — including docked to an external TV) keep the proven
 * global-settings write byte-identical. Pure + tested; RefreshRateController executes.
 */
object RefreshRatePlan {

    /**
     * The panel rates this device can actually REACH right now — the input to
     * [FpsEnforcementPlan]'s divisor grid.
     *
     * Single-internal (Odin 3 / RP6): every supported mode, because PULSE owns the globals and can pin any
     * of them.
     *
     * Dual-internal (Thor): only modes at or below the **vendor QS tile's ceiling**. PULSE never writes the
     * globals there, and a per-display preferred-mode request can pin the panel BELOW the tile but never
     * above it — so offering a target that needs a higher mode would promise a rate the panel will never
     * run. (READING `peak_refresh_rate` was never the Screen-2 hazard; only writing it is.) A tile that
     * can't be read falls back to [DUAL_INTERNAL_SAFE_HZ], the rate the Thor shipped with, rather than
     * optimistically assuming the panel max on the one device carrying the wedge hazard.
     *
     * Never returns an empty list for a non-empty input: an empty rate list would erase the AutoTDP frame
     * -target chips entirely, so a ceiling below every mode still leaves the lowest real one.
     */
    /**
     * The refresh rates to OFFER in the UI (main screen + per-app dialog): the panel's real, reachable modes,
     * falling back to the device profile's known modes while the panel can't be read. Never a hand-written
     * list — the old `listOf(60, 90, 120)` offered 90 Hz on three panels that have no 90 Hz mode, a write
     * outside the panel's own mode list (see the divisor law in [FpsEnforcementPlan]).
     */
    fun offeredRates(reachable: List<Int>, profileRates: List<Int>): List<Int> {
        val clean = reachable.filter { it > 0 }.distinct().sorted()
        return clean.ifEmpty { profileRates.filter { it > 0 }.distinct().sorted() }
    }

    /**
     * A saved per-app rate mapped onto a real mode (a profile saved by an older build may hold 90): the
     * smallest real mode that is a clean multiple of it, else the smallest above it, else the panel max —
     * [FpsEnforcementPlan.refreshFor]'s rule. Null saved stays null; an unreadable panel keeps the value.
     */
    fun snapSaved(saved: Int?, offered: List<Int>): Int? {
        if (saved == null || offered.isEmpty() || saved in offered) return saved
        return FpsEnforcementPlan.refreshFor(saved, offered) ?: saved
    }

    /**
     * The per-app dialog's refresh chips (C9, 2026-11-14 audit): the [offered] (tile-bounded on the Thor)
     * rates, plus a [saved] rate that is a real panel mode ([panelModes]) the vendor tile merely hides right
     * now. Without it, editing ONLY the fan of a game saved at 120 Hz while the Thor's tile sat at 60
     * pre-selected 60 and Save stored it — the profile was silently pinned to 60 for good.
     */
    fun dialogRates(offered: List<Int>, saved: Int?, panelModes: List<Int>): List<Int> =
        if (saved != null && saved !in offered && saved in panelModes) (offered + saved).distinct().sorted() else offered

    /** The dialog's pre-selected rate: the saved one when it is a chip, else the real mode it will run at. */
    fun dialogInitial(saved: Int?, chipRates: List<Int>): Int? =
        if (saved == null || saved in chipRates) saved else snapSaved(saved, chipRates)

    fun effectiveRates(rates: List<Int>, dualInternal: Boolean, tileCeilingHz: Int?): List<Int> {
        val sorted = rates.filter { it > 0 }.distinct().sorted()
        if (!dualInternal || sorted.isEmpty()) return sorted
        val ceiling = tileCeilingHz?.takeIf { it > 0 } ?: DUAL_INTERNAL_SAFE_HZ
        return sorted.filter { it <= ceiling }.ifEmpty { listOf(sorted.first()) }
    }

    /** Sentinel "rate" for a single-panel refresh setting that had never been set (see `refreshWasUnset`). */
    const val UNSET_HZ = 0

    /** Single-panel hand-back to "never set": delete PULSE's peak/min write (deleting an absent key is quiet). */
    const val UNSET_COMMAND = "settings delete system peak_refresh_rate; settings delete system min_refresh_rate"

    /** The rate the Thor shipped AutoTDP at, and the assumption when its vendor tile can't be read. */
    const val DUAL_INTERNAL_SAFE_HZ = 60

    /**
     * The shell command that applies [hz], or NULL = skip: on a dual-internal device whose main-panel
     * geometry couldn't be read we write NOTHING — the legacy global write is exactly the Screen-2-unsafe
     * one, so "do nothing and log" beats "roll the dice". (Near-unreachable on fixed handheld hardware;
     * self-heals on the next successful read.)
     */
    fun setRateCommand(
        dualInternal: Boolean,
        mainWidth: Int?,
        mainHeight: Int?,
        hz: Int,
    ): String? = when {
        !dualInternal ->
            "settings put system peak_refresh_rate $hz; settings put system min_refresh_rate $hz"
        mainWidth != null && mainHeight != null ->
            "cmd display set-user-preferred-display-mode $mainWidth $mainHeight $hz 0"
        else -> null
    }

    /**
     * Stock hand-back (master off), dual-internal only: clear the display-0 preference. The globals are
     * NOT touched — PULSE never wrote them, so there is nothing of ours to remove (and deleting a
     * user's vendor-tile choice would both stomp it and recompute Screen-2's policy). Null =
     * single-display stock restore stays the legacy setRate of the captured value.
     */
    fun clearCommand(dualInternal: Boolean): String? =
        if (dualInternal) "cmd display clear-user-preferred-display-mode 0" else null

    /**
     * ONE-TIME migration (per install, caller persists the done-flag), dual-internal only: delete the
     * global peak/min residue that pre-1.19.7 PULSE builds wrote per-target. Deleting an ABSENT key is
     * policy-quiet (verified), so a clean device is a no-op; a device with residue takes exactly ONE
     * policy recompute (the already-survived migration class) and is then never touched again.
     */
    fun migrationCommand(dualInternal: Boolean): String? =
        if (dualInternal) {
            "settings delete system peak_refresh_rate; settings delete system min_refresh_rate"
        } else {
            null
        }
}
