package com.kei.pulse.appwatch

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

/**
 * A Windows game asks once, as it starts, which cores there are, and keeps to them. AYANEO, 2026-12-29: AutoTDP had switched
 * the two fastest off in DroidDeck's quiet menu when Queen's Domain started, so it ran on the other six for good (15-19 W).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoresStayOnForALaunchTest {

    @get:Rule val folder = TemporaryFolder()
    private lateinit var pulse: RealService
    private val handheld get() = pulse.odin

    @After fun done() { if (::pulse.isInitialized) pulse.close() }

    /** In DroidDeck with next to nothing to do, at a steady 60 fps. */
    private fun inTheMenuOf(chip: String) {
        pulse = RealService(folder.root, chip)
        pulse.installApp(DROIDDECK)
        runBlocking { pulse.games.saveConfig(PerAppConfig(DROIDDECK, "DroidDeck", PerAppConfig.AUTO_BINDING, fpsTarget = 60, aggressivePark = true)) }
        handheld.coreLoad = List(8) { 3 }
        handheld.running(MENU)
        pulse.open(DROIDDECK)
        pulse.start()
    }

    @Test fun `on the AYANEO every core is on until a game runs, then the idle ones go off`() {
        inTheMenuOf(AYANEO)
        val end = System.currentTimeMillis() + LONGER_THAN_IT_TAKES_MS
        while (System.currentTimeMillis() < end) {
            pulse.pass(200)
            assertEquals("switched off in the menu: ${pulse.state()}", ALL, handheld.coresOn)
        }
        handheld.running("$MENU SteamLaunch AppId=1799840 QueensDomain.exe")
        pulse.waitFor("the idle cores go off in the game", seconds = 90) { handheld.coresOn == ALL.take(6) }
        handheld.running(MENU)
        pulse.waitFor("every core is back in the menu") { handheld.coresOn == ALL }
    }

    @Test fun `on the Odin the menu switches them off as before`() {
        inTheMenuOf(ODIN)
        pulse.waitFor("the idle cores go off", seconds = LONGER_THAN_IT_TAKES_MS / 1000) { handheld.coresOn == ALL.take(6) }
    }

    private companion object {
        const val DROIDDECK = "com.droiddeck.launcher"
        const val AYANEO = "SM8750P"
        const val ODIN = "CQ8725S"
        const val MENU = "explorer.exe services.exe steam.exe winedevice.exe"
        val ALL = (0..7).toList()

        /** The Odin test proves this is long enough: there the cores do go off within it. */
        const val LONGER_THAN_IT_TAKES_MS = 50_000
    }
}
