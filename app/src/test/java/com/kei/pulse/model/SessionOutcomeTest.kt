package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the [SessionOutcome] record contract (space-free one-line serialize, Locale-safe floats, field
 * count) and the [SessionOutcome.Accumulator] math: rendering-only fps denominators, discharging-only
 * draw percentiles, cap-move counting (the convergence signal), TRIM↔RAISE flip counting, and the
 * min-ticks emit gate.
 */
class SessionOutcomeTest {

    private fun acc(bias: AutoTdpBias = AutoTdpBias.EFFICIENT, tgt: Int = 60) =
        SessionOutcome.Accumulator("app.gamenative", bias, tgt)

    private fun SessionOutcome.Accumulator.simpleTick(
        fps: Float? = 60f,
        jank: Int? = 0,
        drawW: Float? = 6f,
        action: String = "HOLD",
        caps: Map<Int, Int> = mapOf(0 to 50, -100 to 60),
        parked: Boolean = false,
        settle: Boolean = false,
        capped: Boolean = false,
    ) = tick(fps, jank, drawW, 50, 48, action, caps, parked, settle, capped)

    @Test
    fun serializesAsSpaceFreeKeyValueTokens() {
        val a = acc()
        repeat(SessionOutcome.MIN_EMIT_TICKS) { a.simpleTick() }
        val line = a.build()!!.serialize()
        val tokens = line.split(" ")
        assertEquals("every field serialized", SessionOutcome.FIELD_COUNT, tokens.size)
        tokens.forEach { t ->
            assertTrue("token '$t' is key=value", Regex("""[A-Za-z0-9]+=[^\s=]+""").matches(t))
        }
        assertTrue("US-locale decimal point, never a comma", "," !in line)
        assertTrue(line.startsWith("pkg=app.gamenative bias=EFFICIENT tgt=60 ticks=10"))
    }

    @Test
    fun tooShortASegmentEmitsNothing() {
        val a = acc()
        repeat(SessionOutcome.MIN_EMIT_TICKS - 1) { a.simpleTick() }
        assertNull("a blip is not a sample", a.build())
    }

    @Test
    fun atTargetUsesRenderingTicksOnlyAndDrawUsesDischargingOnly() {
        val a = acc()
        // 5 rendering on-target ticks, 5 rendering below-target, 10 not-rendering (fps null) ticks;
        // draw present on only 4 ticks (charging elsewhere).
        repeat(5) { a.simpleTick(fps = 60f, drawW = 4f) }
        repeat(5) { a.simpleTick(fps = 40f, drawW = null) }
        repeat(10) { a.simpleTick(fps = null, drawW = null) }
        a.simpleTick(fps = 60f, drawW = 8f) // one more rendering+discharging tick
        val o = a.build()!!
        assertEquals("denominator = 11 rendering ticks, 6 at target", 55, o.atTargetPct)
        assertEquals("draw p50 over the 6 discharging samples [4,4,4,4,4,8]", 4f, o.drawP50W, 0.01f)
        assertEquals(21, o.ticks)
    }

    @Test
    fun neverRenderedAndNeverDischargedUseSentinels() {
        val a = acc()
        repeat(SessionOutcome.MIN_EMIT_TICKS) { a.simpleTick(fps = null, jank = null, drawW = null) }
        val o = a.build()!!
        assertEquals(-1f, o.fpsP50, 0f)
        assertEquals(-1, o.atTargetPct)
        assertEquals(-1f, o.jankMean, 0f)
        assertEquals(-1f, o.drawP50W, 0f)
        assertEquals(-1f, o.drawP90W, 0f)
    }

    @Test
    fun capMovesCountsChangedTicksNotChangedPolicies() {
        val a = acc()
        val c1 = mapOf(0 to 50, -100 to 60)
        val c2 = mapOf(0 to 45, -100 to 55) // two policies moved in ONE tick = one move
        a.simpleTick(caps = c1)
        a.simpleTick(caps = c1) // unchanged
        a.simpleTick(caps = c2) // move 1
        a.simpleTick(caps = c2) // unchanged
        a.simpleTick(caps = c1) // move 2
        repeat(SessionOutcome.MIN_EMIT_TICKS) { a.simpleTick(caps = c1) }
        assertEquals(2, a.build()!!.capMoves)
    }

    @Test
    fun flipsCountAdjacentTrimRaiseAlternationsAcrossHoldGaps() {
        val a = acc()
        listOf("TRIM", "HOLD", "RAISE", "RAISE", "TRIM", "HOLD", "HOLD", "TRIM", "RAISE").forEach {
            a.simpleTick(action = it)
        }
        repeat(SessionOutcome.MIN_EMIT_TICKS) { a.simpleTick(action = "HOLD") }
        // TRIM→RAISE (flip 1), RAISE→TRIM (flip 2), TRIM→TRIM (no), TRIM→RAISE (flip 3)
        assertEquals(3, a.build()!!.trimRaiseFlips)
    }

    @Test
    fun percentileIsNearestRank() {
        assertEquals(-1f, SessionOutcome.percentile(emptyList(), 0.5f), 0f)
        assertEquals(3f, SessionOutcome.percentile(listOf(5f, 1f, 3f, 2f, 4f), 0.50f), 0f)
        assertEquals(5f, SessionOutcome.percentile(listOf(5f, 1f, 3f, 2f, 4f), 0.90f), 0f)
    }

