package com.kei.pulse.data

import com.kei.pulse.model.ControllerRail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Golden replay for B3 (RAISE_WRITTEN_ONLY): the 2026-07-15 Megabonk "regressed" Odin capture — 349 ticks of a
 * session that thrashed the perf cluster and chased the idle GPU — replayed through the current controller WITH the
 * rail. Open-loop (the recorded fps does not respond to the replayed caps), so this pins DECISIONS, never outcomes:
 * the prime (policy 6, never max-written) stays at its floor on every tick, no action is spent on it, and the full
 * action + caps trajectory is pinned so any later change to the railed path is reviewed on purpose.
 *
 * Fixture: `app/src/test/resources/autotdp/megabonk_odin3_efficient60_regressed.logcat`.
 */
class MegabonkOdin3RegressedRailFixtureTest {

    private fun load(): String =
        javaClass.getResourceAsStream("/autotdp/megabonk_odin3_efficient60_regressed.logcat")!!.bufferedReader().readText()

    private val rail = setOf(ControllerRail.RAISE_WRITTEN_ONLY)

    @Test
    fun theUnwrittenPrimeNeverMovesOffItsFloor() {
        val r = AutoTdpReplay.replay(load(), rail)
        assertTrue(r.outcomes.size > 300)
        // tick 0 is seeded from the recording (its prime 95); from the first step on, the prime sits at its floor
        r.outcomes.drop(1).forEach { o ->
            assertEquals("tick ${o.index}", AutoTuneController.CPU_MIN_PERCENT, o.replayedCaps[6])
        }
    }

    @Test
    fun theRailChangesDecisionsOnRealInputs() {
        val railed = AutoTdpReplay.replay(load(), rail)
        val legacy = AutoTdpReplay.replay(load())
        // Recorded 2026-11-21 (open-loop, informational): legacy {HOLD=176, RAISE=79, TRIM=94}, prime moves 15 (no-ops on
        // hardware), mean main-cluster cap 60.7 %; railed {HOLD=188, RAISE=74, TRIM=87}, prime moves 0, mean main 68.1 % —
        // the raises the prime used to absorb now reach the cluster that moves. The main cluster still thrashes (136 moves):
        // that is the harvest/regret behaviour B4/B5 address, not this rail.
        assertTrue("the rail is not a no-op on this capture", railed.replayedActions != legacy.replayedActions ||
            railed.outcomes.map { it.replayedCaps } != legacy.outcomes.map { it.replayedCaps })
    }

    @Test
    fun railedTrajectoryIsPinned() {
        val r = AutoTdpReplay.replay(load(), rail)
        val counts = r.replayedActions.groupingBy { it }.eachCount().toSortedMap()
        val trajectory = r.outcomes.joinToString(";") { o -> o.replayedAction + o.replayedCaps.toSortedMap() }
        assertEquals(EXPECTED_COUNTS, counts.toString())
        assertEquals(EXPECTED_HASH, trajectory.hashCode())
    }

    private companion object {
        const val EXPECTED_COUNTS = "{HOLD=188, RAISE=74, TRIM=87}"
        const val EXPECTED_HASH = 463776332
    }
}
