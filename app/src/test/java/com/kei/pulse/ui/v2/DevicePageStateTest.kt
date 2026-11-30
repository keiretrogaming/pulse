package com.kei.pulse.ui.v2

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Device page's controller keys: Y opens / closes the spec sheet; L1 / R1 change section only inside it. */
class DevicePageStateTest {
    private fun state() = DevicePageState().apply { sectionCount = 7 }

    @Test fun y_togglesTheSheet_andMarksTheReturn() {
        val s = state()
        assertTrue(s.onKey(KeyEvent.KEYCODE_BUTTON_Y))
        assertTrue(s.sheetOpen)
        assertTrue(s.keyDriven)
        assertTrue(s.onKey(KeyEvent.KEYCODE_BUTTON_Y))
        assertFalse(s.sheetOpen)
        assertTrue(s.returningFromSheet)
    }

    @Test fun shoulders_switchPagesOutsideTheSheet_andSectionsInsideIt() {
        val s = state()
        assertFalse(s.onKey(KeyEvent.KEYCODE_BUTTON_R1)) // not used: the rail's page switching gets it
        assertEquals(0, s.section)
        s.onKey(KeyEvent.KEYCODE_BUTTON_Y)
        assertTrue(s.onKey(KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals(1, s.section)
        s.section = 0
        assertTrue(s.onKey(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(6, s.section) // wraps
    }

    @Test fun touchOpen_isNotControllerDriven_andResetClosesTheSheet() {
        val s = state()
        s.onKey(KeyEvent.KEYCODE_BUTTON_Y)
        s.closeSheet()
        s.openSheet()
        assertFalse(s.keyDriven)
        s.reset()
        assertFalse(s.sheetOpen)
        assertFalse(s.returningFromSheet)
        assertFalse(s.onKey(KeyEvent.KEYCODE_BUTTON_A))
    }
}
