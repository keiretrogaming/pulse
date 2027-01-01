package com.kei.pulse.overlay

import com.kei.pulse.data.FpsReader
import com.kei.pulse.data.TelemetrySnapshot

/** Everything the in-game overlay renders — pushed by the watcher's feed each poll. */
data class OverlayStats(
    val telemetry: TelemetrySnapshot = TelemetrySnapshot(),
    val fps: FpsReader.FpsSample? = null,
    val sessionElapsedMs: Long = 0L,
    /** Friendly SoC name (e.g. "Dragonwing Q8"). */
    val socModel: String? = null,
    /** The bound app's profile/tier label for the banner (e.g. "Balanced", "Custom", a saved name). */
    val profileLabel: String = "",
    /** Power to display (W): EMA-smoothed measured draw on battery, or the charge rate while plugged in. */
    val powerDrawW: Float? = null,
    /** True while charging: [powerDrawW] is the charge rate into the battery, not system draw (overlay shows ⚡). */
    val powerIsCharging: Boolean = false,
    /** Battery minutes to show: time-remaining on battery, or time-to-full while charging; null when unknown. */
    val minutesLeft: Int? = null,
    /** Live AutoTDP state when a session is active (null otherwise). */
    val autoTdp: AutoTdpReadout? = null,
    /** Current screen brightness 0..100 (for the Quick Access System slider); null if unread. */
    val brightnessPercent: Int? = null,
    /** Current media volume 0..100 (for the Quick Access System slider); null if unread. */
    val volumePercent: Int? = null,
    /** The mode the fan runs in while PULSE holds none, so Quick Access's Fan mode row is never blank; null otherwise. */
    val liveFanMode: Int? = null,
    /** The Adreno's supported frequencies (kHz, ascending) for the Quick Access GPU-cap stepper; null if unread. */
    val gpuLevels: List<Int>? = null,
    /** The Adreno's LIVE current max (kHz) read back from the device — the stepper's source of truth. */
    val gpuCapKhz: Int? = null,
)

/** Below this smoothed draw (W), a battery time-left estimate is meaningless (paused game ≈ 0 W → "200h"). */
const val MIN_LEFT_WATTS = 0.5f

/** Display step (min) for the battery time-left readout — quantized so it doesn't flicker by a minute. */
const val MINUTES_DISPLAY_STEP = 5

/** EMA weight for the battery-minutes smoothing at the ~1 s overlay cadence (≈20 s time constant). */
const val MINUTES_SMOOTH_ALPHA = 0.05f

/**
 * Output-domain smoothing for the battery time-left readout. time-left = capacity / draw, and dividing by a
 * small noisy draw amplifies the jitter into big jumps in the displayed minutes — so we EMA the **minutes**
 * (a slow ~20-30 s constant; this is a glanceable, slow-moving quantity) rather than slowing the draw EMA
 * (which would also lag the live wattage readout). Returns the updated EMA to carry across ticks; a null
 * [rawMinutes] (charging/paused/untrusted) drops the state so it re-seeds cleanly on the next real reading.
 */
fun smoothMinutes(prevEma: Float?, rawMinutes: Int?, alpha: Float): Float? {
    if (rawMinutes == null) return null
    return if (prevEma == null) rawMinutes.toFloat() else prevEma * (1f - alpha) + rawMinutes * alpha
}

/** Quantize the smoothed minutes to [stepMin] for a stable on-screen value (null stays null). */
fun displayMinutes(ema: Float?, stepMin: Int = MINUTES_DISPLAY_STEP): Int? =
    ema?.let { (Math.round(it / stepMin.toFloat()) * stepMin).coerceAtLeast(0) }

/**
 * Estimated battery minutes remaining at the current SMOOTHED draw, or null when it can't be trusted:
 * charging (draw is charger current, not consumption), unknown capacity/percent, or a draw below
 * [MIN_LEFT_WATTS] (a paused game draws ~0, which divides out to an absurd multi-day figure). Pure so it
 * can be unit-tested; the watcher feeds it the same EMA the power readout uses.
 */
