package com.kei.pulse.ui.v2

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.kei.pulse.data.TelemetrySnapshot
import com.kei.pulse.overlay.TimeLeftTracker
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/**
 * The live readings the app frame shares: the latest telemetry (the Tune page's hero, CPU · GPU and RGB cards),
 * a two-minute power history (the Tune trace) and the battery time-left on the rail. One poll for all of it,
 * so the rail can show the battery on every page without a second set of root reads.
 */
@Stable
class LiveTelemetry {
    var snap by mutableStateOf(TelemetrySnapshot())
        private set

    /** Draw on battery, one sample per poll, the last [HISTORY] polls (two minutes at 1.5 s). */
    val drawHistory = mutableStateListOf<Float>()

    /**
     * The rail's time-left, worked out by the same [TimeLeftTracker] as the in-game overlay; null while charging or
     * not yet known.
     */
    var minutesLeft by mutableStateOf<Int?>(null)
        private set

    private val timeLeft = TimeLeftTracker()

    fun record(s: TelemetrySnapshot, dtSec: Float, capacityWh: Float) {
        snap = s
        val w = s.batteryDrawW?.takeIf { s.isDischarging }
        if (w != null) {
            drawHistory.add(w)
            while (drawHistory.size > HISTORY) drawHistory.removeAt(0)
        }
        minutesLeft = timeLeft.update(w, s.isDischarging, dtSec, capacityWh.takeIf { it > 0f }, s.batteryPercent)
    }

    companion object {
        const val HISTORY = 80
        const val POLL_MS = 1_500L
    }
}

/**
 * Polls [read] every [LiveTelemetry.POLL_MS] while the app is on screen (STARTED). With PULSE in Recents during a
 * game it must not keep issuing root reads, and a plain `delay` loop is not paused when the activity stops.
 */
@Composable
fun rememberLiveTelemetry(read: suspend () -> TelemetrySnapshot, capacityWh: Float): LiveTelemetry {
    val live = remember { LiveTelemetry() }
    val currentRead by rememberUpdatedState(read)
    val currentCapacity by rememberUpdatedState(capacityWh)
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                live.record(currentRead(), LiveTelemetry.POLL_MS / 1000f, currentCapacity)
                delay(LiveTelemetry.POLL_MS)
            }
        }
    }
    return live
}

/** The rail's battery, from the shared readings. */
@Composable
fun LiveRailBattery(live: LiveTelemetry) =
    RailBattery(live.snap.batteryPercent, live.minutesLeft, !live.snap.isDischarging)
