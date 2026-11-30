package com.kei.pulse.data

import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.PerAppConfig
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C5 (2026-11-14 audit): one entry this build can't read used to make the WHOLE profile list read as empty,
 * and the next save wrote `[]` back — every profile gone. A bad entry now costs only itself and survives.
 */
class PerAppConfigCodecTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val good1 = """{"packageName":"com.unknownworlds.subnautica","profileBinding":"auto:tdp"}"""
    private val good2 = """{"packageName":"com.playdigious.loophero","profileBinding":"tier:BALANCED"}"""
    // A bias name this build doesn't know (a newer build's value after a downgrade).
    private val badEnum = """{"packageName":"app.gamenative","profileBinding":"auto:tdp","bias":"TURBO"}"""
    // A wrong type for a known field.
    private val badType = """{"packageName":"com.example.game","fpsTarget":"sixty"}"""

    @Test fun `every readable entry survives one unreadable neighbour`() {
        val d = PerAppConfigCodec.decode(json, "[$good1,$badEnum,$good2]")
        assertEquals(listOf("com.unknownworlds.subnautica", "com.playdigious.loophero"), d.configs.map { it.packageName })
        assertEquals(1, d.kept.size)
        assertNull(d.unreadable)
    }

    @Test fun `a write carries the unreadable entry through untouched`() {
        val d = PerAppConfigCodec.decode(json, "[$good1,$badEnum,$badType]")
        val written = PerAppConfigCodec.encode(json, d.configs, d.kept)
        val again = PerAppConfigCodec.decode(json, written)
        assertEquals(1, again.configs.size)
        assertEquals(2, again.kept.size)
        assertTrue("TURBO" in written)
    }

    @Test fun `saving that app's profile supersedes its unreadable entry - no duplicate later`() {
        val d = PerAppConfigCodec.decode(json, "[$good1,$badEnum]")
        val fresh = PerAppConfig(packageName = "app.gamenative", profileBinding = "auto:tdp", bias = AutoTdpBias.SMOOTH)
        val written = PerAppConfigCodec.encode(json, d.configs + fresh, d.kept, replacedPackages = setOf("app.gamenative"))
        val again = PerAppConfigCodec.decode(json, written)
        assertEquals(0, again.kept.size)
        assertEquals(AutoTdpBias.SMOOTH, again.configs.single { it.packageName == "app.gamenative" }.bias)
    }

    @Test fun `a list that isn't even JSON is reported, not silently read as empty`() {
        val d = PerAppConfigCodec.decode(json, "[{\"packageName\":")
        assertTrue(d.configs.isEmpty())
        assertNotNull(d.unreadable)
    }

    @Test fun `nothing stored is an empty list, not an error`() {
        val d = PerAppConfigCodec.decode(json, null)
        assertTrue(d.configs.isEmpty())
        assertTrue(d.kept.isEmpty())
        assertNull(d.unreadable)
    }

    @Test fun `a fully readable list round-trips exactly`() {
        val d = PerAppConfigCodec.decode(json, "[$good1,$good2]")
        val again = PerAppConfigCodec.decode(json, PerAppConfigCodec.encode(json, d.configs, d.kept))
        assertEquals(d.configs, again.configs)
    }

    @Test fun `the package of a raw entry is read without decoding the rest`() {
        val d = PerAppConfigCodec.decode(json, "[$badType]")
        assertEquals("com.example.game", PerAppConfigCodec.packageOf(d.kept.single()))
    }
}
