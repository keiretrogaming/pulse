package com.kei.pulse.model

/**
 * **A direct game → game switch is ONE reversible chain** — leaving it must restore the device to what it
 * was before the FIRST game, and no game in the chain may inherit a control the previous one set.
 *
 * The pre-game snapshot is taken once, on entry from unbound, and used to capture the fan mode and refresh
 * rate only when the ENTRY binding set them. Two leaks followed (community PR #7, jbripley — the failure
 * analysis is theirs):
 *
 *  1. **Permanent:** game A (a tier, no fan setting) → game B (AutoTDP, or a binding with its own fan /
 *     refresh). B changes the fan/refresh, but the snapshot never captured them, so leaving the chain
 *     restores nothing — the device stays in B's fan mode and refresh rate until the user notices.
 *  2. **In-session:** game A sets Fan = Sport → game B sets no fan. B runs with A's Sport fan.
 *
 * The rule that closes both, with no extra device write in the common single-game case:
 *  - **capture at first touch:** when an incoming binding is about to set a control the snapshot has not
 *    captured, capture it NOW. Nothing in the chain has touched it yet (or it would already be captured),
 *    so the live value still IS the pre-game value;
 *  - **restore what the incoming binding does not own:** a control an earlier step changed (it is in the
 *    snapshot) that the incoming binding does not set goes back to its pre-game value.
 *
 * The governor already follows the second rule (the "governor leak" fix); this makes fan and refresh match.
 * Pure + truth-table-tested; the service performs the reads and writes.
 */
object ChainTransition {

    /** Which controls the incoming binding sets itself. */
    data class Incoming(val setsFan: Boolean, val setsRefresh: Boolean)

    data class Plan(
        /** Read the live fan mode into the snapshot before the incoming binding changes it. */
        val captureFan: Boolean,
        /** Read the live refresh rate into the snapshot before the incoming binding changes it. */
        val captureRefresh: Boolean,
        /** Put the fan back to this pre-game mode (the incoming binding does not own it); null = leave. */
        val restoreFan: Int?,
        /** Put the refresh rate back to this pre-game value; null = leave. */
        val restoreRefresh: Int?,
    ) {
        val isNoOp: Boolean get() = !captureFan && !captureRefresh && restoreFan == null && restoreRefresh == null
    }

    /**
     * What the incoming binding owns. An AutoTDP session always enforces a refresh rate, and forces the
     * vendor Smart fan unless the user's global Custom fan keeps running through it ([autoTdpForcesSmartFan]).
     * Any other binding owns exactly the extras its config sets.
     */
    fun incoming(config: PerAppConfig?, isAutoTdp: Boolean, autoTdpForcesSmartFan: Boolean): Incoming =
        if (isAutoTdp) {
            Incoming(setsFan = autoTdpForcesSmartFan, setsRefresh = true)
        } else {
            Incoming(setsFan = config?.fanMode != null, setsRefresh = config?.refreshRateHz != null)
        }

    /**
     * The plan for switching to [incoming] given what the chain's snapshot has captured so far.
     *
     * [globalFanManaged] = the user has a GLOBAL fan mode set in PULSE (the Fan card — Custom or a vendor
     * mode). Then PULSE's fan arbitration already puts the right mode back every tick for a game that sets no
     * fan of its own, so the chain must NOT restore the snapshot's fan: found in the 2026-11-12 Odin soak —
     * with the global Custom fan driving (`fan_mode=6`), a game switch wrote the captured Smart (bouncing
     * through Silent), the arbiter immediately re-engaged Custom, and on a hot chip that is an audible dip
     * and rev on every switch. The snapshot restore is only needed when nothing else owns the fan.
     */
    fun onSwitch(
        snapshotFan: Int?,
        snapshotRefresh: Int?,
        incoming: Incoming,
        globalFanManaged: Boolean = false,
    ): Plan = Plan(
        captureFan = incoming.setsFan && snapshotFan == null,
        captureRefresh = incoming.setsRefresh && snapshotRefresh == null,
        restoreFan = snapshotFan.takeIf { !incoming.setsFan && !globalFanManaged },
        restoreRefresh = snapshotRefresh.takeIf { !incoming.setsRefresh },
    )
}
