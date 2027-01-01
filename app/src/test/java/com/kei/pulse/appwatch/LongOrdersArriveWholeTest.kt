package com.kei.pulse.appwatch

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.kei.pulse.data.GovernorController
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PowerTier
import com.kei.pulse.ui.TunerViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The handheld's root service runs only the first 242 characters of an order and drops the rest without a word: through 1.19.6
 * only the FIRST limit of a longer order was ever set, while PULSE showed them all. So these look at the last one too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LongOrdersArriveWholeTest {

    @get:Rule val folder = TemporaryFolder()
    private lateinit var pulse: RealService
    private val odin get() = pulse.odin
    private val tunePages = ViewModelStore()

    @Before fun ready() {
        pulse = RealService(folder.root)
    }

    @After fun done() {
        if (!::pulse.isInitialized) return
        val cut = odin.commands.filter { !it.startsWith("sh ") && it.length > PretendOdin.INLINE_CHARS }
        tunePages.clear()
        pulse.close()
        assertEquals("orders the handheld would cut short", emptyList<String>(), cut)
    }

    /** What PULSE's Tune page works with. */
    private fun tunePage(): TunerViewModel {
        pulse.listClusters()
        val c = pulse.container()
        val factory = TunerViewModel.factory(c.repository, c.settingsStorage, c.perAppConfigStorage, c.refreshRateController, WatchedGame(pulse.app))
        return ViewModelProvider(tunePages, factory)[TunerViewModel::class.java].also { page ->
            pulse.waitFor("the page knows the handheld's clusters") { page.state.value.policies.size == 3 }
        }
    }

    @Test fun `the governor is set on both clusters`() {
        tunePage().setGovernor(GovernorController.OPTIONS.first { it.label == "Power Save" })
        pulse.waitFor("Power Save everywhere, not only on the first cluster") { odin.governor(0) == "powersave" && odin.governor(6) == "powersave" }
    }

    @Test fun `the GPU lock arrives down to its last step, which keeps others from undoing it`() {
        val page = tunePage()
        odin.set("${PretendOdin.GPU}/max_pwrlevel", PretendOdin.GPU_MHZ.indexOf(660))
        val before = odin.commands.size
        page.setGpuLocked(true)
        pulse.waitFor("the lowest clock is 660 MHz too") { odin.gpuFloorMhz == 660 }
        pulse.waitFor("the last step: that clock is closed to others") {
            odin.commands.drop(before).any { "chmod 444 ${PretendOdin.GPU}/min_pwrlevel" in it.take(PretendOdin.INLINE_CHARS) }
        }
    }

    @Test fun `in a game every limit is set again after the handheld has lifted them all`() {
        pulse.setCustomLimits(mapOf(0 to 2_400_000, 6 to 3_513_600, CpuPolicyInfo.GPU_POLICY_ID to 900_000))
        pulse.installApp(GAME)
        pulse.now { pulse.games.saveConfig(PerAppConfig(GAME, "Game", PerAppConfig.tierBinding(PowerTier.POWER_SAVING))) }
        pulse.start()
        pulse.open(GAME)
        pulse.waitFor("Power Saving in the game") { limits() == POWER_SAVING }
        pulse.pass(2_500) // PULSE has read back what it set, and holds it from here on
        odin.set("${PretendOdin.CPU}/cpufreq/policy0/scaling_max_freq", PretendOdin.MAIN_STEPS.last())
        odin.set("${PretendOdin.CPU}/cpufreq/policy6/scaling_max_freq", PretendOdin.PRIME_STEPS.last())
        odin.set("${PretendOdin.GPU}/max_pwrlevel", 0)
        pulse.waitFor("all of them again, the last one too") { limits() == POWER_SAVING }
    }

    private fun limits() = "${odin.maxClock(0)}/${odin.maxClock(6)} GPU ${odin.gpuLimitMhz}"

    private companion object {
        const val GAME = "com.example.game"

        /** 55 % of the CPU's and 45 % of the GPU's top speed, as the nearest step that exists. */
        const val POWER_SAVING = "1996800/2438400 GPU 525"
    }
}
