package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The durable line shape is what every host analyzer parses, and [DiagEmit.userLabel] is the one diagnostic
 * a user ever SEES — so both are pinned. The rule id must survive into the label untouched: it is the token
 * that turns "PULSE is acting weird" into an actionable report.
 */
class DiagEmitTest {

    private val anomaly = DiagEmit(false, "restore-miss", DiagSeverity.SAFETY, "gov=schedutil,fan=6")
    private val resolved = DiagEmit(true, "restore-miss", DiagSeverity.SAFETY, "")

    @Test
    fun `the durable line keeps its documented shape`() {
        assertEquals("ANOMALY rule=restore-miss sev=SAFETY gov=schedutil,fan=6", anomaly.line())
        assertEquals("RESOLVED rule=restore-miss", resolved.line())
    }

    @Test
    fun `the user label carries the rule id verbatim`() {
        assertEquals("restore-miss (safety)", anomaly.userLabel())
        assertTrue("the rule id must be relayable word-for-word", "restore-miss" in anomaly.userLabel())
    }

    @Test
    fun `each severity reads as a plain word`() {
        assertEquals("x (correctness)", DiagEmit(false, "x", DiagSeverity.CORRECTNESS, "").userLabel())
        assertEquals("x (efficiency)", DiagEmit(false, "x", DiagSeverity.EFFICIENCY, "").userLabel())
    }
}
