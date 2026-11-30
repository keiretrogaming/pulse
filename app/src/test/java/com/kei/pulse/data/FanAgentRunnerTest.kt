package com.kei.pulse.data

import com.kei.pulse.model.FanAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The app side of the fan agent (master plan 1.4). The race this guards: a Custom stop landing while the fan loop is
 * mid-pass must never be followed by a relaunch — an agent running after PULSE restored Smart would re-pin the duty
 * against the vendor curve. Launching needs an explicit [FanAgentRunner.arm] per Custom session; [FanAgentRunner.stop]
 * disarms. A clean stop never counts as a failure; only abnormal ends back off, and an unreadable report disables
 * the agent for the process (PULSE keeps its own 120 ms check).
 */
class FanAgentRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val launches = mutableListOf<File>()
    private var kills = 0
    private val logs = mutableListOf<String>()
    private lateinit var report: File

    private fun runner(launchOk: Boolean = true): FanAgentRunner {
        report = tmp.newFile("rep")
        return FanAgentRunner(
            scriptDir = tmp.newFolder("scripts"),
            pulsePid = 77,
            reportFile = report,
            dutyPath = "/fake/duty",
            launch = { agent -> launches += agent; launchOk },
            kill = { kills++ },
            log = { warn, msg -> logs += (if (warn) "W " else "D ") + msg },
            sleep = {},
        )
    }

    private fun FanAgentRunner.target() = File(scriptDirForTest, FanAgent.TARGET_NAME).readText()

    @Test fun `nothing launches until a Custom session arms it`() {
        val r = runner()
        r.ensureStarted(0, 16000)
        assertTrue(launches.isEmpty())
        r.arm()
        r.ensureStarted(0, 16000)
        assertEquals(1, launches.size)
        assertEquals("16000 1\n", r.target())
        assertTrue(launches[0].readText().contains("P=77"))
    }

    @Test fun `a stop disarms, so a loop pass racing it cannot relaunch`() {
        val r = runner()
        r.arm()
        r.ensureStarted(0, 16000)
        report.writeText("exit 3 0  stopped\n")
        r.stop("custom stopped")
        assertEquals(1, kills)
        assertEquals("${FanAgent.STOP} 2\n", r.target())
        r.ensureStarted(100, 16000) // the racing pass
        assertEquals(1, launches.size)
        assertFalse(r.owns)
    }

    @Test fun `it owns the duty only once a live report shows it looping`() {
        val r = runner()
        r.arm()
        r.ensureStarted(0, 16000)
        r.poll(300)
        assertFalse(r.owns)
        report.writeText("alive 8 0 \n")
        r.poll(1100)
        assertTrue(r.owns)
    }

    @Test fun `slams the agent caught are surfaced once`() {
        val r = runner()
        r.arm()
        r.ensureStarted(0, 16000)
        report.writeText("alive 8 0 \n"); r.poll(1000)
        report.writeText("alive 16 2 25000\n")
        assertEquals(FanAgentRunner.Slams(2, 25000), r.poll(2000))
        assertNull(r.poll(2100))
    }

    @Test fun `duty, pause, resume and heartbeat all go through the target with a new sequence`() {
        val r = runner()
        r.arm()
        r.ensureStarted(0, 16000)
        r.setDuty(17000, 100)
        assertEquals("17000 2\n", r.target())
        r.setDuty(17000, 200) // unchanged duty: no rewrite
        assertEquals("17000 2\n", r.target())
        r.pause(300)
        assertEquals("${FanAgent.PAUSE} 3\n", r.target())
        r.resume(18000, 400)
        assertEquals("18000 4\n", r.target())
        r.heartbeat(400 + FanAgent.HEARTBEAT_MS - 1)
        assertEquals("18000 4\n", r.target())
        r.heartbeat(400 + FanAgent.HEARTBEAT_MS)
        assertEquals("18000 5\n", r.target())
    }

    @Test fun `a target file written while no agent runs is never created`() {
        val r = runner()
        r.setDuty(17000, 0)
        assertFalse(File(r.scriptDirForTest, FanAgent.TARGET_NAME).exists())
    }

    @Test fun `an abnormal end kills it, hands the check back, and relaunches only after a back-off`() {
        val r = runner()
        r.arm()
        r.ensureStarted(0, 16000)
        report.writeText("alive 8 0 \n"); r.poll(1000)
        report.writeText("exit 9 0  pulse-frozen\n"); r.poll(1500)
        assertFalse(r.owns)
        assertEquals(1, kills)
        assertTrue(logs.any { it.startsWith("W ") && "pulse-frozen" in it })
        r.ensureStarted(1600, 16000)
        assertEquals(1, launches.size)
        r.ensureStarted(1500 + FanAgentRunner.RELAUNCH_BACKOFF_MS, 16000)
        assertEquals(2, launches.size)
    }

    @Test fun `a clean stop then a new session relaunches at once`() {
        val r = runner()
        r.arm(); r.ensureStarted(0, 16000)
        r.stop("screen off")
        r.arm(); r.ensureStarted(50, 16000)
        assertEquals(2, launches.size)
    }

    @Test fun `a report the app can never read disables the agent for the process`() {
        val r = runner()
        report.delete() // unreadable from the app's side
        r.arm(); r.ensureStarted(0, 16000)
        r.poll(FanAgent.STARTUP_GRACE_MS + 1)
        assertFalse(r.owns)
        assertTrue(r.disabledReason!!.contains("report"))
        r.stop("x"); r.arm(); r.ensureStarted(FanAgent.STARTUP_GRACE_MS + 100_000, 16000)
        assertEquals(1, launches.size)
    }

    @Test fun `a launch the root channel refused counts as a failure and backs off`() {
        val r = runner(launchOk = false)
        r.arm(); r.ensureStarted(0, 16000)
        assertFalse(r.owns)
        r.ensureStarted(10, 16000)
        assertEquals(1, launches.size)
    }

    @Test fun `it gives up after repeated failures`() {
        val r = runner(launchOk = false)
        r.arm()
        var t = 0L
        repeat(FanAgentRunner.MAX_FAILURES + 3) {
            r.ensureStarted(t, 16000)
            t += FanAgentRunner.RELAUNCH_BACKOFF_MS * (FanAgentRunner.MAX_FAILURES + 1)
        }
        assertEquals(FanAgentRunner.MAX_FAILURES, launches.size)
        assertTrue(r.disabledReason != null)
    }
}
