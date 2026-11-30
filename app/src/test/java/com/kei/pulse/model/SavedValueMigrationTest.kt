package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C6: values saved by 1.19.6 that no supported panel can honor are rewritten to what the engine runs. */
class SavedValueMigrationTest {

    private val grid120 = listOf(30, 40, 60, 120)
    private val panel = listOf(60, 120)

    @Test fun `a 90 fps target becomes the 60 the engine already runs`() {
        assertEquals(60, SavedValueMigration.migrateFps(90, grid120))
        // and it agrees with the engine's own snap
        assertEquals(PerAppConfig.snapFpsTarget(90, grid120), SavedValueMigration.migrateFps(90, grid120))
    }

    @Test fun `a 45 fps target snaps to the nearest real cadence`() {
        assertEquals(40, SavedValueMigration.migrateFps(45, grid120))
    }

    @Test fun `valid targets and legacy Max are left alone`() {
        grid120.forEach { assertNull(SavedValueMigration.migrateFps(it, grid120)) }
        assertNull(SavedValueMigration.migrateFps(0, grid120))
    }

    @Test fun `an unreadable panel migrates nothing`() {
        assertNull(SavedValueMigration.migrateFps(90, emptyList()))
        val r = SavedValueMigration.migrateConfigs(listOf(PerAppConfig("a", refreshRateHz = 90)), grid120, emptyList())
        assertTrue(r.changed.isEmpty())
    }

    @Test fun `a 90 Hz per-app refresh becomes 120 - the same snap the apply uses`() {
        val r = SavedValueMigration.migrateConfigs(listOf(PerAppConfig("a", profileBinding = "tier:BALANCED", refreshRateHz = 90)), grid120, panel)
        assertEquals(120, r.changed.single().refreshRateHz)
        assertEquals("tier:BALANCED", r.changed.single().profileBinding)
    }

    @Test fun `only changed configs are returned, with their other fields intact`() {
        val keep = PerAppConfig("keep", profileBinding = "auto:tdp", fpsTarget = 60, measuredAvgW = 7.5f)
        val fix = PerAppConfig("fix", profileBinding = "auto:tdp", fpsTarget = 90, measuredAvgW = 9.1f)
        val r = SavedValueMigration.migrateConfigs(listOf(keep, fix), grid120, panel)
        assertEquals(listOf("fix"), r.changed.map { it.packageName })
        assertEquals(9.1f, r.changed.single().measuredAvgW, 0f)
        assertEquals(1, r.notes.size)
    }

    @Test fun `a 120 hidden by a Thor tile at 60 is NOT rewritten - migration uses the full panel grid`() {
        // The service passes the panel's FULL modes, so a tile-hidden 120 is valid and untouched.
        val r = SavedValueMigration.migrateConfigs(listOf(PerAppConfig("a", fpsTarget = 120, refreshRateHz = 120)), grid120, panel)
        assertTrue(r.changed.isEmpty())
    }
}
