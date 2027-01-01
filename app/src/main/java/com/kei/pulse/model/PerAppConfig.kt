package com.kei.pulse.model

import kotlinx.serialization.Serializable

/**
 * A per-app binding: when [packageName] comes to the foreground, PULSE applies the bound
 * profile/tier plus any system extras, then restores the pre-launch state when it leaves.
 * Null fields mean "leave that control alone".
 */
@Serializable
data class PerAppConfig(
    val packageName: String,
    val appLabel: String = "",
    /**
     * What to apply: a power tier encoded as "tier:<NAME>" (e.g. "tier:MAX"), or a display
     * profile id (saved profile / [ProfileStateResolver.STOCK_PROFILE_ID]). Null = none.
     */
    val profileBinding: String? = null,
    val fanMode: Int? = null,
    val refreshRateHz: Int? = null,
    /**
     * AutoTDP frame-rate target (fps) for this app: clocks are trimmed to hold this rate. `0` = Max
     * (uncapped — only thermal trims); `null` = inherit the global default. Only used when
     * [profileBinding] is AutoTDP.
     */
    val fpsTarget: Int? = null,
    /**
     * AutoTDP aggressive core parking for this app: offline the prime cluster when it's idle (the only way
     * to cut prime power, since it's vendor-floored mid-game). `null` = inherit the global default. Only
     * used when [profileBinding] is AutoTDP — parking is part of the AutoTDP algorithm.
     */
    val aggressivePark: Boolean? = null,
    /**
     * AutoTDP efficiency↔smoothness lean for this app; `null` = inherit the global default. Only used when
     * [profileBinding] is AutoTDP.
     */
    val bias: AutoTdpBias? = null,
    /** Highest real draw (W) measured while this app ran on battery with these settings. */
    val measuredPeakW: Float = 0f,
    /**
     * Smoothed average draw (W) across battery play sessions with these settings — the basis
     * for the battery-life estimate. An EMA that keeps refining the longer the app is played.
     */
    val measuredAvgW: Float = 0f,
) {
    val hasAnyBinding: Boolean
        get() = profileBinding != null || fanMode != null || refreshRateHz != null

    /**
     * Fold one live battery-draw sample (W) into the measured peak/avg, returning the updated config.
     * Only [active] samples count: idle/menu/paused draw (≈0.5 W) would otherwise drag the average down and
     * inflate the battery-life estimate (a 7 W game once read as ≈13 h because a long pause averaged in). The
     * peak rises only gradually toward a sample ([PEAK_RISE_W]/sample), so a single noisy `current_now` spike
     * can't bake in a false maximum — it takes sustained high draw to move it.
     */
    fun foldMeasuredDraw(watts: Float, active: Boolean): PerAppConfig {
        if (!active || watts <= 0f) return this
        val peak = if (watts > measuredPeakW) (measuredPeakW + PEAK_RISE_W).coerceAtMost(watts) else measuredPeakW
        val avg = if (measuredAvgW > 0f) measuredAvgW * (1f - AVG_ALPHA) + watts * AVG_ALPHA else watts
        return copy(measuredPeakW = peak, measuredAvgW = avg)
    }

    companion object {
        const val TIER_PREFIX = "tier:"

        /** Per-app draw readout (see [foldMeasuredDraw]). */
        const val PEAK_RISE_W = 1f // peak climbs ≤ this per active sample, so a lone current_now spike can't bake in
        const val AVG_ALPHA = 0.05f // ~30 s EMA toward the realistic sustained-play draw

        /** Binding sentinel for AutoTDP (dynamic CPU→GPU clock trimming), stored in [profileBinding]. */
        const val AUTO_BINDING = "auto:tdp"

        /**
         * Binding sentinel for "this app explicitly runs NO AutoTDP" — distinct from `null` (inherit the
         * global default) and from a tier/Custom binding. Lets a per-app toggle turn AutoTDP OFF for one game
         * even when the global default is ON (the gap that [QuickAccessPerApp] bug #1 left).
         */
        const val AUTO_OFF_BINDING = "auto:off"

        // The old hardcoded FPS_TARGET_OPTIONS / FPS_TARGET_OPTIONS_REFRESH lists are GONE (2026-07-24).
        // Both were per-device guesses that turned out wrong in both directions — the "40 floors to 30 on
        // the Odin" claim was a panel-60 artifact, and the RP6's "90 via refresh" described a panel mode
        // that does not exist. The grid is now derived from the live panel by [FpsEnforcementPlan]; see
        // [fpsTargetsFor]. Do not reintroduce a literal target list.

        const val DEFAULT_FPS_TARGET = 60

        // `isGameModeCapSoc(soc)` is GONE (2026-07-24) along with its backing
        // `DeviceProfile.honorsGameModeFpsCap`. It meant "only this device can cap at all", which was never
        // true — Android 13 caps too, via different syntax. Which commands a device speaks is
        // [DeviceProfile.capMechanism]; whether a cap is sent is [FpsEnforcementPlan]. Keeping a second,
        // coarser copy of that fact is precisely how the RP6 ended up unable to cap anything.

        // `DUAL_INTERNAL_FPS_TARGETS = listOf(60)` is GONE (2026-07-24). The Thor's 60-only clamp rested on
        // two beliefs, both since disproven on hardware: that its only enforcement was the panel rate (it
        // frame-caps fine — 30/40/60 all paced), and that the refresh path worked (it did not; with the
        // vendor tile at 120 the panel ignored PULSE's 60 request and the game ran at 119.6 fps while
        // AutoTDP reported tgt=60). The bound is now the tile CEILING via
        // `RefreshRateController.effectivePanelRates()` — the Thor still never gets a global write, and
        // when the tile sits at 60 the derived grid narrows to {30,60} on its own.

        /**
         * The AutoTDP FPS-target options for this device — the SINGLE source behind both surfaces (the main
         * page's global chips via `TunerViewModel.autoTdpFpsOptions` and the Quick Access bar's "Frame
         * target" row), so the two can never drift.
         *
         * The grid is DERIVED from the panel by [FpsEnforcementPlan.offeredTargets] (the divisor law)
         * rather than read from a per-device table — the table is the field that carried the RP6's phantom
         * 90 Hz for months. [panelRates] must be `RefreshRateController.effectivePanelRates()`, which
         * already narrows the list to what the hardware can actually reach (on the Thor, to the vendor
         * tile's ceiling); empty falls back to the profile's conservative rows.
         *
         * **The Thor's `DUAL_INTERNAL_FPS_TARGETS` 60-only clamp is GONE (2026-07-24).** It existed because
         * the only enforcement believed available there was the panel rate, and >60 needed the Screen-2-
         * wedging global write. Both halves turned out wrong: the Thor frame-caps correctly (30/40/60 all
         * paced, hardware-measured), and its refresh path did not work at all whenever the vendor tile sat
         * above the target — it was observed holding `tgt=60` while the game ran at 119.6 fps, because the
         * tile's `min_refresh_rate=120` outvoted PULSE's per-display request. The tile ceiling now bounds
         * the grid instead, which is both honest and strictly safer: PULSE still never writes a global.
         */
        fun fpsTargetsFor(soc: String?, panelRates: List<Int> = emptyList()): List<Int> =
            FpsEnforcementPlan.offeredTargets(DeviceProfiles.forSoc(soc), panelRates)

        // `useGameModeCap(soc, target, maxRefresh)` is GONE (2026-07-24). It hardcoded the panel max as
        // `RefreshRateController.RATES.max()` (always 120, whatever the real panel was) and gated the cap on
        // the SoC, which is what left the RP6 unable to cap anything. Its divisor insight survives — as the
        // law in [FpsEnforcementPlan], applied to the panel PULSE actually read.

        /** Snap [target] to a valid entry in [options]: legacy Max(0) → the highest rate; else the nearest. */
        fun snapFpsTarget(target: Int, options: List<Int>): Int = when {
            options.isEmpty() -> DEFAULT_FPS_TARGET
            target <= 0 -> options.max() // legacy Max(0) → the highest concrete rate
            else -> options.minByOrNull { kotlin.math.abs(it - target) }!!
        }

        /** Display label for an FPS target (legacy `0` = "Max"; current options are all concrete rates). */
        fun fpsTargetLabel(target: Int): String = if (target <= 0) "Max" else target.toString()

        fun isAuto(binding: String?): Boolean = binding == AUTO_BINDING

        fun isAutoOff(binding: String?): Boolean = binding == AUTO_OFF_BINDING

        fun tierBinding(tier: PowerTier): String = "$TIER_PREFIX${tier.name}"

        fun tierFromBinding(binding: String?): PowerTier? =
            binding?.removePrefix(TIER_PREFIX)
                ?.takeIf { binding.startsWith(TIER_PREFIX) }
                ?.let { name -> PowerTier.entries.firstOrNull { it.name == name } }
    }
}

