package com.kei.pulse.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BoundedCallTest {

    @Test fun `a normal call returns its result`() {
        val call = BoundedCall(timeoutMs = 1_000)
        assertEquals("ok", call.run { Result.success("ok") }.getOrNull())
        assertFalse(call.isHung)
    }

    @Test fun `a call that throws is a failure, not a hang`() {
        val call = BoundedCall(timeoutMs = 1_000)
        val r = call.run<String> { throw IllegalStateException("PServer absent") }
        assertTrue(r.isFailure)
        assertEquals("PServer absent", r.exceptionOrNull()?.message)
        assertFalse(call.isHung)
    }

    @Test fun `a hung call times out instead of freezing the caller`() {
        val call = BoundedCall(timeoutMs = 100)
        val release = CountDownLatch(1)
        val started = System.nanoTime()
        val r = call.run { release.await(); Result.success("late") }
        val waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertTrue(r.exceptionOrNull() is BoundedCall.HungException)
        assertTrue("caller waited about the timeout, not forever ($waitedMs ms)", waitedMs in 80..2_000)
        assertTrue(call.isHung)
        release.countDown()
    }

    @Test fun `while hung, further calls fail fast and are never run`() {
        val call = BoundedCall(timeoutMs = 100)
        val release = CountDownLatch(1)
        call.run { release.await(); Result.success("late") }
        val ran = AtomicInteger(0)
        val started = System.nanoTime()
        val r = call.run { ran.incrementAndGet(); Result.success("x") }
        val waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertTrue(r.exceptionOrNull() is BoundedCall.HungException)
        assertEquals("not queued behind the hung call", 0, ran.get())
        assertTrue("failed fast ($waitedMs ms)", waitedMs < 50)
        release.countDown()
    }

    @Test fun `once the hung call returns, calls flow again`() {
        val call = BoundedCall(timeoutMs = 100)
        val release = CountDownLatch(1)
        call.run { release.await(); Result.success("late") }
        assertTrue(call.isHung)
        release.countDown()
        val deadline = System.currentTimeMillis() + 2_000
        while (call.isHung && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertFalse(call.isHung)
        assertEquals("next", call.run { Result.success("next") }.getOrNull())
    }

    @Test fun `hang duration is reported while hung and zero otherwise`() {
        val call = BoundedCall(timeoutMs = 50)
        assertEquals(0L, call.hungForMs())
        val release = CountDownLatch(1)
        call.run { release.await(); Result.success(Unit) }
        Thread.sleep(30)
        assertTrue(call.hungForMs() >= 20)
        release.countDown()
    }
}
