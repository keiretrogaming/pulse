package com.kei.pulse.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * setRate reports what really happened: 2.0.5 returned true even when the root write failed, and the Tune screen then
 * showed a refresh rate the panel didn't have (found in the 2026-12-21 reviews).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RefreshRateSetResultTest {

    @Test fun `a refresh write that failed reports failure`() {
        val refresh = RefreshRateController(root = { Result.failure(IllegalStateException("root channel down")) })
        assertFalse(refresh.setRate(120))
    }

    @Test fun `a refresh write that went through reports success`() {
        val sent = mutableListOf<String>()
        val refresh = RefreshRateController(root = { sent += it; Result.success("") })
        assertTrue(refresh.setRate(120))
        assertTrue(sent.single(), "120" in sent.single())
    }
}