    @Test
    fun fpsTailPercentileExposesACollapseTheMedianHides() {
        // The 07-15 strangle shape: most of the session healthy, the tail collapsed — fpsP50 read 56
        // while the game ran 19-31. The p10 is the honest playability number.
        val a = acc()
        repeat(18) { a.simpleTick(fps = 60f) }
        listOf(31f, 27f, 21f, 19f, 20f).forEach { a.simpleTick(fps = it) }
        val o = a.build()!!
        assertEquals("median hides the collapse", 60f, o.fpsP50, 0.01f)
        // nearest-rank p10 of 23 samples → index round(22*0.1)=2 → the 3rd-worst frame rate.
        assertEquals("the tail exposes it", 21f, o.fpsP10, 0.01f)
    }

    @Test
    fun parkFlipsCountTransitionsNotParkedTicks() {
        val a = acc()
        // park cycle: 5 active, 4 parked, 3 active, 2 parked = 3 transitions; 6 parked ticks total.
        repeat(5) { a.simpleTick(parked = false) }
        repeat(4) { a.simpleTick(parked = true) }
        repeat(3) { a.simpleTick(parked = false) }
        repeat(2) { a.simpleTick(parked = true) }
        val o = a.build()!!
        assertEquals(3, o.parkFlips)
        assertEquals("6 of 14 ticks parked", 43, o.parkedPct)
    }

    @Test
    fun jankSplitsByParkStateAndCombinedMeanIsUnchanged() {
        val a = acc()
        repeat(5) { a.simpleTick(jank = 2, parked = true) }   // parked mean 2
        repeat(5) { a.simpleTick(jank = 6, parked = false) }  // active mean 6
        val o = a.build()!!
        assertEquals(2f, o.jankParkedMean, 0.01f)
        assertEquals(6f, o.jankActiveMean, 0.01f)
        assertEquals("combined mean = same math as before the split", 4f, o.jankMean, 0.01f)
    }

    @Test
    fun jankSplitSentinelWhenAClassHasNoRenderingTicks() {
        val a = acc()
        repeat(SessionOutcome.MIN_EMIT_TICKS) { a.simpleTick(jank = 3, parked = false) }
        val o = a.build()!!
        assertEquals("never parked → no parked-jank sample", -1f, o.jankParkedMean, 0f)
        assertEquals(3f, o.jankActiveMean, 0.01f)
    }

    @Test
    fun serializedRecordRoundTripsThroughAKvParser() {
        // Pins the host contract: every consumer (diagnose.py, the pulse-loop ledger) reads key=value
        // tokens — all keys unique, all values readable, and the new fields land at the END so a
        // 15-field-era parser keeps working on new records.
        val a = acc()
        repeat(6) { a.simpleTick(fps = 60f, jank = 1, parked = false) }
        repeat(6) { a.simpleTick(fps = 30f, jank = 8, parked = true) }
        val line = a.build()!!.serialize()
        val kv = line.split(" ").associate { it.substringBefore("=") to it.substringAfter("=") }
        assertEquals("all keys unique", SessionOutcome.FIELD_COUNT, kv.size)
        listOf(
            "pkg", "bias", "tgt", "ticks", "fpsP50", "atTgt", "jank", "drawP50", "drawP90", "peakT",
            "capMoves", "flips", "parked", "stl", "capped", "fpsP10", "parkFlips", "jankPark", "jankAct", "lateMin",
        ).forEach { k -> assertTrue("key $k present", k in kv) }
        assertEquals("30.0", kv["fpsP10"])
        assertEquals("1", kv["parkFlips"])
        assertEquals("8.0", kv["jankPark"])
        assertEquals("1.0", kv["jankAct"])
        assertTrue("legacy prefix preserved (append-only)", line.indexOf("fpsP10=") > line.indexOf("capped="))
    }

    @Test
    fun accumulatorKeyMatchGuardsSegmentation() {
        val a = acc(AutoTdpBias.EFFICIENT, 60)
        assertTrue(a.matches(AutoTdpBias.EFFICIENT, 60))
        assertTrue(!a.matches(AutoTdpBias.SMOOTH, 60))
        assertTrue(!a.matches(AutoTdpBias.EFFICIENT, 30))
    }

    @Test
    fun lateFramesPerMinuteCountOnlyTicksWhereTheSensorKnew() {
        // B1: the controller tick carries late frames per 2 s window; the record states them per minute (x30) over
        // the ticks that had a known count, and -1 when the sensor never knew (an older build, no target).
        val a = acc()
        repeat(5) { a.tick(60f, 0, 6f, 50, 48, "HOLD", mapOf(0 to 50), false, false, false, late = 2) }
        repeat(5) { a.tick(60f, 0, 6f, 50, 48, "HOLD", mapOf(0 to 50), false, false, false, late = null) }
        val o = a.build()!!
        assertEquals(60f, o.lateMin, 0.01f)
        assertTrue("appended at the end", o.serialize().endsWith(" lateMin=60.0"))
        val b = acc()
        repeat(SessionOutcome.MIN_EMIT_TICKS) { b.simpleTick() }
        assertEquals(-1f, b.build()!!.lateMin, 0f)
    }
}
