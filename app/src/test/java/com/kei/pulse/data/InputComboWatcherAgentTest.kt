package com.kei.pulse.data

import com.kei.pulse.model.ComboAgent
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The watcher's agent tier (master plan 1.6). The contract: while the agent is healthy, a combo press reaches the
 * bar with NO root call per poll; a device where the app can't read the report falls back to the root-polled stream
 * (disabled for the process); an agent that keeps dying falls back for the session; nothing is left running.
 *
 * Real coroutines with 1 ms polls; the watcher's clock is fake and advances [STEP_MS] per report read, so the
 * startup-grace / stale / cooldown windows are exercised in a few milliseconds.
 */
class InputComboWatcherAgentTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = AtomicLong(10_000)
    private val generation = AtomicLong(-1)
    private val reads = AtomicInteger(0)
    private val launches = AtomicInteger(0)
    private val kills = AtomicInteger(0)
    private val rootCommands = AtomicInteger(0)
    private val streamStarts = AtomicInteger(0)
    private val triggers = AtomicInteger(0)
    private val logs = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun io(report: (read: Int, gen: Long) -> String) = ComboAgentIo(
        scriptDir = tmp.newFolder("scripts"),
        pulsePid = 77,
        readReportText = {
            val k = reads.incrementAndGet()
            now.addAndGet(STEP_MS)
            report(k, generation.get())
        },
        runLaunch = { _, launchScript ->
            launches.incrementAndGet()
            generation.set(Regex("setsid sh \"[^\"]+\" (\\d+)").find(launchScript)!!.groupValues[1].toLong())
            true
        },
        runKill = { kills.incrementAndGet() },
    )

    private fun watcher(agent: ComboAgentIo) = InputComboWatcher(
        runCommand = { cmd -> rootCommands.incrementAndGet(); if (cmd.startsWith("kill -0")) "OK|" else null },
        runScript = { streamStarts.incrementAndGet(); "STARTED" },
        fastPoll = { true },
        clock = { now.get() },
        agent = agent,
        pollMs = 1,
        idlePollMs = 1,
        agentRelaunchMs = 1,
        log = { level, msg -> logs += "$level $msg" },
    )

    /** Run detect until [done] holds, then cancel it (the way the service disarms a session). */
    private fun runUntil(agent: ComboAgentIo, combo: Set<String> = setOf("BTN_Z"), done: () -> Boolean) = runBlocking {
        val job: Job = launch { watcher(agent).detect(combo) { triggers.incrementAndGet() } }
        withTimeout(5_000) { while (!done()) delay(1) }
        job.cancelAndJoin()
    }

    @Test fun `a healthy agent delivers each chord press with no root call per poll`() {
        val agent = io { k, gen ->
            val fires = when {
                k >= 8 -> 2 // 2.4 s after the first fire: past the action cooldown
                k >= 2 -> 1
                else -> 0
            }
            "alive $gen $k $fires\n"
        }
        runUntil(agent) { reads.get() >= 12 }
        assertEquals(2, triggers.get())
        assertEquals(1, launches.get())
        assertEquals(0, rootCommands.get()) // the poll never touched the root channel
        assertEquals(0, streamStarts.get())
        assertTrue(logs.contains("i combo agent ACTIVE: the poll reads its report directly (no root call per poll)"))
        assertTrue("the session's end kills the agent", kills.get() >= 1)
        assertNull(agent.disabledReason)
    }

    @Test fun `a report the app can never read disables the agent and falls back to the root-polled stream`() {
        val agent = io { _, _ -> throw FileNotFoundException("/data/local/tmp/.pulse_qa_rep: open failed: EACCES") }
        runUntil(agent) { streamStarts.get() >= 1 }
        assertEquals(1, launches.get())
        assertTrue(agent.disabledReason!!.contains("unreadable"))
        assertTrue(logs.any { it.startsWith("w combo agent disabled for this run: report unreadable from the app: FileNotFoundException") })
        assertTrue(kills.get() >= 1)
        // a later session on the same process goes straight to the stream
        launches.set(0); streamStarts.set(0)
        runUntil(agent) { streamStarts.get() >= 1 }
        assertEquals(0, launches.get())
    }

    @Test fun `an agent that keeps dying falls back for the session without disabling it`() {
        val agent = io { _, gen -> "exit $gen 0 0 eof\n" }
        runUntil(agent) { streamStarts.get() >= 1 }
        assertEquals(InputComboWatcher.AGENT_MAX_FAILURES, launches.get())
        assertTrue(kills.get() >= InputComboWatcher.AGENT_MAX_FAILURES)
        assertNull(agent.disabledReason)
        assertEquals(0, triggers.get())
    }

    @Test fun `another launch's report is ignored`() {
        val agent = io { k, _ -> "alive 1 $k $k\n" } // generation 1 is never this launch's
        runUntil(agent) { launches.get() >= 2 }
        assertEquals(0, triggers.get())
        assertNull(agent.disabledReason)
    }

    @Test fun `a combo the agent can't express goes straight to the stream`() {
        val agent = io { _, gen -> "alive $gen 0 0\n" }
        runUntil(agent, combo = setOf("btn_z")) { streamStarts.get() >= 1 }
        assertEquals(0, launches.get())
    }

    private companion object {
        const val STEP_MS = 400L
    }
}
