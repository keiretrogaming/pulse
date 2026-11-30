package com.kei.pulse.overlay

import com.kei.pulse.model.TimeLeftDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeLeftTrackerTest {
    private val capacityWh = 30f

    private fun TimeLeftTracker.feed(watts: Float, times: Int = 1, percent: Int = 80): Int? {
        var shown: Int? = null
        repeat(times) { shown = update(watts, discharging = true, dtSec = 1f, capacityWh = capacityWh, percent = percent) }
        return shown
    }

    @Test
    fun nothingUntilEnoughReadingsThenTheAverage() {
        val t = TimeLeftTracker()
        assertNull(t.feed(6f, TimeLeftDisplay.MIN_SAMPLES - 1))
        // 30 Wh x 80 % / 6 W = 4 h = 240 min.
        assertEquals(240, t.feed(6f))
    }

    // A game swings the draw (menus, fights, loading). The old overlay averaged the MINUTES, so one quiet
    // second (a pause reading 1.5 W = 16 h) dragged the shown time up by a big step; averaging the watts first
    // keeps it near the real figure.
    @Test
    fun aQuietMomentDoesNotThrowTheTimeOff() {
        val t = TimeLeftTracker()
        val steady = t.feed(8f, 60)!!
        val afterPause = t.feed(1.5f, 2)!!
        // (the old overlay method moved 10 minutes here)
        assertEquals("a two-second pause must not move the shown time", steady, afterPause)
    }

    @Test
    fun aGameSwingingBetweenFightsAndMenusHoldsSteady() {
        val t = TimeLeftTracker()
        val swings = listOf(9f, 11f, 6f, 10f, 4f, 9.5f, 12f, 7f)
        val seen = mutableListOf<Int>()
        for (i in 0 until 120) {
            val shown = t.feed(swings[i % swings.size])
            if (i >= 30) seen += shown!!
        }
        // (the old overlay method flicked between 165 and 170 here)
        assertEquals("shown time changed: ${seen.distinct()}", 1, seen.distinct().size)
    }

    @Test
    fun pluggingInClearsItAndUnpluggingStartsFresh() {
        val t = TimeLeftTracker()
        assertNotNull(t.feed(6f, 20))
        assertNull(t.update(4f, discharging = false, dtSec = 1f, capacityWh = capacityWh, percent = 80))
        assertNull("starts over after unplugging", t.feed(12f, 3))
        assertEquals(120, t.feed(12f, TimeLeftDisplay.MIN_SAMPLES))
    }

    @Test
    fun aMissingReadingKeepsTheLastTime() {
        val t = TimeLeftTracker()
        val shown = t.feed(6f, 20)
        assertEquals(shown, t.update(null, discharging = true, dtSec = 1f, capacityWh = capacityWh, percent = 80))
    }

    // The Odin 3's overlay over DroidDeck's launcher (2026-11-25): about 2.1 W on a ~30 Wh battery at 85 %, so
    // about 12 hours, with the draw drifting slowly. In 10-minute steps it flicked 12 h 10 m / 12 h 00 m /
    // 11 h 50 m (a 1 % drift in the draw is 7 minutes there); it must hold one value.
    @Test
    fun aLongTimeAtIdleDoesNotFlicker() {
        val t = TimeLeftTracker()
        val seen = mutableListOf<Int>()
        for (i in 0 until 300) {
            val drift = 2.1f + 0.3f * kotlin.math.sin(2.0 * Math.PI * i / 40.0).toFloat()
            val shown = t.update(drift, true, 1f, 30f, 85)
            if (i >= 120) seen += shown!!
        }
        assertEquals("shown time changed: ${seen.distinct()}", 1, seen.distinct().size)
    }

    @Test
    fun resetForgetsEverything() {
        val t = TimeLeftTracker()
        t.feed(6f, 20)
        t.reset()
        assertNull(t.feed(6f))
    }
}
