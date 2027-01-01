package com.kei.pulse.model

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A global tier picked mid-game must survive the game-exit restore. */
class RestoreRetargetTest {

    private val captured = PerAppRestoreState(
        values = mapOf(0 to 2_227_200, 6 to 2_841_600),
        appliedDisplayProfileId = ProfileStateResolver.MANUAL_PROFILE_ID,
        activeTierLabel = PowerTier.CUSTOM.label,
        fanMode = 4,
        refreshRateHz = 120,
        governor = "walt",
    )

    @Test fun `the exit restore lands on the tier picked mid-game`() {
        val after = captured.retargetedTo(PowerTier.BALANCED)
        assertEquals(PowerTier.BALANCED, after.reapplyTierOrNull)
        assertEquals(PowerTier.BALANCED.label, after.activeTierLabel)
    }

    @Test fun `fan and refresh captures are kept - a tier sets neither`() {
        val after = captured.retargetedTo(PowerTier.POWER_SAVING)
        assertEquals(4, after.fanMode)
        assertEquals(120, after.refreshRateHz)
    }

    @Test fun `the old governor is dropped so the re-applied tier's own governor stands`() {
        assertNull(captured.retargetedTo(PowerTier.MAX).governor)
    }

    @Test fun `an untouched snapshot restores the capture as before`() {
        assertNull(captured.reapplyTierOrNull)
    }

    @Test fun `snapshots stored by older builds still decode and mean 'restore the capture'`() {
        val json = Json { ignoreUnknownKeys = true }
        val old = """{"values":{"0":2227200},"activeTierLabel":"Custom","fanMode":4}"""
        val decoded = json.decodeFromString<PerAppRestoreState>(old)
        assertNull(decoded.reapplyTierOrNull)
        assertEquals("the Thor gives its panel back, as before", false, decoded.refreshPicked)
        assertEquals(PowerTier.CUSTOM.label, decoded.activeTierLabel)
        // and the new field round-trips
        val round = json.decodeFromString<PerAppRestoreState>(json.encodeToString(captured.retargetedTo(PowerTier.CUSTOM)))
        assertEquals(PowerTier.CUSTOM, round.reapplyTierOrNull)
    }

    @Test fun `an unknown stored tier name is treated as no retarget`() {
        assertNull(captured.copy(reapplyTier = "NOT_A_TIER").reapplyTierOrNull)
    }
}
