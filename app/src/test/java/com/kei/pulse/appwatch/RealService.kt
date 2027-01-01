package com.kei.pulse.appwatch

import android.app.AppOpsManager
import android.app.Application
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.view.Display
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.kei.pulse.AppContainer
import com.kei.pulse.data.PerAppConfigStorage
import com.kei.pulse.data.PerformanceRepository
import com.kei.pulse.data.SessionLock
import com.kei.pulse.data.SettingsStorage
import com.kei.pulse.data.SocDetector
import com.kei.pulse.data.SysfsFileSystem
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.FloorPlan
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.ProfileStateResolver
import com.kei.pulse.root.HostShell
import com.kei.pulse.sleep.SleepProfileMonitorService
import java.io.File
import java.nio.file.AccessDeniedException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import org.junit.Assert.assertTrue
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowDisplayManager

/**
 * PULSE's real background service on a [PretendOdin]. Nothing of PULSE is replaced except how it LISTS the clock folders,
 * which reads the PC's own disk and not the root channel. Real time: the service looks once a second.
 */
class RealService(folder: File, chip: String = "CQ8725S") {
    val app: Application = RuntimeEnvironment.getApplication()
    val odin = PretendOdin(folder)
    val settings = SettingsStorage(app)
    val games = PerAppConfigStorage(app)
    private var controller: ServiceController<ForegroundAppMonitorService>? = null
    private var sleepMonitor: ServiceController<SleepProfileMonitorService>? = null

    /** Saved settings and the chip's name outlive a test: every other test gets them back as they were. */
    private val savedBefore = stores().map { it to runBlocking { it.data.first() } }
    private val chipBefore = chipName().get(null)

