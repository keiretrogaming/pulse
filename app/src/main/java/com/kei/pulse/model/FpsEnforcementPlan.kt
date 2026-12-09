package com.kei.pulse.model

/**
 * **THE DIVISOR LAW** — which fps targets a device can genuinely enforce, derived from the panel instead
 * of hand-written per device.
 *
 * An Android per-app fps cap (`frameRateOverride`) is **vsync division, not a limiter**: the compositor
 * presents every n-th refresh. So a cap paces if and only if it is an integer divisor of the panel rate —
 * a 120 Hz panel can pace 120/60/40/30 and cannot synthesise 45 or 90. Measured on the RP6 2026-07-24
 * (Subnautica, panel pinned 120, AutoTDP targeting 120 so clocks stayed free):
 *
 * | requested | 120 ÷ req | registered in SF | measured fps | paces? |
 * |---|---|---|---|---|
 * | 90 | 1.33 | ✅ 90.0 | 120.0 | ❌ |
 * | 60 | 2.0  | ✅ 60.0 | 63.1  | ✅ |
 * | 45 | 2.67 | ✅ 45.0 | 120.0 | ❌ |
 * | 40 | 3.0  | ✅ 40.0 | 40.6  | ✅ |
 * | 30 | 4.0  | ✅ 30.0 | 31.2  | ✅ |
 *
 * **The trap this file exists to close:** a non-divisor cap REGISTERS in SurfaceFlinger and is then
 * silently ignored, so any readback that only checks "did the override register" reports success on a cap
 * that does nothing. Reading that false positive as proof is how PULSE mis-recorded the per-device grid
 * twice — as an Android-version capability ("A13 only does 30") when it was always a panel property. The
 * Odin's proven {30,40,60,120} and the Thor's {30} are the same law at 120 Hz and at 60 Hz.
 *
 * Consequently the architecture is uniform on every device: **pin the panel to its maximum mode (lowest
 * scanout latency) and cap the app's fps.** The refresh path survives only for [CapMechanism.NONE]
 * hardware, where pinning a panel mode is the sole enforcement available.
 *
 * Pure + truth-table-tested; the service executes.
 */
object FpsEnforcementPlan {

    /**
     * The slowest cap ever offered. Below 30 the divisor chain grows dense and useless (120 ÷ 5 = 24,
     * ÷ 6 = 20 …) and no handheld target belongs there.
     */
    const val MIN_CAP_FPS = 30

    data class Enforcement(
        /** Real panel mode to pin — never a rate outside the panel's own mode list, and null when the
         *  panel is unreadable (guessing is what wedged the Thor's Screen-2). */
        val refreshHz: Int?,
        /** Fps cap to apply via the device's [CapMechanism]; null = clear any prior cap. */
        val capFps: Int?,
        /** Nothing pins the content to the target — the clock loop and the content's own limiter carry it. */
        val targetOnly: Boolean,
    )

    /**
     * The rates a panel can actually pace: `panelMaxHz ÷ n` for integer n, floored at [MIN_CAP_FPS].
     * 120 → {30,40,60,120}; 60 → {30,60}; 90 → {30,45,90}. Nothing here is specific to our three devices —
     * a fourth handheld needs no new experiment.
     */
    fun capRatesFor(panelMaxHz: Int): List<Int> {
        if (panelMaxHz < MIN_CAP_FPS) return emptyList()
        return (1..(panelMaxHz / MIN_CAP_FPS))
            .mapNotNull { n -> (panelMaxHz / n).takeIf { panelMaxHz % n == 0 && it >= MIN_CAP_FPS } }
            .distinct()
            .sorted()
    }

