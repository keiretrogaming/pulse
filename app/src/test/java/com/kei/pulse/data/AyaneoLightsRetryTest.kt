package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * AYANEO's lights: a write that failed (xsu busy) must be retried, never recorded as shown. 2.0.5 recorded it, so the
 * lights stayed wrong until the 8 s re-check (found in the 2026-12-21 reviews).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AyaneoLightsRetryTest {

    private var batches = 0
    private var failNext = true

    private fun lights() = AyaneoLights(
        context = null,
        prefs = null,
        statements = { _ ->
            batches++
            if (failNext) { failNext = false; Result.failure(IllegalStateException("xsu busy")) } else Result.success(Unit)
        },
        // open | mode | color | brightness, as AYANEO's settings read back
        rootRead = { "false|0|255,0,0|50" },
    )

    @Test fun `a failed light write is retried on the next update`() {
        val aya = lights()
        aya.show(0, 255, 0, 1f)
        aya.show(0, 255, 0, 1f)
        assertEquals(2, batches)
    }

    @Test fun `a light write that worked is not repeated`() {
        failNext = false
        val aya = lights()
        aya.show(0, 255, 0, 1f)
        aya.show(0, 255, 0, 1f)
        assertEquals(1, batches)
    }
}
