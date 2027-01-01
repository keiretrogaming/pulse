package com.kei.pulse.appwatch

import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.PerAppConfig
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The prime limit on the handheld's own clock file: set on the AYANEO, gone when the game is left, never on the others. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrimeLimitReachesTheAyaneoTest {

    @get:Rule val folder = TemporaryFolder()
    private lateinit var pulse: RealService
    private val handheld get() = pulse.odin

    @After fun done() { if (::pulse.isInitialized) pulse.close() }

    /** A steady 60 fps game whose fast cores work half the time. */
    private fun gameOn(chip: String, mode: String? = null, own: Int? = null) {
        pulse = RealService(folder.root, chip)
        own?.let { pulse.setCustomLimits(mapOf(0 to 2_400_000, 6 to it, CpuPolicyInfo.GPU_POLICY_ID to 900_000)) }
        pulse.installApp(GAME)
        mode?.let { handheld.set(MODE_FILE, it) }
        runBlocking { pulse.games.saveConfig(PerAppConfig(GAME, "Game", PerAppConfig.AUTO_BINDING, fpsTarget = 60)) }
        handheld.coreLoad = List(6) { 30 } + List(2) { 60 }
        handheld.set("${PretendOdin.CPU}/cpufreq/policy6/scaling_cur_freq", 4_320_000)
        pulse.open(GAME)
        pulse.start()
    }

    @Test fun `the AYANEO's fast cores are limited in a game and free again after it`() {
        gameOn(AYANEO)
        pulse.waitFor("the limit starts near 3.1 GHz", seconds = 60) { handheld.maxClock(6) == START }
        pulse.waitFor("it goes lower in a smooth game", seconds = 60) { handheld.maxClock(6)!! < START }
        pulse.open(RealService.HOME)
        pulse.waitFor("free again on the home screen") { handheld.maxClock(6) == TOP }
    }

    @Test fun `cores working flat out get their speed back`() {
        gameOn(AYANEO)
        pulse.waitFor("limited", seconds = 60) { handheld.maxClock(6)!! <= START }
        handheld.coreLoad = List(6) { 30 } + List(2) { 97 }
        pulse.waitFor("no limit left") { handheld.maxClock(6) == TOP }
    }

    @Test fun `PULSE stopped by Android in a game, the next start frees them`() {
        gameOn(AYANEO)
        pulse.waitFor("limited", seconds = 60) { handheld.maxClock(6)!! <= START }
        pulse.kill()
        pulse.open(RealService.HOME)
        pulse.start()
        pulse.waitFor("free again") { handheld.maxClock(6) == TOP }
    }

    @Test fun `PULSE stopped and started again in the same game, a busy scene still gets every bit of speed`() {
        gameOn(AYANEO)
        pulse.waitFor("limited", seconds = 60) { handheld.maxClock(6) == START }
        pulse.waitFor("below where it starts", seconds = 60) { handheld.maxClock(6)!! < START }
        pulse.kill()
        handheld.coreLoad = List(6) { 30 } + List(2) { 97 }
        pulse.start()
        pulse.waitFor("no limit left") { handheld.maxClock(6) == TOP }
    }

    /** AYANEO's Streaming mode allows its fast cores 3.07 GHz: neither a raise nor "no limit" goes above that. */
    @Test fun `the speed AYANEO's own mode allows is never raised`() {
        gameOn(AYANEO, mode = """{"currentMode":2,"modeConfigurations":{"2":{"cpuSchedulerMode":"BALANCED","cpuFrequencies":[""" +
            (0..7).joinToString(",") { """{"cpuId":$it,"selectedFrequency":${if (it < 6) 1_996_800 else START}}""" } + "]}}}")
        pulse.waitFor("limited", seconds = 60) { handheld.maxClock(6) == START }
        handheld.coreLoad = List(6) { 30 } + List(2) { 97 }
        val end = System.currentTimeMillis() + 20_000 // long enough for a raise and for no limit at all, see the test above
        while (System.currentTimeMillis() < end) {
            pulse.pass(200)
            assertEquals(pulse.state(), START, handheld.maxClock(6))
        }
    }

    /** Balanced, or Custom with the fast cores at 3.51 GHz: in a game they never ran faster than that, and still don't. */
    @Test fun `the user's own limit is the most they get, also after PULSE was stopped in the game`() {
        gameOn(AYANEO, own = OWN)
        fun flatOut(what: String) {
            handheld.coreLoad = List(6) { 30 } + List(2) { 97 }
            pulse.waitFor(what) { handheld.maxClock(6)!! > START }
            val end = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < end) {
                assertEquals("$what ${pulse.state()}", OWN, handheld.maxClock(6))
                pulse.pass(200)
            }
        }
        pulse.waitFor("limited", seconds = 60) { handheld.maxClock(6) == START }
        flatOut("taken off")
        handheld.coreLoad = List(6) { 30 } + List(2) { 60 }
        pulse.waitFor("limited again", seconds = 90) { handheld.maxClock(6)!! <= START }
        pulse.kill()
        pulse.start()
        flatOut("taken off by the next start")
        pulse.open(RealService.HOME)
        pulse.pass(5_000)
        assertEquals(OWN, handheld.maxClock(6))
    }

    /** The same chip family as the AYANEO's. That no other handheld has the limit is DeviceProfilesTest's. */
    @Test fun `the Odin's fast cores are not limited`() {
        gameOn("CQ8725S")
        pulse.waitFor("AutoTDP runs") { handheld.fpsLimit(GAME) == 60 }
        val end = System.currentTimeMillis() + LONGER_THAN_IT_TAKES_MS
        while (System.currentTimeMillis() < end) {
            pulse.pass(200)
            assertEquals(pulse.state(), TOP, handheld.maxClock(6))
        }
    }

    /** Lower than the limit is AYANEO's heat protection, or the user: PULSE never raises that. */
    @Test fun `a lower speed that is not PULSE's own stays`() {
        gameOn(AYANEO)
        pulse.waitFor("limited", seconds = 60) { handheld.maxClock(6)!! <= START }
        handheld.set("${PretendOdin.CPU}/cpufreq/policy6/scaling_max_freq", LOWER)
        pulse.pass(6_000)
        assertEquals(LOWER, handheld.maxClock(6))
        handheld.set("${PretendOdin.CPU}/cpufreq/policy6/scaling_max_freq", TOP)
        pulse.waitFor("limited again when it is lifted") { handheld.maxClock(6)!! <= START }
    }

    private companion object {
        const val GAME = "com.example.game"
        const val AYANEO = "SM8750P"
        const val MODE_FILE = "/data/system/aya/aya_performance_mode_1.conf"
        const val TOP = 4_320_000
        const val START = 3_072_000
        const val LOWER = 2_246_400
        const val OWN = 3_513_600
        const val LONGER_THAN_IT_TAKES_MS = 32_000
    }
}
