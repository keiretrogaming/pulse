package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * FPS comes from SurfaceFlinger TimeStats, reduced in-shell to one line
 * "FR <gFrames> AF <gFps> WORST <ms> SLOW <n> LF <lFrames> LAF <lFps>", parsed by
 * [FpsReader.parseTimestats]. `AF` is the display present rate (preferred); `LAF` is the per-layer
 * submit-rate fallback.
 */
class FpsReaderTest {

    @Test
    fun prefersGlobalPresentRate() {
        // Display presents ~90 (AF) while the layer submits ~63 (LAF) — report the present rate.
        val s = FpsReader.parseTimestats("FR 87 AF 90.50 WORST 16 SLOW 0 LF 87 LAF 63.00")!!
        assertEquals(90.50f, s.avgFps)
        assertEquals(87L, s.frames)
        assertEquals(16, s.worstFrameMs)
        assertEquals(0, s.slowFrames)
    }

    @Test
    fun fallsBackToLayerWhenGlobalEmpty() {
        // No global present data (FR 0 / AF 0.00) — use the busiest layer's submit rate.
        val s = FpsReader.parseTimestats("FR 0 AF 0.00 WORST 50 SLOW 3 LF 87 LAF 63.00")!!
        assertEquals(63.00f, s.avgFps)
        assertEquals(87L, s.frames)
        assertEquals(3, s.slowFrames)
    }

    @Test
    fun parsesWhenEmbeddedInOtherOutput() {
        val s = FpsReader.parseTimestats("noise\nFR 59 AF 58.10 WORST 20 SLOW 1 LF 59 LAF 58.00\nmore")!!
        assertEquals(58.10f, s.avgFps)
        assertEquals(59L, s.frames)
    }

    @Test
    fun returnsNullWhenNothingUsable() {
        // No global frames and no layer frames — not usable.
        assertNull(FpsReader.parseTimestats("FR 0 AF 0.00 WORST 0 SLOW 0 LF 0 LAF 0.00"))
    }

    @Test
    fun returnsNullForMalformed() {
        assertNull(FpsReader.parseTimestats(""))
        assertNull(FpsReader.parseTimestats("NOFPS"))
        assertNull(FpsReader.parseTimestats("FR x AF y WORST z SLOW w LF a LAF b"))
    }

    // The slow-frame ("jank") threshold is target-relative: a present is a hitch only at ≥2× the target's
    // frame budget (one dropped frame). At a 60 fps target that is exactly the legacy 33 ms constant, so the
    // 60-target path is byte-unchanged; lower targets no longer count their own on-target frametime as jank
    // (a 30 fps target renders at ~33 ms — every on-target frame used to read as a hitch, pinning the
    // recovery rail into a perpetual clock RAISE).

    @Test
    fun jankThreshold60MatchesLegacyConstant() {
        assertEquals(33, FpsReader.DEFAULT_JANK_MS)
        assertEquals(FpsReader.DEFAULT_JANK_MS, FpsReader.jankThresholdMs(60))
    }

    @Test
    fun jankThresholdScalesWithTarget() {
        assertEquals(67, FpsReader.jankThresholdMs(30)) // 2 × 33.3 ms
        assertEquals(50, FpsReader.jankThresholdMs(40)) // 2 × 25 ms
        assertEquals(22, FpsReader.jankThresholdMs(90)) // 2 × 11.1 ms
        assertEquals(17, FpsReader.jankThresholdMs(120)) // 2 × 8.3 ms
    }

    // The VSYNC BIN CORRECTION tripwire. SurfaceFlinger's presentToPresent histogram buckets present
    // intervals into WHOLE milliseconds and labels each bin with the FLOOR of the interval it holds, so a
    // perfectly paced 60 fps frame (16.667 ms) lands in `16ms` and a naive 1000/16 reports 62.5 — measured
    // as 63.1 on the RP6 and 61.9-64.0 on the Thor while SurfaceFlinger's own renderRate said exactly 60.
    // The reducer snaps each bin to its nearest whole vsync period before the weighted mean.
    //
    // The MATH was verified by running this exact awk against synthetic histograms (2026-07-24): at 120 Hz
    // 16ms->60.00, 25ms->40.00, 33ms->30.00, 8ms->120.00, and the real Thor sample 16ms=14 25ms=2 8ms=1
    // -> 58.29. A JVM test can't run awk, so this pins the SHAPE — enough that a refactor cannot silently
    // drop the correction and quietly reintroduce a 4% high reading into AutoTDP's control input.

