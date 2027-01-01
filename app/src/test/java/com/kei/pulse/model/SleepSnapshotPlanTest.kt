package com.kei.pulse.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A second screen-off must not record the sleep profile's caps as the clocks to restore. */
class SleepSnapshotPlanTest {

    private val userCaps = mapOf(0 to 2_227_200, 6 to 3_513_600)
    private val sleepCaps = mapOf(0 to 960_000, 6 to 1_017_600)

    @Test fun `the first screen-off captures the user's clocks`() {
        assertTrue(SleepSnapshotPlan.capture(existing = emptyMap(), current = userCaps, sleepValues = sleepCaps))
    }

    @Test fun `a second screen-off without a wake restore keeps the true pre-sleep snapshot`() {
        // 2.0.5 captured here, recording the sleep caps; the wake then left the device on them
        assertFalse(SleepSnapshotPlan.capture(existing = userCaps, current = sleepCaps, sleepValues = sleepCaps))
    }

    @Test fun `clocks the user changed since a failed restore are captured fresh`() {
        val newTier = mapOf(0 to 1_785_600, 6 to 3_072_000)
        assertTrue(SleepSnapshotPlan.capture(existing = userCaps, current = newTier, sleepValues = sleepCaps))
    }

    @Test fun `a partly applied sleep profile counts as not asleep`() {
        val partly = mapOf(0 to 960_000, 6 to 3_513_600)
        assertTrue(SleepSnapshotPlan.capture(existing = userCaps, current = partly, sleepValues = sleepCaps))
    }

    @Test fun `a sleep profile with no caps always captures`() {
        assertTrue(SleepSnapshotPlan.capture(existing = userCaps, current = userCaps, sleepValues = emptyMap()))
    }
}
