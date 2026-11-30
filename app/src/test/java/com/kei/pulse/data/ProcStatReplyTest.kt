package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * GitHub #18 (CPU Load shows "-"): the PServer fallback for `/proc/stat` must survive PServer's
 * first-stdout-line-only reply. These pin the reply normalizer that makes the collapsed form parseable.
 */
class ProcStatReplyTest {

    @Test fun `a collapsed per-core reply is split back into lines`() {
        val reply = "cpu0 10 0 20 300 4 0 1 0 0 0;cpu1 11 0 21 301 5 0 1 0 0 0;cpu7 17 0 27 307 9 0 1 0 0 0;"
        assertEquals(
            "cpu0 10 0 20 300 4 0 1 0 0 0\ncpu1 11 0 21 301 5 0 1 0 0 0\ncpu7 17 0 27 307 9 0 1 0 0 0",
            normalizeProcStatReply(reply),
        )
    }

    @Test fun `the aggregate row and non-cpu rows are dropped`() {
        // What `head -n 12 /proc/stat | tr` hands back: the aggregate first, then cores, then intr/ctxt.
        val reply = "cpu  100 0 200 3000 40 0 10 0 0 0;cpu0 10 0 20 300 4 0 1 0 0 0;intr 12345 0 0;ctxt 999;"
        assertEquals("cpu0 10 0 20 300 4 0 1 0 0 0", normalizeProcStatReply(reply))
    }

    @Test fun `the OLD multi-line reply - truncated by PServer to the aggregate row - is unknown, not a load`() {
        // This is exactly what the pre-fix command returned, and why the readout was a permanent dash.
        assertNull(normalizeProcStatReply("cpu  100 0 200 3000 40 0 10 0 0 0"))
    }

    @Test fun `real newlines are accepted too`() {
        assertEquals("cpu0 1 2 3 4 5\ncpu1 1 2 3 4 5", normalizeProcStatReply("cpu0 1 2 3 4 5\ncpu1 1 2 3 4 5\n"))
    }

    @Test fun `empty or missing replies are unknown`() {
        assertNull(normalizeProcStatReply(null))
        assertNull(normalizeProcStatReply(""))
        assertNull(normalizeProcStatReply(";;"))
    }
}
