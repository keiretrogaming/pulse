package com.kei.pulse.data

import android.content.Context
import android.util.Log
import com.kei.pulse.root.RootSupport
import kotlin.math.roundToInt

/**
 * Reads frame rate + frame-pacing for the foreground app via **SurfaceFlinger TimeStats**.
 *
 * TimeStats is the one source that works across every target here (Android 13 RP6/Thor and Android 15
 * Odin 3). Each sample dumps the busiest layer matching the foreground package, reduced **in-shell**
 * to one tiny line, then **`-clear`s** so the next dump only covers the frames since this one.
 *
 * The FPS we report is the **display's present cadence**, not any one app layer's submit rate. Many games
 * (and translation-layer/emulator surfaces) submit at one rate while the compositor *presents* at another
 * (frame pacing / smoothing); a per-layer `averageFPS` reads the submit rate (e.g. 63) while the screen is
 * actually presenting ~90 — which is what every comparison overlay shows. So we read the **global
 * `presentToPresent` histogram** (the legacy-stats block before any layer), take the weighted-mean present
 * interval → FPS (clamped to the panel's `displayRefreshRate`), and pull the **worst frametime** + a
 * **slow-frame count** (presents at/above a **target-relative** hitch threshold — see [jankThresholdMs]) from
 * the same histogram — the frametime-stability signal AutoTDP tunes against. The busiest layer's `averageFPS`
 * is kept only as a fallback for firmware that doesn't populate the global block.
 *
 * Robustness baked in (an earlier rewrite regressed on all three devices):
 *  - The reply MUST be a **single tiny line**: the dump is piped straight into awk (only awk's one line
 *    reaches stdout) and the trailing `-clear` is fully redirected, because large/multi-line replies
 *    from the PServer root shell corrupt.
 *
 * Cheap by construction: samples at most once per [MIN_SAMPLE_INTERVAL_MS] (caching between), never
 * leaves TimeStats recording ([stop] disables + clears it), and briefly holds the last good reading
 * across a momentary static/idle window so the overlay doesn't flicker. All shell goes through
 * [RootSupport].
 */
