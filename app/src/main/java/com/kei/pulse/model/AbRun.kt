package com.kei.pulse.model

import java.util.Locale
import kotlin.math.roundToInt

/**
 * One in-app AutoTDP-vs-Stock A/B run (B2, 2026-11-21) — the measuring stick every AutoTDP build is judged by.
 *
 * A run alternates [Config.blocks] blocks of [Config.blockSec] seconds in ABBA order (AUTO, STOCK, STOCK, AUTO, …) so
 * slow drift — heat soak, battery sag, a game's waves getting heavier — lands on both arms equally. The service does
 * the switching (STOCK = the normal unbound path with the device restored; AUTO = a fresh bind); this class is the
 * pure part: the trigger grammar, the schedule, the block clock and a per-block summary from PULSE's own sensors.
 * The summary is a PC-free cross-check only — the host sampler, which measures frames from SurfaceFlinger's own
 * timestamps, is the judge (PULSE is never graded by its own sensor).
 *
 * Started by a private trigger file only (`files/pulse_ab/start`, written with `adb shell run-as`), so no normal user
 * can reach it. Nothing about a run is persisted: an abort or a restart always ends on the user's saved binding.
 */
class AbRun(
    val pkg: String,
    val targetFps: Int,
    val config: Config,
    val startedAtMs: Long,
) {
    enum class Arm { AUTO, STOCK }

    /**
     * [stockCap]: the STOCK arm keeps AutoTDP's per-app fps cap (stock clocks, same frame cap); false = pure stock.
     * [bias]: DEV-ONLY — the AUTO blocks run this bias instead of the user's (the run's end restores theirs).
     * [vendorStock]: the STOCK arm runs vendor stock — every clock uncapped + the vendor governor ([VendorStock]) — with
     * the fps cap and the fan as in the AUTO arm, and the user's own state put back at the end (`stock=vendor`, the
     * default). False (`stock=ambient`) = the user's out-of-game state, the pre-2026-11-23 arm.
     */
    data class Config(
        val blocks: Int,
        val blockSec: Int,
        val stockCap: Boolean,
        val bias: AutoTdpBias? = null,
        val vendorStock: Boolean = true,
    )

    sealed interface Step {
        data object None : Step
        data class Start(val index: Int, val arm: Arm) : Step
        data object Finished : Step
    }

    /** One poll's reading for the block summary. [held] = the reader's stale last-good sample (never a measurement). */
    data class Sample(val fps: Float?, val late: Int?, val held: Boolean, val drawW: Float?, val tempC: Int?)

    data class BlockSummary(
        val samples: Int,
        val atTargetPct: Int,
        val fpsP50: Float,
        val fpsP10: Float,
        val lateMin: Float,
        val drawW: Float,
        val peakTempC: Int,
    ) {
        fun serialize(): String =
            "n=$samples atTgt=$atTargetPct fpsP50=${f1(fpsP50)} fpsP10=${f1(fpsP10)} lateMin=${f1(lateMin)} " +
                "drawW=${f2(drawW)} peakT=$peakTempC"
    }

    /** The block in progress (-1 before the first). */
    var block: Int = -1
        private set
    var blockStartMs: Long = 0L
        private set
    var finished: Boolean = false
        private set

    val arm: Arm get() = armFor(block.coerceAtLeast(0))

    private val fps = ArrayList<Float>()
    private var atTarget = 0
    private var lateSum = 0L
    private var lateCoveredMs = 0L
    private var lastLateAtMs = -1L
    private var drawSum = 0.0
    private var drawN = 0
    private var peakT = -1

    /** True when [next] would start a block or finish the run — the current block's summary is final then. */
    fun due(nowMs: Long): Boolean = !finished && (block < 0 || nowMs - blockStartMs >= config.blockSec * 1_000L)

    /**
     * What the service must do now: start the next block (the first one at once), finish after the last, or nothing.
     * A late tick starts the NEXT block, never skips one — every block gets its full length from when it started.
     */
    fun next(nowMs: Long): Step {
        if (finished) return Step.None
        if (block >= 0 && nowMs - blockStartMs < config.blockSec * 1_000L) return Step.None
        if (block + 1 >= config.blocks) {
            finished = true
            return Step.Finished
        }
        block++
        blockStartMs = nowMs
        resetStats()
        return Step.Start(block, armFor(block))
    }

    /** Fold one poll into the current block's summary (the first [WARMUP_MS] of every block are skipped). */
    fun sample(nowMs: Long, s: Sample) {
        if (block < 0 || nowMs - blockStartMs < WARMUP_MS) return
        if (s.held) return
        s.tempC?.takeIf { it > 0 }?.let { if (it > peakT) peakT = it }
        s.drawW?.takeIf { it > 0f }?.let { drawSum += it; drawN++ }
        val f = s.fps?.takeIf { it > 0f } ?: return
        fps += f
        if (targetFps > 0 && f >= targetFps * AT_TARGET_FRAC) atTarget++
        s.late?.takeIf { it >= 0 }?.let { late ->
            lateSum += late
            // the window this reading covers: the time since the previous known reading (a stall caps at 3 s)
            lateCoveredMs += if (lastLateAtMs < 0) NOMINAL_POLL_MS else (nowMs - lastLateAtMs).coerceIn(1L, MAX_COVER_MS)
            lastLateAtMs = nowMs
        }
    }

    /** The current block's summary, or null when it has no rendered sample yet. */
    fun blockSummary(): BlockSummary? {
        if (fps.isEmpty()) return null
        return BlockSummary(
            samples = fps.size,
            atTargetPct = (100f * atTarget / fps.size).roundToInt(),
            fpsP50 = SessionOutcome.percentile(fps, 0.50f),
            fpsP10 = SessionOutcome.percentile(fps, 0.10f),
            lateMin = if (lateCoveredMs > 0) lateSum * 60_000f / lateCoveredMs else -1f,
            drawW = if (drawN > 0) (drawSum / drawN).toFloat() else -1f,
            peakTempC = peakT,
        )
    }

    private fun resetStats() {
        fps.clear()
        atTarget = 0
        lateSum = 0
        lateCoveredMs = 0
        lastLateAtMs = -1
        drawSum = 0.0
        drawN = 0
        peakT = -1
    }

    companion object {
        /** Each block's first seconds are the switch settling (a fresh warm start, the game re-pacing): not scored. */
        const val WARMUP_MS = 15_000L

        /** "At target" = within one present's rounding of it (58.0 at 60) — the scorecard's definition. */
        const val AT_TARGET_FRAC = 0.967f

        private const val NOMINAL_POLL_MS = 1_000L
        private const val MAX_COVER_MS = 3_000L

        const val DEFAULT_BLOCKS = 16
        const val DEFAULT_BLOCK_SEC = 90

        /** ABBA: blocks 0 and 3 of every 4 are AutoTDP. */
        fun armFor(index: Int): Arm = if (index % 4 == 0 || index % 4 == 3) Arm.AUTO else Arm.STOCK

        /**
         * `blocks=<n> sec=<s> cap=<0|1> stock=<vendor|ambient>` in any order, any whitespace; unknown keys and bad values fall back to the
         * defaults. Blocks round up to whole ABBA quartets (a run always ends on
         * an AutoTDP block, i.e. on the user's saved binding) and clamp to 4..64; seconds clamp to 30..600.
         */
        fun parseConfig(text: String?): Config {
            val kv = text.orEmpty().split(Regex("\\s+")).mapNotNull { tok ->
                tok.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
            }.toMap()
            val blocks = (kv["blocks"]?.toIntOrNull() ?: DEFAULT_BLOCKS).coerceIn(4, 64).let { (it + 3) / 4 * 4 }
            val sec = (kv["sec"]?.toIntOrNull() ?: DEFAULT_BLOCK_SEC).coerceIn(30, 600)
            val cap = kv["cap"]?.trim() != "0"
            val bias = kv["bias"]?.let { b -> AutoTdpBias.entries.firstOrNull { it.name.equals(b.trim(), ignoreCase = true) } }
            val vendorStock = !kv["stock"]?.trim().equals("ambient", ignoreCase = true)
            return Config(blocks, sec, cap, bias, vendorStock)
        }

        /**
         * DEV-ONLY `files/pulse_ab/maxw` (`maxw=0,3`): the CPU clusters (policy ids) AutoTDP writes `scaling_max` to for
         * every session while the file exists — to A/B letting the late rail cap a cluster the 1.20 rule leaves alone
         * (the SD 8 Gen 2 perf cluster). Null = no override (unreadable, empty or no ids).
         */
        fun parseMaxWrite(text: String?): Set<Int>? =
            text?.substringAfter("maxw=")?.split(',', ' ', '\n')?.mapNotNull { it.trim().toIntOrNull() }?.toSet()
                ?.takeIf { it.isNotEmpty() }

        /**
         * DEV-ONLY `files/pulse_ab/bias` (`bias=SMOOTH`): the running AutoTDP session's bias, so a host script can rotate
         * the biases live without touching the saved per-game profile. Null = no override (absent, empty or unknown).
         */
        fun parseBiasFile(text: String?): AutoTdpBias? =
            text?.substringAfter("bias=")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { b -> AutoTdpBias.entries.firstOrNull { it.name.equals(b, ignoreCase = true) } }

        private fun f1(v: Float) = String.format(Locale.US, "%.1f", v)
        private fun f2(v: Float) = String.format(Locale.US, "%.2f", v)
    }
}
