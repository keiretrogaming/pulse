package com.kei.pulse.appwatch

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.kei.pulse.data.FanController
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PowerTier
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings

/** A control tapped on PULSE's real screens must change what is saved AND the handheld itself. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi") // the Odin 3's screen
class PicksReachTheHandheldTest {

    @get:Rule(order = 0) val folder = TemporaryFolder()
    @get:Rule(order = 1) val compose = createEmptyComposeRule()
    private lateinit var pulse: RealService
    private lateinit var screen: RealScreen
    private val odin get() = pulse.odin

    @Before fun ready() {
        pulse = RealService(folder.root)
        screen = RealScreen(compose, pulse)
        pulse.installApp(GAME, name = NAME)
    }

    @After fun done() {
        if (::screen.isInitialized) screen.close()
        if (::pulse.isInitialized) pulse.close()
    }

    private fun saved() = pulse.now { pulse.settings.settings.first() }
    private fun limits() = "${odin.maxClock(0)}/${odin.maxClock(6)} GPU ${odin.gpuLimitMhz}"

    @Test fun `Balanced picked while AutoTDP is on ends AutoTDP and sets Balanced's limits`() {
        pulse.now { pulse.settings.persistAutoTdpDefaultEnabled(true) }
        screen.openPulse()
        screen.tap("Balanced")
        screen.waitFor("Balanced on the handheld") { limits() == "2745600/3283200 GPU 1100" } // it leaves the GPU free
        screen.waitFor("AutoTDP is off, or the next game gets it instead") { !saved().autoTdpDefaultEnabled }
        screen.waitFor("Balanced is saved") { saved().activeTierLabel == PowerTier.BALANCED.label }
    }

    @Test fun `a mode picked in the Quick Access bar in the middle of a game is used in that game`() {
        ShadowSettings.setCanDrawOverlays(true)
        pulse.now { pulse.settings.persistQuickAccessEnabled(true) }
        pulse.setCustomLimits(mapOf(0 to 2_400_000, 6 to 3_513_600, CpuPolicyInfo.GPU_POLICY_ID to 900_000))
        pulse.start()
        pulse.open(GAME) // no profile of its own: it runs on the user's Custom limits
        screen.tapIcon("Open Quick Access bar")
        screen.tap("Power Saving")
        screen.waitFor("Power Saving in the running game") { limits() == POWER_SAVING }
        assertEquals("the game keeps it", PerAppConfig.tierBinding(PowerTier.POWER_SAVING), profiles().single().profileBinding)
        pulse.open(RealService.HOME)
        screen.waitFor("the user's own limits after the game") { limits() == "2400000/3513600 GPU 900" }
    }

    @Test fun `a game's own mode and fan, picked on the Games page, are saved and used in that game`() {
        screen.openPulse()
        screen.tap("Games")
        screen.tap(NAME)
        screen.tap("Power Saving")
        screen.tap("Sport")
        screen.tap("Save")
        screen.waitFor("the profile is saved") { profiles().isNotEmpty() }
        assertEquals(
            PerAppConfig.tierBinding(PowerTier.POWER_SAVING) to FanController.SPORT,
            profiles().single().run { profileBinding to fanMode },
        )
        screen.close()
        val fanBefore = odin.fanMode
        pulse.start()
        pulse.open(GAME)
        pulse.waitFor("Power Saving and the Sport fan in the game") { limits() == POWER_SAVING && odin.fanMode == FanController.SPORT }
        pulse.open(RealService.HOME)
        pulse.waitFor("the fan as before the game") { odin.fanMode == fanBefore }
    }

    @Test fun `a lower target temperature, set on the Fan page, is saved and speeds the fan up`() {
        pulse.now {
            pulse.settings.persistManagedFanMode(FanController.CUSTOM)
            pulse.settings.persistFanSmartEnabled(true)
            pulse.settings.persistFanTargetTemp(80)
        }
        odin.temperatures(cpu = 70, gpu = 60)
        pulse.start()
        pulse.waitFor("a quiet fan: the chip is well below 80") { odin.fanMode == FanController.CUSTOM && odin.fanPercent <= 30 }
        screen.openPulse()
        screen.tap("Edit", highest = true) // the fan's; the lights' is below it
        screen.slide(60f..88f, 62f)
        screen.waitFor("62 is saved") { saved().fanTargetTempC == 62 }
        screen.waitFor("a faster fan: the chip is well above 62") { odin.fanMode == FanController.CUSTOM && odin.fanPercent >= 40 }
    }

    private fun profiles() = pulse.now { pulse.games.configs.first() }

    private companion object {
        const val GAME = "com.example.game"
        const val NAME = "Test Game"
        const val POWER_SAVING = "1996800/2438400 GPU 525"
    }
}
