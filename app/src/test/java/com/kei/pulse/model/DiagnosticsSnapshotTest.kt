package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The snapshot is the durable log's whole-device record. These tests pin its two load-bearing
 * contracts: (1) COMPLETENESS — every declared field survives into [DiagnosticsSnapshot.serialize] (so
 * the log can't silently go stale when a field is added), and (2) the FORMAT INVARIANT — the line is
 * clean space-delimited `key=value` tokens (no field value smuggles a space or `", "` that would corrupt
 * the host analyzers' parsing).
 */
class DiagnosticsSnapshotTest {

    private fun sample() = DiagnosticsSnapshot(
        pkg = "app.gamenative", neutral = false, mode = "AutoTDP", autoOn = true,
        tgt = 60, fps = 59.5f, jank = 2, act = "HOLD", bn = "GPU", parked = false, walled = false,
        stalled = 0, caps = "0:35,6:70,-100:45", capRead = "0:1152/1152,6:1017/4320",
        cT = 50, gT = 48, drawW = 6.55f,
        cpuB = 13, cpuPk = 71, gpuB = 83, gpuMhz = 389, gcap = 443,
        fanMode = 6, fanManaged = true, fanCustom = true, fanDuty = 49,
        rrReq = 60, rrApplied = 60, dualPanel = false,
        combo = true, rgb = "Battery", screenOn = true, storeOk = true,
    )

    private fun propNames(s: DiagnosticsSnapshot): List<String> =
        s.toString().substringAfter('(').substringBeforeLast(')').split(", ").map { it.substringBefore('=') }

    @Test
    fun serializeIncludesEveryDeclaredField() {
        val snap = sample()
        val ser = snap.serialize()
        val names = propNames(snap)
        assertTrue("expected a comprehensive cross-subsystem snapshot", names.size >= 25)
        // Each declared field must appear as a `key=` in the serialized line — the anti-stale guarantee.
        names.forEach { key -> assertTrue("serialize() dropped field '$key'", ser.contains("$key=")) }
    }

    @Test
    fun serializeIsCleanSpaceDelimitedKeyValues() {
        // One space-delimited token per declared field, each a key=value. A field value containing a space
        // or `", "` would change the token count or produce a token with no `=` — both fail here.
        val snap = sample()
        val tokens = snap.serialize().split(" ")
        assertEquals(propNames(snap).size, tokens.size)
        tokens.forEach { assertTrue("token '$it' is not key=value", it.contains("=")) }
    }

    @Test
    fun serializeCollapsesSpacesInAValue_soASpaceyModeCannotCorruptTheLine() {
        // Regression for the space-containing tier labels ("AAA / Max", "Power Saving"): a value with spaces
        // must NOT inject junk tokens or split the line. serialize() collapses value-internal spaces to '_'.
        val snap = sample().copy(mode = "AAA / Max")
        val tokens = snap.serialize().split(" ")
        assertEquals(propNames(snap).size, tokens.size) // still exactly one token per field
        tokens.forEach { assertTrue("token '$it' is not key=value", it.contains("=")) }
        assertTrue("mode value should be space-collapsed", snap.serialize().contains("mode=AAA_/_Max"))
    }
}
