package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The deadman's decisions and scripts. A mistake here is invisible until PULSE has died holding the fan
 * in manual mode, so the exact shape is pinned.
 */
class DeadmanTest {

    private val nothing = Deadman.Held(customFanRunning = false, parkedCores = emptyList(), cappedPackages = emptySet())
    private val clear: (String) -> List<String> = { pkg -> listOf("cmd game set --mode 1 $pkg") }

    // --- when to arm ---

    @Test fun `nothing held means nothing to guard`() {
        assertFalse(nothing.any)
    }

    @Test fun `each held item arms the watchdog on its own`() {
        assertTrue(nothing.copy(customFanRunning = true).any)
        assertTrue(nothing.copy(parkedCores = listOf(7)).any)
        assertTrue(nothing.copy(cappedPackages = setOf("app.gamenative")).any)
        assertTrue(nothing.copy(vendorGovernor = "schedutil").any)
    }

    // --- what it restores ---

    @Test fun `the fan goes back to Smart only if it is still in manual passthrough, the way setMode does it`() {
        val cmds = Deadman.restoreCommands(nothing.copy(customFanRunning = true), releaseFanMode = 4, bounceFanMode = 1, clear)
        assertEquals(
            listOf(
                "[ \"\$(settings get system fan_mode)\" = \"6\" ] && { settings put system fan_mode 1; " +
                    "settings put system fan_mode 4; settings put system is_quick_set_performance_and_fan_enable 1; }",
            ),
            cmds,
        )
    }

    @Test fun `parked cores come back online, each once, in order`() {
        val cmds = Deadman.restoreCommands(nothing.copy(parkedCores = listOf(7, 6, 7)), releaseFanMode = 4, bounceFanMode = 1, clear)
        assertEquals(
            listOf(
                "chmod 666 /sys/devices/system/cpu/cpu6/online 2>/dev/null; echo 1 > /sys/devices/system/cpu/cpu6/online",
                "chmod 666 /sys/devices/system/cpu/cpu7/online 2>/dev/null; echo 1 > /sys/devices/system/cpu/cpu7/online",
            ),
            cmds,
        )
    }

    @Test fun `PULSE's fps caps are cleared with the firmware's own clear commands`() {
        val cmds = Deadman.restoreCommands(nothing.copy(cappedPackages = setOf("b.game", "a.game")), 4, 1, clear)
        assertEquals(listOf("cmd game set --mode 1 a.game", "cmd game set --mode 1 b.game"), cmds)
    }

    @Test fun `AYANEO gets its own governor back when PULSE is closed, on every cluster still on walt`() {
        // Only where walt is still set: a mode the user picked on AYANEO's button after PULSE died is not stomped.
        val cmds = Deadman.restoreCommands(nothing.copy(vendorGovernor = "schedutil"), 4, 1, clear)
        assertEquals(
            listOf(
                "for g in /sys/devices/system/cpu/cpufreq/policy*/scaling_governor; do " +
                    "[ \"\$(cat \$g)\" = \"walt\" ] && { chmod 666 \$g; echo schedutil > \$g; chmod 644 \$g; }; done",
            ),
            cmds,
        )
    }

    @Test fun `the governor comes after the parked cores - an offline cluster has no governor to write`() {
        val cmds = Deadman.restoreCommands(nothing.copy(parkedCores = listOf(6, 7), vendorGovernor = "schedutil"), 4, 1, clear)
        assertTrue(cmds.toString(), "scaling_governor" in cmds.last())
        assertEquals(3, cmds.size)
    }

    @Test fun `nothing held writes nothing - and the fan is never touched unless PULSE was driving it`() {
        assertTrue(Deadman.restoreCommands(nothing, 4, 1, clear).isEmpty())
        val capsOnly = Deadman.restoreCommands(nothing.copy(cappedPackages = setOf("a")), 4, 1, clear)
        assertFalse(capsOnly.any { "fan_mode" in it })
    }

    // --- the watchdog script ---

    private val wd = Deadman.watchdogScript("/data/user/0/com.kei.pulse/files/root-scripts", "com.kei.pulse")

    @Test fun `a clean stop can never look like a death - the arm check comes first every round`() {
        val armCheck = wd.indexOf("[ -f \"\$D/deadman_armed\" ] || exit 0")
        val deathCheck = wd.indexOf("pidof com.kei.pulse")
        assertTrue("arm check present", armCheck > 0)
        assertTrue("arm check runs before the death check", armCheck < deathCheck)
    }

    @Test fun `it fires on a dead process or a frozen heartbeat, then runs the restore and exits`() {
        assertTrue("process-gone" in wd)
        assertTrue("-gt ${Deadman.STALE_SEC}" in wd)
        assertTrue("sh \"\$D/deadman_restore.sh\"" in wd)
        assertTrue("> ${Deadman.FIRED_FILE}" in wd)
        assertTrue(wd.trimEnd().endsWith("done"))
    }

