package com.kei.pulse.data

import android.content.Context
import android.os.Build
import com.kei.pulse.BuildConfig
import com.kei.pulse.model.CrashRecord
import com.kei.pulse.model.LogRetention
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * Always-on capture of uncaught exceptions.
 *
 * Before this, a PULSE crash left NOTHING durable: `ApplicationExitInfo.getReason()` could say *that* the
 * process crashed, and nothing could say *where*. Detailed logging is default-OFF, so the session log almost
 * never exists at the moment a user hits a bug — meaning the first report of any crash was evidence-free and
 * the only remedy was "please reproduce it with logging on."
 *
 * Three rules govern this file, all of them about not making a bad situation worse:
 *  1. **Independent of the detailed-logging toggle.** Otherwise it inherits exactly the blind spot it exists
 *     to close. The cost while healthy is one in-memory ring ([CrashBreadcrumbs]) — no disk, no thread.
 *  2. **Always delegate.** The previously-installed handler is invoked unconditionally, so Android still
 *     produces its tombstone and still kills the process. Swallowing a crash would leave a half-dead app and
 *     destroy evidence the platform gathers for free.
 *  3. **Never throw.** Everything the handler does is wrapped; a failure to record must not displace the
 *     real exception.
 *
 * The output is `logcat -v time` lines identical in shape to the session log, so `pulse-diagnose` /
 * `pulse-errors` parse a crash file with no new code.
 */
object PulseCrashHandler {

    @Volatile
    private var installed = false

    /**
     * Install the handler. Idempotent, cheap, and safe to call from `Application.onCreate` — it reads no
     * settings, touches no DataStore, and starts no thread (the documented `Main.immediate` init-order NPE
     * class is avoided by construction: this depends on nothing but [Context.getFilesDir]).
     */
    @Synchronized
    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { record(appContext, thread, error) }
            handOff(previous, thread, error)
        }
    }

    /** Write one crash file: the breadcrumbs that led here, then the crash itself. */
    private fun record(context: Context, thread: Thread, error: Throwable) {
        val now = System.currentTimeMillis()
        val dir = PulseFileLogger.logDirIn(context.filesDir)
        if (!dir.exists()) dir.mkdirs()

        // Local formatters: the handler may run on any thread and SimpleDateFormat is not thread-safe. The
        // allocation is irrelevant here — this path runs at most once per process lifetime.
        val fileStamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        val lineStamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(now))

        val record = CrashRecord(
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            model = Build.MODEL,
            // Build.SOC_MODEL is the same `ro.soc.model` SocDetector gates on, but as a plain field read —
            // SocDetector spawns a `getprop` PROCESS, which must never happen inside a dying VM.
            soc = Build.SOC_MODEL,
            threadName = thread.name,
            throwable = error,
        )

        // Breadcrumbs first: their timestamps PRECEDE the crash, so the file stays chronological and reads
        // exactly like a logcat capture ending at the fatal event.
        val lines = CrashBreadcrumbs.shared.snapshot() + record.render(lineStamp)
        File(dir, LogRetention.CRASH_PREFIX + fileStamp + LogRetention.SUFFIX)
            .writeText(lines.joinToString("\n", postfix = "\n"))

        // Bound the crash directory. Done AFTER the write so a prune failure can never cost us the crash,
        // and here rather than at install() so cold start stays free of disk work.
        runCatching {
            val names = dir.list()?.toList().orEmpty()
            for (name in LogRetention.toPrune(names, now)) runCatching { File(dir, name).delete() }
        }
    }

    private fun handOff(previous: Thread.UncaughtExceptionHandler?, thread: Thread, error: Throwable) {
        if (previous != null) {
            previous.uncaughtException(thread, error)
            return
        }
        // Android always installs one, so this is belt-and-braces — but a process left half-alive after an
        // uncaught exception is worse than a clean death, so terminate the way the platform would.
        android.os.Process.killProcess(android.os.Process.myPid())
        exitProcess(10)
    }
}
