package com.kei.pulse.appwatch

import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.PerAppConfig
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AutoTDP must be told how hot the chips are and which device it runs on. Temperatures, watts and frames go in as the
 * handheld's own files; the answer is the CPU and GPU limits left on the handheld. The game keeps both busy, so AutoTDP has no
 * reason of its own to slow it down.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HeatReachesAutoTdpTest {

    @get:Rule val folder = TemporaryFolder()
    private lateinit var pulse: RealService
    private val odin get() = pulse.odin

    @After fun done() { if (::pulse.isInitialized) pulse.close() }

    private fun heavyGame(chip: String, fps: Int, watts: Int) {
        pulse = RealService(folder.root, chip)
        pulse.installApp(GAME)
        runBlocking {
            pulse.games.saveConfig(PerAppConfig(GAME, "Game", PerAppConfig.AUTO_BINDING, fpsTarget = 60))
            pulse.settings.persistAutoTdpCaps(GAME, mapOf(0 to 70, 6 to 100, CpuPolicyInfo.GPU_POLICY_ID to 70))
        }
        odin.framesPerSecond(fps)
        odin.coreLoad = List(8) { 80 }
        odin.gpuAtItsLimit = true
        odin.set("${PretendOdin.GPU}/gpu_busy_percentage", "96 %")
        odin.draw(watts)
        pulse.open(GAME)
        pulse.start()
        pulse.waitFor("AutoTDP starts at the GPU limit it remembers") { odin.gpuLimitMhz == 734 }
    }

    private fun slowsDownWhenHot(cpu: Int, gpu: Int) {
        heavyGame(ODIN, fps = 60, watts = 6)
        pulse.pass(6_000)
        assertTrue("slowed down while cool: ${pulse.state()}", odin.maxClock(0)!! > LOWEST_BY_ITSELF)
        odin.temperatures(cpu, gpu)
        pulse.waitFor("slowed down at $cpu degrees CPU, $gpu GPU") { odin.maxClock(0)!! < LOWEST_BY_ITSELF }
    }

    @Test fun `a CPU at 93 degrees makes AutoTDP slow the handheld down`() = slowsDownWhenHot(cpu = 93, gpu = 60)

    @Test fun `a GPU at 93 degrees makes AutoTDP slow the handheld down`() = slowsDownWhenHot(cpu = 60, gpu = 93)

    // The Thor's and Nova's chip, on the Odin's clock files: which rule applies hangs on the chip's name alone.
    @Test fun `the Odin's watt limit is not used on a Thor or Nova`() {
        heavyGame(THOR_AND_NOVA, fps = 30, watts = 18)
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            pulse.pass(200)
            assertTrue("a game at half its 60 fps is slowed down for its watts: ${pulse.state()}", odin.gpuLimitMhz >= 734)
        }
    }

    @Test fun `the Odin is held to its watts`() {
        heavyGame(ODIN, fps = 60, watts = 18)
        pulse.waitFor("18 W is too much for an Odin") { odin.gpuLimitMhz < 734 }
    }

    private companion object {
        const val GAME = "com.example.heavy"
        const val ODIN = "CQ8725S"
        const val THOR_AND_NOVA = "QCS8550"

        /** Saving power in a cool game, AutoTDP takes the Odin's main cores no lower than 55 % (1996800); only heat goes further. */
        const val LOWEST_BY_ITSELF = 1_990_000
    }
}
