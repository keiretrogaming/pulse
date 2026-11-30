package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the SESSION-header format: one space-free `key=value` token per field (so it can't corrupt the durable
 * log's one-record-per-line contract, even when model/SoC/version carry spaces), and every identity/lever
 * field is present (so a pulled log always self-describes its device).
 */
class SessionHeaderTest {

    private fun sample() = SessionHeader(
        versionName = "1.19.7", versionCode = 304, model = "AYN Odin3", soc = "Dragonwing Q8",
        sdk = 35, pserver = true, dualPanel = false, customFan = true, comboEnabled = false,
    )

    @Test
    fun serializeIsSpaceFreeKeyValueTokens() {
        val tokens = sample().serialize().split(" ")
        assertEquals(SessionHeader.FIELD_COUNT, tokens.size)
        tokens.forEach { assertTrue("token '$it' is not key=value", it.contains("=")) }
    }

    @Test
    fun spacesInModelAndSocAreCollapsed_soTheyCannotSplitTheLine() {
        val s = sample().serialize()
        assertEquals(SessionHeader.FIELD_COUNT, s.split(" ").size) // still exactly one token per field
        assertTrue(s.contains("model=AYN_Odin3"))
        assertTrue(s.contains("soc=Dragonwing_Q8"))
    }

    @Test
    fun blankOrWhitespaceValuesBecomeTheSentinel() {
        val s = sample().copy(model = "  ", soc = "").serialize()
        assertTrue(s.contains("model=-"))
        assertTrue(s.contains("soc=-"))
    }

    @Test
    fun carriesEveryIdentityAndLeverField() {
        val s = sample().serialize()
        listOf("ver=1.19.7", "vc=304", "sdk=35", "pserver=true", "dualPanel=false", "customFan=true", "combo=false")
            .forEach { assertTrue("missing '$it'", s.contains(it)) }
    }
}
