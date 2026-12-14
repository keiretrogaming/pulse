package com.kei.pulse

import android.app.Application
import com.kei.pulse.data.PulseCrashHandler

/**
 * The application object exists for ONE reason: to be the earliest point at which PULSE's crash handler can
 * be installed, so a crash anywhere — the watcher service, the QS tile, the overlay, the UI — leaves durable
 * evidence. There was no Application class before this, which is precisely why there was nowhere to put one.
 *
 * **Keep [onCreate] to handler installation and one small preference read (the execution method).** It runs before every entry point (activity, service,
 * tile, boot receiver), so anything added here is paid on every cold start — and touching DataStore or a
 * ViewModel from here would re-open the documented `Dispatchers.Main.immediate` init-order NPE class
 * (a cached first emission resuming synchronously during construction). [PulseCrashHandler.install] reads
 * nothing and starts no thread.
 */
class PulseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PulseCrashHandler.install(this)
        com.kei.pulse.root.ExecutionMethodStore.load(this)
    }
}