fun batteryMinutesLeft(
    capacityWh: Float?,
    batteryPercent: Int?,
    smoothedWatts: Float?,
    discharging: Boolean,
): Int? {
    if (!discharging) return null
    val cap = capacityWh ?: return null
    val pct = batteryPercent ?: return null
    val w = smoothedWatts ?: return null
    if (w < MIN_LEFT_WATTS || cap <= 0f || pct <= 0) return null
    val remainingWh = cap * (pct.coerceIn(0, 100) / 100f)
    return (remainingWh / w * 60f).toInt().coerceAtLeast(0)
}

/**
 * Estimated minutes to a full charge at the current SMOOTHED charge rate, or null when not trustworthy:
 * unknown capacity/percent, already full (≥100%), or a charge rate below [MIN_LEFT_WATTS] (the trickle near
 * 100% would divide out to hours). The charge rate is `|current_now| × voltage_now` while plugged in.
 */
fun batteryMinutesToFull(
    capacityWh: Float?,
    batteryPercent: Int?,
    chargeWatts: Float?,
): Int? {
    val cap = capacityWh ?: return null
    val pct = batteryPercent ?: return null
    val w = chargeWatts ?: return null
    if (w < MIN_LEFT_WATTS || cap <= 0f || pct >= 100 || pct < 0) return null
    val remainingToFullWh = cap * ((100 - pct.coerceIn(0, 100)) / 100f)
    return (remainingToFullWh / w * 60f).toInt().coerceAtLeast(0)
}

/**
 * What AutoTDP is doing right now, for the overlay: each CPU cluster's cap + live clock (prime-first),
 * the GPU's cap + clock, and how confident the per-SoC power-split learning is.
 */
data class AutoTdpReadout(
    val cpuClusters: List<ClusterReadout>,
    val gpuCapPercent: Int? = null,
    val gpuMhz: Int? = null,
    /** Frame-rate target being held (fps); `0` = Max (uncapped). */
    val targetFps: Int = 0,
    /** True while the prime cores are parked (offlined) by aggressive park. */
    val primeParked: Boolean = false,
    /** 0..100 confidence in the learned CPU/GPU split. */
    val learningPercent: Int = 0,
    /** True once the split is trusted (overlay shows "LRN ✓" instead of a percent). */
    val learned: Boolean = false,
    /** Why the device is hot or over the mode's watt limit ([com.kei.pulse.model.AutoTdpNote]); null = nothing to say. */
    val note: String? = null,
    /** The fps the game runs at while it does not hold [targetFps] ([com.kei.pulse.model.FpsHoldWatch]); null = it holds. */
    val runsAtFps: Int? = null,
    /** The session's bias ("Efficient"), for the 2.0 overlay footer; null = not known. Display only. */
    val biasLabel: String? = null,
) {
    /** [note] when it is the "game ignores the picked fps" one: Detailed shows only that, and it says nothing about watts. */
    val holdNote: String?
        get() = note?.takeIf { runsAtFps != null && it == com.kei.pulse.model.AutoTdpNote.notHolding(targetFps, runsAtFps) }
}

/** The "Caps" line of the Full overlay, parts joined by [between]. No CPU part where AutoTDP sets no CPU limit. */
internal fun AutoTdpReadout.capsText(between: String): String = listOfNotNull(
    cpuClusters.takeIf { it.isNotEmpty() }?.joinToString(" ", prefix = "CPU ") { "${it.capPercent}%" },
    gpuCapPercent?.let { "GPU $it%" },
).joinToString(between)

/**
 * The CPU clusters for the "Caps" line, prime first: only the ones AutoTDP writes a limit to ([written]; null = all of them).
 * The controller keeps a number for every cluster, also where nothing is ever written, and that number isn't a limit.
 */
internal fun cappedClusters(
    cpu: List<com.kei.pulse.model.CpuPolicyInfo>,
    caps: Map<Int, Int>,
    written: Set<Int>?,
    clocksMhz: Map<Int, Int>,
): List<ClusterReadout> = cpu.filterNot { it.isGpu }.filter { written == null || it.id in written }
    .sortedByDescending { it.selectableMaxFreq }
    .map { ClusterReadout(caps[it.id] ?: 100, clocksMhz[it.id]) }

