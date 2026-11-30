package com.kei.pulse.data

import android.content.Context

/**
 * Whether the user has opened the Device page yet: the rail shows "NEW" on it until they do. A UI flag, not a
 * setting, so it lives in its own small preferences file. Never throws.
 */
object DevicePageSeen {
    private const val PREFS = "pulse_ui_flags"
    private const val KEY = "device_page_seen"

    fun read(context: Context): Boolean =
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false) }.getOrDefault(true)

    fun markSeen(context: Context) {
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply() }
    }
}
