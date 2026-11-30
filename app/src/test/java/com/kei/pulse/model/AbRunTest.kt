package com.kei.pulse.model

import com.kei.pulse.model.AbRun.Arm.AUTO
import com.kei.pulse.model.AbRun.Arm.STOCK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B2 (2026-11-21): the in-app AutoTDP-vs-Stock A/B — the measuring stick every controller build is judged by.
 * Pins the ABBA order (so drift and heat soak hit both arms equally), the trigger-file grammar and its bounds, the
 * block clock, and the per-block summary taken from PULSE's own sensors (the host sampler is the real judge).
 */
class AbRunTest {

    private fun run(blocks: Int = 8, sec: Int = 90, cap: Boolean = true) =
        AbRun("com.game", 60, AbRun.Config(blocks, sec, cap), startedAtMs = 0)

    @Test fun `blocks alternate ABBA starting with AutoTDP`() {
        assertEquals(listOf(AUTO, STOCK, STOCK, AUTO, AUTO, STOCK, STOCK, AUTO), (0 until 8).map { AbRun.armFor(it) })
    }

    @Test fun `the trigger file is parsed and bounded`() {
        assertEquals(AbRun.Config(16, 90, true), AbRun.parseConfig("blocks=16 sec=90"))
        assertEquals(AbRun.Config(16, 90, true), AbRun.parseConfig(""))
        assertEquals(AbRun.Config(16, 90, true), AbRun.parseConfig(null))
        assertEquals(AbRun.Config(8, 120, false), AbRun.parseConfig("blocks=8\nsec=120\ncap=0\n"))
        // counts round up to whole ABBA quartets (so a run always ENDS on an AutoTDP block = the saved binding)
        assertEquals(4, AbRun.parseConfig("blocks=3").blocks)
        assertEquals(8, AbRun.parseConfig("blocks=6").blocks)
        assertEquals(64, AbRun.parseConfig("blocks=999").blocks)
        assertEquals(4, AbRun.parseConfig("blocks=0").blocks)
        (4..64 step 4).forEach { n -> assertEquals(AbRun.Arm.AUTO, AbRun.armFor(AbRun.parseConfig("blocks=$n").blocks - 1)) }
        assertEquals(30, AbRun.parseConfig("sec=5").blockSec)
        assertEquals(600, AbRun.parseConfig("sec=99999").blockSec)
        assertEquals(AbRun.Config(16, 90, true), AbRun.parseConfig("garbage=1 blocks=x"))
    }

    @Test fun `a dev write-set override is parsed, and anything unusable means none`() {
        assertEquals(setOf(0, 3), AbRun.parseMaxWrite("maxw=0,3\n"))
        assertEquals(setOf(0, 3), AbRun.parseMaxWrite("0, 3"))
        assertNull(AbRun.parseMaxWrite("maxw="))
        assertNull(AbRun.parseMaxWrite("maxw=perf"))
        assertNull(AbRun.parseMaxWrite(null))
    }

    @Test fun `a dev bias file is parsed, and anything unusable means no override`() {
        assertEquals(com.kei.pulse.model.AutoTdpBias.SMOOTH, AbRun.parseBiasFile("bias=SMOOTH\n"))
        assertEquals(com.kei.pulse.model.AutoTdpBias.BALANCED, AbRun.parseBiasFile(" balanced "))
        assertEquals(com.kei.pulse.model.AutoTdpBias.EFFICIENT, AbRun.parseBiasFile("bias=efficient"))
        assertNull(AbRun.parseBiasFile("bias="))
        assertNull(AbRun.parseBiasFile("bias=turbo"))
        assertNull(AbRun.parseBiasFile(null))
    }

    @Test fun `a dev bias override is parsed, and absent means the user's own`() {
        assertEquals(AutoTdpBias.SMOOTH, AbRun.parseConfig("blocks=8 bias=smooth").bias)
        assertEquals(null, AbRun.parseConfig("blocks=8").bias)
        assertEquals(null, AbRun.parseConfig("bias=turbo").bias)
    }

