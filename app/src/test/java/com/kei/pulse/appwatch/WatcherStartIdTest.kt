package com.kei.pulse.appwatch

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Android stops the watcher only for the NEWEST start it handed out. The notification's "Move overlay" is one too: left
 * uncounted, the watcher could never stop again and ran its shutdown over and over (independent review, 2026-12-21).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatcherStartIdTest {
    @Test fun `every start counts, the notification's button included`() {
        val service = Robolectric.buildService(ForegroundAppMonitorService::class.java).get()
        val move = Intent(ApplicationProvider.getApplicationContext(), ForegroundAppMonitorService::class.java)
            .setAction(ForegroundAppMonitorService.ACTION_TOGGLE_OVERLAY_LOCK)
        service.onStartCommand(move, 0, 7)
        assertEquals(7, service.latestStartId)
    }
}
