package com.kei.pulse.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kei.pulse.AppContainer
import com.kei.pulse.appwatch.ForegroundAppMonitorService
import com.kei.pulse.appwatch.WatcherActivation
import com.kei.pulse.model.MasterGate
import com.kei.pulse.sleep.SleepProfileMonitorService
import com.kei.pulse.tile.QuickSettingsTileRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED -> restartManagedState(context, applyBootValues = true)
            // A package UPDATE kills the process WITHOUT onDestroy — the watcher (and a Custom fan left in
            // manual passthrough, fan_mode=6) stayed down/STRANDED until the app was manually reopened
            // (observed live on the Thor: install -r mid-Custom-fan → duty pinned, nothing driving it). Run
            // the same restart rule as boot; only a real boot re-applies the persisted boot values.
            Intent.ACTION_MY_PACKAGE_REPLACED -> restartManagedState(context, applyBootValues = false)
        }
    }

    private fun restartManagedState(context: Context, applyBootValues: Boolean) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val reason = if (applyBootValues) "BOOT" else "REPLACE"
            var shouldStart = false
            var threw: String? = null
            try {
                val container = AppContainer(context)
                val settings = container.settingsStorage.settings.first()
                QuickSettingsTileRefresher.requestUpdate(context)
                // Master off means hands off (MasterGate): no sleep monitor and no boot re-apply while PULSE is off.
                if (MasterGate.sleepMonitorRuns(settings)) {
                    SleepProfileMonitorService.start(context)
                }
                // Restart the watcher using the SAME rule as the pollLoop keep-alive ([WatcherActivation]):
                // global Fan/RGB re-engage with no permission; per-app/AutoTDP/OSD need Usage Access. (The old
                // code required Usage Access for ALL of them, so a global Fan/RGB-only setup silently died
                // across a reboot until the app was reopened.)
                shouldStart = WatcherActivation.shouldRun(
                    perAppEnabled = container.perAppConfigStorage.enabled.first(),
                    hasPerAppConfigs = container.perAppConfigStorage.activeConfigs.first().isNotEmpty(),
                    settings = settings,
                    hasUsageAccess = ForegroundAppMonitorService.hasUsageAccess(context),
                )
                if (shouldStart) {
                    ForegroundAppMonitorService.start(context)
                }
                if (MasterGate.bootApplies(applyBootValues, settings)) {
                    container.repository.applyPersistedLastValuesOnBoot()
                }
            } catch (t: Throwable) {
                // Previously SWALLOWED (try/finally, no catch): if the watcher failed to restart, a Custom fan
                // could strand in manual passthrough with nothing driving it, invisibly. Record it so the
                // service — once/if it comes up — emits it durably on first tick (the writer doesn't exist here).
                threw = "${t.javaClass.simpleName}:${t.message ?: ""}"
            } finally {
                writeBootBreadcrumb(context, reason, shouldStart, threw)
                pendingResult.finish()
            }
        }
    }

    /**
     * Persist a tiny boot/replace breadcrumb the watcher service reads + emits durably on its first tick
     * (`PulseBoot`). The receiver runs BEFORE the service, so `PulseLog.writer` is null here — a SharedPreferences
     * hand-off is the way to get this restart's decision + any failure into the durable log without spinning up
     * a second writer instance. Best-effort; never throws.
     */
    private fun writeBootBreadcrumb(context: Context, reason: String, shouldStart: Boolean, threw: String?) {
        runCatching {
            context.getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE).edit()
                .putString("reason", reason)
                .putBoolean("shouldStart", shouldStart)
                .putString("threw", threw ?: "")
                .apply()
        }
    }

    companion object {
        const val BOOT_PREFS = "pulse_boot"
    }
}
