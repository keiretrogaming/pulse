package com.kei.pulse.model

/**
 * Decides whether an in-app read may replace a root read (master plan Phase 1.3, 2026-11-17).
 *
 * PULSE read `fan_mode` through a root `settings get` about once a second — a binder hop, a shell and a `settings`
 * process each time. The same value may be readable in-app through the settings provider for free, but a firmware
 * could deny it, hide it (null) or answer differently. So the in-app read is trusted only after it MATCHED the root
 * read, re-checked against root every [recheckEvery] uses, and abandoned for the life of the process on any
 * exception or mismatch. Every answer the caller gets is either verified or root's own.
 */
class DirectReadGate(
    private val recheckEvery: Int = 60,
    private val onChange: (State, String) -> Unit = { _, _ -> },
) {
    enum class State { UNTRIED, TRUSTED, DENIED }

    @Volatile var state: State = State.UNTRIED
        private set
    private var uses = 0

    @Synchronized
    fun <T> read(direct: (() -> T)?, root: () -> T): T {
        if (direct == null || state == State.DENIED) return root()
        val d = try {
            direct()
        } catch (t: Throwable) {
            deny("threw ${t.javaClass.simpleName}")
            return root()
        }
        val verify = state == State.UNTRIED || ++uses % recheckEvery == 0
        if (!verify) return d
        val r = root()
        if (d != r) {
            deny("mismatch direct=$d root=$r")
            return r
        }
        if (state == State.UNTRIED) {
            state = State.TRUSTED
            onChange(State.TRUSTED, "matched root ($d)")
        }
        return d
    }

    private fun deny(why: String) {
        state = State.DENIED
        onChange(State.DENIED, why)
    }
}
