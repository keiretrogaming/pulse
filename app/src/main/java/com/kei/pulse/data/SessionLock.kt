package com.kei.pulse.data

import kotlinx.coroutines.sync.Mutex

/**
 * One lock between a game being entered or left and a pick made meanwhile: a Quick Access or tile pick, and on PULSE's own page
 * a mode, the Power Target, limits set by hand, the governor and the refresh rate. NOT under it: the GPU lock, the GPU and CPU
 * floors, the prime boost limit, the sleep profile and the main switch. Process-wide, because the page and the watcher share
 * one process.
 *
 * Leaving a game puts the mode from before it back, 2 to 8 s after PULSE's page opened. A mode picked there meanwhile was
 * overwritten by it, name and limits (2026-12-26, Thor: 6 of 6 picks made 1 to 2 s after opening PULSE). So a pick waits here
 * for a hand-back that has started, and points one that hasn't at itself ([PerAppConfigStorage.retargetRestore]).
 *
 * Not reentrant: never take it from code that already holds it.
 */
object SessionLock {
    val mutex = Mutex()
}
