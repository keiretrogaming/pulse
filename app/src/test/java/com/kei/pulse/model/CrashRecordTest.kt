package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The crash record is the ONLY evidence a field crash leaves behind, and it is written by a handler running
 * in a process that is already dying — so it is pinned hard: it must never lose the identity of the build,
 * must bound every unbounded input (frames, cause depth, a self-referential cause cycle), and must never
 * emit an embedded newline (the writer's whole-line invariant is what keeps a torn file parseable).
 */
class CrashRecordTest {

    private fun frames(n: Int): Array<StackTraceElement> =
        Array(n) { StackTraceElement("com.kei.pulse.Fake$it", "run", "Fake$it.kt", it + 1) }

    private fun boom(msg: String?, n: Int = 3): Throwable =
        IllegalStateException(msg).apply { stackTrace = frames(n) }

    private fun record(t: Throwable, thread: String = "main") = CrashRecord(
        versionName = "1.19.6",
        versionCode = 303,
        model = "AYN Odin3",
        soc = "CQ8725S",
        threadName = thread,
        throwable = t,
    )

    @Test
    fun `header carries build identity and the crashing thread`() {
        val head = record(boom("nope")).payloads().first()
        assertTrue(head, head.startsWith("crash "))
        assertTrue(head, "ver=1.19.6" in head)
        assertTrue(head, "vc=303" in head)
        assertTrue(head, "thread=main" in head)
        // Spaces collapsed like SessionHeader so a value can never split the space-delimited line.
        assertTrue(head, "model=AYN_Odin3" in head)
        assertTrue(head, "soc=CQ8725S" in head)
    }

    @Test
    fun `exception class and message are recorded`() {
        val p = record(boom("disk on fire")).payloads()
        assertTrue(p.toString(), p.any { it == "exc=java.lang.IllegalStateException: disk on fire" })
    }

    @Test
    fun `a null message renders no separator instead of the literal null`() {
        val p = record(boom(null)).payloads()
        assertTrue(p.toString(), p.any { it == "exc=java.lang.IllegalStateException" })
        assertFalse(p.toString(), p.any { "null" in it })
    }

    @Test
    fun `frames are truncated to the bound and the drop is disclosed`() {
        val n = CrashRecord.MAX_FRAMES + 5
        val p = record(boom("deep", n)).payloads()
        val at = p.filter { it.startsWith("  at ") }
        assertEquals(CrashRecord.MAX_FRAMES, at.size)
        assertEquals("  at com.kei.pulse.Fake0.run(Fake0.kt:1)", at.first())
        // A silent truncation would read as a complete trace — it must say what it dropped.
        assertTrue(p.toString(), p.any { it == "  ... 5 more frames" })
    }

    @Test
    fun `an exact-bound trace is not annotated as truncated`() {
        val p = record(boom("exact", CrashRecord.MAX_FRAMES)).payloads()
        assertEquals(CrashRecord.MAX_FRAMES, p.count { it.startsWith("  at ") })
        assertFalse(p.toString(), p.any { "more frames" in it })
    }

    @Test
    fun `nested causes are recorded down to the depth bound`() {
        var t: Throwable = IllegalArgumentException("root").apply { stackTrace = frames(1) }
        repeat(CrashRecord.MAX_CAUSE_DEPTH + 2) { i ->
            t = RuntimeException("wrap$i", t).apply { stackTrace = frames(1) }
        }
        val p = record(t).payloads()
        val causes = p.filter { it.startsWith("causedBy=") }
        assertEquals(CrashRecord.MAX_CAUSE_DEPTH, causes.size)
        assertTrue(p.toString(), p.any { it == "  ... cause chain truncated" })
    }

    @Test
    fun `a self-referential cause chain terminates`() {
        // Throwable.initCause forbids self-linking, but A->B->A is constructible and would spin forever.
        val a = RuntimeException("a").apply { stackTrace = frames(1) }
        val b = RuntimeException("b", a).apply { stackTrace = frames(1) }
        a.initCause(b)
        val p = record(a).payloads() // must return, and must not repeat a cause endlessly
        assertTrue(p.size < 40)
        assertTrue(p.toString(), p.count { it.startsWith("causedBy=") } <= CrashRecord.MAX_CAUSE_DEPTH)
    }

    @Test
    fun `no payload line ever contains a newline`() {
        val nasty = boom("line one\nline two\r\nline three")
        val p = record(nasty, thread = "weird\nthread").payloads()
        p.forEach { assertFalse(it, '\n' in it || '\r' in it) }
        // The content survives the sanitize — it is flattened, not dropped.
        assertTrue(p.toString(), p.any { "line one" in it && "line two" in it })
    }

    @Test
    fun `render prefixes every line with the stamp and the crash tag`() {
        val out = record(boom("x")).render("07-24 15:28:55.123")
        assertTrue(out.isNotEmpty())
        out.forEach { assertTrue(it, it.startsWith("07-24 15:28:55.123 E ${CrashRecord.TAG}: ")) }
        assertEquals(record(boom("x")).payloads().size, out.size)
    }

    // ---- inline trace (the durable payload for a CAUGHT exception) --------------------------------
    // PulseLog.e discarded the Throwable entirely, so every caught-exception site in the app recorded WHAT
    // failed and never WHERE. This is that fix, on one line — the writer's unit is a line, so a real
    // multi-line trace cannot be used here.

    @Test
    fun `inline renders class, message and a bounded frame chain on one line`() {
        val s = CrashRecord.inline(boom("no space left", 9), maxFrames = 3)
        assertFalse(s, '\n' in s || '\r' in s)
        assertTrue(s, s.startsWith("java.lang.IllegalStateException: no space left"))
        assertEquals("exactly the bounded number of frames", 3, s.split(" <- ").size)
        assertTrue(s, "com.kei.pulse.Fake0.run(Fake0.kt:1)" in s)
        assertTrue(s, "com.kei.pulse.Fake2.run(Fake2.kt:3)" in s)
        assertFalse("frames past the bound are not smuggled in", "Fake3" in s)
    }

    @Test
    fun `inline of a frameless throwable is just the class and message`() {
        val bare = IllegalStateException("bare").apply { stackTrace = emptyArray() }
        assertEquals("java.lang.IllegalStateException: bare", CrashRecord.inline(bare))
    }

    @Test
    fun `inline flattens a multi-line message`() {
        val s = CrashRecord.inline(boom("a\nb", 1))
        assertFalse(s, '\n' in s)
        assertTrue(s, "a b" in s)
    }

    @Test
    fun `a blank identity degrades to a sentinel rather than an empty token`() {
        val head = CrashRecord("", 0, "  ", "", "", boom("x")).payloads().first()
        assertTrue(head, "ver=-" in head)
        assertTrue(head, "model=-" in head)
        assertTrue(head, "thread=-" in head)
    }
}
