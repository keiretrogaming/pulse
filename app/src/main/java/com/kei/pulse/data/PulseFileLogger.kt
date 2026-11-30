package com.kei.pulse.data

import com.kei.pulse.model.LogRetention
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong

/**
 * Durable, async, non-lagging on-disk logging — the Android port of PULSE Desktop's `SessionLogWriter`.
 *
 * A DEDICATED daemon thread drains a bounded queue and appends whole newline-terminated lines, so a stalled
 * disk delays only THIS log — never the 1s poll loop, the 120ms fan reconcile, or the shared PServer root
 * lock (it shares no thread, lock, or file with any of them). Producers call [offer], which is non-blocking:
 * it drops + counts a line if the queue ever backs up, and it never throws. Whole-line appends mean an
 * unclean exit (an `adb install -r` kill mid-flush, an LMK) tears at most the final line.
 *
 * The on-disk lines are byte-for-byte `logcat -v time` lines (`MM-dd HH:mm:ss.SSS D <tag>: <payload>`) with
 * the payload IDENTICAL to what the app already logs, so every existing host-side parser
 * (pulse-trace / pulse-score / pulse-errors) reads a pulled file with zero changes.
 *
 * One instance per capture session: [start] prunes old logs and opens a fresh per-session file, [stop]
 * flushes and joins the drain thread. The watcher service owns the single live instance through [PulseLog];
 * detailed logging is default-OFF, so no instance exists (and [offer] is never called) until the user turns
 * it on in Settings.
 */
class PulseFileLogger(
    private val logDir: File,
    private val capacity: Int = 8192,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val queue = ArrayBlockingQueue<String>(capacity)
    private val dropped = AtomicLong(0)

    @Volatile private var worker: Thread? = null
    @Volatile private var file: File? = null

    // SimpleDateFormat is not thread-safe; every use is guarded by synchronized(stamp).
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val fileStamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    /**
     * Prune old logs, open a fresh per-session file, and start the drain thread. Idempotent.
     *
     * A failure here used to be SILENT and total: `file` stayed null, every append early-returned, the drop
     * counter never moved, and the user handed over an empty file with nothing explaining why. Now the open
     * is verified up front and a failure is reported and refuses to start a worker — so [offer] stays honest.
     */
    @Synchronized
    fun start() {
        if (worker != null) return
        // Pruning must never be able to prevent logging — it is housekeeping, not a precondition.
        runCatching { if (!logDir.exists()) logDir.mkdirs() }
        runCatching { prune() }
        val opened = runCatching {
            val name = LogRetention.PREFIX +
                synchronized(fileStamp) { fileStamp.format(Date(clock())) } +
                LogRetention.SUFFIX
            val f = File(logDir, name)
            FileOutputStream(f, /* append = */ true).use { } // prove it is writable NOW, not at first append
            file = f
        }
        if (opened.isFailure) {
            file = null
            PulseLog.e(TAG, "detailed logging could not open a session file in $logDir", opened.exceptionOrNull())
            return // no worker ⇒ offer() is a no-op rather than a queue nobody drains
        }
        val t = Thread({ drainLoop() }, "pulse-filelog").apply { isDaemon = true }
        worker = t
        t.start()
    }

    /**
     * Non-blocking producer, safe to call from any thread (the poll loop, the AutoTDP step, anywhere).
     * No-op when logging is off; drops + counts the line if the queue is full; never blocks, never throws.
     */
    fun offer(tag: String, payload: String) {
        if (worker == null) return
        if (!queue.offer(format(clock(), tag, payload))) dropped.incrementAndGet()
    }

    /** Build one logcat-`-v time`-shaped line. Internal so the format contract is unit-tested directly. */
    internal fun format(atMillis: Long, tag: String, payload: String): String =
        synchronized(stamp) { stamp.format(Date(atMillis)) } + " D " + tag + ": " + payload

    private fun drainLoop() {
        val batch = ArrayList<String>(64)
        try {
            while (true) {
                val first = queue.take() // blocks until there's work
                if (first === STOP) break
                batch.clear()
                batch.add(first)
                queue.drainTo(batch) // coalesce everything queued into ONE append
                val stopped = batch.remove(STOP) // a stop sentinel may ride in with real lines
                appendBurst(batch)
                if (stopped) break
            }
        } catch (t: Throwable) {
            // A background logging thread must NEVER crash the process — but it must not LIE either. With the
            // drain gone, `worker` stayed non-null and offer() kept succeeding into a queue nobody read, so
            // the log simply stopped mid-session with no marker. Go honest: offer() becomes a no-op and the
            // reason is recorded (logcat + the always-on breadcrumb ring, which outlives this file).
            worker = null
            PulseLog.e(TAG, "detailed logging drain thread died — durable log stopped", t)
        }
    }

    private fun appendBurst(lines: List<String>) {
        if (lines.isEmpty()) return
        val text = buildString(lines.sumOf { it.length + 1 }) { for (l in lines) append(l).append('\n') }
        val f = file ?: return
        runCatching { FileOutputStream(f, /* append = */ true).use { it.write(text.toByteArray()) } }
    }

    /** Flush pending lines, record any drops, and join the drain thread (bounded). Idempotent. */
    @Synchronized
    fun stop() {
        val t = worker ?: return
        worker = null // offer() becomes a no-op immediately
        val n = dropped.getAndSet(0)
        if (n > 0) queue.offer(format(clock(), TAG, "$n log lines dropped (queue full)"))
        if (!queue.offer(STOP)) t.interrupt() // unblock take(); interrupt only if pathologically full
        runCatching { t.join(2000) }
        file = null
    }

    private fun prune() {
        val names = logDir.list()?.toList() ?: return
        for (name in LogRetention.toPrune(names, clock())) {
            runCatching { File(logDir, name).delete() }
        }
    }

    companion object {
        private const val TAG = "PulseLog"

        /** The single app-private log directory — session logs AND crash files share it. */
        const val DIR_NAME = "logs"

        /** `filesDir/logs`. One definition so the crash handler and the session writer can never diverge. */
        fun logDirIn(filesDir: File): File = File(filesDir, DIR_NAME)

        // A fresh instance (never interned) so `=== STOP` can't collide with any real payload.
        private val STOP = StringBuilder("__pulse_stop__").toString().let { String(it.toCharArray()) }
    }
}
