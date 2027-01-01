package com.kei.pulse.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "Already handed back to stock" may only be recorded while PULSE is off. The hand-back takes seconds; in 2.0.5, if the
 * user turned PULSE back on meanwhile, the finishing hand-back still set the flag, and the NEXT master off then skipped
 * the hand-back ("already handed back") and left PULSE's tuning on the device (found in the 2026-12-21 reviews).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StockHandBackFlagTest {

    private val storage = SettingsStorage(ApplicationProvider.getApplicationContext<Context>())

    @Test fun `a hand-back that finishes after PULSE was turned back on is not recorded`() = runBlocking {
        storage.persistPulseEnabled(false) // master off: the hand-back starts
        storage.persistPulseEnabled(true) // turned back on before it finished
        storage.persistStockHandBackDone() // the hand-back finishes
        assertFalse(storage.stockHandBackDone())
    }

    @Test fun `a hand-back while PULSE stays off is recorded`() = runBlocking {
        storage.persistPulseEnabled(false)
        storage.persistStockHandBackDone()
        assertTrue(storage.stockHandBackDone())
    }
}
