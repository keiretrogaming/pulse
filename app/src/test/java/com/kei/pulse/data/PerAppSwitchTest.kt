package com.kei.pulse.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PerAppRestoreState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Use per-game profiles" off means off: the saved profiles stay saved and none of them applies (the user's call, 2026-12-21). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PerAppSwitchTest {
    private val storage = PerAppConfigStorage(ApplicationProvider.getApplicationContext<Context>())
    private val game = PerAppConfig(packageName = "com.a.game", profileBinding = PerAppConfig.AUTO_BINDING)

    @Before fun start() = runBlocking {
        storage.saveConfig(game)
    }

    @After fun clean() {
        // the DataStore outlives a test: a stored switch would leak into the "never touched" one
        runBlocking { storage.forgetSwitch() }
    }

    private suspend fun active() = storage.activeConfigs.first().map { it.packageName }

    @Test fun `off keeps the profiles and applies none`() = runBlocking {
        storage.persistEnabled(false)
        assertEquals(emptyList<String>(), active())
        assertEquals(listOf(game.packageName), storage.configs.first().map { it.packageName })
    }

    @Test fun `on applies them again`() = runBlocking {
        storage.persistEnabled(false)
        storage.persistEnabled(true)
        assertEquals(listOf(game.packageName), active())
        assertTrue(storage.enabled.first())
    }

    @Test fun `off is still off after another setting is saved`() = runBlocking {
        storage.persistEnabled(false)
        storage.persistSwitchNotices(false)
        assertFalse(storage.enabled.first())
        assertEquals(emptyList<String>(), active())
    }

    // An old version saved profiles without ever turning the switch on, and they applied: an update must not lose them.
    @Test fun `a switch the user never touched counts as on once a profile exists`() = runBlocking {
        assertEquals(listOf(game.packageName), active())
        assertFalse(storage.switchedOff.first())
    }

    @Test fun `only the user's own off is off`() = runBlocking {
        storage.persistEnabled(false)
        assertTrue(storage.switchedOff.first())
        storage.persistEnabled(true)
        assertFalse(storage.switchedOff.first())
    }

    @Test fun `a game left while its landing is being moved stays left`() = runBlocking {
        storage.persistRestoreState(PerAppRestoreState(values = mapOf(0 to 1), appliedDisplayProfileId = null))
        lateinit var leaving: Thread
        storage.retargetRestore { before ->
            leaving = Thread { runBlocking { storage.persistRestoreState(null) } }.apply { start() }
            Thread.sleep(300)
            before.copy(values = mapOf(0 to 2))
        }
        leaving.join()
        assertEquals(null, storage.restoreState.first())
    }
}
