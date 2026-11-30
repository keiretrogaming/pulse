package com.kei.pulse.tile

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Display
import android.widget.Toast
import com.kei.pulse.AppContainer
import com.kei.pulse.MainActivity
import com.kei.pulse.R
import com.kei.pulse.TileControlActivity
import com.kei.pulse.appwatch.ForegroundAppMonitorService
import com.kei.pulse.data.BackgroundErrors
import com.kei.pulse.data.PulseLog
import com.kei.pulse.model.ProfileStateResolver
import com.kei.pulse.model.TilePlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/** PULSE's Quick Settings tile. What it says and does is [TilePlan]; this only talks to Android. */
class PerformanceTileService : TileService() {

    // All tile work runs off the main thread: root reads/applies block, and runBlocking on the
    // main thread is exactly what froze the UI under load. qsTile mutations switch back to Main.
    private val serviceScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO + BackgroundErrors.handler(TAG))

    companion object {
        private const val TAG = "PerformanceTile"
        private var activeService = WeakReference<PerformanceTileService>(null)

        /** Mode switches outlive the service: Android unbinds the tile a moment after the pull-down closes. */
        private val switchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + BackgroundErrors.handler(TAG))

        /** One switch at a time: two quick taps must step two modes on, not read the same one twice. */
        private val switching = Mutex()

        fun refreshActiveTile(): Boolean {
            val service = activeService.get() ?: return false
            service.refreshTileState()
            return true
        }

        private fun nextMode(app: Context) {
            switchScope.launch {
                switching.withLock {
                    val container = AppContainer(app)
                    val settings = container.settingsStorage.settings.first()
                    val mode = TilePlan.next(TilePlan.current(settings), ForegroundAppMonitorService.hasUsageAccess(app))
                    val outcome = ForegroundAppMonitorService.setGlobalMode(app, mode)
                    refreshActiveTile()
                    toast(app, TilePlan.message(mode, outcome, settings.autoTdpFpsTarget))
                }
            }
        }

        private fun toast(app: Context, message: String) {
            Handler(Looper.getMainLooper()).post { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeService = WeakReference(this)
    }

    override fun onDestroy() {
        if (activeService.get() === this) {
            activeService.clear()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        persistTileAddedState(isAdded = true)
        refreshTileState()
    }

    override fun onTileRemoved() {
        super.onTileRemoved()
        persistTileAddedState(isAdded = false)
    }

    override fun onStartListening() {
        super.onStartListening()
        persistTileAddedState(isAdded = true)
        refreshTileState()
    }

    private fun refreshTileState() {
        serviceScope.launch {
            val face = runCatching { currentFace() }
                .onFailure { PulseLog.e(TAG, "Failed to refresh tile state", it) }
                .getOrElse { TilePlan.Face(getString(R.string.tile_title), getString(R.string.tile_state_unavailable), lit = false) }
            withContext(Dispatchers.Main) {
                qsTile?.apply {
                    label = face.label
                    subtitle = face.subtitle
                    state = if (face.lit) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    updateTile()
                }
            }
        }
    }

    private suspend fun currentFace(): TilePlan.Face {
        val container = AppContainer(applicationContext)
        val settings = container.settingsStorage.settings.first()
        val root = container.repository.isRootAvailable
        // The applied profile's name costs a read of the device's clocks, so it is looked up only where it can show.
        val named = root && settings.pulseEnabled && !settings.autoTdpDefaultEnabled
        return TilePlan.face(settings, root, if (named) appliedProfileName(container) else null)
    }

    /** The saved profile that is applied; null for a mode (tiers and Custom apply as the "manual" profile). */
    private suspend fun appliedProfileName(container: AppContainer): String? {
        val state = container.repository.observeState().first()
        val applied = state.lastAppliedDisplayProfileId
            ?.takeIf { id ->
                id == ProfileStateResolver.MANUAL_PROFILE_ID ||
                    id == ProfileStateResolver.STOCK_PROFILE_ID ||
                    state.displayProfiles.any { it.id == id }
            }
            ?: state.activeDisplayProfileId
        return when (applied) {
            ProfileStateResolver.MANUAL_PROFILE_ID -> null
            ProfileStateResolver.STOCK_PROFILE_ID -> TilePlan.STOCK_PROFILE
            else -> state.displayProfiles.firstOrNull { it.id == applied }?.name
        }
    }

    private fun persistTileAddedState(isAdded: Boolean) {
        // Not serviceScope: onTileRemoved can be followed straight by onDestroy, which cancels that one and would
        // drop this persist. The handler still keeps a failure from crashing PULSE.
        switchScope.launch {
            AppContainer(applicationContext).settingsStorage.persistQuickSettingsTileAdded(isAdded)
        }
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun(::handleTap)
        } else {
            handleTap()
        }
    }

    private fun handleTap() {
        serviceScope.launch {
            runCatching {
                val container = AppContainer(applicationContext)
                when (TilePlan.tap(container.settingsStorage.settings.first(), container.repository.isRootAvailable)) {
                    TilePlan.Tap.SHOW_PANEL -> withContext(Dispatchers.Main) { launchPanelAndCollapse() }
                    TilePlan.Tap.OPEN_APP -> withContext(Dispatchers.Main) { launchAppAndCollapse() }
                    TilePlan.Tap.NEXT_MODE -> nextMode(applicationContext)
                }
            }.onFailure { throwable ->
                PulseLog.e(TAG, "Failed to handle tile tap", throwable)
                toast(applicationContext, throwable.message ?: "Failed to handle tile tap")
            }
        }
    }

    private fun launchPanelAndCollapse() {
        openOnMainScreen = true
        try {
            launchIntentAndCollapse(TileControlActivity.createPanelIntent(applicationContext))
        } finally {
            openOnMainScreen = false
        }
    }

    private var openOnMainScreen = false

    /**
     * Below Android 14 [startActivityAndCollapse] starts the activity through this (from 14 on SystemUI starts it, on its
     * own screen). Without a screen named, Android opens the panel beside PULSE's other window: with PULSE on the Thor's
     * second screen it came up there, not on the main screen where the tile was tapped.
     */
    override fun startActivity(intent: Intent) {
        if (openOnMainScreen) {
            super.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle())
        } else {
            super.startActivity(intent)
        }
    }

    private fun launchAppAndCollapse() {
        launchIntentAndCollapse(
            Intent(applicationContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
        )
    }

    @Suppress("DEPRECATION")
    // Verified false positive: line below is version-gated to API < 34 (Thor/RP6 = Android 13) where the
    // Intent overload is the ONLY one available; API 34+ (Odin) uses the PendingIntent overload above.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchIntentAndCollapse(intent: Intent) {
        // API 34+ (Odin 3 = Android 15): the Intent overload throws
        // UnsupportedOperationException — a PendingIntent is mandatory.
        // API < 34 (Thor / RP6 = Android 13): the Intent overload is the only one available.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
