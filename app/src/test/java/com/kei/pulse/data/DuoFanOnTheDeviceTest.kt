package com.kei.pulse.data

import com.kei.pulse.model.FanCurve
import com.kei.pulse.model.FanHardware
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowBuild

/**
 * The Duo's fan scale reaches the device: from the name Android gives, through the one function every fan path asks for its
 * scale (Custom, setMode, the calibration sweep, the percent shown). FanHardwareTest alone still passed with either link cut
 * (review, 2026-12-26).
 */
@RunWith(RobolectricTestRunner::class)
class DuoFanOnTheDeviceTest {

    @Test
    fun `a Duo is recognised by the name Android gives and gets Retroid's scale`() {
        ShadowBuild.setManufacturer("Moorechip")
        ShadowBuild.setModel("Retroid Pocket Duo Lite Plus")
        val fan = FanHardware.detect()
        assertEquals(FanHardware.DUO_LITE_PLUS, fan)
        val period = FanCurveController.readPeriodFromDevice(fan)
        assertEquals(30_000, period)
        assertEquals("the calibration sweep's and the heat floor's top", 30_000, FanCurve.percentToDuty(100, period!!))
    }

    @Test
    fun `the other handhelds keep the scale their own firmware reports`() {
        ShadowBuild.setManufacturer("Moorechip")
        ShadowBuild.setModel("Retroid Pocket Nova")
        assertEquals(FanHardware.AYN, FanHardware.detect())
    }
}
