package com.kei.pulse.model

/**
 * Restore-verify for the CPU governor across EVERY policy, not just the first. A governor write that reaches
 * only some clusters (2026-11-14: PServer ran a prefix of a joined command, so only policy 0 changed) must
 * read as a miss; checking policy 0 alone made that failure invisible by construction.
 */
object GovernorTruth {
    /** One `gov:policy<N>=<got>!=<want>` per readable policy that is not on [want]; unreadable (null) is skipped. */
    fun misses(want: String, readbacks: Map<Int, String?>): List<String> =
        readbacks.entries
            .filter { (_, got) -> got != null && got != want }
            .map { (id, got) -> "gov:policy$id=$got!=$want" }
}