    @Test
    fun timestatsScriptSnapsHistogramBinsToWholeVsyncPeriods() {
        val script = FpsReader.buildTimestatsScript(33)
        assertTrue("must derive the vsync period from displayRefreshRate", script.contains("vs=(rr>0)?(1000.0/rr):0"))
        assertTrue("must round each bin to a whole number of vsync periods", script.contains("k=int(m/vs+0.5)"))
        assertTrue("must weight the mean by the CORRECTED interval", script.contains("sm+=t*n"))
        // The bins must be BUFFERED, because displayRefreshRate appears AFTER the histogram in the dump —
        // accumulating the mean inline would run before `rr` is known and silently skip the correction.
        assertTrue("bins must be buffered for the END block", script.contains("bc[ms]+=c"))
    }

    @Test
    fun timestatsScriptKeepsTheJankSignalOnRawBins() {
        // WORST/SLOW feed AutoTDP's jank rails. This batch changes the fps signal only — moving the jank
        // inputs too would be a second feedback-loop change riding along without its own on-device A/B.
        val script = FpsReader.buildTimestatsScript(50)
        assertTrue(script.contains("if(ms>worst)worst=ms"))
        assertTrue("the caller's threshold is inlined verbatim", script.contains("if(ms>=50)slow+=c"))
    }

    // --- Dual-panel (Thor): measure the GAME's layer, not every present on both panels (2026-11-15: a 30 fps cap
    //     held — the game layer read 29.9 — while PULSE showed 40-45 because PULSE's own UI updating on Screen-2
    //     added ~20-30 presents per sample to the global histogram: FR 69 vs the game's LF 45) ---

    @Test
    fun layerScriptMeasuresTheForegroundGamesOwnPresentHistogram() {
        val script = FpsReader.buildLayerTimestatsScript(67, "com.unknownworlds.subnautica")
        assertTrue("matches layers by the foreground package", script.contains("-v P='com.unknownworlds.subnautica'"))
        assertTrue("reads the per-layer present histogram", script.contains("/present2present histogram/"))
        assertTrue(
            "package layer first, then the busiest non-system layer, then the global histogram",
            script.contains("if(mh!=\"\"){ hist(mh); gf=mlf } else if(oh!=\"\"){ hist(oh); gf=olf } else hist(gl)"),
        )
        assertTrue("PULSE's own layers never count as the game", script.contains("lname !~ /${FpsReader.SYSTEM_LAYERS}/"))
        // The same corrections as the single-panel reducer.
        assertTrue(script.contains("k=int(m/vs+0.5)"))
        assertTrue(script.contains("sm+=t*n"))
        assertTrue("jank stays on raw bins, caller's threshold inlined", script.contains("if(ms>=67)slow+=c"))
        assertTrue("clears the window like the single-panel reducer", script.contains("--timestats -clear"))
    }

    // 2026-11-15, Odin, Nine Kings capped at 40 on a 120 Hz panel: presentToPresent `25ms=31` (a clean 40) read
    // AF 30.00 — every per-layer block opens with its OWN `displayRefreshRate = 30 fps` line BEFORE its
    // `layerName` line, so the reducer (still in the global section) overwrote the real 120 with 30, snapped 25 ms
    // to a 33 ms grid and clamped to 30. AutoTDP targeting 40 saw 30 and flipped TRIM/RAISE. (1.19.6 clamped to
    // the same stale 30.) The rule: the HIGHEST refresh rate seen — a finer grid is always right for presents on
    // these panels (every mode divides 120), a stale lower one never is.
    @Test
    fun bothReducersSnapToTheHighestRefreshRateNotTheLastOneSeen() {
        val maxRule = "g==1 && ${'$'}1==\"displayRefreshRate\" && (${'$'}3+0)>(rr+0) { rr=${'$'}3 }"
        assertTrue(FpsReader.buildTimestatsScript(33).contains(maxRule))
        assertTrue(FpsReader.buildLayerTimestatsScript(33, "com.playdigious.ninekings").contains(maxRule))
    }

