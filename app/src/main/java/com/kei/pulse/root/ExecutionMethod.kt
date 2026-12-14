package com.kei.pulse.root

import android.content.Context

/** The user's choice of how PULSE runs privileged commands (Settings, General). */
enum class ExecutionMethod(val label: String) {
    AUTO("Auto"),
    BUILT_IN("Built-in service"),
    ROOT("Root (su)"),
}

/** The backend a call actually goes through. */
enum class RootBackendKind { PSERVER, XSU, SU }

/** AUTO tries the firmware's helpers first; a forced choice never falls through to the other kind. */
fun pickBackend(method: ExecutionMethod, pserver: Boolean, xsu: Boolean, su: Boolean): RootBackendKind? {
    val builtIn = when {
        pserver -> RootBackendKind.PSERVER
        xsu -> RootBackendKind.XSU
        else -> null
    }
    val root = if (su) RootBackendKind.SU else null
    return when (method) {
        ExecutionMethod.AUTO -> builtIn ?: root
        ExecutionMethod.BUILT_IN -> builtIn
        ExecutionMethod.ROOT -> root
    }
}

/**
 * Holds the choice. Kept in plain SharedPreferences, not DataStore, because it must be known synchronously before
 * the first root call of any entry point (activity, service, tile, boot receiver).
 */
object ExecutionMethodStore {
    private const val FILE = "execution"
    private const val KEY = "method"

    @Volatile
    var method: ExecutionMethod = ExecutionMethod.AUTO
        private set

    fun load(context: Context) {
        val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        method = ExecutionMethod.entries.firstOrNull { it.name == saved } ?: ExecutionMethod.AUTO
    }

    /** Save [choice]. Choosing also forgets an earlier `su` refusal, so the root manager can be asked again. */
    fun select(context: Context, choice: ExecutionMethod) {
        method = choice
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, choice.name).apply()
        SuRoot.retry()
    }
}
