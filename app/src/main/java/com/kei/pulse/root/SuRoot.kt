package com.kei.pulse.root

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Granted root (`su` from Magisk, KernelSU or APatch): the LAST backend, used only when the firmware offers neither
 * PServer nor AYANEO's xsu. Devices with a vendor helper never run `su` and never see a root prompt.
 *
 * One long-lived `su` shell takes every call, so the root manager is asked once per process, not once per command.
 * A refused (or unanswered) request is remembered until PULSE restarts: the fan loop calls root several times a
 * second, and retrying would bury the user in prompts.
 *
 * Replies are shaped like PServer's ([XsuRoot.decode]'s rule: first stdout line, trimmed; blank = no value).
 */
object SuRoot {

    /** Where a root manager puts `su`, on top of whatever is on PATH. */
    private val COMMON_PATHS = listOf("/system/bin/su", "/system/xbin/su", "/product/bin/su", "/debug_ramdisk/su")

    private val shell = SuShell(listOf("su"))

    private val present: Boolean by lazy {
        runCatching { findSu(System.getenv("PATH"), COMMON_PATHS) { File(it).exists() } }.getOrDefault(false)
    }

    /** True when `su` exists and has not refused PULSE. Cheap: never starts `su`, so it never prompts. */
    val available: Boolean
        get() = present && !shell.denied

    fun findSu(path: String?, extra: List<String>, exists: (String) -> Boolean): Boolean =
        (path.orEmpty().split(':').filter { it.isNotBlank() }.map { "$it/su" } + extra).any(exists)

    fun execute(command: String): Result<String?> = shell.run(command)

    fun retry() = shell.retry()
}

/**
 * A persistent root shell started by [launch]. Separate from [SuRoot] so the JVM tests can run it against a plain
 * `sh` standing in for `su`.
 */
class SuShell(
    private val launch: List<String>,
    private val grantTimeoutMs: Long = 30_000L,
    private val callTimeoutMs: Long = 10_000L,
) {
    /** `su` ran but did not give uid 0. Latched for the life of the process. */
    @Volatile
    var denied: Boolean = false
        private set

    private var process: Process? = null
    private var writer: java.io.Writer? = null
    private var reader: java.io.BufferedReader? = null
    private var seq = 0L
    private val killer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "pulse-su-watch").apply { isDaemon = true }
    }

    /** Forget a refusal so the next call asks again. */
    fun retry() {
        denied = false
    }

    @Synchronized
    fun run(command: String): Result<String?> {
        if (denied) return Result.failure(IllegalStateException("su: root access was refused"))
        return runCatching {
            if (process?.isAlive != true) start()
            XsuRoot.decode(exchange(command, callTimeoutMs), "").getOrThrow()
        }.onFailure { reset() }
    }

    /** Start the shell and prove it is root. The first call can sit on the root manager's prompt. */
    private fun start() {
        reset()
        try {
            val started = ProcessBuilder(launch).redirectErrorStream(true).start()
            process = started
            writer = started.outputStream.bufferedWriter()
            reader = started.inputStream.bufferedReader()
            check(exchange("id -u", grantTimeoutMs).trim().substringAfterLast('\n') == "0") { "su: not root" }
        } catch (e: Exception) {
            denied = true
            throw IllegalStateException("su: root access was refused", e)
        }
    }

    /**
     * Send one command and read up to its end marker. The command runs in a child `sh` (an `exit` or `cd` in it can't
     * touch the session) with no stdin (it can't eat the next command).
     */
    private fun exchange(command: String, timeoutMs: Long): String {
        val w = checkNotNull(writer)
        val r = checkNotNull(reader)
        val marker = "__PULSE_SU_END_${++seq}__"
        val proc = process
        val watch = killer.schedule({ proc?.destroy() }, timeoutMs, TimeUnit.MILLISECONDS)
        try {
            w.write("sh -c ${XsuRoot.shQuote(command)} </dev/null 2>/dev/null; printf '\\n%s\\n' '$marker'\n")
            w.flush()
            val lines = ArrayList<String>()
            while (true) {
                val line = r.readLine() ?: error("su shell ended")
                if (line == marker) break
                lines.add(line)
            }
            if (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.size - 1)
            return lines.joinToString("\n")
        } finally {
            watch.cancel(false)
        }
    }

    private fun reset() {
        runCatching { process?.destroy() }
        process = null
        writer = null
        reader = null
    }
}
