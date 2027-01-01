package com.kei.pulse.data

import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.DeviceProfiles
import com.kei.pulse.model.PrimeLimiter
import java.util.Locale
import java.util.Random
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The prime limit and AutoTDP's real controller together in a simulated AYANEO, against the same game without the limit.
 * Watts and clocks are fitted to the sweep of 2026-12-29 (12.9 W with no limit, 11.9 at 3.51 GHz, 10.7 at 3.07, 10.1 at
 * 2.65). A model: it shows that the two don't fight and that frames are not traded for watts, not what a real game will draw.
 */
class PrimeLimitLoopTest {

    private val main = policy(0, listOf(384, 749, 1152, 1555, 1786, 1997, 2227, 2400, 2746, 2918, 3072, 3322, 3533), (0..5).toList())
    private val prime = policy(6, listOf(1018, 1210, 1402, 1690, 1958, 2246, 2438, 2650, 2842, 3072, 3283, 3514, 3802, 4090, 4205, 4320), listOf(6, 7))
    private val gpu = policy(CpuPolicyInfo.GPU_POLICY_ID, listOf(160, 222, 342, 389, 443, 525, 607, 660, 734, 832, 900, 967, 1050, 1100), listOf(0))
    private val policies = listOf(main, prime, gpu)

    /** What a frame needs, as the clock in MHz at which it takes exactly 1/60 s. */
    private class Game(val prime: (Int) -> Double, val main: Double = 1450.0, val gpu: Double = 520.0, val hitch: Double = 0.002)

    private class Result(val fps: Double, val onTarget: Double, val lateMin: Double, val watts: Double, val primeGhz: Double, val moves: Int) {
        override fun toString() = String.format(Locale.US, "%.1f fps, at 60 %.1f %%, late %.1f/min, %.2f W, prime %.2f GHz, %d moves", fps, onTarget, lateMin, watts, primeGhz, moves)
    }

