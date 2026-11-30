package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Master plan Phase 1.6 (2026-11-17): the Quick Access combo was read through PServer every 400 ms in-game (~2.1 root
 * calls a second). A root agent now judges the chord itself and PULSE reads a count from a world-readable report.
 * These tests pin what matters when something is already wrong: no key name ever reaches the shared file, the chord
 * rule matches [com.kei.pulse.data.InputComboParser.advanceHeld], the exit and kill paths only ever hit the agent,
 * and when PULSE stops trusting a launch.
 */
class ComboAgentTest {

    private val chord = setOf("BTN_Z", "BTN_SELECT")
    private val script = ComboAgent.agentScript(chord, pulsePid = 4242)

    /** The per-event loop: everything between `while :; do` and its `done`. */
    private val loop = script.substringAfter("while :; do").substringBefore("\n  done")

    @Test fun `a button event launches no process`() {
        listOf("cat ", "printf", "sleep", "date", "grep", "tr ", "settings", "pidof", "stat ").forEach {
            assertFalse("loop must not run '$it'", loop.contains(it))
        }
        assertTrue(loop.contains("read -t ${ComboAgent.HEARTBEAT_SEC} -r d t c v"))
    }

    @Test fun `no key name or raw event field is ever written to the world-readable report`() {
        val writes = script.lines().filter { it.contains("> \$R") }
        assertEquals(4, writes.size) // start, fire, heartbeat, exit
        writes.forEach { line ->
            listOf("\$c", "\$d", "\$v", "\$t", "BTN_", "KEY_").forEach { assertFalse("'$line' leaks $it", line.contains(it)) }
        }
        assertTrue(writes.any { it.contains("echo \"alive \$G \$n \$f\" > \$R") })
        assertTrue(writes.any { it.contains("echo \"exit \$G \$n \$f \$why\" > \$R") })
    }

    @Test fun `the chord fires on the transition into every key held, once per press`() {
        // keys are tracked in sorted order: h0 = BTN_SELECT, h1 = BTN_Z
        assertTrue(loop.contains("        BTN_SELECT) h0=\$x ;;"))
        assertTrue(loop.contains("        BTN_Z) h1=\$x ;;"))
        assertTrue(loop.contains("if [ \$((h0 + h1)) -eq 2 ]; then now=1; else now=0; fi"))
        assertTrue(loop.contains("if [ \$now = 1 ] && [ \$was = 0 ]; then f=\$((f + 1));"))
        assertTrue(loop.contains("was=\$now"))
        // UP and a zero value release; DOWN, REPEAT and any other value mean held
        assertTrue(loop.contains("case \"\$v\" in UP|00000000) x=0 ;; *) x=1 ;; esac"))
        assertTrue(script.contains("  h0=0; h1=0;"))
    }

    @Test fun `a one-button combo fires on that button alone`() {
        val one = ComboAgent.agentScript(setOf("BTN_Z"), 1)
        assertTrue(one.contains("        BTN_Z) h0=\$x ;;"))
        assertTrue(one.contains("if [ \$((h0)) -eq 1 ]; then now=1; else now=0; fi"))
    }

    @Test fun `it exits when PULSE is gone or the pipeline ends, and takes its group with it`() {
        assertTrue(script.contains("P=4242"))
        assertTrue(loop.contains("[ -d /proc/\$P ] || { why=pulse-gone; break; }"))
        assertTrue(loop.contains("elif [ \$r -lt 128 ]; then\n      break"))
        val tail = script.substringAfter("\n  done")
        assertTrue(tail.indexOf("echo \"exit") < tail.indexOf("kill -TERM 0"))
        // removes the pid file only when it still names this agent (a newer launch may own it)
        assertTrue(tail.contains("[ \"\$q\" = \"\$\$\" ] && rm -f ${ComboAgent.PID_FILE}"))
        assertTrue(script.trimEnd().endsWith("getevent -l 2>/dev/null | grep --line-buffered -a EV_KEY | judge"))
    }

    @Test fun `the heartbeat runs on the shell clock, so other buttons can't starve it`() {
        assertTrue(loop.contains("if [ \$SECONDS -ge \$nb ]; then"))
        assertTrue(loop.contains("nb=\$((SECONDS + ${ComboAgent.HEARTBEAT_SEC}))"))
        // checked after every read, whether it returned a line or timed out
        assertTrue(loop.indexOf("fi\n    [ -d /proc") < loop.indexOf("if [ \$SECONDS"))
    }

    @Test fun `only plain getevent key labels may enter the script`() {
        assertTrue(ComboAgent.supports(setOf("BTN_Z")))
        assertTrue(ComboAgent.supports(setOf("BTN_TL2", "KEY_VOLUMEUP", "BTN_THUMBL")))
        listOf(
            emptySet(),
            setOf("btn_z"),
            setOf("BTN_Z;rm"),
            setOf("BTN_Z)"),
            setOf("\$(reboot)"),
            setOf("BTN_Z BTN_A"),
            setOf("ABS_X"),
            (1..9).map { "BTN_$it" }.toSet(),
        ).forEach { assertFalse("$it", ComboAgent.supports(it)) }
        assertTrue(runCatching { ComboAgent.agentScript(setOf("BTN_Z;rm"), 1) }.isFailure)
    }

