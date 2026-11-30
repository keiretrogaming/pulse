package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Classifies WHY the prior PULSE process died, read from Android's `ApplicationExitInfo` at startup — the
 * native flight recorder that answers the recurring "PULSE just disappeared" reports (the RP6 Winlator
 * memory-kill, a force-stop by a 3rd-party booster, a crash) WITHOUT a battery-costly heartbeat. Pure so
 * the mapping is unit-tested; the service does the framework read and formats the line.
 */
class ExitForensicsTest {

    @Test
    fun lowMemoryKillIsReportedAsSafety() {
        val v = ExitForensics.classify(ExitForensics.REASON_LOW_MEMORY)
        assertTrue(v.report)
        assertEquals(DiagSeverity.SAFETY, v.severity)
        assertEquals("low-memory-kill", v.label)
    }

    @Test
    fun crashesAreReportedAsSafety() {
        assertTrue(ExitForensics.classify(ExitForensics.REASON_CRASH).report)
        assertEquals(DiagSeverity.SAFETY, ExitForensics.classify(ExitForensics.REASON_CRASH_NATIVE).severity)
    }

    @Test
    fun anrIsReportedAsSafety() {
        val v = ExitForensics.classify(ExitForensics.REASON_ANR)
        assertTrue(v.report)
        assertEquals(DiagSeverity.SAFETY, v.severity)
    }

    @Test
    fun userOrBoosterStopIsReportedButLowSeverity() {
        // The likeliest "it disappeared" cause: a force-stop PULSE can't survive. Report it (answers the
        // question) but at the lowest tier — it isn't a PULSE bug.
        val v = ExitForensics.classify(ExitForensics.REASON_USER_REQUESTED)
        assertTrue(v.report)
        assertEquals(DiagSeverity.EFFICIENCY, v.severity)
    }

    @Test
    fun cleanSelfExitIsNotReported() {
        assertFalse(ExitForensics.classify(ExitForensics.REASON_EXIT_SELF).report)
    }

    @Test
    fun unknownReasonIsNotReported() {
        assertFalse(ExitForensics.classify(9999).report)
    }

    // ---- retained trace ----------------------------------------------------------------------------
    // Android already holds a stack trace / ANR trace / native tombstone for these exits and PULSE never
    // read it — free evidence, left on the floor. It is also UNBOUNDED (a native tombstone is huge), so
    // every bound below is load-bearing.

    @Test
    fun onlyCrashAnrAndNativeCrashRetainATrace() {
        assertTrue(ExitForensics.hasTrace(ExitForensics.REASON_CRASH))
        assertTrue(ExitForensics.hasTrace(ExitForensics.REASON_CRASH_NATIVE))
        assertTrue(ExitForensics.hasTrace(ExitForensics.REASON_ANR))
        assertFalse(ExitForensics.hasTrace(ExitForensics.REASON_LOW_MEMORY))
        assertFalse(ExitForensics.hasTrace(ExitForensics.REASON_USER_REQUESTED))
        assertFalse(ExitForensics.hasTrace(ExitForensics.REASON_EXIT_SELF))
    }

    @Test
    fun traceHeadIsBoundedAndDisclosesTheTruncation() {
        val lines = (1..ExitForensics.TRACE_MAX_LINES + 7).map { "at com.kei.pulse.Frame$it.run(F.kt:$it)" }
        val out = ExitForensics.traceHead(lines)
        assertEquals(ExitForensics.TRACE_MAX_LINES + 1, out.size) // + the truncation marker
        assertTrue(out.first(), out.first().startsWith("PRIOR-EXIT-TRACE "))
        assertTrue(out.first(), "Frame1.run" in out.first())
        assertTrue(out.last(), "7 more" in out.last())
    }

    @Test
    fun traceHeadDropsBlanksAndNeverEmitsAnEmbeddedNewline() {
        val out = ExitForensics.traceHead(listOf("", "  ", "first", "\tsecond\r", ""))
        assertEquals(2, out.size)
        out.forEach { assertFalse(it, '\n' in it || '\r' in it) }
        assertTrue(out[0], out[0].endsWith("first"))
        assertTrue(out[1], out[1].endsWith("second"))
    }

    @Test
    fun traceHeadClampsAPathologicallyLongLine() {
        val out = ExitForensics.traceHead(listOf("x".repeat(5000)))
        assertEquals(1, out.size)
        assertTrue("a tombstone line must not blow up a log line", out[0].length <= ExitForensics.TRACE_MAX_LINE_CHARS + 40)
    }

    @Test
    fun anEmptyTraceProducesNothing() {
        assertTrue(ExitForensics.traceHead(emptyList()).isEmpty())
        assertTrue(ExitForensics.traceHead(listOf("", "   ")).isEmpty())
    }
}
