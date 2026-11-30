package com.kei.pulse.data

import com.kei.pulse.model.ComboAgent
import com.kei.pulse.root.RootSupport
import java.io.File

/**
 * The device side of the combo agent (master plan 1.6; the agent itself is [ComboAgent]). One instance lives as
 * long as the service, so a device where the agent can't work is detected ONCE per process — every later combo
 * session goes straight to the root-polled stream, exactly as before 1.21.
 *
 * Launching and killing are root calls (rare: a combo session start/stop); reading the report is a plain file read
 * by the app — that read is the whole point.
 */
class ComboAgentIo(
    private val scriptDir: File,
    val pulsePid: Int,
    private val readReportText: () -> String = { File(ComboAgent.REPORT_FILE).readText() },
    private val runLaunch: (scriptDir: File, launchScript: String) -> Boolean = { dir, script ->
        RootSupport.runScriptFileResult(dir, ComboAgent.LAUNCH_NAME, script).getOrNull()?.contains("STARTED") == true
    },
    private val runKill: () -> Unit = { RootSupport.runRootCommand(ComboAgent.KILL_CMD) },
) {
    /** Why the agent is off for the rest of this process (null = it may run). */
    @Volatile var disabledReason: String? = null
        private set

    private var writtenAgent: String? = null

    /** Write the agent script for [combo] (only when it changed) and start it with launch stamp [generation]. */
    @android.annotation.SuppressLint("SetWorldReadable")
    @Synchronized fun launch(combo: Set<String>, generation: Long): Boolean {
        val agent = File(scriptDir, ComboAgent.SCRIPT_NAME)
        val text = ComboAgent.agentScript(combo, pulsePid)
        if (text != writtenAgent || !agent.exists()) {
            scriptDir.mkdirs()
            agent.writeText(text)
            // Same modes as RootSupport.runScriptFileResult's scripts (root runs them with `sh <path>`).
            agent.setReadable(true, false)
            agent.setExecutable(true, false)
            writtenAgent = text
        }
        return runLaunch(scriptDir, ComboAgent.launchScript(agent.absolutePath, generation))
    }

    /** The agent's report, read directly by the app. Throws when the app may not read it. */
    fun readReport(): String = readReportText()

    fun kill() = runKill()

    @Synchronized fun disable(why: String) {
        if (disabledReason == null) disabledReason = why
    }
}
