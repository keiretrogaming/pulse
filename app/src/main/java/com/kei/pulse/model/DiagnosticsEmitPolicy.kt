package com.kei.pulse.model

import kotlin.math.abs

/**
 * Decides WHEN a [DiagnosticsSnapshot] is worth writing, so the durable `PulseSnap` stream stays small
 * (~0.5–1 MB/hr) without losing anything that matters. Port of the Desktop black box's `SessionLogPolicy`.
 *
 * Emits when: (1) it's the first snapshot, (2) a periodic cadence tick ([periodicTicks] — so "should have
 * changed and didn't" stays visible), or (3) the snapshot MATERIALLY changed vs the last EMITTED one: ANY
 * change to a discrete/flag/decision field, or a measured field crossing its hysteresis epsilon. Diffing
 * against the last *emitted* (not the last *seen*) snapshot means a slow drift still crosses the epsilon
 * eventually and is never lost between cadence ticks.
 *
 * The raw load percents (cpuB/cpuPk/gpuB) are **record-only** — captured in every emitted snapshot but not
 * change-triggers, so their gameplay noise can't spam the stream (the periodic cadence + the caps/act/temp
 * triggers already surface load context).
 *
 * Pure + deterministic (no clock/IO) — unit-tested.
 */
class DiagnosticsEmitPolicy(private val periodicTicks: Int = DEFAULT_PERIODIC_TICKS) {

    private var emitted: DiagnosticsSnapshot? = null
    private var sinceEmit = 0

    fun shouldEmit(s: DiagnosticsSnapshot): Boolean {
        val prev = emitted
        val emit = prev == null || ++sinceEmit >= periodicTicks || changed(prev, s)
        if (emit) {
            emitted = s
            sinceEmit = 0
        }
        return emit
    }

    private fun changed(a: DiagnosticsSnapshot, b: DiagnosticsSnapshot): Boolean {
        // Discrete decisions / flags / labels — ANY change is material (control state is never noise).
        if (a.pkg != b.pkg || a.neutral != b.neutral || a.mode != b.mode || a.autoOn != b.autoOn ||
            a.tgt != b.tgt || a.act != b.act || a.bn != b.bn || a.parked != b.parked ||
            a.walled != b.walled || a.stalled != b.stalled || a.caps != b.caps || a.capRead != b.capRead ||
            a.fanMode != b.fanMode || a.fanManaged != b.fanManaged || a.fanCustom != b.fanCustom ||
            a.rrReq != b.rrReq || a.rrApplied != b.rrApplied || a.dualPanel != b.dualPanel ||
            a.combo != b.combo || a.rgb != b.rgb || a.screenOn != b.screenOn || a.storeOk != b.storeOk
        ) {
            return true
        }
        // Measured telemetry — only past a per-field hysteresis epsilon (load% is record-only, omitted here).
        return far(a.fps, b.fps, FPS_EPS) ||
            far(a.cT, b.cT, TEMP_EPS) || far(a.gT, b.gT, TEMP_EPS) ||
            far(a.drawW, b.drawW, WATT_EPS) ||
            far(a.gpuMhz, b.gpuMhz, CLOCK_EPS) || far(a.gcap, b.gcap, CLOCK_EPS) ||
            far(a.fanDuty, b.fanDuty, DUTY_EPS)
    }

    private fun far(x: Float, y: Float, eps: Float) = abs(x - y) > eps
    private fun far(x: Int, y: Int, eps: Int) = abs(x - y) > eps

    companion object {
        const val DEFAULT_PERIODIC_TICKS = 30 // ~one full snapshot per minute at the 2s AutoTDP cadence
        const val WATT_EPS = 2f
        const val TEMP_EPS = 3
        const val FPS_EPS = 5f
        const val CLOCK_EPS = 100
        const val DUTY_EPS = 5
    }
}
