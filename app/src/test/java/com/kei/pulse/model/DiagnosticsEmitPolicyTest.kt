package com.kei.pulse.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The emit policy is what keeps the `PulseSnap` stream small without losing signal. These tests pin the
 * Desktop-ported contract: first-always, periodic cadence, any-discrete-change, measured-field hysteresis,
 * and — the subtle one — diffing against the last EMITTED snapshot so a slow drift still eventually emits.
 */
class DiagnosticsEmitPolicyTest {

    private val base = DiagnosticsSnapshot(
        pkg = "app.gamenative", neutral = false, mode = "AutoTDP", autoOn = true,
        tgt = 60, fps = 59.5f, jank = 2, act = "HOLD", bn = "GPU", parked = false, walled = false,
        stalled = 0, caps = "0:35,6:70,-100:45", capRead = "0:1152/1152,6:1017/4320",
        cT = 50, gT = 48, drawW = 6.55f,
        cpuB = 13, cpuPk = 71, gpuB = 83, gpuMhz = 389, gcap = 443,
        fanMode = 6, fanManaged = true, fanCustom = true, fanDuty = 49,
        rrReq = 60, rrApplied = 60, dualPanel = false,
        combo = true, rgb = "Battery", screenOn = true, storeOk = true,
    )

    @Test
    fun firstSnapshotAlwaysEmits() {
        assertTrue(DiagnosticsEmitPolicy().shouldEmit(base))
    }

    @Test
    fun unchangedSuppressedThenPeriodic() {
        val p = DiagnosticsEmitPolicy(periodicTicks = 5)
        assertTrue(p.shouldEmit(base)) // first
        repeat(4) { assertFalse(p.shouldEmit(base)) } // 4 suppressed
        assertTrue(p.shouldEmit(base)) // 5th tick after the emit → periodic cadence
    }

    @Test
    fun anyDiscreteChangeEmitsImmediately() {
        val p = DiagnosticsEmitPolicy(periodicTicks = 1000) // isolate change-detection from cadence
        assertTrue(p.shouldEmit(base))
        assertTrue(p.shouldEmit(base.copy(act = "TRIM"))) // a controller decision
        assertTrue(p.shouldEmit(base.copy(fanMode = 1))) // a device flag
        assertTrue(p.shouldEmit(base.copy(caps = "0:40"))) // caps intent
        assertTrue(p.shouldEmit(base.copy(rrApplied = 120))) // refresh applied mode
    }

    @Test
    fun subEpsilonMeasuredChangeSuppressed() {
        val p = DiagnosticsEmitPolicy(periodicTicks = 1000)
        assertTrue(p.shouldEmit(base))
        assertFalse(p.shouldEmit(base.copy(drawW = base.drawW + 1.5f))) // < 2 W
        assertFalse(p.shouldEmit(base.copy(gpuMhz = base.gpuMhz + 50))) // < 100 MHz
    }

    @Test
    fun epsilonCrossingMeasuredChangeEmits() {
        val p = DiagnosticsEmitPolicy(periodicTicks = 1000)
        assertTrue(p.shouldEmit(base))
        assertTrue(p.shouldEmit(base.copy(drawW = base.drawW + 3f))) // > 2 W
    }

    @Test
    fun loadPercentIsRecordOnly_neverTriggersAnEmit() {
        // Raw load% swings would spam the stream, so they must NOT be change-triggers on their own.
        val p = DiagnosticsEmitPolicy(periodicTicks = 1000)
        assertTrue(p.shouldEmit(base))
        assertFalse(p.shouldEmit(base.copy(cpuB = 99, cpuPk = 99, gpuB = 99)))
    }

    @Test
    fun slowDriftEmitsDiffedAgainstLastEmitted() {
        val p = DiagnosticsEmitPolicy(periodicTicks = 1000)
        assertTrue(p.shouldEmit(base.copy(cT = 50))) // emit; last-emitted cT = 50
        assertFalse(p.shouldEmit(base.copy(cT = 52))) // Δ2 vs 50 — suppressed
        assertFalse(p.shouldEmit(base.copy(cT = 53))) // Δ3 vs 50 — suppressed (not > 3)
        // If it diffed vs the last SEEN (53) this would be Δ1 and never emit; vs last EMITTED (50) it's Δ4.
        assertTrue(p.shouldEmit(base.copy(cT = 54)))
    }
}
