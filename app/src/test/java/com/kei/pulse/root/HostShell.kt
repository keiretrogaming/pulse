package com.kei.pulse.root

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * A real POSIX shell on the PC (Git's on Windows), so PULSE's shell scripts are RUN in tests, not just compared as text.
 * Android's shell has `print` built in; a PC shell doesn't, hence [ANDROID_SHIM].
 */
object HostShell {
    val path: String? = listOf("sh", "C:\\Program Files\\Git\\usr\\bin\\sh.exe", "/bin/sh").firstOrNull { cmd ->
        runCatching {
            val p = ProcessBuilder(cmd, "-c", "echo ok").redirectErrorStream(true).start()
            p.waitFor(10, TimeUnit.SECONDS) && p.inputStream.bufferedReader().readText().trim() == "ok"
        }.getOrDefault(false)
    }

    /** Android's builtin `print -nr -- text`, for a shell without it. */
    const val ANDROID_SHIM = "print() { while [ \"\$1\" = \"-nr\" ] || [ \"\$1\" = \"--\" ]; do shift; done; printf '%s' \"\$*\"; }\n"

    /** A path as the shell on this PC spells it. */
    fun shPath(f: File): String = f.absolutePath.replace('\\', '/')

    data class Out(val stdout: String, val stderr: String, val exit: Int)

    /** Runs [script] in [dir]. The text goes in as a file: PC command lines mangle quotes. */
    fun run(script: String, dir: File): Out {
        val file = File.createTempFile("host", ".sh", dir).apply { writeText(script) }
        val err = File.createTempFile("host", ".err", dir)
        val p = ProcessBuilder(path!!, shPath(file)).redirectError(err).start()
        p.outputStream.close()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor(20, TimeUnit.SECONDS)) { "script still running after 20 s" }
        return Out(out, err.readText(), p.exitValue()).also { file.delete(); err.delete() }
    }
}
