package com.kei.pulse.root

import com.kei.pulse.data.TelemetryBatch
import com.kei.pulse.model.Deadman
import com.kei.pulse.model.DeviceBatch
import com.kei.pulse.model.DeviceBatch.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** PULSE's root scripts, really run by a shell on this PC, against files standing in for the handheld's. */
class ShellScriptExecutionTest {
    @get:Rule val tmp = TemporaryFolder()

    @Before fun shell() = assumeTrue("no sh on this PC (Git for Windows has one)", HostShell.path != null)

    private fun node(path: String, value: String) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(value) }

    /** Device paths → this PC's files. */
    private fun here(script: String) = script.replace(Regex("(?<![\\w./])/(sys|proc)/"), Regex.escapeReplacement(HostShell.shPath(tmp.root) + "/") + "$1/")

    private fun run(script: String, before: String = "") = HostShell.run(HostShell.ANDROID_SHIM + before + here(script), tmp.root)

    @Test fun `the telemetry script reads every value, and a missing one as empty`() {
        node("sys/battery/current_now", "-480000\n")
        node("sys/battery/status", "Not charging\n")
        node("sys/no newline", "4180000")
        val paths = listOf("/sys/battery/current_now", "/sys/gone", "/sys/battery/status", "/sys/no newline")
        val out = run(TelemetryBatch.script(paths))
        assertEquals("one line only: PServer hands back no more", 1, out.stdout.trimEnd().lines().size)
        assertEquals(mapOf(paths[0] to "-480000", paths[1] to null, paths[2] to "Not charging", paths[3] to "4180000"), TelemetryBatch.parse(out.stdout, paths))
    }

    @Test fun `the device page's script reads files, properties, screens and panel names`() {
        node("sys/soc/1d84000.ufshc/life", "0x01\n")
        node("sys/drm/card0-DSI-1/edid", "\u0000ab")
        node("proc/dt/panel_a/name", "other panel\n")
        node("proc/dt/panel_b/name", "icna3520 amoled\n")
        node("proc/dt/panel_b/phandle", "abcd")
        val entries = listOf(
            Entry.File("/sys/soc/*.ufshc/life"), Entry.File("/sys/gone"), Entry.Prop("ro.test"),
            Entry.Hex("/sys/drm/card*-DSI-1/edid"), Entry.Match("/proc/dt/*/name", "icna3520"),
        )
        val out = run(DeviceBatch.script(entries)!!, before = "getprop() { [ \"\$1\" = ro.test ] && echo sun; }\n")
        assertEquals(listOf("0x01", null, "sun", "006162", "icna3520 amoled=61626364;"), DeviceBatch.parse(out.stdout, entries.size))
    }

    private val everything = Deadman.Held(customFanRunning = true, parkedCores = listOf(6, 7), cappedPackages = setOf("a.game"), vendorGovernor = "schedutil")

    /** Runs the hand-back with the fan in [fanMode]; returns the settings and `cmd` calls it made. */
    private fun handBack(held: Deadman.Held, fanMode: Int): List<String> {
        val calls = File(tmp.root, "calls").apply { writeText("") }
        val script = Deadman.restoreScript(Deadman.restoreCommands(held, releaseFanMode = 4, bounceFanMode = 1) { listOf("cmd game reset $it") })
        val log = HostShell.shPath(calls)
        val out = run(script, before = "settings() { if [ \"\$1\" = get ]; then echo $fanMode; else echo \"\$*\" >> '$log'; fi; }\ncmd() { echo \"cmd \$*\" >> '$log'; }\n")
        assertEquals("", out.stderr)
        return calls.readLines()
    }

    @Test fun `if PULSE dies, the fan, cores, caps and governor all go back`() {
        val cores = listOf(6, 7).map { node("sys/devices/system/cpu/cpu$it/online", "0\n") }
        val main = node("sys/devices/system/cpu/cpufreq/policy0/scaling_governor", "walt\n")
        val prime = node("sys/devices/system/cpu/cpufreq/policy6/scaling_governor", "powersave\n") // picked on AYANEO's own button since
        assertEquals(
            listOf(
                "put system fan_mode 1", "put system fan_mode 4", "put system is_quick_set_performance_and_fan_enable 1",
                "cmd game reset a.game",
            ),
            handBack(everything, fanMode = 6),
        )
        assertEquals(listOf("1", "1"), cores.map { it.readText().trim() })
        assertEquals("schedutil", main.readText().trim())
        assertEquals("powersave", prime.readText().trim())
    }

    @Test fun `a fan mode picked after PULSE died is left alone`() {
        assertEquals(emptyList<String>(), handBack(everything.copy(parkedCores = emptyList(), cappedPackages = emptySet(), vendorGovernor = null), fanMode = 5))
    }

    @Test fun `the watchdog and its launcher are valid shell`() {
        for (script in listOf(Deadman.watchdogScript("/data/x", "com.kei.pulse"), Deadman.watchdogScript("/data/x", "com.kei.pulse", checkProcess = false), Deadman.launchScript("/data/x"))) {
            val file = File(tmp.root, "check.sh").apply { writeText(script) }
            val p = ProcessBuilder(HostShell.path!!, "-n", HostShell.shPath(file)).redirectErrorStream(true).start()
            val said = p.inputStream.bufferedReader().readText()
            assertTrue(said, p.waitFor() == 0)
        }
    }
}
