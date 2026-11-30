package com.kei.pulse

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kei.pulse.appwatch.ForegroundAppMonitorService
import com.kei.pulse.data.AutoTuneController
import com.kei.pulse.data.BackgroundErrors
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.TilePlan
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.v2.AdaptiveUiScale
import com.kei.pulse.ui.v2.TilePanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The panel the Quick Settings tile opens ([TilePanel]). A long press on the tile lands here too and goes on to the app.
 * It sits in a task of its own (manifest: empty task affinity), so closing it returns to whatever was in front: it used
 * to join the app's own task, and closing it left PULSE's main screen there instead (Portal, 2026-11-29).
 */
class TileControlActivity : ComponentActivity() {

    companion object {
        private const val ACTION_OPEN_PANEL = "com.kei.pulse.action.OPEN_TILE_DIALOG"
        private const val ACTION_QS_TILE_PREFERENCES = "android.service.quicksettings.action.QS_TILE_PREFERENCES"
        private const val TAG = "PerformanceTile"

        /** How long the panel's confirmation of a pick stays up. */
        private const val NOTE_MS = 4_000L

        fun createPanelIntent(context: Context): Intent {
            return Intent(context, TileControlActivity::class.java).apply {
                action = ACTION_OPEN_PANEL
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        /** Picks outlive the panel (closing it must not stop a switch halfway) and land in the order they were made. */
        private val pickScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + BackgroundErrors.handler(TAG))
        private val picking = Mutex()
    }

    private val container by lazy { AppContainer(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (intent?.action == ACTION_QS_TILE_PREFERENCES) {
            openFullApp()
            return
        }
        setContent {
            val loaded = container.settingsStorage.settings.collectAsStateWithLifecycle(initialValue = null).value
            val settings = loaded ?: return@setContent
            var fpsOptions by remember { mutableStateOf(emptyList<Int>()) }
            LaunchedEffect(Unit) {
                fpsOptions = withContext(Dispatchers.IO) {
                    PerAppConfig.fpsTargetsFor(container.repository.socModel(), container.refreshRateController.effectivePanelRates())
                }
            }
            // The pick shows at once; the device follows a moment later, then the saved settings are shown again.
            var picked by remember { mutableStateOf<TilePlan.Mode?>(null) }
            var settling by remember { mutableIntStateOf(0) }
            val saved = TilePlan.current(settings)
            var note by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(note) {
                if (note != null) {
                    delay(NOTE_MS)
                    note = null
                }
            }
            LaunchedEffect(saved, settling) { if (settling == 0 && saved == picked) picked = null }
            val showWattCaps = remember { AutoTuneController.appliesOdinPowerTuning(container.repository.socModel()) }
            PulseTheme(settings = settings) {
                AdaptiveUiScale {
                    TilePanel(
                        mode = picked ?: saved,
                        fpsTarget = settings.autoTdpFpsTarget,
                        fpsOptions = fpsOptions,
                        bias = settings.autoTdpBias,
                        showWattCaps = showWattCaps,
                        note = note,
                        onMode = { mode ->
                            if (mode == TilePlan.Mode.AUTO_TDP && !ForegroundAppMonitorService.hasUsageAccess(this)) {
                                // The app asks for it, then turns AutoTDP on.
                                toast("AutoTDP needs Usage access. Turn AutoTDP on in PULSE to allow it.")
                                openFullApp()
                            } else {
                                picked = mode
                                settling++
                                pick({ ForegroundAppMonitorService.setGlobalMode(it, mode) }) { outcome ->
                                    settling--
                                    if (outcome == TilePlan.Outcome.FAILED) picked = null
                                    note = TilePlan.note(mode, outcome, settings.autoTdpFpsTarget)
                                }
                            }
                        },
                        onFpsTarget = { fps ->
                            pick({ ForegroundAppMonitorService.setGlobalFpsTarget(it, fps) }) { note = TilePlan.targetNote(fps, gameBehind = it) }
                        },
                        onBias = { bias ->
                            pick({ ForegroundAppMonitorService.setGlobalBias(it, bias) }) { note = TilePlan.biasNote(bias, gameBehind = it) }
                        },
                        onOpenApp = ::openFullApp,
                        onDismiss = ::close,
                    )
                }
            }
        }
    }

    private fun <T> pick(apply: suspend (Context) -> T, onSettled: (T) -> Unit) {
        val app = applicationContext
        pickScope.launch {
            picking.withLock {
                val result = apply(app)
                withContext(Dispatchers.Main) { onSettled(result) }
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()

    private fun openFullApp() {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
        )
        close()
    }

    private fun close() = finishAndRemoveTask()

    /** Opened again from the tile while it is up (a second tap): it is already showing the current state. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_QS_TILE_PREFERENCES) openFullApp()
    }

    // The game under the panel is paused for as long as it is in front: AutoTDP must not read the panel's frames as its.
    override fun onResume() {
        super.onResume()
        ForegroundAppMonitorService.tilePanelShown(display?.displayId)
    }

    override fun onPause() {
        super.onPause()
        ForegroundAppMonitorService.tilePanelGone()
    }

    /** It is a panel over something else: leaving it (Home, another app) closes it, it never waits underneath. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) close()
    }
}