    private fun play(game: Game, limited: Boolean, seed: Long, bias: AutoTdpBias = AutoTdpBias.EFFICIENT, steps: Int = 900): Result {
        val rng = Random(seed)
        val controller = AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> }).apply {
            targetFps = 60
            this.bias = bias
            rails = DeviceProfiles.POCKET_FIT_ELITE.controllerRails
            unwrittenCpuIds = setOf(6)
            warmStart(policies, mapOf(0 to 70))
        }
        val limiter = PrimeLimiter(prime.supportedFrequencies, PrimeLimiter.START_PERCENT, PrimeLimiter.FLOOR_PERCENT)
        var still = 0
        var last = emptyMap<Int, Int>()
        var limit: Int? = null
        var onTarget = 0
        var fpsSum = 0.0
        var lateSum = 0
        var watts = 0.0
        var ghz = 0.0
        var moves = 0
        for (step in 0 until steps) {
            val fPrime = minOf(4_320_000, limit ?: Int.MAX_VALUE) / 1000.0
            val fMain = 3533.0 * controller.capFor(0) / 100
            val capGpu = 1100.0 * controller.capFor(gpu.id) / 100
            val fGpu = minOf(capGpu, game.gpu * 1.3)
            var t = 0.0
            var frames = 0
            var late = 0
            var jank = 0
            var worst = 0.0
            while (t < 2000) {
                val spread = exp(0.07 * rng.nextGaussian())
                val ms = 16.667 * spread * maxOf(game.prime(step) / fPrime, game.main / fMain, game.gpu / fGpu)
                var shown = max(16.667, ceil(ms / VSYNC - 1e-9) * VSYNC)
                if (rng.nextDouble() < game.hitch) shown = max(shown, 25.0)
                if (shown > 20.8) late++
                if (shown >= 33) jank++
                worst = max(worst, shown)
                t += shown
                frames++
            }
            val fps = (frames * 1000 / t).toFloat()
            fun busy(need: Double, clock: Double) = (100 * need / clock).toInt().coerceIn(0, 100)
            val primeBusy = busy(game.prime(step), fPrime)
            val draw = 6.6 + 3.6 * (fPrime / 4320).pow(2.3) + 1.5 * (fMain / 3533).pow(2.5) + 4.0 * (fGpu / 1100).pow(2.0)
            if (fps >= 58.2f) onTarget++
            lateSum += late
            fpsSum += fps
            watts += draw
            ghz += fPrime / 1000
            controller.step(
                policies = policies, fps = fps, jankFrames = jank, drawW = draw.toFloat(), cpuTempC = 65, gpuTempC = 58,
                cpuBusyPercent = 35, gpuBusyPercent = busy(game.gpu, fGpu), cpuPeakPercent = primeBusy,
                cpuCorePeakPercent = maxOf(primeBusy, busy(game.main, fMain)), worstFrameMs = worst.toFloat(), lateFrames = late,
                clusterPeaks = mapOf(0 to busy(game.main, fMain), 6 to primeBusy),
                clockFrac = mapOf(0 to 1f, gpu.id to (fGpu / capGpu).toFloat()),
            )
            if (!limited) continue
            still = if (controller.caps == last) still + 1 else 0
            last = controller.caps
            limiter.step(
                PrimeLimiter.Input(fps, false, 60, late, primeBusy, (fPrime * 1000).toInt(), busy(game.gpu, fGpu), false, still >= 3, controller.isPrimeParked),
            )
            if (limiter.limitKhz != limit) moves++
            limit = limiter.limitKhz
        }
        return Result(fpsSum / steps, 100.0 * onTarget / steps, lateSum / (steps / 30.0), watts / steps, ghz / steps, moves)
    }

    private fun mean(r: List<Result>) =
        Result(r.map { it.fps }.average(), r.map { it.onTarget }.average(), r.map { it.lateMin }.average(), r.map { it.watts }.average(), r.map { it.primeGhz }.average(), r.sumOf { it.moves } / r.size)

    /** Half an hour, five times each way. */
    private fun compare(name: String, game: Game, bias: AutoTdpBias = AutoTdpBias.EFFICIENT, dips: Double = 1.0): Pair<Result, Result> {
        val (without, with) = listOf(false, true).map { on -> mean((1L..5L).map { play(game, on, it, bias) }) }
        println("$name $bias | without: $without | with: $with")
        assertTrue("$name: frames given away: without $without, with $with", with.onTarget >= without.onTarget - dips && with.fps >= without.fps - dips / 5)
        return without to with
    }

    @Test fun `a steady game keeps its frames for clearly fewer watts, in every mode`() {
        for (bias in AutoTdpBias.entries) {
            val (without, with) = compare("steady", Game(prime = { 1850.0 }), bias)
            assertTrue("$without -> $with", with.watts <= without.watts - 1.5 && with.lateMin <= without.lateMin + 2)
        }
    }

    @Test fun `a game that needs more than the lowest speed settles above it`() {
        val (without, with) = compare("needs 2.8 GHz", Game(prime = { 2450.0 }))
        assertTrue("$without -> $with", with.watts < without.watts && with.lateMin <= without.lateMin + 5)
    }

    @Test fun `a game that needs nearly everything keeps nearly everything`() {
        val (without, with) = compare("needs 3.8 GHz", Game(prime = { 3400.0 }))
        assertTrue("$without -> $with", with.lateMin <= without.lateMin + 8)
    }

    /**
     * Two quiet minutes, then a fight of one minute that needs 3.5 GHz, for half an hour; it comes at once or builds up over
     * 10 s. This is what the limit COSTS: up to 3.5 % of the time under 60 fps and 40 to 50 late frames a minute more, for 0.8
     * to 1.5 W less. A third is the slow reading before the clock is back, most of the rest AutoTDP cutting the GPU when the
     * draw is just over its watt goal. The first version of the limiter stayed at 40 fps for good after the fourth fight.
     */
    @Test fun `fights cost a few frames but never get stuck`() {
        for (steps in listOf(1, 5)) for (bias in AutoTdpBias.entries) {
            val need = { step: Int -> if (step % 90 < 60) 1850.0 else minOf(3000.0, 1850.0 + 1150.0 / steps * (step % 90 - 59)) }
            val (without, with) = compare("fights in $steps", Game(prime = need), bias, dips = 3.6)
            assertTrue("$without -> $with", with.watts <= without.watts - 0.7 && with.lateMin <= without.lateMin + 50)
        }
    }

    /** What the prime cores don't take, AutoTDP gives the GPU. */
    @Test fun `a game held back by the GPU runs faster on the same watts`() {
        val (without, with) = compare("GPU-bound", Game(prime = { 1850.0 }, gpu = 1150.0))
        assertTrue("$without -> $with", with.fps > without.fps + 5 && with.watts <= without.watts)
    }

    private fun policy(id: Int, mhz: List<Int>, cores: List<Int>) = (mhz.last() * 1000).let { top ->
        CpuPolicyInfo(
            id = id, policyPath = "/p$id", scalingMaxPath = "/p$id/scaling_max_freq", currentMaxFreq = top, selectableMaxFreq = top,
            observedMaxFreq = top, minFreq = mhz.first() * 1000, supportedFrequencies = mhz.map { it * 1000 }, cpuIds = cores,
        )
    }

    private companion object { const val VSYNC = 1000.0 / 120 }
}
