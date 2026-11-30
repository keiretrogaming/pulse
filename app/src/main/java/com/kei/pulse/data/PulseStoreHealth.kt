package com.kei.pulse.data

/**
 * Process-wide flag set the moment any DataStore's [androidx.datastore.core.handlers.
 * ReplaceFileCorruptionHandler] fires — i.e. a `preferences_pb` was corrupt and got reset to defaults
 * (the user's config was silently wiped). The three stores (settings / profiles / per-app) all flip this
 * on reset; the diagnostics snapshot reads it as `storeOk`, so the `store-corrupt` self-diagnostics rule
 * can turn a raw `PulseStore` reset line into a ranked ANOMALY.
 *
 * Latching (never cleared within a process): a reset is a one-way event for this session — the data is
 * already gone — so once corrupted, `storeOk` stays false until the process restarts. `@Volatile` because
 * the handler runs on a DataStore IO thread while the poll loop reads it.
 */
object PulseStoreHealth {
    @Volatile
    var corrupted: Boolean = false
}