    @Test
    fun layerScriptRefusesAPackageThatIsNotAPlainPackageName() {
        // The package is spliced into a shell command — anything but [A-Za-z0-9._] gets the global reducer.
        assertEquals(FpsReader.buildTimestatsScript(33), FpsReader.buildLayerTimestatsScript(33, "a'; rm -rf /"))
    }

    @Test
    fun singlePanelReducerIsUnchanged() {
        val script = FpsReader.buildTimestatsScript(33)
        assertTrue(!script.contains("present2present"))
        assertTrue(!script.contains("-v P="))
    }

    @Test
    fun jankThresholdGuardsUnknownTarget() {
        // A 0/unknown target (no AutoTDP session, or the first tick before targetFps is set) keeps the
        // legacy 33 ms so nothing regresses off the AutoTDP path.
        assertEquals(FpsReader.DEFAULT_JANK_MS, FpsReader.jankThresholdMs(0))
        assertEquals(FpsReader.DEFAULT_JANK_MS, FpsReader.jankThresholdMs(-10))
    }

    // --- B1 (2026-11-21): the LATE count. A missed 60 fps frame on a 120 Hz panel presents at 25 ms - under the
    //     >=2x-budget jank line (33 ms), so AutoTDP never saw the stutter it caused. LATE counts every present later
    //     than the target's frame period by more than half a vsync, on the vsync-SNAPPED intervals. ---

    @Test
    fun lateLimitIsHalfAVsyncPastTheTargetPeriod() {
        assertEquals("lt=-1;", FpsReader.lateLimit(0))
        assertEquals("lt=-1; if(vs>0){ lt=1000.0/60; if(lt<vs) lt=vs; lt+=vs/2 }", FpsReader.lateLimit(60))
        // both reducers carry it, count snapped intervals, and print -1 when the limit is unknown
        listOf(FpsReader.buildTimestatsScript(33, 60), FpsReader.buildLayerTimestatsScript(33, "a.b", 60)).forEach { s ->
            assertTrue(s.contains(FpsReader.lateLimit(60)))
            assertTrue(s.contains("if(lt>0 && t>lt) late+=n"))
            assertTrue(s.contains("lo=(lt>0)?late+0:-1;"))
            assertTrue(s.contains("LATE %d"))
        }
        assertTrue(FpsReader.buildTimestatsScript(33).contains("lt=-1;"))
    }

    @Test
    fun parsesLateWhenPresentAndTreatsMinusOneOrAbsenceAsUnknown() {
        assertEquals(7, FpsReader.parseTimestats("FR 120 AF 58.10 WORST 25 SLOW 0 LF 120 LAF 58.00 LATE 7")!!.lateFrames)
        assertEquals(0, FpsReader.parseTimestats("FR 120 AF 60.00 WORST 16 SLOW 0 LF 120 LAF 60.00 LATE 0")!!.lateFrames)
        assertNull(FpsReader.parseTimestats("FR 120 AF 60.00 WORST 16 SLOW 0 LF 120 LAF 60.00 LATE -1")!!.lateFrames)
        assertNull(FpsReader.parseTimestats("FR 120 AF 60.00 WORST 16 SLOW 0 LF 120 LAF 60.00")!!.lateFrames)
        // the layer fallback carries it too
        assertEquals(3, FpsReader.parseTimestats("FR 0 AF 0.00 WORST 50 SLOW 3 LF 87 LAF 63.00 LATE 3")!!.lateFrames)
    }

    // The reducers RUN here (a system awk; skipped where none exists). Android runs BWK awk; gawk --posix is the
    // closest host stand-in, and the same script is re-checked on the device.

    private val awk: String? = listOf("awk", "C:\\Program Files\\Git\\usr\\bin\\awk.exe", "/usr/bin/awk").firstOrNull { cmd ->
        runCatching {
            val p = ProcessBuilder(cmd, "BEGIN{print 1}").redirectErrorStream(true).start()
            p.waitFor(5, TimeUnit.SECONDS) && p.inputStream.bufferedReader().readText().trim() == "1"
        }.getOrDefault(false)
    }

