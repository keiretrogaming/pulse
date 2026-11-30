package com.kei.pulse.data

import com.kei.pulse.model.LogRetention
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The writer is exercised end-to-end against a real temp directory + its real drain thread — `stop()` joins
 * the thread, so after it returns the file is deterministically flushed. The load-bearing contract is the
 * LINE FORMAT: it must be a byte-for-byte `logcat -v time` line with the payload untouched, because the
 * host-side pulse-trace/score/errors parsers read the pulled file with zero changes.
 */
class PulseFileLoggerTest {

    @get:Rule val temp = TemporaryFolder()

    // The exact prefix pulse-trace's TS + PAYLOAD regexes require (MM-dd HH:mm:ss.mmm, then TAG: payload).
    private val PULSE_TRACE_LINE = Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d+ D PulseAutoTdp: tgt=.*""")

    private fun logger(clockMs: Long = 1_752_000_000_000L) =
        PulseFileLogger(temp.root, clock = { clockMs })

    @Test
    fun `format is a logcat-time line the pulse-trace parser matches, payload byte-identical`() {
        val payload = "tgt=60 fps=60.0 jank=0 act=HOLD draw=6.55W cT=50"
        val line = logger().format(atMillis = 1_752_000_000_000L, tag = "PulseAutoTdp", payload = payload)

        assertTrue("must match pulse-trace's line shape: <$line>", PULSE_TRACE_LINE.matches(line))
        // The payload after the "PulseAutoTdp: " marker must be exactly what was passed (no escaping/mangling).
        assertEquals(payload, line.substringAfter("PulseAutoTdp: "))
    }

    @Test
    fun `offered lines land in a per-session file, in order, each newline-terminated`() {
        val log = logger(clockMs = 1_752_000_000_000L)
        log.start()
        log.offer("PulseAutoTdp", "tgt=60 fps=60.0")
        log.offer("PulseAutoTdp", "tgt=60 fps=59.8")
        log.offer("PulseWatcher", "poll tick work failed")
        log.stop() // joins the drain thread ⇒ file is flushed

        val files = temp.root.listFiles().orEmpty().filter { it.name.startsWith(LogRetention.PREFIX) }
        assertEquals("exactly one per-session file", 1, files.size)
        assertNotNull("its name is a recognized session log (so retention can prune it later)",
            LogRetention.startMillis(files.single().name))

        val lines = files.single().readText().split("\n").filter { it.isNotEmpty() }
        assertEquals(3, lines.size)
        assertTrue(lines[0].endsWith("PulseAutoTdp: tgt=60 fps=60.0"))
        assertTrue(lines[1].endsWith("PulseAutoTdp: tgt=60 fps=59.8"))
        assertTrue(lines[2].endsWith("PulseWatcher: poll tick work failed"))
        lines.forEach { assertTrue(PULSE_TRACE_LINE.matches(it) || it.contains("PulseWatcher:")) }
    }

    @Test
    fun `a burst of many lines is captured completely and in order`() {
        val log = logger()
        log.start()
        repeat(500) { log.offer("PulseAutoTdp", "tgt=60 seq=$it") }
        log.stop()

        val file = temp.root.listFiles().orEmpty().single { it.name.startsWith(LogRetention.PREFIX) }
        val seqs = file.readText().split("\n").filter { it.isNotEmpty() }
            .map { it.substringAfterLast("seq=").toInt() }
        assertEquals((0 until 500).toList(), seqs)
    }

    @Test
    fun `offer after stop writes nothing and never throws`() {
        val log = logger()
        log.start()
        log.offer("PulseAutoTdp", "tgt=60 before=1")
        log.stop()
        val file = temp.root.listFiles().orEmpty().single { it.name.startsWith(LogRetention.PREFIX) }
        val before = file.readText()

        log.offer("PulseAutoTdp", "tgt=60 after=1") // no-op: worker is gone
        assertEquals("stopped logger must not append", before, file.readText())
    }

    @Test
    fun `start is idempotent — one file, no duplicate lines`() {
        val log = logger()
        log.start()
        log.start() // second start must be a no-op
        log.offer("PulseAutoTdp", "tgt=60 once=1")
        log.stop()

        val files = temp.root.listFiles().orEmpty().filter { it.name.startsWith(LogRetention.PREFIX) }
        assertEquals(1, files.size)
        assertEquals(1, files.single().readText().split("\n").count { it.contains("once=1") })
    }

    @Test
    fun `stop is idempotent`() {
        val log = logger()
        log.start()
        log.offer("PulseAutoTdp", "tgt=60")
        log.stop()
        log.stop() // must not throw or hang
    }
}
