package com.kei.pulse.appwatch

import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.PerAppConfig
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
 * AutoTDP must see how busy the GPU is AT ITS PRESENT SPEED: a GPU 96 % busy at 607 of 1100 MHz is flat out, not "53 % used".
 * Given the second number, AutoTDP takes a struggling GPU for one with room to spare (it happened, see CLAUDE.md). The
 * reading goes in as the handheld's own GPU files; AutoTDP's answer is the GPU limit it leaves on the handheld.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GpuReadingReachesAutoTdpTest {

    @get:Rule val folder = TemporaryFolder()
    private lateinit var pulse: RealService

    @Before fun ready() {
        pulse = RealService(folder.root)
    }

    @After fun done() { if (::pulse.isInitialized) pulse.close() }

    @Test fun `a GPU that is flat out is not slowed down any further, one with room to spare is`() {
        val odin = pulse.odin
        pulse.installApp(GAME)
        runBlocking {
            pulse.games.saveConfig(PerAppConfig(GAME, "Game", PerAppConfig.AUTO_BINDING, fpsTarget = 60))
            pulse.settings.persistAutoTdpCaps(GAME, mapOf(0 to 55, 6 to 100, CpuPolicyInfo.GPU_POLICY_ID to 55))
        }
        odin.framesPerSecond(60)
        odin.gpuAtItsLimit = true
        odin.set("${PretendOdin.GPU}/gpu_busy_percentage", "96 %")
        pulse.open(GAME)
        pulse.start()
        pulse.waitFor("AutoTDP starts at the GPU limit it remembers") { odin.gpuLimitMhz == 607 }
        val end = System.currentTimeMillis() + WATCH_MS
        while (System.currentTimeMillis() < end) {
            pulse.pass(200)
            assertTrue("96 % busy at 607 MHz, and still slowed down: ${pulse.state()}", odin.gpuLimitMhz >= 607)
        }

        odin.set("${PretendOdin.GPU}/gpu_busy_percentage", "25 %")
        val busyLimit = odin.gpuLimitMhz // AutoTDP may have raised it meanwhile
        pulse.waitFor("a GPU only 25 % busy is slowed down", seconds = 90) { odin.gpuLimitMhz < busyLimit }
    }

    private companion object {
        const val GAME = "com.example.heavy"

        /** Given the wrong number, AutoTDP slowed the GPU down within about 20 s (tried 2026-12-28). */
        const val WATCH_MS = 45_000L
    }
}
