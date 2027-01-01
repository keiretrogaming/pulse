package com.kei.pulse.overlay

import com.kei.pulse.data.FanController
import org.junit.Assert.assertEquals
import org.junit.Test

/** Quick Access's Fan mode row was blank whenever PULSE held no fan mode, though the fan always runs in one (2026-12-21). */
class QuickAccessFanSelectionTest {
    private val modes = listOf(FanController.SILENT, FanController.SMART, FanController.SPORT, FanController.CUSTOM)

    @Test fun `the user's pick is filled, whatever the fan reads`() {
        assertEquals(FanSelection(3, filled = true), FanSelection.of(modes, managed = FanController.CUSTOM, live = FanController.SMART))
    }

    @Test fun `with no pick the fan's own mode is outlined`() {
        assertEquals(FanSelection(1, filled = false), FanSelection.of(modes, managed = null, live = FanController.SMART))
    }

    @Test fun `an unknown or unreadable mode selects nothing`() {
        assertEquals(-1, FanSelection.of(modes, managed = null, live = null).index)
        assertEquals(-1, FanSelection.of(modes, managed = null, live = 0).index)
    }
}
