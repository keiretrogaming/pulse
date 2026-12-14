package com.kei.pulse.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExecutionMethodTest {

    @Test
    fun `auto prefers the firmware helpers over su`() {
        assertEquals(RootBackendKind.PSERVER, pickBackend(ExecutionMethod.AUTO, pserver = true, xsu = true, su = true))
        assertEquals(RootBackendKind.XSU, pickBackend(ExecutionMethod.AUTO, pserver = false, xsu = true, su = true))
        assertEquals(RootBackendKind.SU, pickBackend(ExecutionMethod.AUTO, pserver = false, xsu = false, su = true))
        assertNull(pickBackend(ExecutionMethod.AUTO, pserver = false, xsu = false, su = false))
    }

    @Test
    fun `root can be forced past a PServer that does not work`() {
        assertEquals(RootBackendKind.SU, pickBackend(ExecutionMethod.ROOT, pserver = true, xsu = false, su = true))
        assertNull(pickBackend(ExecutionMethod.ROOT, pserver = true, xsu = false, su = false))
    }

    @Test
    fun `built-in never falls through to su`() {
        assertNull(pickBackend(ExecutionMethod.BUILT_IN, pserver = false, xsu = false, su = true))
    }
}
