package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Replays REAL captured `PulseSnap` series through the real [SelfDiagnostics] engine — the diagnostics
 * analog of the AutoTDP golden fixtures. Fixtures live in `src/test/resources/diag/` (provenance in each
 * file's `#` header):
 *
 *  - RED  `incident_strangle_odin3_20260715.log` — the work-bound-settle strangle (the unplayable
 *    session). MUST fire `playability-collapse` (+ `settle-stuck`; the latch was the cause).
 *  - GREEN `healthy_megabonk_odin3_20260716.log` — the reverted build's verified-good session, incl. the
 *    ~90s floored-caps warm-start climb (fps 39-57: rough but playable — must stay below the bar), the
 *    sleep/wake windows, and neutral launcher ticks. MUST emit nothing.
 *
 * CAVEAT for future fixture authors: the durable log's snap stream is emit-policy-gated (~3s + gap
 * suppression) while the engine ticks ~2s, so a fixture COMPRESSES the tick axis ~1.5x. A DENSITY
 * threshold rule (autotdp-oscillation: 6 flips per 20 ticks) can therefore overfire on replay even though
 * the live engine — the ground truth — was clean (measured on the 2026-07-16 GREEN capture: live log has
 * zero PulseDiag lines; the replay tips oscillation at exactly flips=6). So: ZERO-EVENT assertions
 * (no qualifying tick exists at all) are compression-proof and asserted for every rule; density rules are
 * excluded from GREEN and their acceptance is the LIVE log's own PulseDiag stream. A RED fixture must be
 * hand-checked to still cross its rule's window threshold (this one does: the terminal run is contiguous).
 *
 * The kv parser inverts [DiagnosticsSnapshot.serialize] and is pinned by the round-trip test, so a
 * snapshot schema change breaks THIS file loudly instead of silently mis-parsing fixtures.
 */
class DiagnosticsFixtureTest {

    /** The Odin 3 device context (single-panel; combo + custom fan present) — matches both captures. */
    private val odinCtx = DiagDeviceContext(dualPanel = false, comboEnabled = true, customFanCapable = true)

    private fun loadSnaps(resource: String): List<DiagnosticsSnapshot> {
        val text = javaClass.getResourceAsStream(resource)!!.bufferedReader().use { it.readText() }
        val snaps = text.lineSequence()
            .filter { " D PulseSnap: " in it }
            .map { parseSnap(it.substringAfter(" D PulseSnap: ").trim()) }
            .toList()
        assertTrue("fixture $resource must not be empty", snaps.isNotEmpty())
        return snaps
    }

    /** Inverts [DiagnosticsSnapshot.serialize]'s space-separated key=value payload. */
    private fun parseSnap(payload: String): DiagnosticsSnapshot {
        val kv = payload.split(' ').mapNotNull { tok ->
            val i = tok.indexOf('=')
            if (i <= 0) null else tok.substring(0, i) to tok.substring(i + 1)
        }.toMap()
        fun s(k: String) = kv.getValue(k)
        fun b(k: String) = kv.getValue(k).toBoolean()
        fun n(k: String) = kv.getValue(k).toInt()
        fun f(k: String) = kv.getValue(k).toFloat()
        return DiagnosticsSnapshot(
            pkg = s("pkg"), neutral = b("neutral"), mode = s("mode"), autoOn = b("autoOn"),
            tgt = n("tgt"), fps = f("fps"), jank = n("jank"), act = s("act"), bn = s("bn"),
            parked = b("parked"), walled = b("walled"), stalled = n("stalled"),
            caps = s("caps"), capRead = s("capRead"),
            cT = n("cT"), gT = n("gT"), drawW = f("drawW"),
            cpuB = n("cpuB"), cpuPk = n("cpuPk"), gpuB = n("gpuB"), gpuMhz = n("gpuMhz"), gcap = n("gcap"),
            fanMode = n("fanMode"), fanManaged = b("fanManaged"), fanCustom = b("fanCustom"),
            fanDuty = n("fanDuty"),
            rrReq = n("rrReq"), rrApplied = n("rrApplied"), dualPanel = b("dualPanel"),
            combo = b("combo"), rgb = s("rgb"), screenOn = b("screenOn"), storeOk = b("storeOk"),
        )
    }

    private fun replay(snaps: List<DiagnosticsSnapshot>): List<DiagEmit> {
        val engine = SelfDiagnostics(odinCtx)
        val emits = mutableListOf<DiagEmit>()
        snaps.forEachIndexed { i, snap -> emits += engine.tick(snap, i.toLong()) }
        return emits
    }

    @Test
    fun snapshotSerializeParseRoundTrip() {
        val original = DiagnosticsSnapshot(
            pkg = "app.gamenative", neutral = false, mode = "AutoTDP", autoOn = true,
            tgt = 60, fps = 25.5f, jank = 22, act = "HOLD", bn = "CPU", parked = false, walled = true,
            stalled = 0, caps = "0:40,6:55,-100:40", capRead = "0:38,6:100",
            cT = 43, gT = 40, drawW = 4.62f,
            cpuB = 18, cpuPk = 60, gpuB = 44, gpuMhz = 160, gcap = 443,
            fanMode = 6, fanManaged = true, fanCustom = true, fanDuty = 21,
            rrReq = -1, rrApplied = -1, dualPanel = false,
            combo = true, rgb = "BATTERY", screenOn = true, storeOk = true,
        )
        assertEquals("parser must invert serialize() exactly", original, parseSnap(original.serialize()))
    }

    @Test
    fun incidentStrangleFixtureFiresPlayabilityCollapseAndSettleStuck() {
        val emits = replay(loadSnaps("/diag/incident_strangle_odin3_20260715.log"))
        val fired = emits.filterNot { it.resolved }.map { it.rule }.toSet()
        assertTrue("the strangle MUST trip the playability floor", "playability-collapse" in fired)
        assertTrue("the deadlocked latch MUST read as stuck", "settle-stuck" in fired)
        // Cross-talk control: the incident also legitimately oscillated (the live session fired
        // autotdp-oscillation 8x) — but nothing OUTSIDE this set may fire on the replay.
        val allowed = setOf("playability-collapse", "settle-stuck", "autotdp-oscillation")
        assertTrue("unexpected rules fired: ${fired - allowed}", (fired - allowed).isEmpty())
        // The playability evidence must carry the withheld cap (the "strangled by our own caps" proof).
        val playability = emits.first { !it.resolved && it.rule == "playability-collapse" }
        assertTrue(playability.evidence.contains("minCap="))
        assertEquals(DiagSeverity.SAFETY, playability.severity)
    }

    @Test
    fun healthySessionFixtureEmitsNothing() {
        // The whole verified-good session — warm-start climb, sleep/wake, neutral ticks, two game entries —
        // the false-positive acceptance gate. autotdp-oscillation is excluded per the class KDoc (a known
        // replay compression artifact — the LIVE log's own PulseDiag stream, which is clean, is its ground
        // truth); every other rule, including all three new ones, must be dead silent.
        val emits = replay(loadSnaps("/diag/healthy_megabonk_odin3_20260716.log"))
            .filterNot { it.rule == "autotdp-oscillation" }
        assertEquals("healthy session must be silent, got: $emits", emptyList<DiagEmit>(), emits)
    }
}
