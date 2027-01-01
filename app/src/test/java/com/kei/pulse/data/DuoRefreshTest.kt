package com.kei.pulse.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/**
 * On the Retroid Pocket Duo Lite Plus both screens are left to Android: PULSE writes no refresh setting there, and the
 * foreground and fps readers treat it as a two-screen device. Every other model keeps its own path.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DuoRefreshTest {

    @Test fun `the Duo never writes a refresh setting`() {
        ShadowBuild.setModel("Retroid Pocket Duo Lite Plus")
        val writes = mutableListOf<String>()
        val refresh = RefreshRateController(root = { writes += it; Result.success("") })
        refresh.setRate(60)
        refresh.setRate(120)
        refresh.restoreCaptured(120)
        refresh.restoreStock(60)
        assertTrue(writes.toString(), writes.isEmpty())
        assertTrue(refresh.hasSecondScreen)
        assertFalse(refresh.isDualInternal)
    }

    @Test fun `a single-screen device still writes its refresh setting`() {
        ShadowBuild.setModel("Odin3")
        val writes = mutableListOf<String>()
        val refresh = RefreshRateController(root = { writes += it; Result.success("") })
        assertTrue(refresh.setRate(120))
        assertTrue(writes.toString(), writes.single().contains("120"))
        assertFalse(refresh.hasSecondScreen)
    }
}
