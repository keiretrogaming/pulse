package com.kei.pulse.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SuRootTest {

    /** A fake `su`: a shell whose `id -u` answers [uid]. */
    private fun fakeSu(uid: Int) =
        SuShell(listOf("/bin/sh", "-c", "export PATH=\"\$0:\$PATH\"; exec /bin/sh", fakeId(uid)))

    private fun fakeId(uid: Int): String {
        val dir = java.nio.file.Files.createTempDirectory("fakesu").toFile().apply { deleteOnExit() }
        java.io.File(dir, "id").apply {
            writeText("#!/bin/sh\necho $uid\n")
            setExecutable(true)
            deleteOnExit()
        }
        return dir.absolutePath
    }

    @Test
    fun `one shell serves many calls with PServer-shaped replies`() {
        val su = fakeSu(0)
        assertEquals("a b", su.run("echo '  a b  '").getOrThrow())
        assertEquals("1", su.run("printf '1\\n2\\n'").getOrThrow())
        assertEquals("no-newline", su.run("printf no-newline").getOrThrow())
        assertNull(su.run("true").getOrThrow())
    }

    @Test
    fun `a command cannot end or starve the session`() {
        val su = fakeSu(0)
        assertTrue(su.run("exit 3").isSuccess)
        assertNull(su.run("cat").getOrThrow())
        assertEquals("still here", su.run("echo still here").getOrThrow())
    }

    @Test
    fun `a refusal is latched`() {
        val su = fakeSu(2000)
        assertTrue(su.run("echo hi").isFailure)
        assertTrue(su.denied)
        assertTrue(su.run("echo hi").isFailure)
    }

    @Test
    fun `an su that exits at once counts as refused`() {
        val su = SuShell(listOf("/bin/sh", "-c", "exit 1"))
        assertTrue(su.run("echo hi").isFailure)
        assertTrue(su.denied)
    }

    @Test
    fun `a hung command fails and the next call gets a fresh shell`() {
        val su = SuShell(listOf("/bin/sh", "-c", "export PATH=\"\$0:\$PATH\"; exec /bin/sh", fakeId(0)), callTimeoutMs = 500)
        assertTrue(su.run("sleep 2").isFailure)
        assertFalse(su.denied)
        assertEquals("ok", su.run("echo ok").getOrThrow())
    }

    @Test
    fun `su is looked for on PATH and in the usual places`() {
        assertTrue(SuRoot.findSu("/a:/b", emptyList()) { it == "/b/su" })
        assertTrue(SuRoot.findSu(null, listOf("/system/bin/su")) { it == "/system/bin/su" })
        assertFalse(SuRoot.findSu("/a", listOf("/c/su")) { false })
    }
}