    /**
     * The AutoTDP fps targets to OFFER on this device — the single grid behind both the main page and the
     * Quick Access bar. Every entry is enforceable: a cap-capable device offers the divisor grid, and
     * [CapMechanism.NONE] hardware offers only real panel modes (pinning the panel is all it has). A chip
     * that appears must do what it says, so a rate nothing can enforce is never shown.
     */
    fun offeredTargets(profile: DeviceProfile, panelRates: List<Int>): List<Int> {
        val rates = sanitize(panelRates).ifEmpty { sanitize(profile.panelRates) }
        if (rates.isEmpty()) return emptyList()
        val targets = if (profile.capMechanism == CapMechanism.NONE) rates else capGrid(rates) - profile.unpacedCaps
        val allowed = profile.allowedAutoTdpTargets
        return if (allowed == null) targets else targets.filter { it in allowed }
    }

    /**
     * Every rate that paces on ONE of the panel's modes: the union of [capRatesFor] over the modes. On a 60/120 panel
     * that is exactly the 120 Hz grid (every divisor of 60 also divides 120); a 60/90/120/144 panel (AYANEO Pocket FIT
     * Elite) adds 45 and 90 (90 Hz) and 36/48/72/144 (144 Hz) — and keeps 60, which 144 alone would not pace.
     */
    fun capGrid(sortedRates: List<Int>): List<Int> = sortedRates.flatMap { capRatesFor(it) }.distinct().sorted()

    /** The panel mode a cap paces on: the highest one it divides exactly (on a 60/120 panel always the max). */
    fun capPanelFor(cap: Int, sortedRates: List<Int>): Int? = sortedRates.lastOrNull { cap > 0 && it % cap == 0 }

    /**
     * Resolve enforcement for [target] on this [profile]. [panelRates] must be the rates the device can
     * actually REACH (`RefreshRateController.effectivePanelRates()` — the live `Display.supportedModes`,
     * narrowed to the vendor tile's ceiling on a dual-internal device). An empty list means the panel could
     * not be read, and PULSE then enforces nothing rather than writing a rate it cannot prove is real.
     *
     * There is no per-device escape hatch here on purpose. A device that must not be capped declares
     * [CapMechanism.NONE]; a device that cannot reach a mode simply does not list it. (A temporary
     * `capEnabled` flag guarded the Thor for a few hours on 2026-07-24 and was removed once the Thor was
     * measured capping correctly — the tile-narrowed rate list is the real, principled bound.)
     */
    fun resolve(profile: DeviceProfile, target: Int, panelRates: List<Int>): Enforcement {
        val rates = sanitize(panelRates)
        if (rates.isEmpty()) return Enforcement(refreshHz = null, capFps = null, targetOnly = true)
        val cap = target.takeIf {
            profile.capMechanism != CapMechanism.NONE && it in offeredTargets(profile, rates)
        }
        // A capped target runs the panel at the highest mode the cap divides: the cap does the pacing, and the
        // fastest clean scanout minimizes input latency. On a 60/120 panel that is always the max (the shipped,
        // field-verified Odin behavior); a 144 Hz panel paces a 60 cap at 120, since 144 / 60 is not whole.
        val refresh = if (cap != null) capPanelFor(cap, rates) else refreshFor(target, rates)
        return Enforcement(
            refreshHz = refresh,
            capFps = cap,
            targetOnly = cap == null && refresh != target,
        )
    }

    /**
     * The panel rate for an UNCAPPED target: the smallest real mode that's an integer MULTIPLE of the
     * target (clean vsync cadence for self-capped content: 30→60, 40→120, 90→90 where the panel has it),
     * else the smallest mode ≥ target, else the panel max. On refresh-path devices the chosen rate IS the
     * effective ceiling, so "smallest clean multiple" also keeps the cap as tight as cleanness allows.
     */
    fun refreshFor(target: Int, sortedRates: List<Int>): Int? {
        if (target <= 0) return sortedRates.lastOrNull()
        return sortedRates.firstOrNull { it % target == 0 }
            ?: sortedRates.firstOrNull { it >= target }
            ?: sortedRates.lastOrNull()
    }

    private fun sanitize(rates: List<Int>): List<Int> = rates.filter { it > 0 }.distinct().sorted()
}