    @Test fun `the launch is fully detached and replaces any earlier watchdog`() {
        val launch = Deadman.launchScript("/x")
        assertTrue("kill \$P" in launch)
        assertTrue("setsid sh \"/x/deadman_watchdog.sh\" </dev/null >/dev/null 2>&1 &" in launch)
        assertTrue("> ${Deadman.PID_FILE}" in launch)
        assertTrue(launch.trimEnd().endsWith("echo STARTED"))
    }

    @Test fun `the launch kills the old watchdog only if the pid really is the watchdog`() {
        // The pid file outlives the watchdog and Android reuses pids: 2.0.5 sent a root kill to whatever process
        // had that number now (2026-12-21 review).
        val launch = Deadman.launchScript("/x")
        val killLine = launch.lines().single { "kill" in it }
        assertTrue(killLine, "grep -q deadman_watchdog /proc/\$P/cmdline" in killLine)
        assertTrue(killLine, killLine.indexOf("deadman_watchdog") < killLine.indexOf("kill"))
    }

    @Test fun `the alive check counts only the watchdog, never another process that reused its pid`() {
        assertTrue(Deadman.ALIVE_CMD, "grep -q deadman_watchdog /proc/\$P/cmdline" in Deadman.ALIVE_CMD)
        assertFalse(Deadman.ALIVE_CMD, "kill -0" in Deadman.ALIVE_CMD)
        assertTrue(Deadman.ALIVE_CMD.trimEnd().endsWith("echo OK"))
        // Sent inline through PServer, which keeps only ~256 bytes of a command.
        assertTrue(Deadman.ALIVE_CMD.length < 200)
    }

    @Test fun `the restore script is a plain shell script of exactly those commands`() {
        val script = Deadman.restoreScript(listOf("a", "b"))
        val lines = script.lines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(listOf("a", "b"), lines)
        assertTrue(script.startsWith("#!/system/bin/sh"))
    }

    @Test fun `the scripts are plain LF text - a CR breaks the device shell (found 2026-11-12)`() {
        listOf(wd, Deadman.launchScript("/x"), Deadman.restoreScript(listOf("a"))).forEach { script ->
            assertFalse("no carriage returns", script.contains(13.toChar()))
            assertTrue("ASCII only", script.all { it.code < 128 })
        }
    }

    // --- the heartbeat follows root health (2026-11-14: a hung channel must not look alive) ---

    @Test fun `a healthy root channel keeps the heartbeat going`() {
        assertTrue(Deadman.heartbeatAllowed(rootHungForMs = 0, rootFailureStreak = 0))
        assertTrue(Deadman.heartbeatAllowed(0, Deadman.ROOT_FAILURE_STREAK_LIMIT - 1))
    }

    @Test fun `a hung root channel withholds the heartbeat so the watchdog can hand the device back`() {
        assertFalse(Deadman.heartbeatAllowed(rootHungForMs = 1, rootFailureStreak = 0))
        assertFalse(Deadman.heartbeatAllowed(rootHungForMs = 30_000, rootFailureStreak = 0))
    }

    @Test fun `a root channel failing every call withholds the heartbeat too`() {
        assertFalse(Deadman.heartbeatAllowed(0, Deadman.ROOT_FAILURE_STREAK_LIMIT))
    }

    @Test fun `the heartbeat ages out only after the watchdog's stale window - a blip never fires it`() {
        // The withheld heartbeat is the ONLY trigger, and the watchdog needs STALE_SEC of it.
        assertTrue(Deadman.STALE_SEC >= 15)
    }

    // --- a pidof that can't see PULSE must not fire forever ---

    @Test fun `a process-gone fire while PULSE is alive marks the process check as broken`() {
        assertTrue(Deadman.processCheckBroken("1794662389 process-gone"))
        assertFalse(Deadman.processCheckBroken("1794662389 heartbeat-stale-31s"))
        assertFalse(Deadman.processCheckBroken("unknown"))
    }

    @Test fun `the heartbeat-only watchdog never asks pidof but still catches a stale heartbeat`() {
        val hbOnly = Deadman.watchdogScript("/x", "com.kei.pulse", checkProcess = false)
        assertFalse("pidof" in hbOnly)
        assertTrue("if false; then" in hbOnly)
        assertTrue("-gt ${Deadman.STALE_SEC}" in hbOnly)
        assertTrue("arm check still first", hbOnly.indexOf("deadman_armed\" ] || exit 0") < hbOnly.indexOf("stat -c"))
        assertFalse(hbOnly.contains(13.toChar()))
    }

    // --- PULSE's belief vs the arm file ---

    @Test fun `the arm file gone while PULSE believes it is armed means the watchdog fired while PULSE was alive`() {
        assertEquals(Deadman.ArmState.FIRED_WHILE_ALIVE, Deadman.armState(armedInMemory = true, armFilePresent = false))
    }

    @Test fun `normal armed and disarmed states`() {
        assertEquals(Deadman.ArmState.ARMED, Deadman.armState(armedInMemory = true, armFilePresent = true))
        assertEquals(Deadman.ArmState.DISARMED, Deadman.armState(armedInMemory = false, armFilePresent = false))
        // A stale arm file from a previous process is cleared at service start, not treated as a fire.
        assertEquals(Deadman.ArmState.DISARMED, Deadman.armState(armedInMemory = false, armFilePresent = true))
    }
}
