package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Rules a normal test can't see, because breaking one still builds and still passes everything else. Each reads PULSE's
 * own source. `scripts/saboteur-eval.sh` breaks them on purpose and expects this test to notice.
 */
class ArchitectureCompletenessTest {
    private val root = File("src/main/java/com/kei/pulse")
    private val sources: Map<String, String> = root.walkTopDown().filter { it.extension == "kt" }
        .associate { it.relativeTo(root).path.replace('\\', '/') to code(it.readText()) }

    @Test fun `the source was found`() = assertTrue("only ${sources.size} files under ${root.absolutePath}", sources.size > 100)

    /** What the battery chip's numbers mean lives in one file, so no two screens can disagree about it. */
    @Test fun `only BatteryMath turns battery readings into watts and watt-hours`() {
        val raw = Regex("""3\.85|"Discharging"|10_?000_?000\b""")
        val scaled = Regex("""(?i)(current|voltage|charge|\bu[av]\b|batt)[^\n]*/\s*1_?000_?000\.?0?f?\b""")
        // The event reader's `head -c 10000000` is a size in bytes. DeviceSpecs only words the charger's and battery's values.
        val spared = setOf("model/BatteryMath.kt", "model/DeviceSpecs.kt", "data/InputComboWatcher.kt")
        assertEquals(emptyList<String>(), offenders(spared) { raw.containsMatchIn(it) || scaled.containsMatchIn(it) })
        // ...and both readers do go through it.
        val readers = sources.getValue("data/SystemTuning.kt")
        assertTrue("BatteryReader and TelemetryReader must both use BatteryMath.watts", Regex("""BatteryMath\.watts\(""").findAll(readers).count() >= 2)
        assertTrue("BatteryReader must use BatteryMath.capacityWh", "BatteryMath.capacityWh(" in readers)
    }

    /**
     * Each entry point has its own AppContainer on purpose: the repository remembers the floor ITS last apply wrote
     * (`lastGpuPin`), and the watcher holds a game's floor by it. One shared by all would let a sleep profile or a tile pick
     * swap that floor (the GitHub #24 bug). What they must share is the lock: [SessionLock].
     */
    @Test fun `AppContainer is made only where Android starts PULSE`() {
        val made = Regex("""(?<!class )\bAppContainer\(""")
        val entryPoints = setOf(
            "MainActivity.kt", "TileControlActivity.kt", "tile/PerformanceTileService.kt", "boot/BootCompletedReceiver.kt",
            "appwatch/ForegroundAppMonitorService.kt", "sleep/SleepProfileMonitorService.kt",
        )
        assertEquals(emptyList<String>(), offenders(entryPoints) { made.containsMatchIn(it) })
    }

    /** The root channel turns a printed "null" into no reply, so comparing with "null" can never be true. */
    @Test fun `no root reply is compared with the word null`() {
        val bad = sources.flatMap { (name, text) ->
            rootCalls(text).filter { Regex("""^(\??\.\w+\(\))*\s*[!=]=\s*"null"""").containsMatchIn(it.after) }.map { "$name: ${it.argument}" }
        }
        assertEquals(emptyList<String>(), bad)
    }

    /** PServer runs only about the first 242 characters of a command and drops the rest without a word. */
    @Test fun `every root command written out in the code fits`() {
        val calls = sources.flatMap { (name, text) ->
            rootCalls(text).map { name to literals(it.argument) } + commandConstants(text).map { name to it }
        }
        assertTrue("found only ${calls.size} root commands", calls.size > 30)
        assertEquals(emptyList<String>(), calls.filter { it.second.toByteArray().size > MAX_INLINE }.map { "${it.first}: ${it.second.length} chars: ${it.second}" })
    }

    /** It runs every second in a game: each program it starts costs battery, so it uses only what the shell has built in. */
    @Test fun `the telemetry script starts no programs`() {
        val text = sources.getValue("data/TelemetryBatch.kt")
        assertEquals(emptyList<String>(), Regex("""\b(cat|printf|sleep|sed|awk|grep|tr|head|cut)\b""").findAll(text).map { it.value }.toList())
    }

    @Test fun `the rules see what they are meant to see`() {
        val command = "cat \${f(\"(\")} a"
        val call = rootCalls("val x = RootSupport.runRootCommand(\"$command\")?.trim() == \"null\"").single()
        assertEquals(command, literals(call.argument))
        assertTrue(Regex("""^(\??\.\w+\(\))*\s*[!=]=\s*"null"""").containsMatchIn(call.after))
        assertEquals("abcd", literals("\"ab\" +\n \"cd\""))
        assertEquals("val url = \"http://x\" ", code("val url = \"http://x\" // note"))
    }

    // ---- reading the source

    private class Call(val argument: String, val after: String)

    private fun rootCalls(text: String): List<Call> = Regex("""(?<!fun )\brunRootCommand(Result)?\(""").findAll(text).map { m ->
        var depth = 1
        var i = m.range.last + 1
        val start = i
        while (i < text.length && depth > 0) {
            when (text[i]) {
                '"' -> i = endOfString(text, i)
                '(' -> depth++
                ')' -> depth--
            }
            i++
        }
        Call(text.substring(start, (i - 1).coerceAtLeast(start)), text.substring(i.coerceAtMost(text.length)).take(80))
    }.toList()

    /** `const val …_CMD = "…"`, over as many lines as it takes. */
    private fun commandConstants(text: String): List<String> =
        Regex("""const val \w*CMD\s*=\s*((?:"(?:[^"\\]|\\.)*"\s*\+?\s*)+)""").findAll(text).map { literals(it.groupValues[1]) }.toList()

    private fun literals(expression: String): String = buildString {
        var i = 0
        while (i < expression.length) {
            if (expression[i] == '"') {
                val end = endOfString(expression, i)
                append(expression, i + 1, end.coerceAtLeast(i + 1))
                i = end
            }
            i++
        }
    }

    /** The closing quote of the string starting at [open], past `\"` and any `${ }` with strings of its own. */
    private fun endOfString(s: String, open: Int): Int {
        var i = open + 1
        while (i < s.length && s[i] != '"') {
            if (s[i] == '\\') {
                i++
            } else if (s.startsWith("\${", i)) {
                var depth = 1
                i += 2
                while (i < s.length && depth > 0) {
                    when (s[i]) {
                        '"' -> i = endOfString(s, i)
                        '{' -> depth++
                        '}' -> depth--
                    }
                    if (depth > 0) i++
                }
            }
            i++
        }
        return i.coerceAtMost(s.length)
    }

    /** The file without its comments. */
    private fun code(text: String): String = text.replace(Regex("""/\*[\s\S]*?\*/"""), "").lineSequence().joinToString("\n") { line ->
        var i = 0
        while (i < line.length) {
            if (line[i] == '"') i = endOfString(line, i) else if (line.startsWith("//", i)) return@joinToString line.substring(0, i)
            i++
        }
        line
    }

    private fun offenders(spared: Set<String>, bad: (String) -> Boolean): List<String> = sources
        .filterKeys { it !in spared }
        .flatMap { (name, text) -> text.lines().filter(bad).map { "$name: ${it.trim()}" } }

    private companion object {
        const val MAX_INLINE = 220
    }
}
