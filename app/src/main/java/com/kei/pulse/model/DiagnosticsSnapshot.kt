package com.kei.pulse.model

/**
 * One whole-device diagnostic snapshot — the cross-subsystem state the durable log needs so the debug
 * loop can SEE every subsystem, not just AutoTDP. The service assembles one per poll tick (from the
 * already-read telemetry + controller/resolver state) and emits it as a `PulseSnap` line on the
 * [DiagnosticsEmitPolicy] cadence, gated behind Detailed Logging.
 *
 * COMPLETENESS BY CONSTRUCTION: [serialize] is derived from the data-class `toString()`, so every field
 * declared in the primary constructor is included automatically — a newly added field can NEVER be
 * silently dropped from the log. This is the Desktop black box's anti-stale trick, adapted (Desktop
 * embeds the whole snapshot object; a flat key=value line is the Android-faithful analogue). Guarded by
 * DiagnosticsSnapshotTest.
 *
 * INVARIANT (enforced by the test): no field value may contain `", "` (the toString field separator) or
 * a space (the key=value separator the host analyzers split on). Composite state (caps, readbacks) is
 * pre-formatted with `:`/`,` and NO spaces; "unknown" uses a sentinel (`-1` / `"-"`), never null.
 */
data class DiagnosticsSnapshot(
    // ── foreground / mode ──
    val pkg: String,
    val neutral: Boolean,
    val mode: String,
    val autoOn: Boolean,
    // ── AutoTDP controller ──
    val tgt: Int,
    val fps: Float,
    val jank: Int,
    val act: String,
    val bn: String,
    val parked: Boolean,
    val walled: Boolean,
    val stalled: Int,
    val caps: String,
    val capRead: String,
    // ── thermal / power ──
    val cT: Int,
    val gT: Int,
    val drawW: Float,
    // ── load / clocks ──
    val cpuB: Int,
    val cpuPk: Int,
    val gpuB: Int,
    val gpuMhz: Int,
    val gcap: Int,
    // ── fan ──
    val fanMode: Int,
    val fanManaged: Boolean,
    val fanCustom: Boolean,
    val fanDuty: Int,
    // ── refresh ──
    val rrReq: Int,
    val rrApplied: Int,
    val dualPanel: Boolean,
    // ── subsystem health ──
    val combo: Boolean,
    val rgb: String,
    val screenOn: Boolean,
    val storeOk: Boolean,
) {
    /**
     * `key=value` dump for the durable log, derived from the data-class `toString()` so every declared
     * field is included automatically (see the class KDoc — completeness by construction). Keys are the
     * property names; values must be space-free and free of `", "` (enforced by the test).
     */
    // DEFENSE-IN-DEPTH: split on the toString field separator (", "), then collapse any space WITHIN a
    // key=value token to "_". A space can only ever be inside a value, so no field can corrupt the
    // space-delimited line even if a producer forgets to sanitize (the invariant holds at the boundary).
    fun serialize(): String =
        toString().substringAfter('(').substringBeforeLast(')')
            .split(", ")
            .joinToString(" ") { it.replace(' ', '_') }
}
