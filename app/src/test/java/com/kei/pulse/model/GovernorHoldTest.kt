package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GovernorHoldTest {
    @Test
    fun `a cluster the mode button moved off the session governor is drifted`() {
        // the AYANEO's Eco press under AutoTDP (2026-11-27): main cores powersave, prime performance
        assertEquals(
            mapOf(0 to "powersave", 6 to "performance"),
            GovernorHold.drifted("walt", mapOf(0 to "powersave", 6 to "performance")),
        )
        assertEquals(mapOf(6 to "schedutil"), GovernorHold.drifted("walt", mapOf(0 to "walt", 6 to "schedutil")))
    }

    @Test
    fun `nothing moved, nothing to do`() {
        assertTrue(GovernorHold.drifted("walt", mapOf(0 to "walt", 6 to "walt")).isEmpty())
        assertTrue("names compare without case", GovernorHold.drifted("walt", mapOf(0 to "WALT")).isEmpty())
    }

    @Test
    fun `a cluster that reads nothing is parked or unreadable - never a drift`() {
        // a parked (all-offline) prime has no readable policy: that is parking, not a changed governor
        assertTrue(GovernorHold.drifted("walt", mapOf(0 to "walt", 6 to null)).isEmpty())
        assertTrue(GovernorHold.drifted("walt", mapOf(0 to "", 6 to "  ")).isEmpty())
    }

    @Test
    fun `no session governor - nothing is held`() {
        assertTrue(GovernorHold.drifted(null, mapOf(0 to "powersave")).isEmpty())
        assertTrue(GovernorHold.drifted("", mapOf(0 to "powersave")).isEmpty())
    }

    @Test
    fun `the log is rate-limited - the first put-back and then every 20th`() {
        assertEquals(listOf(1, 21, 41), (1..50).filter { GovernorHold.shouldLog(it) })
    }

    // AYANEO, the owner's choice (2026-12-21): WALT outside games too while PULSE is on, AYANEO's own once it is off.
    @Test
    fun `between games schedutil becomes walt`() {
        assertEquals("walt", GovernorHold.betweenGames("schedutil", listOf("walt", "performance", "schedutil")))
        assertEquals("walt", GovernorHold.betweenGames("walt", listOf("walt", "schedutil")))
    }

    @Test
    fun `Eco's and Max's own governors stay as the user picked them`() {
        assertEquals("powersave", GovernorHold.betweenGames("powersave", listOf("walt", "schedutil", "powersave")))
        assertEquals("performance", GovernorHold.betweenGames("performance", listOf("walt", "schedutil", "performance")))
    }

    @Test
    fun `the vendor's governor counts as back only when it reads back - a failed write must keep the watchdog`() {
        assertTrue(GovernorHold.handedBack(listOf("schedutil", "schedutil")))
        assertTrue("a parked cluster reads nothing", GovernorHold.handedBack(listOf("schedutil", null)))
        org.junit.Assert.assertFalse(GovernorHold.handedBack(listOf("schedutil", "walt")))
        org.junit.Assert.assertFalse("nothing readable proves nothing", GovernorHold.handedBack(listOf(null, null)))
    }

    @Test
    fun `a kernel without walt, or an unread governor, is left alone`() {
        assertEquals("schedutil", GovernorHold.betweenGames("schedutil", listOf("schedutil", "performance")))
        assertEquals("schedutil", GovernorHold.betweenGames("schedutil", emptyList()))
        org.junit.Assert.assertNull(GovernorHold.betweenGames(null, listOf("walt", "schedutil")))
    }
}
