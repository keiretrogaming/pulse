package com.kei.pulse.data

import com.kei.pulse.model.CapMechanism
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A cap is forgotten only when it was really cleared: a dead root channel used to count as cleared, and the game stayed capped. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FrameLimiterClearTest {
    private val capping = CapMechanism.entries.filter { it != CapMechanism.NONE }

    @Test fun `a clear whose root call failed is not a clear`() {
        capping.forEach { m ->
            assertFalse("$m", FrameLimiter.clear(m, "com.a.game", run = { Result.failure(IllegalStateException("down")) }))
        }
    }

    @Test fun `a clear that prints nothing worked`() {
        for (silent in listOf("", null)) capping.forEach { m ->
            assertTrue("$m reply=$silent", FrameLimiter.clear(m, "com.a.game", run = { Result.success(silent) }))
        }
    }

    @Test fun `one failed command out of several is not a clear`() {
        var n = 0
        val flaky: (String) -> Result<String?> = { if (n++ == 0) Result.success("") else Result.failure(IllegalStateException("down")) }
        assertFalse(FrameLimiter.clear(CapMechanism.GAME_MODE_OVERLAY, "com.a.game", run = flaky))
    }
}
