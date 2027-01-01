package com.kei.pulse.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * On a device whose refresh setting was never set, PULSE's own 120/120 has to be deleted afterwards. PULSE could never see
 * that case: Android prints "null" for it, and the root layer already turns that into a null reply.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RefreshNeverSetTest {
    private fun unset(reply: Result<String?>) = RefreshRateController(root = { reply }).peakSettingUnset()

    @Test fun `a successful read with no value means never set`() {
        assertTrue(unset(Result.success(null)))
        assertTrue(unset(Result.success("")))
        assertTrue(unset(Result.success("null")))
    }

    @Test fun `a value, or a read that failed, does not`() {
        assertFalse(unset(Result.success("120.0")))
        assertFalse(unset(Result.failure(IllegalStateException("root channel down"))))
    }
}
