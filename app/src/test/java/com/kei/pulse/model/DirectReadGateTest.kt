package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Master plan Phase 1.3 (2026-11-17): a value PULSE reads through a root shell every second (`settings get system
 * fan_mode`) may be readable in-app for free. The gate only trusts the in-app read after it matched the root read,
 * re-checks it periodically, and abandons it for good on an exception or any mismatch — so a firmware that hides
 * or fakes the value can never change what PULSE believes.
 */
class DirectReadGateTest {

    private val events = mutableListOf<String>()
    private fun gate(every: Int = 3) = DirectReadGate(recheckEvery = every) { s, why -> events += "$s:$why" }

    @Test fun `the first read is verified against root, then trusted`() {
        val g = gate()
        var rootCalls = 0
        assertEquals(6, g.read({ 6 }, { rootCalls++; 6 }))
        assertEquals(DirectReadGate.State.TRUSTED, g.state)
        assertEquals(6, g.read({ 6 }, { rootCalls++; 6 }))
        assertEquals(1, rootCalls)
        assertEquals(listOf("TRUSTED:matched root (6)"), events)
    }

    @Test fun `a trusted read is re-checked every Nth use`() {
        val g = gate(every = 3)
        var rootCalls = 0
        repeat(7) { g.read({ 4 }, { rootCalls++; 4 }) }
        // 1st (verify) + the 3rd and 6th uses after trust
        assertEquals(3, rootCalls)
    }

    @Test fun `a first-read mismatch is denied for good and the root value is used`() {
        val g = gate()
        assertEquals(6, g.read({ null }, { 6 }))
        assertEquals(DirectReadGate.State.DENIED, g.state)
        var directCalls = 0
        assertEquals(4, g.read({ directCalls++; 4 }, { 4 }))
        assertEquals(0, directCalls)
        assertEquals(listOf("DENIED:mismatch direct=null root=6"), events)
    }

    @Test fun `a later mismatch on re-check also denies`() {
        val g = gate(every = 2)
        g.read({ 6 }, { 6 }) // trusted
        g.read({ 6 }, { 6 }) // use 1, no check
        assertEquals(4, g.read({ 6 }, { 4 })) // use 2: checked, mismatch
        assertEquals(DirectReadGate.State.DENIED, g.state)
    }

    @Test fun `an exception denies for good`() {
        val g = gate()
        assertEquals(6, g.read({ throw SecurityException("not readable") }, { 6 }))
        assertEquals(DirectReadGate.State.DENIED, g.state)
        assertEquals(listOf("DENIED:threw SecurityException"), events)
    }

    @Test fun `with no direct reader the root read is used and nothing is logged`() {
        val g = DirectReadGate()
        assertEquals(5, g.read(null) { 5 })
        assertEquals(DirectReadGate.State.UNTRIED, g.state)
    }
}
