package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The orphan-sweep decision. A frame cap is persistent system state that outlives the process, so
 * "which caps are stranded right now" has to be answerable from disk alone — see [CapLedger] for the
 * thirteen-day field incident this exists to prevent.
 */
class CapLedgerTest {

    @Test
    fun `everything recorded is an orphan when nothing is bound — the service-start case`() {
        assertEquals(
            listOf("app.gamenative", "com.unknownworlds.subnautica"),
            CapLedger.orphans(setOf("com.unknownworlds.subnautica", "app.gamenative"), boundPackage = null),
        )
    }

    @Test
    fun `the currently bound game is NOT swept — its cap is legitimately live`() {
        assertEquals(
            listOf("app.gamenative"),
            CapLedger.orphans(setOf("app.gamenative", "com.x.game"), boundPackage = "com.x.game"),
        )
    }

    @Test
    fun `a clean ledger sweeps nothing`() {
        assertTrue(CapLedger.orphans(emptySet(), null).isEmpty())
        assertTrue(CapLedger.orphans(setOf("com.x.game"), boundPackage = "com.x.game").isEmpty())
    }

    @Test
    fun `blank entries can never produce a command`() {
        assertEquals(listOf("com.x.game"), CapLedger.orphans(setOf("com.x.game", "", "   "), null))
    }
}