    /** Runs the awk program inside [script] (between `awk [-v P='..'] '` and the closing quote) on [dump]. */
    private fun reduce(script: String, dump: String): String {
        assumeTrue("no awk on this host", awk != null)
        assertTrue(script.substringBefore("| awk ").contains("dumpsys SurfaceFlinger --timestats -dump"))
        var rest = script.substringAfter("| awk ")
        val vArg = Regex("^-v P='([^']*)' ").find(rest)?.groupValues?.get(1)
        if (vArg != null) rest = rest.substringAfter("-v P='$vArg' ")
        val body = rest.removePrefix("'").substringBefore("\n'")
        val prog = File.createTempFile("reducer", ".awk").apply { writeText(body); deleteOnExit() }
        val cmd = buildList {
            add(awk!!); add("--posix")
            if (vArg != null) { add("-v"); add("P=$vArg") }
            add("-f"); add(prog.absolutePath)
        }
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        p.outputStream.bufferedWriter().use { it.write(dump) }
        assertTrue(p.waitFor(10, TimeUnit.SECONDS))
        return p.inputStream.bufferedReader().readText().trim()
    }

    private fun dump(rr: Int?, globalHist: String, layers: List<Pair<String, String>> = emptyList()) = buildString {
        appendLine("SurfaceFlinger TimeStats:")
        appendLine("totalFrames = 200")
        appendLine("presentToPresent histogram is as below:")
        appendLine(globalHist)
        if (rr != null) appendLine("displayRefreshRate = $rr fps")
        layers.forEach { (name, hist) ->
            appendLine("displayRefreshRate = 30 fps") // a per-layer block's own (stale) rate, before its name
            appendLine("layerName = $name")
            appendLine("totalFrames = 150")
            appendLine("averageFPS = 57.0")
            appendLine("present2present histogram is as below:")
            appendLine(hist)
        }
    }

    @Test
    fun theReducerCountsA25msPresentAsLateAtA60TargetOn120Hz() {
        val out = reduce(FpsReader.buildTimestatsScript(33, 60), dump(120, "16ms=100 25ms=6 33ms=2 8ms=1"))
        assertTrue(out, out.endsWith(" LATE 8"))
        val s = FpsReader.parseTimestats(out)!!
        assertEquals(8, s.lateFrames)
        assertEquals("jank stays the >=2x-budget raw-bin count", 2, s.slowFrames)
    }

    @Test
    fun aCleanSixtyIsNeverLateAndTheFpsLineIsUnchanged() {
        val out = reduce(FpsReader.buildTimestatsScript(33, 60), dump(120, "16ms=120"))
        assertEquals("FR 200 AF 60.00 WORST 16 SLOW 0 LF 0 LAF 0.00 LATE 0", out)
        // the 2026-07-24 Thor sample still reads 58.29 (continuous, not snapped)
        val thor = reduce(FpsReader.buildTimestatsScript(33, 60), dump(120, "16ms=14 25ms=2 8ms=1"))
        assertEquals(58.29f, FpsReader.parseTimestats(thor)!!.avgFps)
        assertEquals(2, FpsReader.parseTimestats(thor)!!.lateFrames)
    }

    @Test
    fun theLimitFollowsThePanelAndTheTarget() {
        // 60 target on a 60 Hz panel: 33 ms is late, 16 ms is not
        assertTrue(reduce(FpsReader.buildTimestatsScript(33, 60), dump(60, "16ms=50 33ms=3")).endsWith(" LATE 3"))
        // 40 target on 120 Hz: 25 ms is the on-time period, 33 ms is late
        assertTrue(reduce(FpsReader.buildTimestatsScript(50, 40), dump(120, "25ms=40 33ms=2")).endsWith(" LATE 2"))
        // 30 target on 120 Hz: 33 ms on time, 41 ms late
        assertTrue(reduce(FpsReader.buildTimestatsScript(67, 30), dump(120, "33ms=28 41ms=2")).endsWith(" LATE 2"))
        // a target above the panel rate never calls an on-time present late
        assertTrue(reduce(FpsReader.buildTimestatsScript(17, 120), dump(60, "16ms=60")).endsWith(" LATE 0"))
    }

