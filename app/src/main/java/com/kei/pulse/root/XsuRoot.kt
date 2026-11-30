package com.kei.pulse.root

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * AYANEO's own root helper — the AYANEO equivalent of AYN's PServer. AYANEO's system apps (settings, the in-game side
 * panel) run their tuning commands through `/product/bin/xsu`, which hands the command string to the root daemon
 * `xsud` over `/dev/socket/xsud`. PULSE uses it the same way it uses PServer on AYN devices: no granted root, no
 * Magisk, only the firmware's own facility.
 *
 * Measured on the Pocket FIT Elite (2026-11-26, fw 01.00_20260409):
 *  - `xsu "<cmd>"` runs the command as root and returns ALL of its stdout; the command's stderr and exit code are not
 *    returned (the exit code is always 0). ~8 ms per call; concurrent calls are fine.
 *  - **A command of about 2 KB or more makes xsud exit** ("receive an invalid package"); init restarts it a few seconds
 *    later and calls meanwhile fail silently. [MAX_COMMAND_BYTES] keeps every call well below that, and a longer one is
 *    refused here instead of sent. PULSE already packs inline commands to ~200 chars and runs long work as scripts.
 *
 * Replies are shaped like PServer's (the first stdout line, trimmed; blank = no value), so every caller built for
 * PServer reads them the same way.
 */
object XsuRoot {
    const val HELPER = "/product/bin/xsu"

    /** Largest command sent (UTF-8 bytes). xsud dies at ~2 KB; PULSE's own commands stay under ~250. */
    const val MAX_COMMAND_BYTES = 1_500

    /** A call that outlives this is abandoned (BoundedCall's 8 s limit fires first on a truly stuck channel). */
    private const val WAIT_SECONDS = 10L

    /** xsu's own failure messages (from the binary's strings): any of these means the command did not run. */
    private val FAILURE_MARKERS = listOf(
        "a obsolete xsu found",
        "receive an invalid package",
        "send header failed",
        "receive header failed",
        "send payload failed",
        "receive payload failed",
        "invalid XSU protocol",
        "error get cmd from argv",
        "error malloc a payload",
    )

    /** True on AYANEO hardware whose firmware ships the helper. Decided once per process. */
    val available: Boolean by lazy {
        runCatching { applies(android.os.Build.MANUFACTURER, File(HELPER).canExecute()) }.getOrDefault(false)
    }

    fun applies(manufacturer: String?, helperExecutable: Boolean): Boolean =
        helperExecutable && manufacturer?.trim()?.equals("AYANEO", ignoreCase = true) == true

    fun fits(command: String): Boolean = command.toByteArray(Charsets.UTF_8).size <= MAX_COMMAND_BYTES

    fun execute(command: String): Result<String?> {
        if (!fits(command)) {
            return Result.failure(IllegalArgumentException("command is over the xsu limit (${command.length} chars)"))
        }
        return Session.run(command).fold(
            onSuccess = { out -> decode(out, "") },
            onFailure = { Result.failure(it) },
        )
    }

    /** Quote [command] as ONE single-quoted shell word (`'` becomes `'\''`). */
    fun shQuote(command: String): String = "'" + command.replace("'", "'\\''") + "'"

    /** The line PULSE's shell prints after each helper call, so the reader knows where its output ends. */
    fun endMarker(seq: Long): String = "__PULSE_XSU_END_${seq}__"

    /** What PULSE's shell is sent for one call: run the helper (its own errors to stdout), then the end marker. */
    fun sessionLine(command: String, seq: Long): String =
        "$HELPER ${shQuote(command)} 2>&1; printf '\\n%s\\n' '${endMarker(seq)}'\n"

    /**
     * One long-lived, NON-root `sh` that runs the helper for every call. Starting a process from the app's own (large)
     * process costs ~125 ms per call on the Pocket FIT Elite (measured: 389 calls in a minute took 48.8 s), while the
     * same helper started from a small shell takes ~8 ms. So PULSE starts the shell once and feeds it one line per call.
     * Calls are already serialized (RootSupport's lock); a call that outlives [WAIT_SECONDS] kills the shell, and the
     * next call starts a fresh one.
     */
    private object Session {
        private var process: Process? = null
        private var writer: java.io.Writer? = null
        private var reader: java.io.BufferedReader? = null
        private var seq = 0L
        private val killer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "pulse-xsu-watch").apply { isDaemon = true }
        }

        @Synchronized
        fun run(command: String): Result<String> = runCatching {
            val (w, r) = ensureStarted()
            val n = ++seq
            val marker = endMarker(n)
            val proc = process
            val watch = killer.schedule({ proc?.destroy() }, WAIT_SECONDS, TimeUnit.SECONDS)
            try {
                w.write(sessionLine(command, n))
                w.flush()
                val lines = ArrayList<String>()
                while (true) {
                    val line = r.readLine() ?: throw IllegalStateException("xsu shell ended")
                    if (line == marker) break
                    lines.add(line)
                }
                // The marker is printed after a newline of its own, so the last collected line is that blank separator.
                if (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.size - 1)
                lines.joinToString("\n")
            } finally {
                watch.cancel(false)
            }
        }.onFailure { reset() }

        private fun ensureStarted(): Pair<java.io.Writer, java.io.BufferedReader> {
            val p = process
            val w = writer
            val r = reader
            if (p != null && w != null && r != null && p.isAlive) return w to r
            reset()
            val started = ProcessBuilder("/system/bin/sh").redirectErrorStream(true).start()
            process = started
            writer = started.outputStream.bufferedWriter()
            reader = started.inputStream.bufferedReader()
            return writer!! to reader!!
        }

        private fun reset() {
            runCatching { process?.destroy() }
            process = null
            writer = null
            reader = null
        }
    }

    /** PServer-shaped reply: the first stdout line, trimmed; blank or `null` = no value; an xsu error = failure. */
    fun decode(stdout: String, stderr: String): Result<String?> {
        val marker = FAILURE_MARKERS.firstOrNull { stdout.contains(it) || stderr.contains(it) }
        if (marker != null) return Result.failure(IllegalStateException("xsu: $marker"))
        val first = stdout.substringBefore('\n').trim()
        return Result.success(first.takeUnless { it.isEmpty() || it == "null" })
    }
}