    @Test fun `the launch kills the old agent and the legacy producer before it resets the report`() {
        val l = ComboAgent.launchScript("/x/qa_combo_agent.sh", 123456789L)
        val killOld = l.indexOf("grep -q qa_combo_agent /proc/\$P/cmdline 2>/dev/null && kill -TERM -\$P")
        val killLegacy = l.indexOf("grep -q pulse_qa_ev /proc/\$L/cmdline 2>/dev/null && kill \$L")
        val reset = l.indexOf(": > ${ComboAgent.REPORT_FILE}")
        val start = l.indexOf("setsid sh \"/x/qa_combo_agent.sh\" 123456789 </dev/null >/dev/null 2>&1 &")
        assertTrue(killOld in 0 until reset)
        assertTrue(killLegacy in 0 until reset)
        assertTrue(reset < l.indexOf("chmod 644 ${ComboAgent.REPORT_FILE}"))
        assertTrue(l.indexOf("chmod 644") < start)
        assertTrue(l.contains("rm -f ${ComboAgent.LEGACY_PID_FILE} ${ComboAgent.LEGACY_EV_FILE}"))
        assertTrue(l.trimEnd().endsWith("echo STARTED"))
    }

    @Test fun `the kill fits one inline root call and only ever targets the agent`() {
        val k = ComboAgent.KILL_CMD
        assertTrue("${k.length} chars", k.length < 200)
        val f = k.substringAfter("F=").substringBefore(";")
        assertEquals(ComboAgent.PID_FILE, f + "agent.pid")
        assertEquals(ComboAgent.REPORT_FILE, f + "rep")
        assertTrue(k.contains("grep -q qa_combo_agent /proc/\$P/cmdline 2>/dev/null && kill -TERM -\$P"))
    }

    @Test fun `scripts are LF and ASCII, the shell rejects anything else`() {
        listOf(script, ComboAgent.launchScript("/x/a.sh", 1), ComboAgent.KILL_CMD).forEach { s ->
            assertFalse(s.contains('\r'))
            assertTrue(s.all { it.code in 9..126 })
        }
    }

    @Test fun `reports parse`() {
        assertEquals(ComboAgent.Report(true, 77, 0, 0, null), ComboAgent.parseReport("alive 77 0 0\n"))
        assertEquals(ComboAgent.Report(true, 77, 12, 3, null), ComboAgent.parseReport("alive 77 12 3"))
        assertEquals(ComboAgent.Report(false, 77, 12, 3, "pulse-gone"), ComboAgent.parseReport("exit 77 12 3 pulse-gone"))
        assertEquals(ComboAgent.Report(false, 77, 1, 0, "?"), ComboAgent.parseReport("exit 77 1 0"))
        assertNull(ComboAgent.parseReport(""))
        assertNull(ComboAgent.parseReport(null))
        assertNull(ComboAgent.parseReport("alive 77 x 0"))
        assertNull(ComboAgent.parseReport("BTN_Z DOWN"))
    }

    // --- health: when PULSE trusts one launch, and when it takes the combo back ---

    private fun alive(beats: Long, fires: Long = 0, gen: Long = 1000) = ComboAgent.Report(true, gen, beats, fires, null)

    @Test fun `a launch is active from its own first report`() {
        val h = ComboAgent.Health(generation = 1000, launchedAtMs = 1000)
        assertEquals(ComboAgent.Verdict.STARTING, h.observe(null, 1400))
        assertEquals(ComboAgent.Verdict.ACTIVE, h.observe(alive(0), 1800))
        assertEquals(1800L, h.activeSinceMs)
        assertEquals(0L, h.newFires)
    }

    @Test fun `another launch's report is never read as this one's`() {
        val h = ComboAgent.Health(generation = 1000, launchedAtMs = 1000)
        assertEquals(ComboAgent.Verdict.STARTING, h.observe(alive(9, fires = 4, gen = 999), 1400))
        assertEquals(0L, h.newFires)
        assertEquals(ComboAgent.Verdict.FAILED, h.observe(alive(9, fires = 4, gen = 999), 1001 + ComboAgent.STARTUP_GRACE_MS))
    }

    @Test fun `fires are delivered once each`() {
        val h = ComboAgent.Health(1000, 1000)
        h.observe(alive(0), 1400)
        h.observe(alive(0, fires = 1), 1800)
        assertEquals(1L, h.newFires)
        h.observe(alive(1, fires = 1), 2200)
        assertEquals(0L, h.newFires)
        h.observe(alive(1, fires = 3), 2600)
        assertEquals(2L, h.newFires)
    }

    @Test fun `beats that stop moving are stale`() {
        val h = ComboAgent.Health(1000, 1000)
        h.observe(alive(3), 2000)
        assertEquals(ComboAgent.Verdict.ACTIVE, h.observe(alive(3), 2000 + ComboAgent.STALE_MS))
        assertEquals(ComboAgent.Verdict.STALE, h.observe(alive(3), 2001 + ComboAgent.STALE_MS))
    }

    @Test fun `an unreadable report after it was active is stale, an exit report is dead`() {
        val a = ComboAgent.Health(1000, 1000)
        a.observe(alive(3), 2000)
        assertEquals(ComboAgent.Verdict.STALE, a.observe(null, 2001 + ComboAgent.STALE_MS))
        val b = ComboAgent.Health(1000, 1000)
        b.observe(alive(3), 2000)
        assertEquals(ComboAgent.Verdict.DEAD, b.observe(ComboAgent.Report(false, 1000, 4, 0, "eof"), 2400))
        assertEquals("eof", b.exitReason)
    }

    @Test fun `no report within the startup grace means it failed, and final states stay final`() {
        val h = ComboAgent.Health(1000, 1000)
        assertEquals(ComboAgent.Verdict.FAILED, h.observe(null, 1001 + ComboAgent.STARTUP_GRACE_MS))
        assertEquals(ComboAgent.Verdict.FAILED, h.observe(alive(5, fires = 1), 9000))
        assertEquals(0L, h.newFires)
    }
}
