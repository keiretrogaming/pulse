package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A mode picked right after a game stays only while the watcher and the Tune page share ONE lock; no other test can see it. */
class SessionLockGuardTest {
    @Test fun `the watcher uses the shared lock`() {
        val source = File("src/main/java/com/kei/pulse/appwatch/ForegroundAppMonitorService.kt").readLines()
        val lock = source.filter { "val transitionMutex" in it }
        assertEquals("$lock", 1, lock.size)
        assertTrue("${lock.single()} must be SessionLock.mutex", lock.single().substringBefore("//").trim().endsWith("SessionLock.mutex"))
    }
}
