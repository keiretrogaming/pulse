package com.kei.pulse.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.io.File
import org.junit.Test

/**
 * COMPLETENESS GUARD for the durable black box. A diagnostic that matters for finding bugs — anything at
 * ERROR (`Log.e`) or WARN (`Log.w`/`Log.wtf`) level — MUST route through [PulseLog] (the tee) so it lands in
 * the durable session log a user hands over. If it goes to raw `android.util.Log` it is logcat-only and
 * VANISHES from a pulled log, which is exactly how a real fault stays invisible.
 *
 * This test scans the whole `com.kei.pulse` main source and fails if any file other than [PulseLog] itself
 * (the tee's own logcat leg) calls `Log.e` / `Log.w` / `Log.wtf` directly. It is the anti-regression that
 * keeps whole-board coverage from silently rotting as new code is added — the tag-taxonomy invariant made
 * executable.
 *
 * INFO/DEBUG (`Log.i`/`Log.d`) are intentionally NOT guarded: high-frequency steady-state telemetry (slider
 * drags, fan/RGB re-asserts, the raw FPS reader) stays logcat-only by choice to keep the durable log small.
 * Those are not the fault class; ERROR/WARN are.
 */
class LoggingCompletenessTest {

    // Bare `Log.e(` / `Log.w(` / `Log.wtf(` OR the fully-qualified `android.util.Log.e(` — the `\b` before
    // `Log` means `PulseLog.e(` (preceded by a word char) never matches, only the raw logger does.
    private val rawErrorOrWarn = Regex("""\bLog\.(e|w|wtf)\s*\(""")

