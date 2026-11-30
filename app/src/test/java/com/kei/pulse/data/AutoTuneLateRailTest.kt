package com.kei.pulse.data

import com.kei.pulse.data.AutoTuneController.Action
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B4 — the LATE_FRAME rail (2026-11-21 plan), on the Odin's layout (main cluster 0 written, prime 6 unwritten).
 *
 * The cliff-edge mechanism it fixes: a 60 fps frame that misses its vsync on a 120 Hz panel presents at 25 ms. The
 * average still reads ~59-60 (on target), jank needs >= 33 ms, the tail gates sat above 25 ms — so the 1.20 controller
 * kept trimming straight through the stutter it was causing. The rail judges lateness RELATIVE to the game's own
 * (established over the first windows): the harvest is paced and each trim judged on the next two windows (undone,
 * plus the bias's margin, when its late count is improbable for the game), lateness well above the reference is probed
 * with a raise that is kept only if it helps, and no domain is harvested into the bias's busy headroom. Safety rails keep
 * priority; with the rail OFF, or the sensor unknown, nothing changes. Closed-loop behaviour: [ClosedLoopSimTest].
 */
class AutoTuneLateRailTest {

    private val main = cpu(0, 3_532_800, (0..5).toList())
    private val prime = cpu(6, 4_320_000, listOf(6, 7))
    private val gpu = gpu()
    private val policies = listOf(main, prime, gpu)

    private val both = setOf(ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME)

    private fun controller(rails: Set<ControllerRail> = both, bias: AutoTdpBias = AutoTdpBias.EFFICIENT) =
        AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> })
            .apply {
                targetFps = 60
                this.bias = bias
                this.rails = rails
                unwrittenCpuIds = setOf(prime.id)
            }

    private fun AutoTuneController.feed(
        fps: Float,
        late: Int?,
        jank: Int = 0,
        drawW: Float? = null,
        temp: Int = 50,
        cpuBusy: Int? = 30,
        gpuBusy: Int? = 45,
        cpuCorePeak: Int? = 40,
        peaks: Map<Int, Int>? = null,
    ) = step(policies, fps, jank, drawW, temp, temp, cpuBusy, gpuBusy, 20, cpuCorePeak, null, false, late, clusterPeaks = peaks)

    /** The game's own lateness is learned over the opening windows before the rail judges anything. */
    private fun AutoTuneController.reference(fps: Float = 60f, drawW: Float? = null) =
        repeat(REF_WINDOWS) { feed(fps, late = 0, drawW = drawW) }

    private val margin = { b: AutoTdpBias -> AutoTuneController().gateParamsFor(b).lateMarginSteps }

    @Test fun `one rough window is a hitch, not a stutter - no lockout, no floor`() {
        // Field 2 (Portal, Queen's Domain): one 2 s load hitch (40 fps, jank ~20) kept the jank EMA "rough" for 3 ticks,
        // entered the lockout, raised the main cluster 65 -> 85 % with frames already clean, and pinned 85 % as the floor
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 65, gpu.id to 100))
        c.reference()
        val whys = mutableListOf<String>()
        c.feed(40f, late = 34, jank = 20); whys += c.lastWhy
        repeat(8) { c.feed(60f, late = 0, jank = 0); whys += c.lastWhy }
        assertFalse(whys.toString(), "lockout" in whys)
        assertTrue("no raise storm for one hitch (${c.capFor(main.id)})", c.capFor(main.id) <= 70)
        assertTrue("no floor learned from it (${c.kneeState()?.floors})", (c.kneeState()?.floors?.get(main.id) ?: 0) <= 70)
    }

    @Test fun `a sustained stutter still locks out, and its release pins no floor under the late rail`() {
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 65, gpu.id to 100))
        c.reference()
        val whys = mutableListOf<String>()
        repeat(4) { c.feed(50f, late = 20, jank = 8); whys += c.lastWhy }
        assertTrue(whys.toString(), "lockout" in whys)
        val raised = c.capFor(main.id)
        repeat(10) { c.feed(60f, late = 0, jank = 0) }
        assertTrue("it recovered by raising ($raised)", raised > 65)
        assertTrue("the recovery level is not a knee (${c.kneeState()?.floors})", (c.kneeState()?.floors?.get(main.id) ?: 0) < raised)
    }

    @Test fun `no harvest until the game's own lateness is known`() {
        val c = controller()
        val opening = (0 until REF_WINDOWS).map { c.feed(60f, late = 0).action }
        assertFalse(opening.toString(), opening.contains(Action.TRIM))
    }

    @Test fun `within budget the harvest runs, paced one judged trim at a time`() {
        val c = controller()
        c.reference()
        val actions = (0 until 12).map { c.feed(60f, late = 0).action }
        assertTrue(actions.toString(), actions.count { it == Action.TRIM } >= 3)
        // never two harvest trims in a row: each one is judged on the next two windows first
        actions.zipWithNext().forEach { (a, b) -> assertFalse(actions.toString(), a == Action.TRIM && b == Action.TRIM) }
    }

    @Test fun `lateness over the reference stops every harvest trim until raises prove it clock-proof`() {
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 70))
        c.reference()
        val whys = (0 until 40).map { c.feed(60f, late = 4); c.lastWhy }
        // no harvest trim while the rail is still finding out whether clocks fix it…
        val accepted = whys.indexOfLast { it == "late-handback" }
        assertTrue(whys.toString(), accepted > 0)
        assertFalse(whys.toString(), whys.take(accepted).contains("harvest"))
        // …and once every writable domain's raise proved useless, it is the game's own lateness: harvesting resumes
        assertTrue(whys.toString(), whys.drop(accepted).contains("harvest"))
    }

    @Test fun `a trim that makes frames late is undone and the knee plus the margin becomes the floor`() {
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 60, gpu.id to 100))
        c.reference()
        assertEquals(Action.TRIM, c.feed(60f, late = 0).action)
        assertEquals(55, c.capFor(main.id))
        // the trim cost frames: the very next window is improbably late for this game
        assertEquals(Action.RAISE, c.feed(60f, late = 5).action)
        assertEquals("late-undo", c.lastWhy)
        val floor = 60 + 5 * margin(AutoTdpBias.EFFICIENT)
        assertEquals("back to the knee plus EFFICIENT's margin", floor, c.capFor(main.id))
        // once lateness clears the harvest moves on (the GPU) but never takes cluster 0 under that floor
        repeat(20) { c.feed(60f, late = 0) }
        assertTrue("cluster 0 stays at its floor (${c.capFor(main.id)})", c.capFor(main.id) >= floor)
        assertTrue("the harvest continued on the GPU", c.capFor(gpu.id) < 100)
    }

    @Test fun `late frames while the trimmed cluster sat idle are the content's - no undo, no floor`() {
        // Coffee Talk Tokyo on the Portal: a clean game, a main trim, then a scene-change hitch carried by the prime
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 60, gpu.id to 100))
        c.reference()
        assertEquals(Action.TRIM, c.feed(60f, late = 0, peaks = mapOf(main.id to 45, prime.id to 20)).action)
        val afterTrim = c.capFor(main.id)
        c.feed(58f, late = 1, peaks = mapOf(main.id to 49, prime.id to 30))
        c.feed(32f, late = 3, peaks = mapOf(main.id to 35, prime.id to 78))
        c.feed(60f, late = 3, peaks = mapOf(main.id to 43, prime.id to 8))
        assertTrue("not blamed on the trim (${c.lastWhy})", c.lastWhy != "late-undo")
        assertTrue("no floor at the knee (${c.capFor(main.id)})", c.capFor(main.id) <= afterTrim + 5)
        // once frames are clean again the harvest goes on below where the hitch happened
        repeat(30) { c.feed(60f, late = 0, peaks = mapOf(main.id to 45, prime.id to 20)) }
        assertTrue("the harvest carried on (${c.capFor(main.id)})", c.capFor(main.id) < afterTrim)
    }

    @Test fun `a low load alone is no alibi - with nothing else hot the trim is blamed`() {
        // Thor, Coffee Talk with the perf cluster written: late frames after a trim, the trimmed cluster 36-48 % busy and the
        // never-written prime idle — a light game's bursts hide in a 2 s average
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 60, gpu.id to 100))
        c.reference()
        assertEquals(Action.TRIM, c.feed(60f, late = 0, peaks = mapOf(main.id to 40, prime.id to 5)).action)
        val whys = listOf(
            mapOf(main.id to 36, prime.id to 2) to 2,
            mapOf(main.id to 48, prime.id to 5) to 3,
        ).map { (peaks, late) -> c.feed(59f, late = late, peaks = peaks); c.lastWhy }
        assertTrue("the trim is blamed ($whys)", "late-undo" in whys)
        assertTrue("never cleared as the content's ($whys)", "late-not-trim" !in whys)
    }

    @Test fun `the same late frames with the trimmed cluster working are still the trim's`() {
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 60, gpu.id to 100))
        c.reference()
        assertEquals(Action.TRIM, c.feed(60f, late = 0, peaks = mapOf(main.id to 50, prime.id to 20)).action)
        c.feed(58f, late = 5, peaks = mapOf(main.id to 72, prime.id to 20))
        assertEquals("late-undo", c.lastWhy)
        assertEquals(60 + 5 * margin(AutoTdpBias.EFFICIENT), c.capFor(main.id))
    }

    @Test fun `one noisy window is not blamed on a trim`() {
        // a game that already shows ~1 late per window: 2 more after a trim is within its own noise
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 60, gpu.id to 100))
        repeat(REF_WINDOWS) { c.feed(60f, late = 1) }
        assertEquals(Action.TRIM, c.feed(60f, late = 1).action)
        val afterTrim = c.capFor(main.id)
        c.feed(60f, late = 3)
        assertTrue("not undone (${c.lastWhy})", c.lastWhy != "late-undo")
        assertEquals(afterTrim, c.capFor(main.id))
    }

    @Test fun `a bigger bias margin keeps more headroom above the same knee`() {
        fun floorAfterUndo(bias: AutoTdpBias): Int {
            val c = controller(bias = bias)
            c.warmStart(policies, mapOf(main.id to 60, gpu.id to 100))
            c.reference()
            c.feed(60f, late = 0) // trims cluster 0 to 55
            c.feed(60f, late = 5) // undone
            return c.capFor(main.id)
        }
        val e = floorAfterUndo(AutoTdpBias.EFFICIENT)
        val b = floorAfterUndo(AutoTdpBias.BALANCED)
        val s = floorAfterUndo(AutoTdpBias.SMOOTH)
        assertTrue("E $e <= B $b <= S $s", e <= b && b <= s && e < s)
    }

    @Test fun `no domain is harvested into the bias's busy headroom, and a far-over one is raised ahead`() {
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 70))
        c.reference()
        // the hot core sits over EFFICIENT's headroom line: the main cluster is not trimmed (the GPU may be)
        repeat(10) { c.feed(60f, late = 0, cpuCorePeak = 65) }
        assertEquals(70, c.capFor(main.id))
        // far over it (a rising wave): raised before any frame is late
        assertEquals(Action.RAISE, c.feed(60f, late = 0, cpuCorePeak = 85).action)
        assertEquals("headroom-raise", c.lastWhy)
        assertEquals(75, c.capFor(main.id))
    }

    @Test fun `lateness a raise fixes is chased on the main cluster, never the prime`() {
        // a responsive game: frames are late whenever cluster 0 is under 60 %
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 45, gpu.id to 100))
        c.reference(fps = 59f)
        repeat(30) { c.feed(59f, late = if (c.capFor(main.id) < 60) 6 else 0) }
        assertTrue("climbed out of the lateness (${c.capFor(main.id)})", c.capFor(main.id) >= 60)
        assertEquals(AutoTuneController.CPU_MIN_PERCENT, c.capFor(prime.id))
    }

    @Test fun `lateness no clock fixes is probed, handed back, then accepted as the game's own`() {
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 60, gpu.id to 70))
        c.reference(fps = 59f)
        val whys = (0 until 40).map { c.feed(59f, late = 6); c.lastWhy }
        assertTrue(whys.toString(), "late-raise" in whys && "late-handback" in whys)
        // after every writable domain proved useless the controller stops raising (no stock-clock creep)
        assertFalse("no raise storm at the end: ${whys.takeLast(10)}", whys.takeLast(10).contains("late-raise"))
        assertTrue("nothing was raised for nothing (${c.caps})", c.capFor(main.id) <= 65 && c.capFor(gpu.id) <= 75)
    }

    @Test fun `a lateness raise is judged before the next`() {
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 45, gpu.id to 80))
        c.reference(fps = 59f)
        val actions = (0 until 12).map { c.feed(59f, late = 6).action }
        actions.zipWithNext().forEach { (a, b) -> assertFalse(actions.toString(), a == Action.RAISE && b == Action.RAISE) }
    }

    @Test fun `the safety rails still win`() {
        // over the thermal ceiling the ceiling trims even with late frames over budget
        val hot = controller()
        hot.warmStart(policies, mapOf(main.id to 80, gpu.id to 80))
        hot.reference()
        assertEquals(Action.TRIM, hot.feed(60f, late = 6, temp = 83).action)
        assertEquals("ceiling", hot.lastWhy)
        // over the power ceiling while CHASING (below the target band) the power rail trims
        val watt = controller()
        watt.warmStart(policies, mapOf(main.id to 80, gpu.id to 80))
        watt.feed(50f, late = 6, drawW = 13f)
        assertEquals(Action.TRIM, watt.feed(50f, late = 6, drawW = 13f).action)
        assertEquals("power", watt.lastWhy)
    }

    @Test fun `at the target the power envelope never takes frames`() {
        // Field 2 (Portal, Queen's Domain): the power was in the never-capped prime pair; trimming the main cluster and the
        // GPU for the 11 W envelope every tick at 60 fps cost 28 pt at target and 100 late/min, and saved nothing.
        val watt = controller()
        watt.warmStart(policies, mapOf(main.id to 80, gpu.id to 80))
        val whys = (0 until 10).map { watt.feed(60f, late = 0, drawW = 13f); watt.lastWhy }
        assertFalse(whys.toString(), "power" in whys)
    }

    @Test fun `near the power ceiling a lateness raise still happens at the target`() {
        // Field 2: the late rail runs at the target, where frames outrank the watt envelope (the thermal ceilings keep heat)
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 45, gpu.id to 80))
        c.reference(fps = 59f, drawW = 10.8f)
        val actions = (0 until 10).map { c.feed(59f, late = 6, drawW = 10.8f).action }
        assertTrue(actions.toString(), actions.contains(Action.RAISE))
    }

    @Test fun `the rail stands down far below target`() {
        // 40 fps at a 60 target is not a late-frame problem — the below-target probe logic owns it, as today
        val railed = controller()
        val legacy = controller(rails = setOf(ControllerRail.RAISE_WRITTEN_ONLY))
        railed.warmStart(policies, mapOf(main.id to 50, gpu.id to 60))
        legacy.warmStart(policies, mapOf(main.id to 50, gpu.id to 60))
        val a = (0 until 20).map { railed.feed(40f, late = 30).action to railed.caps }
        val b = (0 until 20).map { legacy.feed(40f, late = 30).action to legacy.caps }
        assertEquals(b, a)
    }

    @Test fun `unknown lateness behaves exactly like today`() {
        val railed = controller()
        val legacy = controller(rails = setOf(ControllerRail.RAISE_WRITTEN_ONLY))
        val fpsSeq = listOf(60f, 62f, 59f, 55f, 61f, 60f, 48f, 60f, 63f, 60f, 57f, 60f) + List(30) { 60f }
        val a = fpsSeq.map { railed.feed(it, late = null).action to railed.caps }
        val b = fpsSeq.map { legacy.feed(it, late = null).action to legacy.caps }
        assertEquals(b, a)
    }

    @Test fun `with the rail off late frames change nothing`() {
        val off = controller(rails = setOf(ControllerRail.RAISE_WRITTEN_ONLY))
        val blind = controller(rails = setOf(ControllerRail.RAISE_WRITTEN_ONLY))
        val a = (0 until 30).map { off.feed(60f, late = 8).action to off.caps }
        val b = (0 until 30).map { blind.feed(60f, late = null).action to blind.caps }
        assertEquals(b, a)
    }

    @Test fun `the regret threshold is a Poisson tail`() {
        val c = AutoTuneController()
        // P(X >= n | lambda) <= 1 %: a clean game (0.3 floor) blames a trim for 3 late, a game with ~2.6 for 8
        assertEquals(3, c.poissonUpperForTest(0.3f, 0.01))
        assertEquals(8, c.poissonUpperForTest(2.6f, 0.01))
        assertTrue(c.poissonUpperForTest(10f, 0.01) in 18..19)
    }

    @Test fun `a prime running the game thread is never parked under the late rail`() {
        // Field 2: Queen's Domain's prime sat at 51-68 % (its game thread); each park dropped a window to 35-49 fps
        fun parks(primePeak: Int): Boolean {
            val c = AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> })
                .apply { targetFps = 60; rails = both; unwrittenCpuIds = setOf(prime.id); aggressivePark = true }
            repeat(40) { c.step(policies, 60f, 0, null, 50, 50, 20, 40, primePeak, 50, null, false, 0) }
            return c.isPrimeParked
        }
        assertFalse("a busy prime stays online", parks(primePeak = 55))
        assertTrue("an idle prime still parks (Megabonk's best state)", parks(primePeak = 15))
    }

    @Test fun `no park starts while frames are late`() {
        val parked = mutableListOf<Boolean>()
        val c = AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, on -> parked += !on })
            .apply { targetFps = 60; rails = both; unwrittenCpuIds = setOf(prime.id); aggressivePark = true }
        c.reference()
        repeat(15) { c.feed(60f, late = 4) }
        assertFalse("no park while lateness is over budget", c.isPrimeParked)
        // with clean frames it parks as before (the pinned prime is at its floor)
        repeat(25) { c.feed(60f, late = 0) }
        assertTrue(c.isPrimeParked)
    }

    @Test fun `a busy prime core neither blocks nor drives the main cluster`() {
        // review fix: the headroom judged every CPU domain by the busiest core of ALL clusters, so a render thread on
        // the (pinned, never-written) prime held the main cluster up and headroom-raised it toward 100 %
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        c.reference()
        val actions = (0 until 20).map {
            c.step(policies, 60f, 0, null, 50, 50, 30, 45, 85, 85, null, false, 0,
                clusterPeaks = mapOf(main.id to 30, prime.id to 85)).action to c.lastWhy
        }
        assertFalse(actions.toString(), actions.any { it.second == "headroom-raise" })
        assertTrue("the main cluster was not pushed up for the prime's load (${c.capFor(main.id)})", c.capFor(main.id) <= 70)
        // its OWN cores busy is what holds it
        val d = controller()
        d.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        d.reference()
        // its OWN cores far over the line DO raise it ahead of lateness
        val r = d.step(policies, 60f, 0, null, 50, 50, 30, 45, 20, 50, null, false, 0, clusterPeaks = mapOf(main.id to 80, prime.id to 20))
        assertEquals(Action.RAISE, r.action)
        assertEquals("headroom-raise", d.lastWhy)
        assertEquals(75, d.capFor(main.id))
    }

    @Test fun `a hot prime does not make the main cluster the bottleneck`() {
        // Odin, Queen's Domain: the game thread on the never-written prime at 66-77 % labelled the frame CPU-bound, and the
        // label shielded the main cluster (own cores ~50 %) from every harvest — held at 70 % with 0 trims
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        c.reference()
        repeat(20) {
            c.step(policies, 60f, 0, null, 50, 50, 30, 60, 75, 75, null, false, 0,
                clusterPeaks = mapOf(main.id to 50, prime.id to 75), clockFrac = mapOf(main.id to 1f, gpu.id to 0.5f))
        }
        assertTrue("the main cluster is harvested (${c.capFor(main.id)})", c.capFor(main.id) < 70)
        // its OWN cores hot: it IS the bottleneck and stays protected
        val d = controller()
        d.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        d.reference()
        repeat(20) {
            d.step(policies, 60f, 0, null, 50, 50, 30, 60, 20, 75, null, false, 0,
                clusterPeaks = mapOf(main.id to 75, prime.id to 20), clockFrac = mapOf(main.id to 1f, gpu.id to 0.5f))
        }
        assertTrue("its own hot cores keep it (${d.capFor(main.id)})", d.capFor(main.id) >= 70)
    }

    @Test fun `a governor-regulated busy GPU below its cap is not saturated`() {
        // Field 1 (Portal, Megabonk): the GPU's devfreq governor holds it ~75 % busy at 443-525 MHz under an 1100 MHz
        // cap; the headroom line read that as "no headroom" and raised the GPU cap 50 -> 100 % for nothing. Busy % only
        // means saturation when the domain's clock is AT its cap.
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 50, gpu.id to 70))
        c.reference()
        val underCap = mapOf(main.id to 1.0f, gpu.id to 0.6f)
        val whys = (0 until 20).map {
            c.step(policies, 60f, 0, null, 50, 50, 30, 76, 20, 40, null, false, 0,
                clusterPeaks = mapOf(main.id to 40), clockFrac = underCap)
            c.lastWhy
        }
        assertFalse(whys.toString(), "headroom-raise" in whys)
        // Field 2: and not harvested either — devfreq already runs it under the cap, so a lower cap saves nothing until it
        // reaches the clock, where it only takes the headroom the governor keeps for spikes
        assertEquals("neither raised nor harvested (${c.capFor(gpu.id)})", 70, c.capFor(gpu.id))
        // the same busy WITH the clock pinned at the cap is real saturation: held, and raised when far over
        val d = controller()
        d.warmStart(policies, mapOf(main.id to 50, gpu.id to 70))
        d.reference()
        val atCap = mapOf(main.id to 1.0f, gpu.id to 1.0f)
        repeat(4) { d.step(policies, 60f, 0, null, 50, 50, 30, 70, 20, 40, null, false, 0, clusterPeaks = mapOf(main.id to 40), clockFrac = atCap) }
        assertEquals("70 % of the cap's capacity in use: not harvested, not raised", 70, d.capFor(gpu.id))
        d.step(policies, 60f, 0, null, 50, 50, 30, 85, 20, 40, null, false, 0, clusterPeaks = mapOf(main.id to 40), clockFrac = atCap)
        assertEquals("85 % of it: raised ahead of lateness", "headroom-raise", d.lastWhy)
    }

    @Test fun `a re-pace burst above the target is not regret`() {
        // Field 1: right after the cap was sent the game ran 89-103 fps; a harvest trim, then fps back at the 60 cap, read
        // as a 35 % "drop" — the regret rail undid the trim and learned the main cluster's floor at 95 % for the session.
        // A drop to the target is not a cost; under the late rail regret is judged against min(fps before, target).
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 95, gpu.id to 100))
        repeat(REF_WINDOWS) { c.feed(95f, late = 0) }
        assertEquals(Action.TRIM, c.feed(95f, late = 0).action)
        repeat(3) { c.feed(60f, late = 0) }
        assertFalse("not undone (${c.lastWhy})", c.lastWhy == "regret-undo")
        assertTrue(c.capFor(main.id) < 95)
        // the 1.20 controller (rail off) keeps its old behaviour
        val legacy = controller(rails = setOf(ControllerRail.RAISE_WRITTEN_ONLY))
        legacy.warmStart(policies, mapOf(main.id to 95, gpu.id to 100))
        repeat(2) { legacy.feed(95f, late = null) }
        val whys = (0 until 3).map { legacy.feed(60f, late = null); legacy.lastWhy }
        assertTrue(whys.toString(), "regret-undo" in whys)
    }

    private companion object {
        const val REF_WINDOWS = 5
    }

    private fun cpu(id: Int, maxKHz: Int, cores: List<Int>) = CpuPolicyInfo(
        id = id,
        policyPath = "/sys/devices/system/cpu/cpufreq/policy$id",
        scalingMaxPath = "/sys/devices/system/cpu/cpufreq/policy$id/scaling_max_freq",
        currentMaxFreq = maxKHz,
        selectableMaxFreq = maxKHz,
        observedMaxFreq = maxKHz,
        minFreq = 300_000,
        supportedFrequencies = listOf(300_000, maxKHz),
        cpuIds = cores,
    )

    private fun gpu() = CpuPolicyInfo(
        id = CpuPolicyInfo.GPU_POLICY_ID,
        policyPath = "/sys/class/kgsl/kgsl-3d0",
        scalingMaxPath = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel",
        currentMaxFreq = 1_100_000,
        selectableMaxFreq = 1_100_000,
        observedMaxFreq = 1_100_000,
        minFreq = 160_000,
        supportedFrequencies = listOf(160_000, 1_100_000),
        cpuIds = listOf(0),
    )
}
