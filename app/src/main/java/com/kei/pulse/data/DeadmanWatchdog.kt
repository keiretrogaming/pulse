package com.kei.pulse.data

import android.content.Context
import com.kei.pulse.model.Deadman
import com.kei.pulse.root.RootSupport
import java.io.File

/**
 * Runs [Deadman] on the device: keeps the arm file, restore script and heartbeat current, and starts the
 * detached root watchdog when PULSE begins holding something unsafe to leave behind.
 *
 * Cost contract (it sits on the poll loop): [update] does file I/O only when the held state CHANGES, and a
 * root call only on an arm edge or the occasional liveness check; [heartbeat] is a timestamp touch on one
 * tiny file. Nothing here throws — a failure is logged and the caller carries on.
 *
 * Files live in the app's `root-scripts` directory, the one the stock PServer root shell already reads (it
 * runs every generated apply script from there).
 */
class DeadmanWatchdog(context: Context) {

    private val appContext = context.applicationContext
    private val dir = File(context.filesDir, "root-scripts").apply { mkdirs() }
    private val armedFile = File(dir, "deadman_armed")
    private val heartbeatFile = File(dir, "deadman_hb")
    private val restoreFile = File(dir, "deadman_restore.sh")
    private val watchdogFile = File(dir, "deadman_watchdog.sh")
    private val packageName = context.packageName

    @Volatile private var armed = false
    @Volatile private var launched = false

    /** True while PULSE has the watchdog armed (something unsafe to leave behind is held). */
    val isArmed: Boolean get() = armed

    /** False once a "process-gone" fire happened while PULSE was alive (see Deadman.processCheckBroken). */
    @Volatile private var processCheckTrusted = true

    /** Launch retries after a failed launch are paced like the liveness check, not every tick. */
    private var launchRetryTicks = 0
    private var lastRestore: String? = null
    private var ticksSinceAliveCheck = 0

    /**
     * Reconcile with what PULSE holds right now. Returns the watchdog's fired report (non-null) when it
     * handed the device back WHILE PULSE WAS ALIVE — the caller must then re-apply what it still means to
     * hold (fan, fps cap, park state). This call has already re-armed from scratch by then.
     */
    fun update(held: Deadman.Held, restoreCommands: () -> List<String>): String? {
        var firedReport: String? = null
        runCatching {
            if (Deadman.armState(armed, armedFile.exists()) == Deadman.ArmState.FIRED_WHILE_ALIVE) {
                // The watchdog ran the restore and exited. Forget everything about that arming: the arm file,
                // the launch and the restore script are all redone below if something is still held.
                armed = false
                launched = false
                lastRestore = null
                ticksSinceAliveCheck = 0
                firedReport = consumeFiredReport() ?: "unknown"
                if (processCheckTrusted && Deadman.processCheckBroken(firedReport!!)) {
                    processCheckTrusted = false
                    PulseLog.w(TAG, "pidof can't see PULSE from the root shell here — watchdog falls back to the heartbeat alone")
                }
                PulseLog.w(
                    "PulseDiag",
                    "deadman-fired $firedReport while PULSE was alive (frozen loop or broken root channel) — " +
                        "the watchdog handed the device back; re-arming and re-applying",
                )
            }
            if (!held.any) {
                if (armed || armedFile.exists()) disarm("nothing held")
                return firedReport
            }
            val script = Deadman.restoreScript(restoreCommands())
            if (script != lastRestore) {
                writeReadable(restoreFile, script)
                lastRestore = script
            }
            if (!armed) {
                heartbeat(force = true) // fresh heartbeat BEFORE the watchdog can look at it
                writeReadable(armedFile, "1")
                armed = true
                PulseLog.i(TAG, "armed (fan=${held.customFanRunning} parked=${held.parkedCores} caps=${held.cappedPackages})")
            }
            if (!launched) {
                // A failed launch (root channel down) is retried at the liveness cadence — not every tick,
                // which would log a warning every second for the length of an outage.
                if (launchRetryTicks > 0) {
                    launchRetryTicks--
                } else {
                    launch()
                    if (!launched) launchRetryTicks = ALIVE_CHECK_TICKS
                }
            } else if (++ticksSinceAliveCheck >= ALIVE_CHECK_TICKS) {
                ticksSinceAliveCheck = 0
                if (RootSupport.runRootCommand(Deadman.ALIVE_CMD)?.trim() != "OK") {
                    PulseLog.w(TAG, "watchdog not running — restarting it")
                    launch()
                }
            }
        }.onFailure { PulseLog.e(TAG, "update failed", it) }
        return firedReport
    }

    /** Tell the watchdog PULSE is alive. Only while armed — an unarmed watchdog has exited anyway. */
    fun heartbeat(force: Boolean = false) {
        if (!armed && !force) return
        runCatching {
            val now = System.currentTimeMillis()
            if (!heartbeatFile.exists() || !heartbeatFile.setLastModified(now)) {
                writeReadable(heartbeatFile, now.toString())
            }
        }
    }

    /**
     * Stand the watchdog down (it exits on its next check). Clean stop, master off, screen-off, or nothing
     * held any more. Deleting the arm file is the whole protocol — no root call needed.
     */
    fun disarm(reason: String) {
        runCatching {
            if (armedFile.exists()) armedFile.delete()
            if (armed) PulseLog.i(TAG, "disarmed ($reason)")
            armed = false
            launched = false
            ticksSinceAliveCheck = 0
            launchRetryTicks = 0
        }
    }

    /** Did a watchdog hand the device back while PULSE was dead? Read once at service start. */
    fun consumeFiredReport(): String? = runCatching {
        RootSupport.runRootCommand(Deadman.CONSUME_FIRED_CMD)?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun launch() {
        writeReadable(watchdogFile, Deadman.watchdogScript(dir.absolutePath, packageName, checkProcess = processCheckTrusted))
        val reply = RootSupport.runGeneratedScript(appContext, "deadman_launch.sh", Deadman.launchScript(dir.absolutePath))
        launched = reply?.contains("STARTED") == true
        ticksSinceAliveCheck = 0
        if (launched) PulseLog.i(TAG, "watchdog started") else PulseLog.w(TAG, "watchdog launch failed (reply=$reply)")
    }

    // Same rule as RootSupport.runGeneratedScript: the stock PServer root shell runs from a DIFFERENT uid,
    // so it must be able to read these files.
    @android.annotation.SuppressLint("SetWorldReadable")
    private fun writeReadable(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        tmp.setReadable(true, false)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
        file.setReadable(true, false)
    }

    private companion object {
        const val TAG = "PulseDeadman"
        /** Liveness check cadence while armed (poll ticks ≈ seconds) — one short root call per ~30 s. */
        const val ALIVE_CHECK_TICKS = 30
    }
}
