package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Master plan Phase 1.2 (2026-11-17): telemetry made ~11 root calls per second, one `cat` per value. The batch reads
 * every node in ONE root call with shell builtins only (no process per value) and prints ONE line, because PServer
 * returns only the first stdout line on some firmware. Anything unexpected must read as "batch failed" so the
 * caller falls back to the per-value reads; a misaligned value must never be accepted.
 */
class TelemetryBatchTest {

    private val paths = listOf(
        "/sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq",
        "/sys/class/kgsl/kgsl-3d0/max_pwrlevel",
        "/sys/class/power_supply/battery/status",
    )

    @Test fun `the script uses only shell builtins to read and print`() {
        val s = TelemetryBatch.script(paths)
        assertTrue(s, s.contains("read -r v"))
        assertTrue(s, s.contains("print -nr --"))
        // printf and cat are separate programs on the Odin's mksh — one process per value is what this replaces
        assertFalse(s, s.contains("printf"))
        assertFalse(s, s.contains("cat "))
        paths.forEach { assertTrue(s, s.contains("'$it'")) }
    }

    @Test fun `a path with a quote is shell-escaped`() =
        assertTrue(TelemetryBatch.script(listOf("/a'b")).contains("'/a'\\''b'"))

    @Test fun `a well-formed reply maps each value to its path, empty as null`() {
        val m = TelemetryBatch.parse("TB|1555200||Discharging|END", paths)!!
        assertEquals("1555200", m[paths[0]])
        assertNull(m[paths[1]])
        assertTrue(m.containsKey(paths[1]))
        assertEquals("Discharging", m[paths[2]])
    }

    @Test fun `values keep inner spaces and lose outer whitespace`() {
        val m = TelemetryBatch.parse("TB| 45 % |Not charging|x|END\n", paths)!!
        assertEquals("45 %", m[paths[0]])
        assertEquals("Not charging", m[paths[1]])
    }

    @Test fun `a reply with the wrong number of fields is rejected, never misaligned`() {
        assertNull(TelemetryBatch.parse("TB|1|2|END", paths))
        assertNull(TelemetryBatch.parse("TB|1|2|3|4|END", paths))
        // a value that itself contained the separator shifts the count, so it is rejected too
        assertNull(TelemetryBatch.parse("TB|1|a|b|3|END", paths))
    }

    @Test fun `a truncated, foreign or missing reply is rejected`() {
        assertNull(TelemetryBatch.parse(null, paths))
        assertNull(TelemetryBatch.parse("", paths))
        assertNull(TelemetryBatch.parse("TB|1|2|3", paths))
        assertNull(TelemetryBatch.parse("sh: can't open", paths))
        assertNull(TelemetryBatch.parse("XX|1|2|3|END", paths))
    }

    @Test fun `only the first line counts`() =
        assertEquals("3", TelemetryBatch.parse("TB|1|2|3|END\nnoise", paths)!![paths[2]])
}
