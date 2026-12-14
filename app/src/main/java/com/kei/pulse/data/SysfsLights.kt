package com.kei.pulse.data

import android.content.SharedPreferences
import com.kei.pulse.model.SysfsLightPlan
import com.kei.pulse.root.RootSupport

/** Drives [SysfsLightPlan] for [RgbController]. Blocking (root): call off the main thread. */
class SysfsLights(private val prefs: SharedPreferences?) {

    private var lastWritten: String? = null
    private var lastWriteMs = 0L
    private var memorySnapshot: String? = null

    fun present(): Boolean = RootSupport.runRootCommand(SysfsLightPlan.PROBE_CMD)?.trim() == "yes"

    /** Left and right as 0xRRGGBB with a brightness of 0..1 each. */
    fun show(left: Int, leftBrightness: Float, right: Int, rightBrightness: Float) {
        val commands = listOf("left" to (left to leftBrightness), "right" to (right to rightBrightness))
            .map { (side, light) ->
                val (color, level) = light
                SysfsLightPlan.setCommand(
                    side, (color shr 16) and 0xFF, (color shr 8) and 0xFF, color and 0xFF, (level * 100).toInt(),
                )
            }
        val key = commands.joinToString("\n")
        val now = System.currentTimeMillis()
        if (key == lastWritten && now - lastWriteMs < REASSERT_MS) return
        if (!capture()) return // never overwrite colors that could not be saved
        commands.forEach { RootSupport.runRootCommand(it) }
        lastWritten = key
        lastWriteMs = now
    }

    /** Put the saved colors back. A no-op when PULSE never changed them. */
    fun off() {
        val saved = prefs?.getString(PREF_SNAPSHOT, null) ?: memorySnapshot ?: return
        if (RootSupport.runRootStatements(SysfsLightPlan.restoreStatements(saved)).isFailure) return
        prefs?.edit()?.remove(PREF_SNAPSHOT)?.apply()
        memorySnapshot = null
        lastWritten = null
    }

    /** Save the user's colors once; kept across a process death until [off] restores them. */
    private fun capture(): Boolean {
        if (prefs?.getString(PREF_SNAPSHOT, null) != null || memorySnapshot != null) return true
        val now = RootSupport.runRootCommand(SysfsLightPlan.SNAPSHOT_CMD) ?: return false
        memorySnapshot = now
        prefs?.edit()?.putString(PREF_SNAPSHOT, now)?.apply()
        return true
    }

    private companion object {
        const val PREF_SNAPSHOT = "sysfs_orig"
        const val REASSERT_MS = 8_000L
    }
}
