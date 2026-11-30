package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * The retention policy is the one part of the file logger that DELETES, so it's pinned hard: it must parse
 * only the exact session-name shape, prune purely by age + newest-N, and NEVER name anything else in the
 * directory (a config/DataStore/root-script file must be untouchable).
 */
class LogRetentionTest {

    private fun name(stamp: String) = "${LogRetention.PREFIX}$stamp${LogRetention.SUFFIX}"

    @Test
    fun `parses the session stamp and rejects everything else`() {
        assertEquals(
            "recognized name round-trips to a real time",
            LogRetention.startMillis(name("20260713-142305")),
            LogRetention.startMillis("pulse-session-20260713-142305.log"),
        )
        assertTrue(LogRetention.startMillis(name("20260101-000000")) != null)
        // Not ours ⇒ null ⇒ never pruned.
        assertNull(LogRetention.startMillis("root-scripts"))
        assertNull(LogRetention.startMillis("settings.preferences_pb"))
        assertNull(LogRetention.startMillis("pulse-session-2026-07-13.log")) // wrong shape
        assertNull(LogRetention.startMillis("pulse-session-20261399-142305.log")) // impossible month/day
        assertNull(LogRetention.startMillis("pulse-session-20260713-142305.txt")) // wrong suffix
    }

    @Test
    fun `prunes only logs older than the age window`() {
        val old = name("20260101-120000")
        val recent = name("20260713-120000")
        val now = LogRetention.startMillis(recent)!! + TimeUnit.DAYS.toMillis(1)
        val prune = LogRetention.toPrune(listOf(old, recent), now, maxAgeDays = 14, maxFiles = 100)
        assertEquals(listOf(old), prune)
    }

    @Test
    fun `keeps only the newest maxFiles even when all are within the age window`() {
        // Five same-day sessions, all "today"; keep the newest 2.
        val names = listOf("120000", "120100", "120200", "120300", "120400").map { name("20260713-$it") }
        val now = LogRetention.startMillis(names.last())!! + 1000
        val prune = LogRetention.toPrune(names, now, maxAgeDays = 3650, maxFiles = 2).toSet()
        // The three OLDEST are pruned; the two newest survive.
        assertEquals(setOf(name("20260713-120000"), name("20260713-120100"), name("20260713-120200")), prune)
    }

    @Test
    fun `never returns a name that is not a session log`() {
        val foreign = listOf("root-scripts", "config.json", "datastore", "pulse.txt", "pulse-session-bad.log")
        val ancient = name("20000101-000000")
        val now = LogRetention.startMillis(name("20260713-120000"))!!
        val prune = LogRetention.toPrune(foreign + ancient, now)
        assertEquals("only the one real, ancient session log is pruned", listOf(ancient), prune)
        foreign.forEach { assertFalse(it in prune) }
    }

    @Test
    fun `empty and all-foreign inputs prune nothing`() {
        assertTrue(LogRetention.toPrune(emptyList(), 0L).isEmpty())
        assertTrue(LogRetention.toPrune(listOf("a", "b.log", "root-scripts"), Long.MAX_VALUE).isEmpty())
    }

    // ---- crash files -------------------------------------------------------------------------------
    // Crash logs are the scarcest evidence PULSE produces, so they get their own family with its own cap:
    // a burst of sessions must never be able to evict the one crash that explains them.

    private fun crash(stamp: String) = "${LogRetention.CRASH_PREFIX}$stamp${LogRetention.SUFFIX}"

    @Test
    fun `the two families are recognized separately and never cross`() {
        assertTrue(LogRetention.crashMillis(crash("20260724-152855")) != null)
        assertTrue(LogRetention.startMillis(name("20260724-152855")) != null)
        // A crash file is not a session file, and vice versa — each parser rejects the other's name.
        assertNull(LogRetention.startMillis(crash("20260724-152855")))
        assertNull(LogRetention.crashMillis(name("20260724-152855")))
        assertNull(LogRetention.crashMillis("pulse-crash-bad.log"))
        assertNull(LogRetention.crashMillis("root-scripts"))
    }

    @Test
    fun `crash logs are capped by their own newest-N`() {
        val crashes = listOf("120000", "120100", "120200", "120300").map { crash("20260724-$it") }
        val now = LogRetention.crashMillis(crashes.last())!! + 1000
        val prune = LogRetention.toPrune(crashes, now, maxAgeDays = 3650, maxCrashFiles = 2).toSet()
        assertEquals(setOf(crash("20260724-120000"), crash("20260724-120100")), prune)
    }

    @Test
    fun `a session prune never deletes a crash file`() {
        val sessions = listOf("120000", "120100", "120200").map { name("20260724-$it") }
        val theCrash = crash("20260101-000000") // older than every session, still kept
        val now = LogRetention.startMillis(sessions.last())!! + 1000
        val prune = LogRetention.toPrune(sessions + theCrash, now, maxAgeDays = 3650, maxFiles = 1, maxCrashFiles = 5)
        assertFalse("the crash log survives a session overflow", theCrash in prune)
        assertEquals(setOf(name("20260724-120000"), name("20260724-120100")), prune.toSet())
    }

    @Test
    fun `a crash prune never deletes a session file`() {
        val crashes = listOf("120000", "120100", "120200").map { crash("20260724-$it") }
        val session = name("20260101-000000")
        val now = LogRetention.crashMillis(crashes.last())!! + 1000
        val prune = LogRetention.toPrune(crashes + session, now, maxAgeDays = 3650, maxFiles = 20, maxCrashFiles = 1)
        assertFalse("the session log survives a crash overflow", session in prune)
        assertEquals(setOf(crash("20260724-120000"), crash("20260724-120100")), prune.toSet())
    }

    @Test
    fun `crash logs past the age window are pruned like sessions`() {
        val old = crash("20260101-120000")
        val recent = crash("20260724-120000")
        val now = LogRetention.crashMillis(recent)!! + TimeUnit.DAYS.toMillis(1)
        assertEquals(listOf(old), LogRetention.toPrune(listOf(old, recent), now, maxAgeDays = 14, maxCrashFiles = 100))
    }

    @Test
    fun `crash retention never returns a foreign name either`() {
        val foreign = listOf("root-scripts", "config.json", "datastore", "pulse-crash.log", "pulse-crash-x.log")
        val prune = LogRetention.toPrune(foreign, Long.MAX_VALUE, maxCrashFiles = 0)
        assertTrue("nothing unrecognized may ever be named for deletion", prune.isEmpty())
    }
}
