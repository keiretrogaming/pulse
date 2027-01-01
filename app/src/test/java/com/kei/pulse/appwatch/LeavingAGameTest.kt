package com.kei.pulse.appwatch

import com.kei.pulse.data.CapLedger
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.PerAppConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Whatever PULSE sets for a game must be gone after it: PULSE's real background service enters and leaves a game on a
 * [PretendOdin], or dies in the middle of one, and the handheld's own files say what is left behind.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LeavingAGameTest {

    @get:Rule val folder = TemporaryFolder()
    private lateinit var pulse: RealService
    private val odin get() = pulse.odin
    private val before = "clocks 2400000/3513600, GPU 900, governor schedutil/schedutil, fan 5, cores ${(0..7).toList()}, fps limit null, " +
        "refresh rate 60/60, lowest clocks 384000/1017600, GPU 160"

    @Before fun ready() {
        pulse = RealService(folder.root)
        // How the handheld was set before the game: nothing here is a default, so a half-done hand-back shows.
        pulse.setCustomLimits(mapOf(0 to 2_400_000, 6 to 3_513_600, CpuPolicyInfo.GPU_POLICY_ID to 900_000))
        for (id in listOf(0, 6)) odin.set("${PretendOdin.CPU}/cpufreq/policy$id/scaling_governor", "schedutil")
        odin.setSetting("fan_mode", 5)
        for (key in listOf("min_refresh_rate", "peak_refresh_rate")) odin.setSetting(key, 60)
        pulse.installApp(GAME)
        runBlocking { pulse.games.saveConfig(PerAppConfig(GAME, "Game", PerAppConfig.AUTO_BINDING, fpsTarget = 30)) }
        odin.framesPerSecond(30)
        odin.coreLoad = List(8) { 12 }
        assertEquals("the handheld before the game", before, now())
    }

    @After fun done() { if (::pulse.isInitialized) pulse.close() }

    private fun now() = "clocks ${odin.maxClock(0)}/${odin.maxClock(6)}, GPU ${odin.gpuLimitMhz}, " +
        "governor ${odin.governor(0)}/${odin.governor(6)}, fan ${odin.fanMode}, cores ${odin.coresOn}, fps limit ${odin.fpsLimit(GAME)}, " +
        "refresh rate ${odin.setting("min_refresh_rate")}/${odin.setting("peak_refresh_rate")}, " +
        "lowest clocks ${odin.minClock(0)}/${odin.minClock(6)}, GPU ${odin.gpuFloorMhz}"

    private fun intoTheGame() {
        pulse.open(GAME)
        pulse.waitFor("the game is tuned") { odin.fpsLimit(GAME) == 30 && odin.governor(6) == "walt" && odin.fanMode == 4 }
        assertEquals("the game gets the fastest screen", "120", odin.setting("peak_refresh_rate"))
        assertEquals("the fps limit is on record", setOf(GAME), CapLedger.recorded(pulse.app))
    }

    private fun allPutBack() {
        pulse.waitFor("PULSE has finished leaving the game") { runBlocking { pulse.games.restoreState.first() } == null }
        assertEquals(before, now())
        assertEquals("no fps limit on record any more", emptySet<String>(), CapLedger.recorded(pulse.app))
    }

    @Test fun `leaving a game puts everything back, cores it had switched off included`() {
        pulse.start()
        intoTheGame()
        pulse.waitFor("AutoTDP switches the two big cores off in a light game", seconds = 90) { odin.coresOn == (0..5).toList() }
        pulse.open(RealService.HOME)
        allPutBack()
    }

    @Test fun `killed in the middle of a game that is then left, the next start puts everything back`() {
        pulse.start()
        intoTheGame()
        pulse.kill()
        odin.switchCores(listOf(6, 7), on = false)
        pulse.open(RealService.HOME)
        pulse.start()
        allPutBack()
    }

    @Test fun `killed in the middle of a game that goes on, the big cores come back and the game stays tuned`() {
        pulse.start()
        intoTheGame()
        pulse.kill()
        odin.switchCores(listOf(6, 7), on = false)
        val seen = odin.commands.size
        pulse.start()
        pulse.waitFor("the big cores are back") { odin.coresOn == (0..7).toList() }
        pulse.waitFor("the game is tuned again") { odin.commands.drop(seen).any { it.startsWith("cmd game set --mode 4 --fps 30") } }
        assertTrue("the fps limit still holds: ${now()}", odin.fpsLimit(GAME) == 30)
        pulse.open(RealService.HOME)
        allPutBack()
    }

    @Test fun `an fps limit the handheld refuses to lift stays on record, and the next start lifts it`() {
        pulse.start()
        intoTheGame()
        odin.liftsFpsLimits = false
        pulse.open(RealService.HOME)
        pulse.waitFor("the game is left") { runBlocking { pulse.games.restoreState.first() } == null }
        assertEquals("still limited", 30, odin.fpsLimit(GAME))
        assertEquals("so PULSE must remember it", setOf(GAME), CapLedger.recorded(pulse.app))
        pulse.kill()
        odin.liftsFpsLimits = true
        pulse.start()
        pulse.waitFor("the next start lifts it, and crosses it off") {
            odin.fpsLimit(GAME) == null && CapLedger.recorded(pulse.app).isEmpty()
        }
    }

    private companion object {
        const val GAME = "com.example.game"
    }
}
