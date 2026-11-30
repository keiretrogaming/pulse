package com.kei.pulse.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XsuRootTest {

    @Test
    fun `a reply reads like PServer's - the first stdout line, trimmed`() {
        assertEquals("3532800", XsuRoot.decode("3532800\n", "").getOrNull())
        assertEquals("a", XsuRoot.decode("a\nb\nc\n", "").getOrNull())
        assertEquals("1 2 3", XsuRoot.decode("  1 2 3  \n", "").getOrNull())
    }

    @Test
    fun `no output is a success with no value (a write prints nothing)`() {
        val r = XsuRoot.decode("", "")
        assertTrue(r.isSuccess)
        assertNull(r.getOrNull())
        assertNull(XsuRoot.decode("\n  \n", "").getOrNull())
        assertNull(XsuRoot.decode("null\n", "").getOrNull()) // PServer's own "null" reply maps to no value too
    }

    @Test
    fun `xsu's own error messages are failures, on either stream`() {
        for (msg in listOf(
            "a obsolete xsu found, suggest close socket!",
            "receive an invalid package, exit!",
            "send header failed, errno=111",
            "receive header failed, errno=104",
            "send payload failed, errno=32",
            "receive payload failed, errno=104",
            "invalid XSU protocol:3",
            "error get cmd from argv!",
            "error malloc a payload!",
        )) {
            assertTrue(msg, XsuRoot.decode(msg + "\n", "").isFailure)
            assertTrue(msg, XsuRoot.decode("", msg + "\n").isFailure)
        }
    }

    @Test
    fun `ordinary stderr from the command itself is not an xsu failure`() {
        // xsu does not return the command's stderr today; even if it did, a command's own error text must not read
        // as a broken root channel (PServer semantics: the write ran, the reply is what it printed).
        assertEquals("ok", XsuRoot.decode("ok\n", "ls: /nope: No such file or directory\n").getOrNull())
    }

    @Test
    fun `a command over the helper's limit is refused before it is sent`() {
        // xsud exits on a command of ~2 KB and init restarts it a few seconds later (measured 2026-11-26).
        assertTrue(XsuRoot.fits("x".repeat(XsuRoot.MAX_COMMAND_BYTES)))
        assertFalse(XsuRoot.fits("x".repeat(XsuRoot.MAX_COMMAND_BYTES + 1)))
        assertTrue(XsuRoot.MAX_COMMAND_BYTES < 2_000)
        // bytes, not chars: a multi-byte character counts in full
        assertFalse(XsuRoot.fits("é".repeat(XsuRoot.MAX_COMMAND_BYTES / 2 + 1)))
    }

    @Test
    fun `a command reaches the helper as one shell word, quotes and all`() {
        assertEquals("'echo hi'", XsuRoot.shQuote("echo hi"))
        assertEquals("'echo '\\''a b'\\'' > /x'", XsuRoot.shQuote("echo 'a b' > /x"))
        assertEquals("'\$(id); `id`'", XsuRoot.shQuote("\$(id); `id`")) // nothing expands in PULSE's own shell
        // PULSE's statements quote their own paths: `cat '/sys/…/policy0/scaling_max_freq' 2>/dev/null`
        val cmd = "cat '/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq' 2>/dev/null"
        assertEquals(
            "/product/bin/xsu 'cat '\\''/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq'\\'' 2>/dev/null' 2>&1; " +
                "printf '\\n%s\\n' '__PULSE_XSU_END_7__'\n",
            XsuRoot.sessionLine(cmd, 7),
        )
    }

    @Test
    fun `only AYANEO hardware with the helper installed uses it`() {
        assertTrue(XsuRoot.applies(manufacturer = "AYANEO", helperExecutable = true))
        assertTrue(XsuRoot.applies(manufacturer = "ayaneo", helperExecutable = true))
        assertFalse(XsuRoot.applies(manufacturer = "AYANEO", helperExecutable = false))
        assertFalse(XsuRoot.applies(manufacturer = "AYN", helperExecutable = true))
        assertFalse(XsuRoot.applies(manufacturer = null, helperExecutable = true))
    }
}