    @Test fun `the STOCK arm is vendor stock unless the trigger asks for the user's own state`() {
        // the baseline every AutoTDP claim is judged against: uncapped clocks + the vendor governor (2026-11-23 -
        // the user's Custom tier or a heat-captured snapshot made earlier "stock" arms run PULSE-like clocks)
        assertTrue(AbRun.parseConfig("blocks=8").vendorStock)
        assertTrue(AbRun.parseConfig("blocks=8 stock=vendor").vendorStock)
        assertFalse(AbRun.parseConfig("blocks=8 stock=ambient").vendorStock)
        assertTrue(AbRun.parseConfig("stock=garbage").vendorStock)
        assertEquals(AbRun.Config(16, 90, true, vendorStock = false), AbRun.parseConfig("stock=AMBIENT"))
    }

    @Test fun `the clock starts block 0 at once, advances on the block boundary and finishes after the last`() {
        val r = run(blocks = 4, sec = 60)
        assertTrue("block 0 is due at once", r.due(1_000))
        assertEquals(AbRun.Step.Start(0, AUTO), r.next(1_000))
        assertFalse(r.due(30_000))
        assertEquals(AbRun.Step.None, r.next(30_000))
        assertTrue(r.due(61_000))
        assertEquals(AbRun.Step.Start(1, STOCK), r.next(61_000))
        assertEquals(AbRun.Step.Start(2, STOCK), r.next(121_500))
        assertEquals(AbRun.Step.Start(3, AUTO), r.next(181_500))
        assertEquals(AbRun.Step.None, r.next(200_000))
        assertEquals(AbRun.Step.Finished, r.next(241_500))
        assertEquals(AbRun.Step.None, r.next(300_000)) // finished stays finished
        assertTrue(r.finished)
    }

    @Test fun `a late tick never skips a block`() {
        val r = run(blocks = 4, sec = 60)
        r.next(0)
        // the service was busy for 3 minutes: the next tick starts block 1, not block 3
        assertEquals(AbRun.Step.Start(1, STOCK), r.next(180_000))
    }

    @Test fun `the block summary skips the warm-up and counts each sample once`() {
        val r = run(blocks = 4, sec = 90)
        r.next(0)
        val warm = AbRun.Sample(fps = 40f, late = 30, held = false, drawW = 9f, tempC = 80)
        r.sample(5_000, warm) // inside the 15 s warm-up: ignored
        val good = AbRun.Sample(fps = 60f, late = 0, held = false, drawW = 5f, tempC = 60)
        for (t in 16_000L..75_000L step 1_000L) r.sample(t, if (t % 8_000L == 0L) good.copy(fps = 55f, late = 4) else good)
        r.sample(76_000, good.copy(held = true, fps = 10f, late = 50)) // a held reading: not a frame measurement
        val s = r.blockSummary()!!
        assertEquals(60, s.samples)
        assertEquals("8 of 60 polls below 58", 87, s.atTargetPct)
        assertEquals(60f, s.fpsP50, 0.01f)
        assertEquals(55f, s.fpsP10, 0.01f)
        // 8 polls x 4 late over ~60 s of covered time = 32/min
        assertEquals(32f, s.lateMin, 0.6f)
        assertEquals(5f, s.drawW, 0.01f)
        assertEquals(60, s.peakTempC)
        val line = s.serialize()
        assertTrue(line, line.startsWith("n=60 atTgt=87 fpsP50=60.0 fpsP10=55.0 lateMin="))
        assertFalse(line.contains(","))
    }

    @Test fun `a block with no usable sample summarizes as nothing`() {
        val r = run()
        r.next(0)
        r.sample(20_000, AbRun.Sample(fps = null, late = null, held = false, drawW = null, tempC = null))
        assertNull(r.blockSummary())
    }

    @Test fun `unknown draw and late stay unknown`() {
        val r = run()
        r.next(0)
        for (t in 16_000L..30_000L step 1_000L) r.sample(t, AbRun.Sample(60f, late = null, held = false, drawW = null, tempC = 50))
        val s = r.blockSummary()!!
        assertEquals(-1f, s.lateMin, 0f)
        assertEquals(-1f, s.drawW, 0f)
        assertTrue(s.serialize().contains("lateMin=-1.0 drawW=-1.00"))
    }
}
