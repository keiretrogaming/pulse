package com.kei.pulse.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Fan kept on Sport" is news only when something ELSE changed the fan — it also showed after the user's own pick. */
class FanReapplyNoticeTest {
    private val n = FanReapplyNotice()

    @Test fun `applying the user's new pick says nothing`() {
        n.onTick(want = 4, reapplied = false)
        assertFalse(n.onTick(want = 5, reapplied = true))
    }

    @Test fun `the first apply after PULSE starts says nothing`() {
        assertFalse(n.onTick(want = 5, reapplied = true))
    }

    @Test fun `a fan another app changed is said once`() {
        n.onTick(5, reapplied = true)
        n.onTick(5, reapplied = false)
        assertTrue(n.onTick(5, reapplied = true))
        assertFalse(n.onTick(5, reapplied = true))
    }

    @Test fun `a new pick arms it again`() {
        n.onTick(5, true); n.onTick(5, true)
        n.onTick(1, true)
        assertTrue(n.onTick(1, true))
    }
}
