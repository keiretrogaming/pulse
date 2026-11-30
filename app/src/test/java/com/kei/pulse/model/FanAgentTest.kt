package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Master plan Phase 1.4 (2026-11-17): the Custom fan's 120 ms duty check cost ~8 root calls per second (a binder
 * hop + a shell + a `cat` each). A long-lived root agent now does the same check with shell builtins only. These
 * tests pin the parts that only show up when something is already wrong: the script's exit conditions, the
 * formats PULSE and the agent exchange, and when PULSE must stop trusting the agent and take the check back.
 */
class FanAgentTest {

    private val script = FanAgent.agentScript(
        dutyPath = "/sys/class/gpio5_pwm2/duty",
        targetPath = "/data/user/0/com.kei.pulse/files/root-scripts/fan_target",
        pulsePid = 4242,
    )

    /** The loop body: everything between `while :; do` and `done`. */
    private val loop = script.substringAfter("while :; do").substringBefore("\ndone")

    @Test fun `the 120 ms loop launches no process per check`() {
        // the wait and the reads/writes are builtins; `sleep` exists only as the fallback when the fifo is missing
        listOf("cat ", "printf", "settings", "stat ", "date", "pidof", "grep").forEach {
            assertFalse("loop must not run '$it'", loop.contains(it))
        }
        assertTrue(loop.contains("read -t 0.12 z <> "))
        assertTrue(loop.contains("[ \$? -lt 128 ] && sleep 0.12"))
    }

    @Test fun `the agent exits on every condition that means PULSE no longer owns the fan`() {
        assertTrue(loop.contains("[ -d /proc/\$P ] || { why=pulse-gone; break; }"))
        assertTrue(loop.contains("[ -f \$X ] && { why=deadman-fired; break; }"))
        assertTrue(loop.contains("[ -f \"\$T\" ] || { why=no-target; break; }"))
        assertTrue(loop.contains("[ \"\$w\" = ${FanAgent.STOP} ] && break"))
        assertTrue(loop.contains("why=pulse-frozen; break;"))
        assertTrue(script.contains("P=4242"))
        assertTrue(script.contains("X=${Deadman.FIRED_FILE}"))
    }

    @Test fun `a slam is re-pinned and counted, a new target is written without counting`() {
        assertTrue(loop.contains("if [ \"\$w\" != \"\$lw\" ]; then"))
        assertTrue(loop.contains("elif [ \"\$d\" != \"\$lw\" ]; then"))
        assertTrue(loop.contains("slams=\$((slams + 1)); last=\$d"))
    }

    @Test fun `pause writes nothing and forgets the last write so resuming re-pins`() =
        assertTrue(loop.contains("if [ \"\$w\" = ${FanAgent.PAUSE} ] || [ -z \"\$w\" ]; then\n    lw=\n"))

    @Test fun `scripts are LF and ASCII, the shell rejects anything else`() {
        listOf(script, FanAgent.launchScript("/x/fan_agent.sh"), FanAgent.KILL_CMD).forEach { s ->
            assertFalse(s.contains('\r'))
            assertTrue(s.all { it.code in 9..126 })
        }
    }

    @Test fun `the kill only targets a process that really is the agent`() {
        assertTrue(FanAgent.KILL_CMD.contains("grep -q fan_agent /proc/\$P/cmdline"))
        assertTrue(FanAgent.KILL_CMD.length < 200) // fits one inline root call (RootStatements budget)
    }

    @Test fun `the launch truncates the report before starting, so an old exit line is never read as this run`() {
        val l = FanAgent.launchScript("/x/fan_agent.sh")
        assertTrue(l.indexOf(": > ${FanAgent.REPORT_FILE}") < l.indexOf("setsid sh"))
        assertTrue(l.contains("</dev/null >/dev/null 2>&1 &"))
    }

    @Test fun `target lines carry the word and the sequence`() {
        assertEquals("16000 7\n", FanAgent.targetText("16000", 7))
        assertEquals("pause 8\n", FanAgent.targetText(FanAgent.PAUSE, 8))
    }

