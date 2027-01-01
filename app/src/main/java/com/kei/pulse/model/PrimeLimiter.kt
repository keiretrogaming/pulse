package com.kei.pulse.model

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * How fast the AYANEO's two prime cores may run under AutoTDP (owner's choice, 2026-12-29). Left alone they sat at their
 * limit all the time in Queen's Domain: 12.9 W, against 10.7 W at 3.07 GHz and 10.1 W at 2.65 GHz, all at 60 fps. So: start
 * near 3.1 GHz, go one step lower while frames are on time, give clock back when they are not.
 *
 * AutoTDP, over its watt goal, answers fps under the target by cutting the GPU, and can stay there (PrimeLimitLoopTest: 40 fps
 * for good). So a step is only taken when the cores have [ROOM] there. A load that jumps far above that still costs one slow
 * reading (2 s) before the clock is back.
 *
 * It runs BESIDE AutoTDP's controller, which neither knows about it nor changes for it: AutoTDP never writes the prime's max.
 * One [step] per controller step (about 2 s). Pure; the watcher service writes [limitKhz] to the device ([PrimeLimitFile]).
 *
 * [steps] = the cluster's clocks (kHz); [startPercent] and [floorPercent] of the top one say where it starts and the lowest it
 * goes: the lowest clock that was measured.
 */
class PrimeLimiter(steps: List<Int>, startPercent: Int, floorPercent: Int) {

    data class Input(
        val fps: Float?,
        /** The fps is the last good one, repeated. */
        val fpsIsHeld: Boolean,
        val targetFps: Int,
        /** Late frames since the last step; null = not counted. */
        val late: Int?,
        /** The busiest prime core, 0-100, at [primeClockKhz]. */
        val primeBusy: Int?,
        val primeClockKhz: Int?,
        val gpuBusy: Int?,
        /** Too hot to give any clock back. */
        val hot: Boolean,
        /** AutoTDP has changed nothing for a few steps: what the frames do now is not its doing. */
        val quiet: Boolean,
        /** The prime cores are switched off. */
        val parked: Boolean,
    )

    private val steps = steps.distinct().sorted()
    private val start = nearest(startPercent)
    private val floor = nearest(floorPercent)
    private val usable = this.steps.size >= 4 && floor <= start && start < this.steps.lastIndex

    /** The step it is at; null = no limit. */
    private var at: Int? = null

    /** The clock the prime cores may reach now; null = PULSE sets no limit. */
    val limitKhz: Int? get() = at?.let { steps[it] }

    /** What the last change was for, in a word (the log). */
    var why = "-"
        private set

    private var now = 0
    private var drawn = 0
    private var blank = 0
    private var resume: Int? = null

    private var smooth = 0
    private var settled = 0
    private var smoothLate = 0

    /** Until then a step down is on trial. */
    private var trialUntil = 0
    private var restUntil = 0
    private val lateSeen = ArrayDeque<Boolean>()
    private val trickle = ArrayDeque<Int>()
    private var slow = 0

    /** A step that was too low is not tried again before then, and each time it is, the wait doubles. */
    private class Wait { var since = 0; var until = 0; var times = 0 }
    private val tooLow = mutableMapOf<Int, Wait>()

    /** Taking the limit off did not help: the prime cores are not what holds the game back. */
    private val noUse = Wait()
    private var noUseBusy = 0
    private var fine = 0

    /** The limit was just taken off: did that help? */
    private class Opened(val from: Int, val since: Int, val fps: Float, val late: Float)
    private var opened: Opened? = null
    private val recentFps = ArrayDeque<Float>()
    private val recentLate = ArrayDeque<Int>()
    private val recentBusy = ArrayDeque<Int>()

