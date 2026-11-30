package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The main window's automatic interface scale: fit the 960 × 540 dp design size, never larger, never below 80 %. */
class UiScaleTest {

    @Test fun `the Odin 3 and Portal draw the design at 87 percent`() {
        // 1920 × 1080 px at 369 dpi = 832 × 468 dp.
        assertEquals(832f / 960f, UiScale.factor(832f, 468f), 0.001f)
    }

    @Test fun `a screen at or above the design size is not scaled`() {
        assertEquals(1f, UiScale.factor(960f, 540f), 0f)
        assertEquals(1f, UiScale.factor(1280f, 720f), 0f)
    }

    @Test fun `the tighter side decides`() {
        // A 4:3 panel (Retroid Pocket class): the width is the tight side.
        assertEquals(0.9f, UiScale.factor(864f, 648f), 0.001f)
        // A very wide one: the height is.
        assertEquals(500f / 540f, UiScale.factor(1600f, 500f), 0.001f)
    }

    @Test fun `it never shrinks past 80 percent`() {
        assertEquals(UiScale.MIN, UiScale.factor(640f, 480f), 0f)
        assertEquals(UiScale.MIN, UiScale.factor(400f, 800f), 0f)
    }

    @Test fun `an unmeasured window is left alone`() {
        assertEquals(1f, UiScale.factor(0f, 0f), 0f)
        assertEquals(1f, UiScale.factor(Float.POSITIVE_INFINITY, 468f), 0f)
    }
}