    @Test
    fun everyErrorAndWarnRoutesThroughTheDurableTee() {
        val root = findMainSourceRoot()
        val offenders = mutableListOf<String>()
        var scanned = 0
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "PulseLog.kt" }
            .forEach { f ->
                scanned++
                f.readLines().forEachIndexed { idx, line ->
                    val code = line.substringBefore("//") // ignore trailing line comments
                    val trimmed = code.trimStart()
                    if (trimmed.startsWith("*") || trimmed.startsWith("/*")) return@forEachIndexed // doc/block comment
                    if (rawErrorOrWarn.containsMatchIn(code)) {
                        offenders += "${f.name}:${idx + 1}:  ${line.trim()}"
                    }
                }
            }
        // Guard against a VACUOUS pass: if the root ever resolved to a wrong/empty dir the walk would find no
        // files and the test would pass for the wrong reason. The module has well over 30 main-source files.
        assertTrue("scanned only $scanned files under $root — source root likely wrong", scanned > 30)
        assertTrue(
            "ERROR/WARN diagnostics must route through PulseLog (durable), not raw android.util.Log — " +
                "these would be invisible in a handed-over session log:\n" + offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    /** Proves the matcher has teeth (catches the raw logger) without false-firing on the tee or lookalikes. */
    @Test
    fun theMatcherCatchesRawLogButSparesPulseLogAndDebugInfo() {
        // Teeth — every raw ERROR/WARN form is caught:
        assertTrue(rawErrorOrWarn.containsMatchIn("""android.util.Log.e(TAG, "x")"""))
        assertTrue(rawErrorOrWarn.containsMatchIn("""        Log.w(TAG, "x")"""))
        assertTrue(rawErrorOrWarn.containsMatchIn("""Log.wtf(TAG, "x")"""))
        // Spared — the durable tee, its fully-qualified form, DEBUG/INFO (allowed logcat-only), and lookalikes:
        assertFalse(rawErrorOrWarn.containsMatchIn("""PulseLog.e(TAG, "x")"""))
        assertFalse(rawErrorOrWarn.containsMatchIn("""com.kei.pulse.data.PulseLog.w(TAG, "x")"""))
        assertFalse(rawErrorOrWarn.containsMatchIn("""Log.d(TAG, "x")"""))
        assertFalse(rawErrorOrWarn.containsMatchIn("""Log.i(TAG, "x")"""))
        assertFalse(rawErrorOrWarn.containsMatchIn("""catalog.entries()"""))
    }

    // ---- the other half of completeness: files that must not be SILENT ------------------------------

    /**
     * The guard above catches a diagnostic routed to the WRONG place. It cannot catch the opposite and more
     * common failure: a class that mutates the device and logs NOTHING AT ALL — a file with zero `Log` calls
     * passes it trivially. That hole is exactly where the 2026-07 audit found four device-mutating classes
     * (the sleep-profile service, the render-scale controller, the frame-rate cap, and the root channel
     * itself) with no durable failure path between them, so an fps cap that never cleared or a sleep profile
     * that never restored produced no evidence whatsoever.
     *
     * These files mutate device state or own the channel that does. Each MUST have at least one durable
     * FAILURE breadcrumb (`PulseLog.e` / `PulseLog.w`), so that when the mutation fails a pulled log says so.
     */
    private val mustHaveDurableFailurePath = listOf(
        "SleepProfileMonitorService.kt", // applies/restores a CPU profile across sleep
        "DisplayController.kt",          // wm size/density
        "FrameLimiter.kt",               // persistent per-app fps cap — outlives the session if it fails to clear
        "RootSupport.kt",                // the PServer channel every mutation goes through
        "PerformanceOverlay.kt",         // a failed attach used to read as a successful "show" in the log
        "QuickAccessOverlay.kt",
    )

    private val durableFailure = Regex("""\bPulseLog\.(e|w)\s*\(""")

    @Test
    fun everyDeviceMutatingClassHasADurableFailurePath() {
        val root = findMainSourceRoot()
        val instrumented = mutableMapOf<String, Boolean>()
        root.walkTopDown()
            .filter { it.isFile && it.name in mustHaveDurableFailurePath }
            .forEach { f -> instrumented[f.name] = codeLines(f).any { durableFailure.containsMatchIn(it) } }

        // A rename or deletion must FAIL here rather than silently drop a file from the contract.
        val missing = mustHaveDurableFailurePath.filterNot { it in instrumented }
        assertTrue(
            "these files are named in the must-instrument contract but were not found under $root — " +
                "if one was renamed, update the list: $missing",
            missing.isEmpty(),
        )

        val silent = instrumented.filterValues { !it }.keys
        assertTrue(
            "these classes mutate device state (or carry every mutation) but have NO durable failure " +
                "breadcrumb — a failure in them would leave a handed-over log completely empty: $silent",
            silent.isEmpty(),
        )
    }

    /** Proves the must-instrument matcher has teeth and is not satisfied by a mention in a comment. */
    @Test
    fun theDurableFailureMatcherAcceptsOnlyRealErrorOrWarnCalls() {
        assertTrue(durableFailure.containsMatchIn("""PulseLog.e(TAG, "boom")"""))
        assertTrue(durableFailure.containsMatchIn("""    com.kei.pulse.data.PulseLog.w(TAG, "x")"""))
        // INFO/DEBUG is not a failure path — a class that only says "I did a thing" is still silent on faults.
        assertFalse(durableFailure.containsMatchIn("""PulseLog.i(TAG, "applied")"""))
        assertFalse(durableFailure.containsMatchIn("""PulseLog.d(TAG, "tick")"""))
        // Comment stripping is what keeps a KDoc mention of PulseLog.e from satisfying the contract.
        assertTrue(codeLines("val x = 1 // PulseLog.e(TAG)").none { durableFailure.containsMatchIn(it) })
        assertTrue(codeLines(" * calls PulseLog.e when it fails").none { durableFailure.containsMatchIn(it) })
    }

    /** Source lines with comments removed, so a mention in prose can never satisfy a contract. */
    private fun codeLines(file: File): List<String> = codeLines(file.readLines())

    private fun codeLines(single: String): List<String> = codeLines(listOf(single))

    private fun codeLines(lines: List<String>): List<String> = lines.mapNotNull { line ->
        val code = line.substringBefore("//")
        val trimmed = code.trimStart()
        if (trimmed.startsWith("*") || trimmed.startsWith("/*")) null else code
    }

    /** Walk up from the test working dir to find `.../src/main/java/com/kei/pulse` (robust to AGP's cwd). */
    private fun findMainSourceRoot(): File {
        val rels = listOf(
            "src/main/java/com/kei/pulse",
            "app/src/main/java/com/kei/pulse",
            "pulse/app/src/main/java/com/kei/pulse",
        )
        var dir: File? = File(".").absoluteFile
        repeat(6) {
            val d = dir ?: return@repeat
            for (r in rels) {
                val cand = File(d, r)
                if (cand.isDirectory) return cand
            }
            dir = d.parentFile
        }
        fail("could not locate PULSE main source from working dir ${File(".").absolutePath}")
        error("unreachable")
    }
}
