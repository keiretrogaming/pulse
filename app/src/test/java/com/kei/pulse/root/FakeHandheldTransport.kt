package com.kei.pulse.root

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A handheld's root channel on the PC: [files] are its `/sys` nodes, [settings] its system settings, and every command
 * PULSE sends is really run by a shell, with the limits measured on hardware:
 *  - PSERVER (AYN, Retroid): only the first [PSERVER_INLINE_CHARS] characters of a command run (Odin 3 and RP6,
 *    2026-11-14: the write ending at 242 landed, the one starting at 244 didn't); a reply of "null" arrives as nothing.
 *  - XSU (AYANEO): the app's own rules ([XsuRoot.fits], [XsuRoot.decode]): longer commands, and a BLANK reply is nothing too.
 * Only the first line of a reply counts, on both.
 */
class FakeHandheldTransport(
    private val mode: Mode,
    private val root: File,
    files: Map<String, String> = emptyMap(),
    private val settings: Map<String, String> = emptyMap(),
) : RootTransport {
    enum class Mode { PSERVER, XSU }

    /** Every command as PULSE sent it. */
    val commands = CopyOnWriteArrayList<String>()

    init {
        files.forEach { (path, value) -> node(path).apply { parentFile!!.mkdirs(); writeText(value + "\n") } }
    }

    /** The PC file standing in for the handheld's [path]. */
    fun node(path: String) = File(root, path.removePrefix("/"))

    override fun executeAsRoot(command: String): Result<String?> = runCatching {
        commands += command
        if (mode == Mode.XSU && !XsuRoot.fits(command)) {
            return Result.failure(IllegalArgumentException("over the xsu limit"))
        }
        val received = if (mode == Mode.PSERVER) command.take(PSERVER_INLINE_CHARS) else command
        // `sh <file>` is a script PULSE wrote: run its text, so its device paths can be pointed at this PC too.
        val script = received.removePrefix("sh ").takeIf { received.startsWith("sh ") && File(it).isFile }
            ?.let { File(it).readText() } ?: received
        val stdout = HostShell.run(androidCommands() + onThisPc(script), root).stdout
        if (mode == Mode.XSU) return XsuRoot.decode(stdout, "")
        stdout.lineSequence().first().trim().takeUnless { it == "null" }
    }

    /** Device paths → files under [root]. */
    private fun onThisPc(script: String): String {
        val base = HostShell.shPath(root)
        return script.replace(Regex("(?<![\\w./])/(sys|proc)/"), Regex.escapeReplacement("$base/") + "$1/")
    }

    /** Android's own commands, as far as PULSE's reads and writes need them here. */
    private fun androidCommands() = buildString {
        append(HostShell.ANDROID_SHIM)
        append("settings() { case \"\$3\" in ")
        settings.forEach { (k, v) -> append(k).append(") echo '").append(v).append("';; ") }
        append("*) echo null;; esac; }\n")
        append("wm() { :; }\n") // a size change prints nothing when it worked
        append("getprop() { echo; }\n")
    }

    companion object {
        const val PSERVER_INLINE_CHARS = 242
    }
}
