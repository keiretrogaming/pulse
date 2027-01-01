package com.kei.pulse.sleep

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.kei.pulse.AppContainer
import com.kei.pulse.MainActivity
import com.kei.pulse.R
import com.kei.pulse.data.PulseLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SleepProfileMonitorService : Service() {

    private val serviceScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO + com.kei.pulse.data.BackgroundErrors.handler("PulseSleepProfile"))
    private val transitionMutex = Mutex()
    private val container by lazy { AppContainer(this) }
    private var receiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> applySleepProfile()
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> restorePreSleepState()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            },
        )
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        serviceScope.launch {
            val settings = container.settingsStorage.settings.first()
            if (!com.kei.pulse.model.MasterGate.sleepMonitorRuns(settings)) {
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(screenReceiver)
            receiverRegistered = false
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun registerScreenReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiverRegistered = true
    }

    private fun applySleepProfile() {
        serviceScope.launch {
            transitionMutex.withLock {
                val settings = container.settingsStorage.settings.first()
                val profileId = settings.sleepProfileId
                // Master off means hands off: the monitor can still be running from before the switch went off.
                if (!com.kei.pulse.model.MasterGate.sleepApplies(settings) || profileId == null) return@withLock
                runCatching { container.repository.applySleepProfile(profileId).getOrThrow() }.fold(
                    onSuccess = { PulseLog.i(TAG, "sleep apply profile=$profileId ok=true") },
                    onFailure = { PulseLog.e(TAG, "sleep apply profile=$profileId FAILED", it) },
                )
            }
        }
    }

    private fun restorePreSleepState() {
        serviceScope.launch {
            transitionMutex.withLock {
                val settings = container.settingsStorage.settings.first()
                if (!com.kei.pulse.model.MasterGate.wakeRestores(settings)) return@withLock
                // Waking puts the pre-sleep caps back, which widens the GPU floor like any apply. Re-pin the
                // user's ambient floors — unless a game session is live (it owns the clocks; its own exit
                // restore does the re-pin).
                val floors = if (container.perAppConfigStorage.restoreState.first() != null) {
                    com.kei.pulse.model.FloorPlan.Apply.Release
                } else {
                    container.repository.ambientFloors()
                }
                runCatching { container.repository.restorePreSleepState(floors).getOrThrow() }.fold(
                    onSuccess = { if (it != null) PulseLog.i(TAG, "wake restore ok=true") },
                    onFailure = { PulseLog.e(TAG, "wake restore FAILED — device may hold the sleep profile", it) },
                )
            }
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sleep profile monitoring",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            description = "Keeps PULSE ready to apply and restore the sleep profile."
        }
        getSystemService<NotificationManager>()?.createNotificationChannel(channel)
    }

    private fun buildNotification() =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_pulse)
            .setContentTitle("PULSE sleep profile")
            .setContentText("Monitoring sleep and wake to restore CPU limits.")
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()

    companion object {
        // Deliberately NOT "PulseSleep" — that tag belongs to the watcher's screen-off poll gate. Sharing it
        // would make a pulled log LOOK like this service was covered when it never emitted a line: false
        // confidence is worse than a known blind spot.
        private const val TAG = "PulseSleepProfile"

        private const val CHANNEL_ID = "sleep_profile_monitoring"
        private const val NOTIFICATION_ID = 31

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, SleepProfileMonitorService::class.java),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SleepProfileMonitorService::class.java))
        }
    }
}
