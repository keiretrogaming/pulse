package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The restore-verify governor check must read EVERY CPU policy: 2026-11-14 the governor write only ever reached
 * policy 0 (PServer ran a prefix of the joined command), and the old check read policy 0 alone — so a half-applied
 * restore reported ok=true by construction.
 */
class GovernorTruthTest {

    @Test fun `a cluster left on another governor is a miss naming that policy`() =
        assertEquals(
            listOf("gov:policy3=performance!=walt", "gov:policy7=performance!=walt"),
            GovernorTruth.misses("walt", mapOf(0 to "walt", 3 to "performance", 7 to "performance")),
        )

    @Test fun `every cluster on the wanted governor is clean`() =
        assertEquals(emptyList<String>(), GovernorTruth.misses("walt", mapOf(0 to "walt", 6 to "walt")))

    @Test fun `an unreadable policy is not a miss`() =
        assertEquals(emptyList<String>(), GovernorTruth.misses("walt", mapOf(0 to "walt", 6 to null)))
}