    fun step(i: Input) {
        if (!usable || i.fpsIsHeld || i.parked) return
        now++
        val fps = i.fps?.takeIf { it > 0f }
        if (i.targetFps <= 0) return whole("no-target", next = null)
        if (fps == null) {
            // A loading screen: every core may help. The limit comes back a little after the picture does.
            if (++blank >= BLANK) whole("no-picture", next = at ?: resume)
            return
        }
        blank = 0
        val busy = i.primeBusy ?: 0
        remember(recentFps, fps)
        remember(recentLate, i.late ?: 0)
        remember(recentBusy, busy)
        if (++drawn < WARMUP) return
        if (drawn == WARMUP) {
            move(lowestWithRoom(resume ?: start, i.primeClockKhz ?: steps.last()), "start")
            resume = null
            return
        }

        val onTarget = fps >= i.targetFps * ON_TARGET
        val late = i.late != null && i.late >= maxOf(LATE_MIN, i.targetFps / LATE_PER_TARGET)
        // At its own limit the GPU is what holds the game back, unless the prime cores are nearly flat out as well.
        val primeMatters = (i.gpuBusy ?: 0) < GPU_FULL || busy >= BUSY_TOO
        judgeOpened(i.targetFps)
        // "It did not help" was said of one scene. Frames on time again, or cores with clearly more to do: that scene is over.
        fine = if (onTarget && !late) fine + 1 else 0
        if (fine >= FINE || busy >= noUseBusy + BUSIER) noUse.until = now

        val limit = at
        if (limit != null) {
            // Starved: no time for one step after the other.
            if (!i.hot && now >= noUse.until && busy >= BUSY_TOO && (!onTarget || busy >= STARVED)) {
                block(limit, starved = true)
                return open(limit, "slow")
            }
            if (now <= trialUntil && (late || !onTarget && primeMatters || busy >= FLAT_OUT)) {
                block(limit)
                move((limit + 1).takeIf { it < steps.lastIndex }, "undo")
                return
            }
            slow = if (!onTarget && primeMatters) slow + 1 else 0
            if (!i.hot) {
                if (slow >= SLOW && now >= noUse.until) return open(limit, "slow")
                if (now > restUntil) {
                    lateSeen.addLast(late && primeMatters)
                    if (lateSeen.size > LATE_OF) lateSeen.removeFirst()
                    trickle.addLast(if (primeMatters) i.late ?: 0 else 0)
                    if (trickle.size > SMOOTH) trickle.removeFirst()
                    if (busy >= FLAT_OUT) return raise(limit, "busy", starved = true)
                    if ((lateSeen.count { it } >= LATE_IN || trickle.sum() > TRICKLE) && now >= noUse.until) return raise(limit, "late")
                }
            }
        }

        // Above the start: no reason to wait for a smooth stretch once the cores have time to spare lower down. With the GPU
        // holding the game back they would only take watts that AutoTDP could give the GPU.
        if ((limit == null || limit > start) && opened == null && now > trialUntil) {
            settled = if (!primeMatters || onTarget && !late) settled + 1 else 0
            if (settled >= SETTLED && drop(i.primeClockKhz, evenBlocked = !primeMatters)) return
        }
        if (i.late == null || late || !onTarget || !i.quiet) return forgetSmooth()
        smooth++
        smoothLate += i.late
        if (smoothLate > SMOOTH_LATE) return forgetSmooth()
        if (limit != null && smooth >= SMOOTH) down(limit)
    }

    /** One step lower. */
    private fun down(limit: Int) {
        val next = limit - 1
        if (next < floor || blocked(next) || !hasRoom(next, steps[limit])) return
        move(next, "smooth")
        trialUntil = now + TRIAL
    }

    /** From above the start (or no limit) straight to the lowest step from there with room; false = it stays. */
    private fun drop(clockKhz: Int?, evenBlocked: Boolean): Boolean {
        val clock = minOf(limitKhz ?: Int.MAX_VALUE, clockKhz ?: steps.last())
        val next = (start until (at ?: steps.lastIndex)).firstOrNull { (evenBlocked || !blocked(it)) && hasRoom(it, clock) }
        // A step above the clock they really reach (heat can hold them lower) would not be felt.
        if (next == null || steps[next] >= clock) return false
        move(next, "room")
        trialUntil = now + TRIAL
        return true
    }

    /**
     * Would the prime cores still have time to spare at [step]? Measured from 4.2 down to 2.65 GHz (2026-12-29): 58 % busy
     * became 70 %, not 92 %, for much of their time goes into waiting for memory. The root is still on the careful side of that.
     */
    private fun hasRoom(step: Int, clockKhz: Int) =
        (recentBusy.maxOrNull() ?: 0) * sqrt(maxOf(1.0, clockKhz.toDouble() / steps[step])) < ROOM

    /** From [from] up; null = none below the top. */
    private fun lowestWithRoom(from: Int, clockKhz: Int): Int? =
        (from until steps.lastIndex).firstOrNull { !blocked(it) && hasRoom(it, clockKhz) }

    /** More clock. If the last raise was not enough, or there is only the top left, the limit goes. */
    private fun raise(limit: Int, reason: String, starved: Boolean = false) {
        block(limit, starved)
        if (now <= lastRaise + RAISED_LATELY || limit + 1 >= steps.lastIndex) return open(limit, reason)
        lastRaise = now
        move(limit + 1, reason)
        restUntil = now + REST
    }

