package com.kei.pulse.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Master off means hands off: nothing PULSE starts writes the clocks while the master switch is off. */
class MasterGateTest {

    private val on = AppSettings(pulseEnabled = true, applyLastProfileOnBoot = true, sleepProfileEnabled = true, sleepProfileId = "battery")
    private val off = on.copy(pulseEnabled = false)

    @Test fun `boot re-applies the last clocks only with PULSE on`() {
        assertTrue(MasterGate.bootApplies(isBoot = true, on))
        // 2.0.5 applied them with the master switch off too
        assertFalse(MasterGate.bootApplies(isBoot = true, off))
    }

    @Test fun `an app update never re-applies the boot values`() {
        assertFalse(MasterGate.bootApplies(isBoot = false, on))
    }

    @Test fun `boot leaves the clocks alone when the setting is off`() {
        assertFalse(MasterGate.bootApplies(isBoot = true, on.copy(applyLastProfileOnBoot = false)))
    }

    // AutoTDP starts each game from open clocks; a mode's old limits written at boot would sit under it.
    @Test fun `boot leaves the clocks alone when AutoTDP is the mode`() {
        assertFalse(MasterGate.bootApplies(isBoot = true, on.copy(autoTdpDefaultEnabled = true)))
    }

    @Test fun `the sleep profile runs only with PULSE on`() {
        assertTrue(MasterGate.sleepMonitorRuns(on))
        assertTrue(MasterGate.sleepApplies(on))
        assertTrue(MasterGate.wakeRestores(on))
        // 2.0.5 applied and restored the sleep profile with the master switch off
        assertFalse(MasterGate.sleepMonitorRuns(off))
        assertFalse(MasterGate.sleepApplies(off))
        assertFalse(MasterGate.wakeRestores(off))
    }

    @Test fun `the sleep profile stays off when its own switch is off or no profile is picked`() {
        assertFalse(MasterGate.sleepMonitorRuns(on.copy(sleepProfileEnabled = false)))
        assertFalse(MasterGate.sleepApplies(on.copy(sleepProfileId = null)))
    }

    // Picking Custom with PULSE off put the fan in manual at a fixed 20 % with nothing driving it (2026-12-21 review).
    @Test fun `a pick made while PULSE is off is only saved`() {
        org.junit.Assert.assertFalse(MasterGate.pickReachesDevice(AppSettings(pulseEnabled = false)))
        org.junit.Assert.assertTrue(MasterGate.pickReachesDevice(AppSettings(pulseEnabled = true)))
    }
}
