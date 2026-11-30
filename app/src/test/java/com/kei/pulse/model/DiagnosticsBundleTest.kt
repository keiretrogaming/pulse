package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Picks what "Share diagnostics" actually attaches. Pure so the selection is pinned off-device — the UI just
 * turns these names into content URIs.
 *
 * The rule that matters: crash files are ALWAYS included and session logs are not, because a crash is the
 * scarce evidence and a session log can be tens of MB. Attaching everything would make the share sheet fail
 * or the user abandon it, which defeats the whole point of the button.
 */
class DiagnosticsBundleTest {

    private fun session(stamp: String) = "${LogRetention.PREFIX}$stamp${LogRetention.SUFFIX}"
    private fun crash(stamp: String) = "${LogRetention.CRASH_PREFIX}$stamp${LogRetention.SUFFIX}"

    @Test
    fun `picks the newest session log only`() {
        val names = listOf("120000", "130000", "110000").map { session("20260724-$it") }
        assertEquals(listOf(session("20260724-130000")), DiagnosticsBundle.filesToShare(names))
    }

    @Test
    fun `includes crash files newest first, ahead of the session log`() {
        val names = listOf(session("20260724-120000"), crash("20260724-100000"), crash("20260724-140000"))
        val out = DiagnosticsBundle.filesToShare(names)
        assertEquals(
            "crashes lead — they are the evidence a reader wants first",
            listOf(crash("20260724-140000"), crash("20260724-100000"), session("20260724-120000")),
            out,
        )
    }

    @Test
    fun `bounds how many crash files ride along`() {
        val crashes = (1..9).map { crash("20260724-1200%02d".format(it)) }
        val out = DiagnosticsBundle.filesToShare(crashes, maxCrashes = 3)
        assertEquals(3, out.size)
        assertEquals("newest kept", crash("20260724-120009"), out.first())
    }

    @Test
    fun `ignores anything that is not one of ours`() {
        val names = listOf("root-scripts", "settings.preferences_pb", "notes.txt", "pulse-session-bad.log")
        assertTrue(DiagnosticsBundle.filesToShare(names).isEmpty())
    }

    @Test
    fun `an empty directory shares nothing`() {
        assertTrue(DiagnosticsBundle.filesToShare(emptyList()).isEmpty())
    }

    @Test
    fun `a crash-only directory still shares`() {
        // The common field case: the user never enabled detailed logging, but PULSE crashed. There is no
        // session log at all and the button must still have something to send.
        val out = DiagnosticsBundle.filesToShare(listOf(crash("20260724-120000")))
        assertEquals(listOf(crash("20260724-120000")), out)
        assertFalse(out.isEmpty())
    }
}
