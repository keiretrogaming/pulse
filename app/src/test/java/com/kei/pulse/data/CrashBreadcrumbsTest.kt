package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The breadcrumb ring is appended on EVERY `PulseLog` call — including the AutoTDP tick — so its contract is
 * as much about what it must not do (allocate per add, block, throw, grow) as what it records. It is the only
 * source of pre-crash context when detailed logging is off, which is the common case in the field.
 */
class CrashBreadcrumbsTest {

    private fun ring(capacity: Int = 4, start: Long = 0L): Pair<CrashBreadcrumbs, () -> Unit> {
        var t = start
        val r = CrashBreadcrumbs(capacity = capacity, clock = { t })
        return r to { t += 1000 }
    }

    @Test
    fun `an empty ring snapshots to nothing`() {
        assertTrue(CrashBreadcrumbs(capacity = 8).snapshot().isEmpty())
    }

    @Test
    fun `entries below capacity are kept in order`() {
        val (r, tick) = ring(capacity = 4)
        listOf("a", "b", "c").forEach { r.add("PulseTest", it); tick() }
        val out = r.snapshot()
        assertEquals(3, out.size)
        assertTrue(out[0], out[0].endsWith("PulseTest: a"))
        assertTrue(out[1], out[1].endsWith("PulseTest: b"))
        assertTrue(out[2], out[2].endsWith("PulseTest: c"))
    }

    @Test
    fun `exactly capacity entries are all kept`() {
        val (r, tick) = ring(capacity = 3)
        listOf("a", "b", "c").forEach { r.add("T", it); tick() }
        assertEquals(3, r.snapshot().size)
    }

    @Test
    fun `the ring wraps and keeps only the newest, still in order`() {
        val (r, tick) = ring(capacity = 3)
        listOf("a", "b", "c", "d", "e").forEach { r.add("T", it); tick() }
        val out = r.snapshot()
        assertEquals("bounded — never grows past capacity", 3, out.size)
        assertTrue(out[0], out[0].endsWith("T: c"))
        assertTrue(out[1], out[1].endsWith("T: d"))
        assertTrue(out[2], out[2].endsWith("T: e"))
        assertFalse("the evicted oldest is gone", out.any { it.endsWith("T: a") })
    }

    @Test
    fun `lines are shaped like logcat -v time so a crash file parses with no new code`() {
        val r = CrashBreadcrumbs(capacity = 2, clock = { 0L })
        r.add("PulseAutoTdp", "tgt=60 fps=59.8")
        val line = r.snapshot().single()
        // MM-dd HH:mm:ss.SSS <level> <tag>: <payload>
        assertTrue(line, Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} D PulseAutoTdp: tgt=60 fps=59\.8$""").matches(line))
    }

    @Test
    fun `a newline in a payload can never tear the crash file`() {
        val r = CrashBreadcrumbs(capacity = 2, clock = { 0L })
        r.add("T", "first\nsecond\r\nthird")
        val line = r.snapshot().single()
        assertFalse(line, '\n' in line || '\r' in line)
        assertTrue(line, "first" in line && "second" in line && "third" in line)
    }

    @Test
    fun `snapshot is non-destructive so a re-entrant handler still sees the evidence`() {
        val (r, tick) = ring(capacity = 4)
        r.add("T", "a"); tick()
        assertEquals(1, r.snapshot().size)
        assertEquals(1, r.snapshot().size)
    }

    @Test
    fun `clear empties the ring`() {
        val (r, tick) = ring(capacity = 4)
        r.add("T", "a"); tick()
        r.clear()
        assertTrue(r.snapshot().isEmpty())
    }

    @Test
    fun `concurrent appends never throw and never exceed capacity`() {
        val r = CrashBreadcrumbs(capacity = 64, clock = { 0L })
        val threads = 8
        val perThread = 500
        val go = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val errors = java.util.concurrent.atomic.AtomicInteger(0)
        repeat(threads) { t ->
            Thread {
                try {
                    go.await()
                    repeat(perThread) { i -> r.add("T$t", "msg$i") }
                } catch (e: Throwable) {
                    errors.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }.apply { isDaemon = true }.start()
        }
        go.countDown()
        assertTrue("all writers finished", done.await(20, TimeUnit.SECONDS))
        assertEquals("no writer threw", 0, errors.get())
        val out = r.snapshot()
        assertEquals("still exactly bounded after 4000 concurrent appends", 64, out.size)
        // Every surviving slot must be a fully-formed line — a torn/interleaved write would show up here.
        out.forEach { assertTrue(it, Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} D T\d: msg\d+$""").matches(it)) }
    }

    @Test
    fun `a non-positive capacity degrades to disabled rather than crashing`() {
        val r = CrashBreadcrumbs(capacity = 0, clock = { 0L })
        r.add("T", "a")
        assertTrue(r.snapshot().isEmpty())
    }
}
