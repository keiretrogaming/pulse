package com.kei.pulse.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Master off hands the fan back to the system and must not own it while PULSE is off — but it ERASED the user's pick, so
 * after switching PULSE back on no fan mode was selected anywhere and PULSE left the fan alone (the user's Odin 3, 2026-12-21).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FanChoiceMasterSwitchTest {

    private val storage = SettingsStorage(ApplicationProvider.getApplicationContext<Context>())
    private suspend fun pick() = storage.settings.first().managedFanMode

    @Test fun `the fan mode comes back when PULSE is turned on again`() = runBlocking {
        storage.persistPulseEnabled(true)
        storage.persistManagedFanMode(FanController.CUSTOM)
        storage.persistPulseEnabled(false)
        storage.releaseFanForMasterOff()
        assertNull("the system owns the fan while PULSE is off", pick())
        storage.persistPulseEnabled(true)
        assertEquals(FanController.CUSTOM, pick())
    }

    @Test fun `a second hand-back while PULSE is off does not lose it`() = runBlocking {
        storage.persistPulseEnabled(true)
        storage.persistManagedFanMode(FanController.SPORT)
        storage.persistPulseEnabled(false)
        storage.releaseFanForMasterOff()
        storage.releaseFanForMasterOff() // the service starting again with PULSE off
        storage.persistPulseEnabled(true)
        assertEquals(FanController.SPORT, pick())
    }

    @Test fun `a hand-back that finishes after PULSE is back on keeps the fan mode`() = runBlocking {
        storage.persistPulseEnabled(true)
        storage.persistManagedFanMode(FanController.CUSTOM)
        storage.persistPulseEnabled(false)
        storage.persistPulseEnabled(true) // back on before the hand-back got to the fan
        storage.releaseFanForMasterOff()
        assertEquals(FanController.CUSTOM, pick())
    }

    @Test fun `a mode picked while PULSE is off wins over the old one`() = runBlocking {
        storage.persistPulseEnabled(true)
        storage.persistManagedFanMode(FanController.CUSTOM)
        storage.persistPulseEnabled(false)
        storage.releaseFanForMasterOff()
        storage.persistManagedFanMode(FanController.SILENT)
        storage.persistPulseEnabled(true)
        assertEquals(FanController.SILENT, pick())
        storage.persistPulseEnabled(false)
        storage.releaseFanForMasterOff()
        storage.persistPulseEnabled(true)
        assertEquals("the old one is gone for good", FanController.SILENT, pick())
    }

    @Test fun `no pick before means no pick after`() = runBlocking {
        storage.persistPulseEnabled(true)
        storage.persistManagedFanMode(null)
        storage.persistPulseEnabled(false)
        storage.releaseFanForMasterOff()
        storage.persistPulseEnabled(true)
        assertNull(pick())
    }
}