    @Test fun `reports parse, with an empty last-slam field`() {
        assertEquals(FanAgent.Report(alive = true, loops = 16, slams = 0, lastSlam = null, exitReason = null),
            FanAgent.parseReport("alive 16 0 \n"))
        assertEquals(FanAgent.Report(alive = true, loops = 24, slams = 2, lastSlam = 25000, exitReason = null),
            FanAgent.parseReport("alive 24 2 25000"))
        assertEquals(FanAgent.Report(alive = false, loops = 30, slams = 1, lastSlam = 25000, exitReason = "pulse-frozen"),
            FanAgent.parseReport("exit 30 1 25000 pulse-frozen"))
        assertEquals(FanAgent.Report(alive = false, loops = 3, slams = 0, lastSlam = null, exitReason = "stopped"),
            FanAgent.parseReport("exit 3 0  stopped"))
        assertNull(FanAgent.parseReport(""))
        assertNull(FanAgent.parseReport(null))
        assertNull(FanAgent.parseReport("garbage line"))
    }

    // --- health: when PULSE trusts the agent with the duty, and when it takes the check back ---

    private fun alive(loops: Long, slams: Long = 0) = FanAgent.Report(true, loops, slams, null, null)

    @Test fun `the agent owns the duty only after a live report shows it looping`() {
        val h = FanAgent.Health(launchedAtMs = 0)
        assertEquals(FanAgent.Verdict.STARTING, h.observe(null, 300))
        assertEquals(FanAgent.Verdict.STARTING, h.observe(alive(0), 600))
        assertEquals(FanAgent.Verdict.ACTIVE, h.observe(alive(8), 1100))
        assertTrue(h.owns)
    }

    @Test fun `no live report within the startup grace means it failed`() {
        val h = FanAgent.Health(launchedAtMs = 0)
        h.observe(null, 1000)
        assertEquals(FanAgent.Verdict.FAILED, h.observe(null, FanAgent.STARTUP_GRACE_MS + 1))
        assertFalse(h.owns)
    }

    @Test fun `a loop counter that stops moving is stale and hands the check back`() {
        val h = FanAgent.Health(launchedAtMs = 0)
        h.observe(alive(8), 1000)
        assertEquals(FanAgent.Verdict.ACTIVE, h.observe(alive(8), 1000 + FanAgent.STALE_MS))
        assertEquals(FanAgent.Verdict.STALE, h.observe(alive(8), 1001 + FanAgent.STALE_MS))
        assertFalse(h.owns)
    }

    @Test fun `an exit report is dead, and an unreadable report after it was alive is stale`() {
        val a = FanAgent.Health(launchedAtMs = 0)
        a.observe(alive(8), 1000)
        assertEquals(FanAgent.Verdict.DEAD, a.observe(FanAgent.Report(false, 9, 0, null, "pulse-frozen"), 1200))
        val b = FanAgent.Health(launchedAtMs = 0)
        b.observe(alive(8), 1000)
        assertEquals(FanAgent.Verdict.ACTIVE, b.observe(null, 1000 + FanAgent.STALE_MS))
        assertEquals(FanAgent.Verdict.STALE, b.observe(null, 1001 + FanAgent.STALE_MS))
    }

    @Test fun `new slams are reported once each`() {
        val h = FanAgent.Health(launchedAtMs = 0)
        h.observe(alive(8, slams = 0), 1000)
        h.observe(alive(16, slams = 2), 2000)
        assertEquals(2L, h.newSlams)
        h.observe(alive(24, slams = 2), 3000)
        assertEquals(0L, h.newSlams)
    }

    @Test fun `once given up it stays given up`() {
        val h = FanAgent.Health(launchedAtMs = 0)
        h.observe(null, FanAgent.STARTUP_GRACE_MS + 1)
        assertEquals(FanAgent.Verdict.FAILED, h.observe(alive(8), FanAgent.STARTUP_GRACE_MS + 500))
    }
}