/** One CPU cluster's AutoTDP cap (percent of its max) and current clock (MHz, null if unknown). */
data class ClusterReadout(val capPercent: Int, val mhz: Int? = null)

/** Runtime overlay window config: layout preset, which items to show, opacity, and drag lock. */
data class OverlayConfig(
    val preset: com.kei.pulse.model.OverlayPreset = com.kei.pulse.model.OverlayPreset.COMPACT,
    val opacityPercent: Int = 90,
    val locked: Boolean = true,
    val elements: Set<com.kei.pulse.model.OverlayElement> = com.kei.pulse.model.OverlayPreset.COMPACT.elements,
    /** Detailed's and Full's sizes (percent). Both travel together so the overlay's own LAYOUT tap draws the
     *  next layout at ITS size at once, before the saved preset catches up. */
    val scaleDetailed: Int = com.kei.pulse.model.OverlayScale.DEFAULT,
    val scaleFull: Int = com.kei.pulse.model.OverlayScale.DEFAULT,
    val scaleCompact: Int = com.kei.pulse.model.OverlayScale.DEFAULT,
    /** Where Compact and the panels sit ([com.kei.pulse.model.OverlayPlacement]); both travel for the same reason. */
    val compactSpot: com.kei.pulse.model.OverlayPlacement.Spot =
        com.kei.pulse.model.OverlayPlacement.Spot(com.kei.pulse.model.OverlayAnchor.TOP),
    val panelSpot: com.kei.pulse.model.OverlayPlacement.Spot =
        com.kei.pulse.model.OverlayPlacement.Spot(com.kei.pulse.model.OverlayAnchor.CUSTOM, 24, 48),
) {
    /** The size [preset] is drawn at. */
    val scalePercent: Int get() = com.kei.pulse.model.OverlayScale.of(preset, scaleCompact, scaleDetailed, scaleFull)

    /** Where [group]'s layouts sit. */
    fun spotOf(group: com.kei.pulse.model.OverlayPlacement.Group): com.kei.pulse.model.OverlayPlacement.Spot =
        if (group == com.kei.pulse.model.OverlayPlacement.Group.COMPACT) compactSpot else panelSpot

    companion object {
        /** The config the saved settings call for ([locked] is the service's session state, never persisted). */
        fun fromSettings(settings: com.kei.pulse.model.AppSettings, locked: Boolean) = OverlayConfig(
            settings.overlayPreset, settings.overlayOpacity, locked, settings.overlayElements,
            settings.overlayScaleDetailed, settings.overlayScaleFull, settings.overlayScaleCompact,
            com.kei.pulse.model.OverlayPlacement.of(settings, com.kei.pulse.model.OverlayPlacement.Group.COMPACT),
            com.kei.pulse.model.OverlayPlacement.of(settings, com.kei.pulse.model.OverlayPlacement.Group.PANEL),
        )
    }
}

/**
 * Keeps a SHOWING overlay in step with the saved settings (2026-11-14 field bug: a layout or item change in
 * Settings or the Quick Access bar didn't reach the overlay until it was hidden and shown again — the config
 * was only ever handed over at show time, the per-tick path pushed stats alone).
 *
 * Pushes on a SETTINGS CHANGE only — compared with the last config the service sent, never with the
 * overlay's own state. That matters: tapping the overlay's layout button changes the overlay first and
 * saves a beat later, and a per-tick push of the still-old settings would yank it back (the fan-chip
 * flicker class). Once the tap is saved, the settings match what the overlay already shows. Pure + tested.
 */
object OverlayConfigSync {
    /** The config to push now, or null when the settings haven't changed since [lastPushed]. */
    fun toPush(lastPushed: OverlayConfig?, fromSettings: OverlayConfig): OverlayConfig? =
        fromSettings.takeIf { it != lastPushed }
}