    private var lastRaise = -1000

    private fun open(limit: Int, reason: String) {
        // A game that is held back needs an answer to "did it help"; cores working flat out are their own answer.
        opened = if (reason == "busy") null else Opened(limit, now, recentFps.average().toFloat(), recentLate.average().toFloat())
        move(null, reason)
    }

    private fun judgeOpened(target: Int) {
        val o = opened ?: return
        if (now < o.since + TRY_OPEN) return
        opened = null
        val lastFps = recentFps.takeLast(2)
        val lastLate = recentLate.takeLast(2)
        val limitLate = maxOf(LATE_MIN, target / LATE_PER_TARGET)
        val stillSlow = lastFps.all { it < target * ON_TARGET } && lastFps.average() < o.fps * HELPED
        val stillLate = lastFps.none { it < target * ON_TARGET } && lastLate.all { it >= limitLate } && lastLate.average() > o.late * LESS_LATE
        if (!stillSlow && !stillLate) return
        wait(noUse, maxDoublings = 2)
        noUseBusy = recentBusy.lastOrNull() ?: 0
        fine = 0
        tooLow.values.removeAll { it.since >= o.since - RAISED_LATELY } // those steps were not to blame either
        move(o.from, "no-help")
    }

    private fun whole(reason: String, next: Int?) {
        resume = next
        drawn = 0
        opened = null
        recentFps.clear()
        recentLate.clear()
        recentBusy.clear()
        if (at != null) move(null, reason)
    }

    private fun move(to: Int?, reason: String) {
        at = to
        why = reason
        trialUntil = 0
        slow = 0
        settled = 0
        lateSeen.clear()
        trickle.clear()
        forgetSmooth()
    }

    private fun forgetSmooth() {
        smooth = 0
        smoothLate = 0
    }

    /** Too low lately, or lower than one that was. */
    private fun blocked(step: Int) = tooLow.any { (low, w) -> low >= step && now < w.until }

    /** Too little clock shows in the load, and so does the end of it: a [starved] step may be tried again much sooner. */
    private fun block(step: Int, starved: Boolean = false) = wait(tooLow.getOrPut(step) { Wait() }, if (starved) STARVED_WAIT else FIRST_WAIT)

    private fun wait(w: Wait, first: Int = FIRST_WAIT, maxDoublings: Int = MAX_DOUBLINGS) {
        w.since = now
        w.until = now + (first shl w.times.coerceAtMost(maxDoublings))
        w.times++
    }

    private fun <T> remember(list: ArrayDeque<T>, value: T) {
        list.addLast(value)
        if (list.size > RECENT) list.removeFirst()
    }

    private fun nearest(percent: Int): Int {
        val want = (steps.lastOrNull() ?: 0).toLong() * percent / 100
        return steps.indices.minByOrNull { abs(steps[it] - want) } ?: 0
    }

    companion object {
        /** Of the AYANEO's 4.32 GHz: 3.07 and 2.65 GHz, both measured (2026-12-29). */
        const val START_PERCENT = 71
        const val FLOOR_PERCENT = 61

        // Counted in steps of about 2 s.
        private const val WARMUP = 10
        private const val BLANK = 2
        private const val SMOOTH = 10
        private const val SETTLED = 3
        private const val TRIAL = 5
        private const val REST = 2
        private const val RAISED_LATELY = 10
        private const val TRY_OPEN = 3
        private const val RECENT = 3
        private const val FIRST_WAIT = 36
        private const val STARVED_WAIT = 30
        private const val MAX_DOUBLINGS = 4

        /** Late frames in one step that count: 3 of 120 at 60 fps. Standing still, the game had 0.1 to 0.6 by itself. */
        private const val LATE_MIN = 3
        private const val LATE_PER_TARGET = 20
        private const val LATE_IN = 2
        private const val LATE_OF = 3

        /** More than this over a smooth stretch and it is not one. */
        private const val SMOOTH_LATE = 6

        /** Late frames over [SMOOTH] steps that are too many even if no single step had 3: 45 a minute, the game's own were 5 to 11. */
        private const val TRICKLE = 15
        private const val FINE = 4
        private const val BUSIER = 10
        private const val SLOW = 3
        private const val ON_TARGET = 0.95f
        private const val HELPED = 1.03
        private const val LESS_LATE = 0.6

        private const val FLAT_OUT = 90
        private const val STARVED = 97
        private const val ROOM = 75
        private const val BUSY_TOO = 80
        private const val GPU_FULL = 90
    }
}
