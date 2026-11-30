package com.kei.pulse.tile

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import com.kei.pulse.AppContainer
import com.kei.pulse.model.TilePlan
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

object QuickSettingsTileRefresher {

    /**
     * Keep the tile saying what is set, for as long as the caller runs. Android asks an "active" tile for its state only
     * when told to, and the mode is changed from many places (the app, Quick Access, the tile itself), so this follows
     * the saved settings instead of every one of them having to remember. Runs wherever they can change: while the app's
     * screen exists and while the watcher runs.
     */
    suspend fun followSettings(context: Context, container: AppContainer) {
        val app = context.applicationContext
        container.settingsStorage.settings
            .filter { it.isQuickSettingsTileAdded }
            .map { TilePlan.face(it, rootAvailable = true, profileName = null) }
            .distinctUntilChanged()
            .collect { requestUpdate(app) }
    }

    fun requestUpdate(context: Context) {
        val appContext = context.applicationContext
        PerformanceTileService.refreshActiveTile()
        requestListeningState(appContext)
        Handler(Looper.getMainLooper()).postDelayed(
            {
                PerformanceTileService.refreshActiveTile()
                requestListeningState(appContext)
            },
            300L,
        )
        Handler(Looper.getMainLooper()).postDelayed(
            {
                PerformanceTileService.refreshActiveTile()
                requestListeningState(appContext)
            },
            1_000L,
        )
    }

    private fun requestListeningState(context: Context) {
        TileService.requestListeningState(
            context,
            ComponentName(context, PerformanceTileService::class.java),
        )
    }
}
