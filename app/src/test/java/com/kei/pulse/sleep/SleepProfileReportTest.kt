package com.kei.pulse.sleep

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.kei.pulse.AppContainer
import com.kei.pulse.data.ProfileStorage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * The sleep profile says in the log whether it worked. It said "ok=true" even when the apply or the wake restore had
 * failed: the repository hands failures back as a Result, and only a crash counted as one (2026-12-27).
 * No root here, so every apply and restore fails.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepProfileReportTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val container = AppContainer(app)
    private val storage = ProfileStorage(app)
    private val service = Robolectric.buildService(SleepProfileMonitorService::class.java)

    @Before fun setUp() {
        runBlocking {
            container.settingsStorage.persistPulseEnabled(true)
            container.settingsStorage.persistSleepProfile(enabled = true, profileId = "battery")
            storage.clearSleepRestoreState()
        }
        service.create()
        ShadowLog.clear()
    }

    @After fun tearDown() {
        service.destroy()
        runBlocking {
            storage.clearSleepRestoreState()
            container.settingsStorage.persistSleepProfile(enabled = false, profileId = null)
        }
    }

    private fun send(action: String) {
        app.sendBroadcast(Intent(action))
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun lines() = ShadowLog.getLogsForTag("PulseSleepProfile").map { it.msg }

    private fun waitForLine(): String {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            lines().firstOrNull()?.let { return it }
            Thread.sleep(20)
        }
        error("the sleep profile logged nothing")
    }

    @Test fun `an apply that failed is reported as failed`() {
        send(Intent.ACTION_SCREEN_OFF)
        val line = waitForLine()
        assertTrue(line, "FAILED" in line)
    }

    @Test fun `a wake restore that failed is reported as failed`() {
        runBlocking { storage.persistSleepRestoreState(mapOf(0 to 2_400_000), "battery") }
        send(Intent.ACTION_SCREEN_ON)
        val line = waitForLine()
        assertTrue(line, "FAILED" in line)
    }

    // Unlocking comes right after the screen turns on, when the first restore has already used the saved clocks.
    @Test fun `a wake with nothing to restore says nothing`() {
        send(Intent.ACTION_USER_PRESENT)
        Thread.sleep(1_500)
        assertEquals(emptyList<String>(), lines())
    }
}