/**
 * Snapshot of the state to restore when the bound app leaves the foreground. Persisted so a
 * service restart mid-game can still revert cleanly.
 */
@Serializable
data class PerAppRestoreState(
    val values: Map<Int, Int> = emptyMap(),
    val appliedDisplayProfileId: String? = null,
    val activeTierLabel: String? = null,
    val fanMode: Int? = null,
    val refreshRateHz: Int? = null,
    /** CPU governor to restore (captured before AutoTDP forced Balanced); null = leave alone. */
    val governor: String? = null,
    /**
     * Set when the user picked a GLOBAL tier while this game was bound (Quick Access "All games"): leaving
     * the game must land on THAT tier, applied the way a tier is applied (its caps, reset semantics and
     * governor), not on the pre-game capture. [PowerTier] enum name; null = restore the capture as before.
     */
    val reapplyTier: String? = null,
    /**
     * Single-panel only: `peak_refresh_rate` had NEVER been set before the session (a factory-fresh unit that
     * never touched the vendor refresh setting). PULSE's own 120/120 write must then be DELETED on exit —
     * there is no captured rate to put back, and skipping the restore left the panel pinned for good
     * (C4, 2026-11-14 audit). Old snapshots decode as false.
     */
    val refreshWasUnset: Boolean = false,
    /** [refreshRateHz] was picked in PULSE while this game was running or being left, so leaving it lands on that rate. */
    val refreshPicked: Boolean = false,
) {
    /** The refresh rate the chain logic sees: the captured rate, [RefreshRatePlan.UNSET_HZ] for "was unset". */
    val capturedRefreshOrUnset: Int? get() = refreshRateHz ?: if (refreshWasUnset) RefreshRatePlan.UNSET_HZ else null

    /** The tier to re-apply on exit instead of the captured values, if the user changed it mid-game. */
    val reapplyTierOrNull: PowerTier? get() = reapplyTier?.let { name -> PowerTier.entries.firstOrNull { it.name == name } }

    /**
     * The snapshot after the user picks [tier] as the global default mid-game. Before this, the exit restore
     * re-wrote the PRE-GAME tier label and caps, silently undoing the pick (a per-app game kept its profile
     * and the global change was lost on exit; a game on the global AutoTDP default had the tier applied, then
     * reverted on exit). The captured fan and refresh are KEPT — a tier sets neither — and the captured
     * governor is dropped because re-applying the tier sets its own (and the restore-verify must not demand
     * the old one).
     */
    fun retargetedTo(tier: PowerTier): PerAppRestoreState =
        copy(reapplyTier = tier.name, activeTierLabel = tier.label, governor = null)

    /**
     * The snapshot after the user picks AutoTDP as the global mode mid-game: AutoTDP leaves the clocks open between
     * games, so leaving this one must land on [openClocks], not on the caps of the tier that was set when it started
     * (or of one picked since, [reapplyTier]). The tier label stays: it is the one AutoTDP hands back to when it is
     * switched off. Its governor does not: the system's own ([stockGovernor]) comes back, or AAA / Max's `performance`
     * stayed on between games. Null = not known here, keep the captured one.
     */
    fun retargetedToOpenClocks(openClocks: Map<Int, Int>, stockGovernor: String? = null): PerAppRestoreState =
        copy(values = openClocks, reapplyTier = null, governor = stockGovernor ?: governor)
}