    @Test
    fun anUnknownTargetOrRefreshRatePrintsMinusOne() {
        assertTrue(reduce(FpsReader.buildTimestatsScript(33), dump(120, "16ms=100 25ms=6")).endsWith(" LATE -1"))
        assertTrue(reduce(FpsReader.buildTimestatsScript(33, 60), dump(null, "16ms=100 25ms=6")).endsWith(" LATE -1"))
        assertNull(FpsReader.parseTimestats(reduce(FpsReader.buildTimestatsScript(33), dump(120, "16ms=10")))!!.lateFrames)
    }

    @Test
    fun theDualPanelReducerCountsTheGamesOwnLayer() {
        val d = dump(
            120, "16ms=100 8ms=60", // both panels' presents: PULSE's Screen-2 UI makes it look clean
            listOf("com.other.app#0" to "16ms=50", "com.game.pkg/Main#0" to "16ms=90 25ms=5"),
        )
        val out = reduce(FpsReader.buildLayerTimestatsScript(33, "com.game.pkg", 60), d)
        assertTrue(out, out.endsWith(" LATE 5"))
        // no matching layer: the global histogram, as before
        assertTrue(reduce(FpsReader.buildLayerTimestatsScript(33, "com.none", 60), d).endsWith(" LATE 0"))
    }

    /** A dump whose layers carry their own frame counts (the busiest one wins). */
    private fun dumpFrames(rr: Int, globalHist: String, layers: List<Triple<String, Int, String>>) = buildString {
        appendLine("SurfaceFlinger TimeStats:")
        appendLine("totalFrames = 200")
        appendLine("presentToPresent histogram is as below:")
        appendLine(globalHist)
        appendLine("displayRefreshRate = $rr fps")
        layers.forEach { (name, frames, hist) ->
            appendLine("displayRefreshRate = 30 fps")
            appendLine("layerName = $name")
            appendLine("totalFrames = $frames")
            appendLine("averageFPS = 57.0")
            appendLine("present2present histogram is as below:")
            appendLine(hist)
        }
    }

    /**
     * 2026-11-25, Thor: DroidDeck draws its games into a layer named `droiddeck_wayland_game#893` (no package
     * name), so the package match found nothing and the reducer fell back to the GLOBAL count of both panels.
     * With PULSE open on Screen-2 that read 74-119 fps for a game at 60 (and 29 fps once AutoTDP trimmed for
     * the phantom headroom). With no package-named layer, the busiest layer that is not PULSE's own and not a
     * system surface is the game.
     */
    @Test
    fun theDualPanelReducerFindsAGameLayerWithoutThePackageName() {
        val d = dumpFrames(
            120, "8ms=60 16ms=60", // both panels: the game at 60 plus PULSE's UI on Screen-2
            listOf(
                Triple("com.kei.pulse/com.kei.pulse.MainActivity#12", 30, "33ms=30"),
                Triple("StatusBar#4", 2, "16ms=2"),
                Triple("droiddeck_wayland_game#893", 60, "16ms=60"),
                Triple("com.android.launcher3/com.android.launcher3.secondarydisplay.SecondaryDisplayLauncher#7", 3, "16ms=3"),
            ),
        )
        val out = reduce(FpsReader.buildLayerTimestatsScript(33, "com.droiddeck.launcher", 60), d)
        assertEquals(60.0f, FpsReader.parseTimestats(out)!!.avgFps)
        // PULSE's own window is never the game, even when it is the busiest layer on screen
        val pulseBusiest = dumpFrames(
            120, "8ms=90 16ms=30",
            listOf(
                Triple("com.kei.pulse/com.kei.pulse.MainActivity#12", 90, "8ms=90"),
                Triple("droiddeck_wayland_game#893", 30, "33ms=30"),
            ),
        )
        assertEquals(30.0f, FpsReader.parseTimestats(reduce(FpsReader.buildLayerTimestatsScript(33, "com.droiddeck.launcher", 60), pulseBusiest))!!.avgFps)
        // a package-named layer still wins over any other
        val named = dumpFrames(
            120, "8ms=60 16ms=60",
            listOf(
                Triple("droiddeck_wayland_game#893", 90, "8ms=90"),
                Triple("com.droiddeck.launcher/SessionActivity#3", 60, "16ms=60"),
            ),
        )
        assertEquals(60.0f, FpsReader.parseTimestats(reduce(FpsReader.buildLayerTimestatsScript(33, "com.droiddeck.launcher", 60), named))!!.avgFps)
    }
}
