package com.kei.pulse.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** B5: the per-game knee record — its key, its JSON round trip, and the bound on how many are kept. */
class KneeMemoryTest {

    @Test fun `the key separates target, bias, sensor and chip`() {
        val k = KneeMemory.key("com.droiddeck.launcher", AutoTdpBias.EFFICIENT, 60, "CQ8725S")
        assertEquals(EfficiencyBaseline.key("com.droiddeck.launcher", AutoTdpBias.EFFICIENT, 60) + "|l2|CQ8725S", k)
        assertNotEquals(k, KneeMemory.key("com.droiddeck.launcher", AutoTdpBias.SMOOTH, 60, "CQ8725S"))
        assertNotEquals(k, KneeMemory.key("com.droiddeck.launcher", AutoTdpBias.EFFICIENT, 40, "CQ8725S"))
        assertNotEquals(k, KneeMemory.key("com.droiddeck.launcher", AutoTdpBias.EFFICIENT, 60, "QCS8550"))
        assertTrue(KneeMemory.key("p", AutoTdpBias.BALANCED, 30, null).endsWith("|l2|-"))
        // v2 (field 1): knees learned before the clock-aware headroom + target-capped regret fixes are dropped
    }

    @Test fun `it round-trips through JSON and clamps on the way out`() {
        val m = KneeMemory.of(mapOf(0 to 70, -100 to 55), mapOf(0 to 75, 6 to 35, -100 to 60), 1234L)
        val json = Json.encodeToString(mapOf("k" to m))
        val back = Json.decodeFromString<Map<String, KneeMemory>>(json)["k"]!!
        assertEquals(m, back)
        assertEquals(mapOf(0 to 70, -100 to 55), back.floorsById())
        assertEquals(mapOf(0 to 75, 6 to 35, -100 to 60), back.goodCapsById())
        // a corrupt or hand-edited value never escapes 0..100; a non-numeric id is dropped
        val odd = KneeMemory(floors = mapOf("0" to 250, "x" to 50, "-100" to -5))
        assertEquals(mapOf(0 to 100, -100 to 0), odd.floorsById())
    }

    @Test fun `an unsafe session saves no good caps`() {
        assertTrue(KneeMemory.of(mapOf(0 to 70), null, 1).goodCaps.isEmpty())
    }

    @Test fun `the store keeps the newest keys only`() {
        var all = emptyMap<String, KneeMemory>()
        for (i in 0 until KneeMemory.MAX_KEYS + 10) all = KneeMemory.put(all, "k$i", KneeMemory(savedAtMs = i.toLong()))
        assertEquals(KneeMemory.MAX_KEYS, all.size)
        assertTrue("the oldest went first", "k0" !in all && "k${KneeMemory.MAX_KEYS + 9}" in all)
        // re-saving an existing key replaces it in place
        val again = KneeMemory.put(all, "k20", KneeMemory(floors = mapOf("0" to 60), savedAtMs = 999))
        assertEquals(KneeMemory.MAX_KEYS, again.size)
        assertEquals(mapOf(0 to 60), again["k20"]!!.floorsById())
    }

    @Test fun `an unsafe session keeps the good caps an earlier safe one remembered`() {
        // review fix: replacing the entry wholesale dropped them, and the next launch fell back to a thermal end state
        val calm = KneeMemory.of(mapOf(0 to 70), mapOf(0 to 75, -100 to 60), 1)
        val unsafe = KneeMemory.of(mapOf(0 to 80), null, 2)
        val merged = KneeMemory.put(mapOf("k" to calm), "k", unsafe)["k"]!!
        assertEquals("the newer knee wins", mapOf(0 to 80), merged.floorsById())
        assertEquals("the older good caps survive", mapOf(0 to 75, -100 to 60), merged.goodCapsById())
        // a newer safe session's good caps replace them
        val safe = KneeMemory.of(mapOf(0 to 65), mapOf(0 to 70), 3)
        assertEquals(mapOf(0 to 70), KneeMemory.put(mapOf("k" to merged), "k", safe)["k"]!!.goodCapsById())
    }
}
