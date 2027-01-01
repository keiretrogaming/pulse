package com.kei.pulse.appwatch

import android.os.PowerManager
import com.kei.pulse.data.FanController
import com.kei.pulse.model.FanCurve
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A hot chip must reach the fan: temperatures go in as the handheld's own sensor files, the fan speed is read from the
 * fan's own file, and everything between is PULSE's real background service.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomFanFollowsHeatTest {

    @get:Rule val folder = TemporaryFolder()
    private lateinit var pulse: RealService

    @Before fun ready() {
        pulse = RealService(folder.root)
    }

    @After fun done() { if (::pulse.isInitialized) pulse.close() }

    /** Any change of the fan mode shows 50 % for a moment, so a speed alone doesn't prove PULSE chose it. */
    private val drivenByPulse get() = pulse.odin.fanMode == FanController.CUSTOM

    private fun customFan(holdTargetC: Int?) = runBlocking {
        pulse.settings.persistManagedFanMode(FanController.CUSTOM)
        pulse.settings.persistFanSmartEnabled(holdTargetC != null)
        holdTargetC?.let { pulse.settings.persistFanTargetTemp(it) }
        pulse.settings.persistFanCurve(FanCurve.DEFAULT)
    }

    @Test fun `Hold Target Temp speeds the fan up for whichever chip is hot, and only then`() {
        customFan(holdTargetC = 70)
        pulse.odin.temperatures(cpu = 56, gpu = 52)
        pulse.start()
        pulse.waitFor("PULSE drives the fan") { pulse.odin.fanMode == FanController.CUSTOM && pulse.odin.fanPercent <= 25 }
        pulse.pass(4_000)
        assertTrue("14 degrees under the target the fan stays quiet: ${pulse.state()}", pulse.odin.fanPercent <= 25)

        pulse.odin.temperatures(cpu = 45, gpu = 88)
        pulse.waitFor("a hot GPU speeds the fan up") { pulse.odin.fanPercent >= 60 }
        pulse.odin.temperatures(cpu = 88, gpu = 45)
        pulse.pass(3_000)
        assertTrue("a hot CPU keeps it up: ${pulse.state()}", pulse.odin.fanPercent >= 60)
    }

    @Test fun `your own curve gets the hotter chip's temperature`() {
        customFan(holdTargetC = null) // the standard curve: 50 % at 50 degrees, 80 % at 80
        pulse.odin.temperatures(cpu = 45, gpu = 80)
        pulse.start()
        pulse.waitFor("80 % for a GPU at 80 degrees") { pulse.odin.fanPercent in 78..82 }
        pulse.odin.temperatures(cpu = 80, gpu = 45)
        pulse.pass(4_000)
        assertTrue("80 % for a CPU at 80 degrees: ${pulse.state()}", pulse.odin.fanPercent in 78..82)
        pulse.odin.temperatures(cpu = 50, gpu = 45)
        pulse.waitFor("back to 50 % at 50 degrees, still driven by PULSE") { drivenByPulse && pulse.odin.fanPercent in 48..52 }
    }

    @Test fun `Android reporting heat speeds up a quiet fan`() {
        customFan(holdTargetC = 80)
        pulse.odin.temperatures(cpu = 55, gpu = 50)
        pulse.start()
        pulse.waitFor("PULSE drives the fan, quietly") { pulse.odin.fanMode == FanController.CUSTOM && pulse.odin.fanPercent <= 25 }
        pulse.androidHeat(PowerManager.THERMAL_STATUS_SEVERE)
        pulse.waitFor("at least 45 % while Android says the device is hot") { drivenByPulse && pulse.odin.fanPercent >= 45 }
        pulse.pass(2_000)
        assertTrue("and PULSE keeps driving it: ${pulse.state()}", drivenByPulse && pulse.odin.fanPercent >= 45)
    }
}
