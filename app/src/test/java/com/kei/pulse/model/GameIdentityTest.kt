package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameIdentityTest {
    // Captured on the Portal 2026-11-21 with Queen's Domain running inside DroidDeck (the real COMMAND output).
    private val queens = "QueensDomain-Win64-Shipping.exe QueensDomain.exe SteamLaunch AppId=1799840 [wineboot.exe " +
        "explorer.exe lsass.exe plugplay.exe rpcss.exe services.exe steam.exe svchost.exe tabtip.exe winedevice.exe "

    @Test fun `a Steam launch is named by its AppId`() {
        assertEquals("steam:1799840", GameIdentity.parse(queens))
    }

    @Test fun `no Steam reaper - the game's own exe, never Wine or Steam plumbing`() {
        val line = "explorer.exe Megabonk.exe services.exe steam.exe UnityCrashHandler64.exe winedevice.exe "
        assertEquals("exe:megabonk.exe", GameIdentity.parse(line))
    }

    @Test fun `only plumbing running (the container's own menus) - no game`() {
        assertNull(GameIdentity.parse("explorer.exe services.exe steam.exe svchost.exe winedevice.exe [wineboot.exe "))
        assertNull(GameIdentity.parse(""))
        assertNull(GameIdentity.parse(null))
    }

    @Test fun `the knee key only changes for an app with a game identity`() {
        assertEquals("com.droiddeck.launcher#steam:1799840", GameIdentity.scoped("com.droiddeck.launcher", "steam:1799840"))
        assertEquals("com.example.game", GameIdentity.scoped("com.example.game", null))
    }

    @Test fun `the command stays one short inline statement`() {
        // PServer runs only ~the first 256 bytes of an inline command; the RootStatements budget is 200.
        assertTrue(GameIdentity.COMMAND.length < 200)
        assertTrue(GameIdentity.COMMAND.contains("tr '\\n' ' '")) // one line: the helper returns only the first
    }

    @Test fun `idle cores go off only by the user's setting, and on the AYANEO not before a PC game runs`() {
        fun mayPark(setting: Boolean, soc: String, pkg: String, gameId: String?) =
            GameIdentity.mayPark(setting, DeviceProfiles.forDevice(soc) { "Odin3 Portal" }.parksOnlyWithPcGame, pkg, gameId)

        val droidDeck = "com.droiddeck.launcher"
        assertEquals(false, mayPark(true, "SM8750P", droidDeck, null))
        assertEquals(true, mayPark(true, "SM8750P", droidDeck, "steam:1799840"))
        assertEquals("an Android game asks nobody", true, mayPark(true, "SM8750P", "com.example.game", null))
        assertEquals(false, mayPark(false, "SM8750P", droidDeck, "steam:1799840"))
        for (other in listOf("CQ8725S", "QCS8550", "CQ7790S", "unknown")) assertEquals(other, true, mayPark(true, other, droidDeck, null))
    }
}
