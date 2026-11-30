package com.kei.pulse.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PServer runs only about the first 256 bytes of an inline command (2026-11-14: in the per-tick GPU re-assert the
 * echo ending at char 242 landed while the chmod 444 starting at 244 never ran; AutoTDP's perf/prime caps never
 * reached the RP6). The packer keeps every inline chunk under the budget without dropping or reordering anything.
 */
class RootStatementsTest {

    private val minPath = "/sys/devices/system/cpu/cpufreq/policy7/scaling_min_freq"
    private val maxPath = "/sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq"
    /** The RP6 prime re-assert exactly as AutoTDP sends it every tick. */
    private val prime = listOf(
        "chmod 666 $minPath", "echo 595200 > $minPath", "chmod 444 $minPath",
        "chmod 666 $maxPath", "echo 1036800 > $maxPath", "chmod 444 $maxPath",
    )

    @Test fun `every chunk fits the budget`() =
        assertTrue(RootStatements.pack(prime).all { it.length <= RootStatements.INLINE_BUDGET })

    @Test fun `chunks rejoin to the original sequence`() =
        assertEquals(prime.joinToString("; "), RootStatements.pack(prime).joinToString("; "))

    @Test fun `an oversized statement is sent alone, never dropped`() {
        val big = "x".repeat(250)
        assertEquals(listOf("a", big, "b"), RootStatements.pack(listOf("a", big, "b")))
    }

    @Test fun `blank statements are dropped`() =
        assertEquals(listOf("a; b"), RootStatements.pack(listOf("a", " ", "", "b")))

    @Test fun `nothing packs to nothing`() =
        assertEquals(emptyList<String>(), RootStatements.pack(emptyList()))

    @Test fun `a failed chunk stops the rest and fails the call`() {
        val sent = mutableListOf<String>()
        var n = 0
        val r = RootStatements.runPacked(prime) {
            sent += it
            if (++n == 2) Result.failure(IllegalStateException("hung")) else Result.success(null)
        }
        assertTrue(r.isFailure)
        assertEquals(2, sent.size)
    }

    @Test fun `all chunks are sent in order on success`() {
        val sent = mutableListOf<String>()
        assertTrue(RootStatements.runPacked(prime) { sent += it; Result.success(null) }.isSuccess)
        assertEquals(RootStatements.pack(prime), sent)
    }
}