class FpsReader(
    private val context: Context,
    /** Dual-panel devices (the Thor): measure the game's own layer — see [buildLayerTimestatsScript]. */
    private val gameLayerOnly: Boolean = false,
) {

    data class FpsSample(
        val fps: Float,
        val frameTimeMs: Float,
        /** Approx 1% low (min fps across the recent window); null if unknown. */
        val onePercentLowFps: Float?,
        /** Rolling average across recent reads. */
        val avgFps: Float,
        /** Recent per-read fps for the trend mini-graph (oldest first). */
        val recentFps: List<Float>,
        /** Worst present-to-present interval in the last window (ms) — the stutter tail; null if unknown. */
        val worstFrameTimeMs: Float? = null,
        /** Frames slower than the target's hitch threshold in the last window (genuine hitches); the
         *  threshold is set per-read from the AutoTDP target via [jankThresholdMs]. */
        val jankFrames: Int = 0,
        /**
         * True when this is the HELD last-good reading (a stall/static window), not a fresh measurement.
         * A frozen game looks exactly like this for up to [HOLD_MS] — park decisions must treat a held
         * sample as "possibly not rendering", never as proof the game is healthy (the freeze-mask fix,
         * ported 2026-11-14 from the parked 1.20-dev tree).
         */
        val isHeld: Boolean = false,
        /**
         * LATE frames in this window: presents that arrived at least half a vsync after the target's frame
         * period (see [lateLimit]) — at a 60 target on a 120 Hz panel that is every 25 ms present, the missed
         * frame that the >=2x-budget [jankFrames] count never sees. Null when unknown: no target, an unreadable
         * refresh rate, an older reducer, or a HELD sample (a stale window must never repeat its count).
         */
        val lateFrames: Int? = null,
    )

    /** Reduced TimeStats sample for one window: SF's averageFPS + frame-pacing summary. */
    data class TimeStatsSample(
        val avgFps: Float,
        val frames: Long,
        val worstFrameMs: Int,
        val slowFrames: Int,
        /** Late presents vs the target (see [FpsSample.lateFrames]); null when the reducer couldn't tell. */
        val lateFrames: Int? = null,
    )

    private val recentFps = ArrayDeque<Float>()

    // Cadence cache: sample at most once per interval, returning the last sample in between.
    private var lastSample: FpsSample? = null
    private var lastSampleAtMs = 0L
    private var lastSamplePackage: String? = null

    // Last *real* reading, held briefly across momentary static/idle windows (loading screens, a
    // quick pause) so the overlay doesn't snap to "—" the instant rendering stalls.
    private var lastGoodSample: FpsSample? = null
    private var lastGoodAtMs = 0L

    @Volatile private var timestatsEnabled = false

    /**
     * One sample for [packageName], or null when no usable frame data is available yet.
     *
     * [jankThresholdMs] is the present-interval (ms) at/above which a frame counts as a hitch. Pass
     * [jankThresholdMs] derived from the AutoTDP target via [jankThresholdMs] so a low target doesn't
     * count its own on-target frametime as jank; defaults to [DEFAULT_JANK_MS] (the 60 fps value) for
     * the OSD-only / no-target path.
     */
    fun read(packageName: String?, jankThresholdMs: Int = DEFAULT_JANK_MS, lateTargetFps: Int = 0): FpsSample? {
        if (packageName.isNullOrBlank()) return null
        val now = System.currentTimeMillis()
        if (packageName == lastSamplePackage && now - lastSampleAtMs < MIN_SAMPLE_INTERVAL_MS) {
            return lastSample
        }
        if (packageName != lastSamplePackage) resetForPackage()
        lastSamplePackage = packageName
        lastSampleAtMs = now
        lastSample = sampleTimeStats(packageName, jankThresholdMs, lateTargetFps)
        return lastSample
    }

    /** Stop measuring: disable TimeStats so SurfaceFlinger isn't left recording. Call when idle. */
    fun stop() {
        if (timestatsEnabled) {
            RootSupport.runGeneratedScript(
                context,
                SCRIPT_NAME,
                "dumpsys SurfaceFlinger --timestats -disable >/dev/null 2>&1; " +
                    "dumpsys SurfaceFlinger --timestats -clear >/dev/null 2>&1; echo OK",
            )
        }
        timestatsEnabled = false
        resetForPackage()
        lastSamplePackage = null
    }

    private fun resetForPackage() {
        recentFps.clear()
        lastSample = null
        lastGoodSample = null
        lastGoodAtMs = 0L
    }

    private fun sampleTimeStats(pkg: String, jankThresholdMs: Int, lateTargetFps: Int): FpsSample? {
        if (!timestatsEnabled) {
            RootSupport.runGeneratedScript(
                context,
                SCRIPT_NAME,
                "dumpsys SurfaceFlinger --timestats -enable >/dev/null 2>&1; " +
                    "dumpsys SurfaceFlinger --timestats -clear >/dev/null 2>&1; echo OK",
            )
            timestatsEnabled = true
            return null // window starts now; no FPS yet
        }
        val script = if (gameLayerOnly) {
            buildLayerTimestatsScript(jankThresholdMs, pkg, lateTargetFps)
        } else {
            buildTimestatsScript(jankThresholdMs, lateTargetFps)
        }
        val out = RootSupport.runGeneratedScript(context, SCRIPT_NAME, script)
        if (DEBUG_LOG) Log.d(TAG, "pkg=$pkg raw=${out?.replace("\n", "\\n")}")
        val parsed = out?.let { parseTimestats(it) }
        // No usable layer / too few frames = static or bursty screen: hold the last good reading
        // briefly rather than blanking the overlay.
        if (parsed == null || parsed.frames < MIN_FRAMES) return heldSample()
        val fps = parsed.avgFps.takeIf { it in 1f..240f } ?: return heldSample()
        return statsFor(fps, parsed.worstFrameMs, parsed.slowFrames, parsed.lateFrames).also {
            lastGoodSample = it
            lastGoodAtMs = System.currentTimeMillis()
        }
    }

    private fun heldSample(): FpsSample? =
        lastGoodSample?.takeIf { System.currentTimeMillis() - lastGoodAtMs < HOLD_MS }
            ?.copy(isHeld = true, lateFrames = null)

    /**
     * Dump TimeStats and reduce it in-shell to one line:
     * "FR <globalFrames> AF <globalFps> WORST <ms> SLOW <n> LF <layerFrames> LAF <layerFps>", then clear.
     *
     * `AF` is the **display present rate** from the global `presentToPresent` histogram (weighted-mean
     * interval, idle bins ≥100 ms dropped, clamped to `displayRefreshRate`). `LF`/`LAF` are the busiest
     * non-`none` layer's frames + `averageFPS` (the submit-rate fallback). Note: the GLOBAL histogram is
     * `presentToPresent` (camelCase); the per-layer one is `present2present` (digit) — we read the global.
     *
     * **VSYNC BIN CORRECTION (2026-07-24) — why the mean is not taken on the raw bin labels.** The
     * histogram buckets present intervals into **whole milliseconds**, and a bin's label is the FLOOR of
     * the interval it holds. A perfectly paced 60 fps frame is 16.667 ms and lands in the `16ms` bin, so
     * the naive `1000/16` reported **62.5 fps for a flawless 60** — measured on both the RP6 (63.1) and
     * the Thor (61.9–64.0) while SurfaceFlinger's own `renderRate` said exactly 60, and 14 of 17 frames
     * sat in that one bin. The error is systematically POSITIVE and worst where the true interval has a
     * large fraction: 60 → +4.2 %, 120 → +4.2 % (hidden by the `fps>rr` clamp), 30 → +1.0 %, 40 → 0 %
     * (25.0 ms is exact). That is not cosmetic: AutoTDP compares this number to its target, so a perfect
     * 60 read as 62.5 looks like 4 % of headroom and biases the loop toward trimming.
     *
     * The fix uses the one thing we know about presents — they happen on VSYNC boundaries, so every true
     * interval is an integer multiple of `1000/displayRefreshRate`. Each bin is snapped to its nearest
     * whole vsync period BEFORE the weighted mean: at 120 Hz bin 8→8.333, 16→16.667, 25→25.0, 33→33.333,
     * which makes 120/60/40/30 come out exact. Crucially this is a **per-BIN** correction, not a snap of
     * the final answer — a mixed distribution still averages to a continuous value, so the controller can
     * still tell 55 fps from 60. Snapping the result would quantize it to {120,60,40,30} and destroy that.
     * `rr` is only known AFTER the histogram line in the dump, so the bins are buffered and reduced in END.
     *
     * **`rr` = the HIGHEST `displayRefreshRate` in the global section, never the last (2026-11-15).** Every
     * per-layer block opens with its OWN `displayRefreshRate` line BEFORE its `layerName` line, so "last seen"
     * picked up the first layer's value: on the Odin, Nine Kings capped at 40 on a 120 Hz panel (`25ms=31`, a clean
     * 40) read AF 30.00 — 25 ms snapped to a 30 Hz grid and clamped to 30 — and AutoTDP targeting 40 flipped
     * TRIM/RAISE chasing it. (1.19.6 clamped to the same stale 30.) A finer grid is always right for presents on
     * these panels (every mode divides 120); a stale lower one never is.
     *
     * `WORST`/`SLOW` deliberately stay on the RAW bin labels: they feed AutoTDP's jank rails, and this
     * batch changes the fps signal only (a feedback-loop signal change needs its own on-device A/B).
     *
     * `LATE` (B1, 2026-11-21) counts the presents later than the target's frame period by more than half a vsync,
     * on the SNAPPED intervals — see [lateLimit].
     */
    private fun statsFor(fps: Float, worstFrameMs: Int, slowFrames: Int, lateFrames: Int?): FpsSample {
        recentFps.addLast(fps)
        while (recentFps.size > HISTORY) recentFps.removeFirst()
        return FpsSample(
            fps = fps,
            frameTimeMs = if (fps > 0f) 1000f / fps else 0f,
            onePercentLowFps = recentFps.minOrNull(),
            avgFps = recentFps.average().toFloat(),
            recentFps = recentFps.toList(),
            worstFrameTimeMs = worstFrameMs.takeIf { it > 0 }?.toFloat(),
            jankFrames = slowFrames,
            lateFrames = lateFrames,
        )
    }

    companion object {
        private const val TAG = "PulseFps"
        // Logs the raw reduced TimeStats line each sample — leave on while the FPS path is being
        // verified on-device (adb logcat -s PulseFps); cheap (one short line per ~second).
        private const val DEBUG_LOG = true
        private const val SCRIPT_NAME = "fps-probe.sh"
        private const val HISTORY = 40
        private const val MIN_SAMPLE_INTERVAL_MS = 500L
        private const val MIN_FRAMES = 5 // fewer than this in a window ⇒ idle/bursty, not reliable
        private const val HOLD_MS = 4_000L // keep showing the last good fps this long across a stall

        /** The legacy slow-frame threshold (ms) — a frame slower than 30 fps. It is exactly the 60 fps
         *  target value, so the OSD-only / no-target path stays byte-identical to before. */
        const val DEFAULT_JANK_MS = 33

        /**
         * Present-interval (ms) at/above which a frame counts as a hitch, **relative to the AutoTDP target**:
         * ≥ 2× the target's frame budget = one genuinely dropped frame. 60→33 (the legacy constant, so the
         * 60-target path is unchanged), 30→67, 40→50, 90→22, 120→17. A 0/unknown target keeps [DEFAULT_JANK_MS].
         * Clamped below the awk's 100 ms idle cutoff so it always counts something. Pure — unit-tested.
         *
         * Fixes the low-target inversion: a 30 fps target renders at ~33 ms, so with the old fixed 33 ms cutoff
         * every on-target frame read as jank, pinning the recovery rail into a perpetual clock RAISE (heat/watts
         * up for no fps gain on heavy games).
         */
        fun jankThresholdMs(targetFps: Int): Int =
            if (targetFps <= 0) DEFAULT_JANK_MS else (2_000.0 / targetFps).roundToInt().coerceIn(8, 99)

        /**
         * The in-shell reducer (see [timestatsScript] for the full rationale). Lives in the companion so it
         * is reachable without a `Context` — the codebase's standard way of unit-testing logic that would
         * otherwise be locked inside an Android-constructed class.
         *
         * The awk itself was verified by running it against synthetic histograms (2026-07-24): at 120 Hz,
         * `16ms`→60.00, `25ms`→40.00, `33ms`→30.00, `8ms`→120.00, and the real Thor sample
         * `16ms=14 25ms=2 8ms=1`→58.29 (continuous, not snapped to a divisor). With `displayRefreshRate`
         * absent it degrades to the old raw-bin mean (62.50 for `16ms`), so an unreadable panel is no worse
         * than before.
         */
        fun buildTimestatsScript(jankThresholdMs: Int, lateTargetFps: Int = 0): String =
            """
            dumpsys SurfaceFlinger --timestats -dump -maxlayers 16 2>/dev/null | awk '
              function commitLayer(){ if((lf+0)>(blf+0) && lname !~ /= none/){ blf=lf; blaf=laf } }
              BEGIN{ g=1 }
              /layerName =/ { commitLayer(); g=0; lf=0; laf=0; lname=${'$'}0 }
              g==1 && ${'$'}1=="totalFrames" { gf=${'$'}3 }
              g==1 && ${'$'}1=="displayRefreshRate" && (${'$'}3+0)>(rr+0) { rr=${'$'}3 }
              g==1 && /presentToPresent histogram/ { gh=1; next }
              g==1 && gh==1 { gh=0; for(i=1;i<=NF;i++){ split(${'$'}i,a,"="); ms=a[1]+0; c=a[2]+0; if(c>0 && ms<100){ bc[ms]+=c; if(ms>worst)worst=ms; if(ms>=$jankThresholdMs)slow+=c } } }
              g==0 && ${'$'}1=="totalFrames" { lf=${'$'}3 }
              g==0 && ${'$'}1=="averageFPS" { laf=${'$'}3 }
              END{
                commitLayer();
                vs=(rr>0)?(1000.0/rr):0;
                ${lateLimit(lateTargetFps)}
                for(b in bc){ m=b+0; n=bc[b]; t=m; if(vs>0){ k=int(m/vs+0.5); if(k<1)k=1; t=k*vs } sc+=n; sm+=t*n; if(lt>0 && t>lt) late+=n }
                fps=(sm>0)?(1000.0*sc/sm):0;
                if(rr>0 && fps>rr) fps=rr;
                lo=(lt>0)?late+0:-1;
                printf "FR %d AF %.2f WORST %d SLOW %d LF %d LAF %.2f LATE %d\n", gf+0, fps, worst+0, slow+0, blf+0, blaf+0, lo
              }
            '
            dumpsys SurfaceFlinger --timestats -clear >/dev/null 2>&1
            """.trimIndent()

        /**
         * DUAL-PANEL (the Thor) reducer: the same output line and the same corrections as [buildTimestatsScript],
         * but FR/AF/WORST/SLOW come from the GAME's own layer — the busiest layer whose name contains [pkg] — via
         * its per-layer `present2present` histogram (the layer's on-screen cadence, not its submit rate). The
         * global `presentToPresent` counts presents on BOTH panels: 2026-11-15 a 30 fps cap held (game layer 29.9)
         * while PULSE read 40-45, because PULSE's own UI updating on Screen-2 added ~20-30 presents per sample
         * (FR 69 vs the game's LF 45). A [pkg] that is not a plain package name (it is spliced into the shell) gets
         * the single-panel reducer unchanged.
         *
         * **No package-named layer ⇒ the busiest OTHER layer, never PULSE's own (2026-11-25).** DroidDeck draws its
         * games into a layer called `droiddeck_wayland_game#…`, which carries no package name, so the match found
         * nothing and the global both-panel count took over: with PULSE open on Screen-2 a game holding 60 read
         * 74-119, and AutoTDP trimmed for that phantom headroom until the game fell to ~30. So the fallback is now
         * the busiest layer that is not PULSE's (`com.kei.pulse`) and not a system surface ([SYSTEM_LAYERS]); only
         * when there is none does the global histogram apply, as before.
         */
        fun buildLayerTimestatsScript(jankThresholdMs: Int, pkg: String, lateTargetFps: Int = 0): String {
            if (!SAFE_PACKAGE.matches(pkg)) return buildTimestatsScript(jankThresholdMs, lateTargetFps)
            return """
            dumpsys SurfaceFlinger --timestats -dump -maxlayers 16 2>/dev/null | awk -v P='$pkg' '
              function commitLayer(){ if((lf+0)>(blf+0) && lname !~ /= none/){ blf=lf; blaf=laf } if(index(lname,P)>0 && lh!="" && (lf+0)>(mlf+0)){ mlf=lf; mh=lh } if(index(lname,P)==0 && lh!="" && lname !~ /$SYSTEM_LAYERS/ && (lf+0)>(olf+0)){ olf=lf; oh=lh } }
              function hist(s,  n,i,f,a,ms,c){ n=split(s,f," "); for(i=1;i<=n;i++){ split(f[i],a,"="); ms=a[1]+0; c=a[2]+0; if(c>0 && ms<100){ bc[ms]+=c; if(ms>worst)worst=ms; if(ms>=$jankThresholdMs)slow+=c } } }
              BEGIN{ g=1 }
              /layerName =/ { commitLayer(); g=0; lf=0; laf=0; lh=""; lname=${'$'}0 }
              g==1 && ${'$'}1=="totalFrames" { gf=${'$'}3 }
              g==1 && ${'$'}1=="displayRefreshRate" && (${'$'}3+0)>(rr+0) { rr=${'$'}3 }
              g==1 && /presentToPresent histogram/ { gh=1; next }
              g==1 && gh==1 { gh=0; gl=${'$'}0 }
              g==0 && ${'$'}1=="totalFrames" { lf=${'$'}3 }
              g==0 && ${'$'}1=="averageFPS" { laf=${'$'}3 }
              g==0 && /present2present histogram/ { ph=1; next }
              g==0 && ph==1 { ph=0; lh=${'$'}0 }
              END{
                commitLayer();
                if(mh!=""){ hist(mh); gf=mlf } else if(oh!=""){ hist(oh); gf=olf } else hist(gl);
                vs=(rr>0)?(1000.0/rr):0;
                ${lateLimit(lateTargetFps)}
                for(b in bc){ m=b+0; n=bc[b]; t=m; if(vs>0){ k=int(m/vs+0.5); if(k<1)k=1; t=k*vs } sc+=n; sm+=t*n; if(lt>0 && t>lt) late+=n }
                fps=(sm>0)?(1000.0*sc/sm):0;
                if(rr>0 && fps>rr) fps=rr;
                lo=(lt>0)?late+0:-1;
                printf "FR %d AF %.2f WORST %d SLOW %d LF %d LAF %.2f LATE %d\n", gf+0, fps, worst+0, slow+0, blf+0, blaf+0, lo
              }
            '
            dumpsys SurfaceFlinger --timestats -clear >/dev/null 2>&1
            """.trimIndent()
        }

        private val SAFE_PACKAGE = Regex("^[A-Za-z0-9._]+$")

        /**
         * Layers that are never the game (an awk regex matched against the `layerName = …` line): PULSE's own
         * windows (its UI on Screen-2, the overlay, the Quick Access bar), the system UI, the second screen's
         * launcher, the wallpaper, the keyboard, and empty slots. No `/` and no `'`: it sits inside the awk regex
         * literal inside a single-quoted shell string.
         */
        internal const val SYSTEM_LAYERS =
            "= none|com[.]kei[.]pulse|com[.]android[.]systemui|StatusBar|NavigationBar|ScreenDecor|Wallpaper|launcher3|InputMethod|Splash"

        /**
         * The awk statement that sets `lt`, the LATE limit (ms), in both reducers' END blocks (B1, 2026-11-21). A
         * present is LATE when its vsync-snapped interval exceeds the target's frame period by more than half a
         * vsync: `lt = max(1000/T, vs) + vs/2`. At a 60 target that flags 25 ms on a 120 Hz panel (lt 20.8) and
         * 33 ms on a 60 Hz one (lt 25.0); a 40 target on 120 Hz flags 33 ms (lt 29.2). The max() keeps a target
         * above the panel rate from calling every on-time present late. An unknown target or refresh rate leaves
         * `lt=-1` and the reducer prints `LATE -1` (unknown, never zero). It runs on SNAPPED intervals, like AF: a
         * 60 fps frame floors into the 16 ms bin and must read as on time.
         */
        internal fun lateLimit(lateTargetFps: Int): String =
            if (lateTargetFps <= 0) "lt=-1;"
            else "lt=-1; if(vs>0){ lt=1000.0/$lateTargetFps; if(lt<vs) lt=vs; lt+=vs/2 }"

        /**
         * Parses "FR <gFrames> AF <gFps> WORST <ms> SLOW <n> LF <lFrames> LAF <lFps> [LATE <n>]". Prefers the global
         * display present rate (`AF`); falls back to the busiest layer's submit rate (`LAF`) only when the
         * global block is empty. Returns null when neither is usable. Pure — unit-tested.
         */
        fun parseTimestats(out: String): TimeStatsSample? {
            val m = Regex(
                """FR\s+(\d+)\s+AF\s+([0-9.]+)\s+WORST\s+(\d+)\s+SLOW\s+(\d+)\s+LF\s+(\d+)\s+LAF\s+([0-9.]+)(?:\s+LATE\s+(-?\d+))?""",
            ).find(out) ?: return null
            val gFrames = m.groupValues[1].toLongOrNull() ?: 0L
            val gFps = m.groupValues[2].toFloatOrNull() ?: 0f
            val worst = m.groupValues[3].toIntOrNull() ?: 0
            val slow = m.groupValues[4].toIntOrNull() ?: 0
            val lFrames = m.groupValues[5].toLongOrNull() ?: 0L
            val lFps = m.groupValues[6].toFloatOrNull() ?: 0f
            val late = m.groupValues[7].toIntOrNull()?.takeIf { it >= 0 } // absent (older reducer) or -1 = unknown
            return when {
                gFrames > 0L && gFps > 0f -> TimeStatsSample(gFps, gFrames, worst, slow, late)
                lFrames > 0L && lFps > 0f -> TimeStatsSample(lFps, lFrames, worst, slow, late)
                else -> null
            }
        }
    }
}
