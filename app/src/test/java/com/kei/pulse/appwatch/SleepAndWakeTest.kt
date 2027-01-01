package com.kei.pulse.appwatch

import com.kei.pulse.data.FanController
import com.kei.pulse.data.ProfileStorage
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.RgbMode
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The power button is pressed twice: asleep the handheld must be off and silent, awake it must be as it was. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepAndWakeTest {

    @get:Rule val folder = TemporaryFolder()
    private lateinit var pulse: RealService
    private val odin get() = pulse.odin

    @Before fun ready() {
        pulse = RealService(folder.root)
    }

    @After fun done() { if (::pulse.isInitialized) pulse.close() }

    @Test fun `the fan stops while the handheld sleeps, and PULSE drives it again afterwards`() {
        pulse.now {
            pulse.settings.persistManagedFanMode(FanController.CUSTOM)
            pulse.settings.persistFanSmartEnabled(true)
            pulse.settings.persistFanTargetTemp(70)
        }
        odin.temperatures(cpu = 56, gpu = 52)
        pulse.start()
        pulse.waitFor("PULSE drives the fan") { odin.fanMode == FanController.CUSTOM && odin.fanPercent <= 25 }

        // The firmware stops the fan first; PULSE giving it back is a mode change, which starts it again.
        pulse.screen(on = false)
        pulse.waitFor("the fan is given back, and off") { odin.fanMode == FanController.SMART && !odin.fanHasPower }
        pulse.pass(1_000)
        val asleep = odin.commands.size
        pulse.pass(5_000)
        assertEquals("orders sent in 5 seconds of sleep", emptyList<String>(), odin.commands.drop(asleep))
        assertEquals("the fan still has no power", false, odin.fanHasPower)

        pulse.screen(on = true)
        odin.temperatures(cpu = 88, gpu = 52)
        pulse.waitFor("PULSE drives the fan, and hears that the chip is hot") {
            odin.fanMode == FanController.CUSTOM && odin.fanPercent >= 60 && odin.fanHasPower
        }
    }

    @Test fun `the stick lights are dark while the handheld sleeps`() {
        odin.setSetting(LIGHTS, "#ff102030,#ff102030")
        pulse.now { pulse.settings.persistRgbMode(RgbMode.BATTERY) }
        pulse.start()
        pulse.waitFor("PULSE's colour") { odin.setting(LIGHTS) !in listOf("#ff102030,#ff102030", DARK) }
        val lit = odin.setting(LIGHTS)
        pulse.screen(on = false)
        pulse.waitFor("dark") { odin.setting(LIGHTS) == DARK }
        pulse.pass(3_000)
        assertEquals("still dark", DARK, odin.setting(LIGHTS))
        pulse.screen(on = true)
        pulse.waitFor("the same colour again") { odin.setting(LIGHTS) == lit }
    }

    @Test fun `your sleep profile is used only while the handheld sleeps, night after night`() {
        pulse.setCustomLimits(mapOf(0 to 2_400_000, 6 to 3_513_600, CpuPolicyInfo.GPU_POLICY_ID to 900_000))
        val profiles = pulse.container().repository
        pulse.now {
            profiles.createUserProfile("Night", mapOf(0 to 1_152_000, 6 to 1_958_400, CpuPolicyInfo.GPU_POLICY_ID to 525_000))
            val night = profiles.observeState().first().displayProfiles.single { it.name == "Night" }
            pulse.settings.persistSleepProfile(enabled = true, profileId = night.id)
        }
        pulse.startSleepMonitor()
        repeat(2) { night ->
            pulse.screen(on = false)
            pulse.waitFor("the sleep profile, night ${night + 1}") { limits() == "1152000/1958400 GPU 525" }
            pulse.screen(on = true)
            pulse.waitFor("your own limits, morning ${night + 1}") { limits() == "2400000/3513600 GPU 900" }
            pulse.waitFor("the morning is over") { pulse.now { ProfileStorage(pulse.app).sleepRestoreValues.first() }.isEmpty() }
        }
    }

    private fun limits() = "${odin.maxClock(0)}/${odin.maxClock(6)} GPU ${odin.gpuLimitMhz}"

    private companion object {
        const val LIGHTS = "joystick_led_light_picker_color"
        const val DARK = "#ff000000,#ff000000"
    }
}