    init {
        // Never skipped: without a shell these tests would prove nothing, so they fail instead.
        checkNotNull(HostShell.path) { "these tests need a POSIX shell (Git for Windows has one)" }
        savedBefore.forEach { (store, _) -> saveAsOnAndroid(store) }
        forgetProcess()
        chipName().set(null, chip)
        savedBefore.forEach { (store, _) -> runBlocking { store.updateData { emptyPreferences() } } }
        odin.switchOn()
        shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_ALLOWED)
        installApp(HOME, Intent.CATEGORY_HOME)
        // The Odin's screen: 60 and 120 Hz. Robolectric's own has 60 only, and puts it back after the test.
        val mode = Display.Mode::class.java.getDeclaredConstructor(*Array(3) { Int::class.java }, Float::class.java).apply { isAccessible = true }
        ShadowDisplayManager.setSupportedModes(
            Display.DEFAULT_DISPLAY,
            mode.newInstance(0, 1080, 1920, 60f) as Display.Mode, mode.newInstance(1, 1080, 1920, 120f) as Display.Mode,
        )
        runBlocking {
            settings.persistActiveTierLabel(PowerTier.CUSTOM.label)
            games.persistEnabled(true)
        }
    }

    fun installApp(pkg: String, category: String = Intent.CATEGORY_LAUNCHER, name: String = pkg) {
        val main = ComponentName(pkg, "$pkg.Main")
        shadowOf(app.packageManager).run {
            addOrUpdateActivity(addActivityIfNotPresent(main).apply { nonLocalizedLabel = name })
            addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(category); addCategory(Intent.CATEGORY_DEFAULT) })
        }
    }

    /** [pkg] comes to the front, the way Android reports it. */
    fun open(pkg: String) = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        .addEvent(pkg, System.currentTimeMillis(), UsageEvents.Event.ACTIVITY_RESUMED)

    /** Android tells PULSE how hot it finds the device (Robolectric never passes such news on, so PULSE's listener gets it here). */
    fun androidHeat(status: Int) {
        val service = controller!!.get()
        (service.field("thermalStatusListener").get(service) as PowerManager.OnThermalStatusChangedListener).onThermalStatusChanged(status)
    }

    /** The user's own Custom limits, set through PULSE before any game (a limit PULSE didn't set reads as heat to it). */
    fun setCustomLimits(limits: Map<Int, Int>) = runBlocking {
        container().repository.applyRawValues(limits, ProfileStateResolver.MANUAL_PROFILE_ID, FloorPlan.Apply.Release).getOrThrow()
        forgetProcess()
    }

    fun container() = AppContainer(app).also(::listClustersFromTheOdin)

    private fun listClustersFromTheOdin(container: AppContainer) {
        val detector = container.repository.field("detector").get(container.repository)
        detector!!.field("fileSystem").set(detector, object : SysfsFileSystem {
            override fun listPolicyDirectories(root: String) = odin.clusterFolders()
        })
    }

    /** PULSE's screens find the clusters already listed, as they do once anything in the process has looked. */
    fun listClusters() { now { container().repository.readCurrentValues() } }

    fun start() {
        val built = Robolectric.buildService(ForegroundAppMonitorService::class.java)
        listClustersFromTheOdin(built.get().hidden("getContainer") as AppContainer)
        controller = built.create().startCommand(0, 1)
    }

    /** The part of PULSE that sets the sleep profile. */
    fun startSleepMonitor() {
        val built = Robolectric.buildService(SleepProfileMonitorService::class.java)
        listClustersFromTheOdin(built.get().hidden("getContainer") as AppContainer)
        sleepMonitor = built.create().startCommand(0, 1)
    }

    /** The power button: the firmware's fan service acts at once, then Android tells the apps. */
    fun screen(on: Boolean) {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(on)
        odin.screen(on)
        app.sendBroadcast(Intent(if (on) Intent.ACTION_SCREEN_ON else Intent.ACTION_SCREEN_OFF))
        if (on) app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
    }

    private val asked = mutableSetOf<String?>()

    /** PULSE has asked Android to start [service] since the last time this said yes. */
    fun askedToStart(service: Class<*> = ForegroundAppMonitorService::class.java): Boolean {
        asked += generateSequence { shadowOf(app).nextStartedService }.map { it.component?.className }
        return asked.remove(service.name)
    }

    /** Android kills the process: PULSE gets no chance to put anything back. */
    fun kill() {
        val service = controller!!.get()
        (service.field("serviceScope").get(service) as CoroutineScope).cancel()
        controller = null
        Thread.sleep(400) // a command already on its way still lands
        forgetProcess()
    }

    fun close() {
        try {
            controller?.destroy()
            controller = null
            sleepMonitor?.destroy()
            sleepMonitor = null
            Thread.sleep(300) // its last commands and saves
            letGoOfTheLock()
        } finally {
            odin.switchOff()
            forgetProcess()
            chipName().set(null, chipBefore)
            savedBefore.forEach { (store, was) -> now { store.updateData { was } } }
        }
    }

    /**
     * A page closed in the middle of a pick lets go of the lock it shares with the games only when Android's main thread runs
     * once more. Robolectric throws that away with the test, and every later test then waited for the lock forever
     * (2026-12-28: the full check froze in ModeSurvivesTest).
     */
    private fun letGoOfTheLock() {
        val end = System.currentTimeMillis() + 20_000
        while (SessionLock.mutex.isLocked) {
            check(System.currentTimeMillis() < end) { "PULSE's lock between games and picks is still held after the test" }
            pass(1)
        }
    }

    /** PULSE's saved settings, per-game profiles and applied limits. */
    @Suppress("UNCHECKED_CAST")
    private fun stores(): List<DataStore<Preferences>> =
        listOf("SettingsStorageKt" to "Settings", "PerAppConfigStorageKt" to "PerApp", "ProfileStorageKt" to "").map { (file, name) ->
            Class.forName("com.kei.pulse.data.$file").getDeclaredMethod("access\$get${name}DataStore", Context::class.java)
                .invoke(null, app) as DataStore<Preferences>
        }

    private fun chipName() = SocDetector::class.java.getDeclaredField("processCachedSocModel").apply { isAccessible = true }

    /**
     * What [block] gives, with Android's main thread still running: a save made by one of PULSE's screens finishes there, and
     * plain `runBlocking` here would wait for it forever.
     */
    fun <T> now(block: suspend () -> T): T {
        val work = CoroutineScope(Dispatchers.IO).async { block() }
        val end = System.currentTimeMillis() + 40_000
        while (!work.isCompleted) {
            check(System.currentTimeMillis() < end) { "a save or read did not finish within 40 s" }
            pass(1)
        }
        return runBlocking { work.await() }
    }

    /** Waits until [done], at most [seconds]; [what] names it when it never comes. */
    fun waitFor(what: String, seconds: Int = 40, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (!done()) {
            assertTrue("not within $seconds s: $what\n${state()}", System.currentTimeMillis() < end)
            pass(100)
        }
    }

    /** Lets [ms] go by, with Android's main thread running. */
    fun pass(ms: Long) {
        val end = System.currentTimeMillis() + ms
        do {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        } while (System.currentTimeMillis() < end)
    }

    fun state() = "clocks=${odin.maxClock(0)}/${odin.maxClock(6)} gpu=${odin.gpuLimitMhz} governor=${odin.governor(0)} " +
        "cores=${odin.coresOn} fan=mode ${odin.fanMode} at ${odin.fanPercent}% commands=${odin.commands.size} " +
        "last=${odin.commands.takeLast(6).map { it.take(140) }}"

    /**
     * A save puts a new file in the old one's place. Android always allows that; Windows refuses while another program has
     * the old file open. Seen once in 52 runs (2026-12-28): the failed save ended the whole test program. It is probably also
     * what ended a full run that day with exit code 10, whose message was lost. So here it is tried again.
     */
    private fun saveAsOnAndroid(store: DataStore<Preferences>) {
        var saver: Any = store
        while (saver.javaClass.declaredFields.any { it.name == "delegate" }) saver = saver.field("delegate").get(saver)!!
        val connection = (saver.field("storageConnectionDelegate").get(saver) as Lazy<*>).value!!
        val files = connection.field("fileSystem")
        if (files.get(connection) is PatientFiles) return
        files.set(connection, PatientFiles())
    }

    private class PatientFiles : ForwardingFileSystem(FileSystem.SYSTEM) {
        override fun atomicMove(source: Path, target: Path) {
            val end = System.currentTimeMillis() + 10_000
            while (true) {
                try {
                    return super.atomicMove(source, target)
                } catch (refused: AccessDeniedException) {
                    if (System.currentTimeMillis() > end) throw refused
                    Thread.sleep(10)
                }
            }
        }
    }

    /** What PULSE remembers only for as long as its process lives. */
    private fun forgetProcess() {
        PerformanceRepository::class.java.getDeclaredField("processCachedPolicies")
            .apply { isAccessible = true }.set(null, emptyList<CpuPolicyInfo>())
        ForegroundAppMonitorService.uiInForeground = false
    }

    private fun Any.field(name: String) = javaClass.getDeclaredField(name).apply { isAccessible = true }
    private fun Any.hidden(name: String) = javaClass.getDeclaredMethod(name).apply { isAccessible = true }.invoke(this)!!

    companion object {
        const val HOME = "com.example.home"
    }
}
