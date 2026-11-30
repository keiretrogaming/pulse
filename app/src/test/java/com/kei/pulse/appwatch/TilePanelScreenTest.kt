package com.kei.pulse.appwatch

import android.os.SystemClock
import com.kei.pulse.model.PanelPause
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * The tile's panel hides the game from the frame counter only when it is over the game, on the main screen. Thor,
 * 2026-11-29: with PULSE open on the second screen Android opened the panel there too; Subnautica ran on at 60 on the
 * main screen while AutoTDP was told "no frames" and the overlay showed a dash.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TilePanelScreenTest {
    private companion object {
        var round = 0L
    }

    private fun paused() = ForegroundAppMonitorService.tilePanel.active(SystemClock.elapsedRealtime())

    /** The panel's state outlives a test while the test clock starts over each time: begin later than every earlier one. */
    @Before
    fun settle() = ShadowSystemClock.advanceBy(Duration.ofMillis(PanelPause.GRACE_MS * 2 * ++round))

    @After
    fun close() = ForegroundAppMonitorService.tilePanelGone()

    @Test
    fun onTheMainScreenItHidesTheGame() {
        ForegroundAppMonitorService.tilePanelShown(0)
        assertTrue(paused())
    }

    @Test
    fun onTheSecondScreenTheGameRunsOnAndIsStillCounted() {
        ForegroundAppMonitorService.tilePanelShown(4)
        assertFalse(paused())
        ForegroundAppMonitorService.tilePanelGone()
        assertFalse("nor is its closing a pause", paused())
    }

    @Test
    fun anUnknownScreenCountsAsTheMainOne() {
        ForegroundAppMonitorService.tilePanelShown(null)
        assertTrue(paused())
    }
}
