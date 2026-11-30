package com.kei.pulse.model

/** The per-device facts a rule's by-design silence depends on (Android analog of Desktop's
 *  `ExpectationInputs`). Assembled once from [DeviceProfiles] + settings when the engine is built. */
data class DiagDeviceContext(
    val dualPanel: Boolean,
    val comboEnabled: Boolean,
    val customFanCapable: Boolean,
)

/**
 * Decides whether a rule is silent BY DESIGN on this device — the Android analog of Desktop's
 * `TelemetryExpectation` (only a non-silenced rule is ever allowed to arm). This is what stops a
 * subsystem that legitimately doesn't exist on a device from reading as a false anomaly: a single-panel
 * device has no Screen-2, a device with the QA combo off can't wedge it, a device with no custom-fan
 * node can't fan-oscillate. Unknown rules default to ARMED (fail-loud) — a new rule is never silently
 * suppressed by forgetting to list it.
 */
object DiagnosticsExpectation {
    fun isSilenced(rule: String, ctx: DiagDeviceContext): Boolean = when (rule) {
        "refresh-screen2" -> !ctx.dualPanel
        "combo-wedge" -> !ctx.comboEnabled
        "fan-oscillation" -> !ctx.customFanCapable
        else -> false
    }
}
