package com.kei.pulse.overlay

/**
 * The OSD show/suppress decision as a pure, testable resolver — extracted so the durable log can carry a
 * per-change breadcrumb (`PulseOsd: show pkg=…` / `suppress reason=…`) that makes "the OSD didn't show
 * over game X" diagnosable from a pulled log. Absence-of-behavior bugs log nothing by definition; the
 * DECISION (with its first-failing gate as the reason) is the thing to record.
 *
 * The gate order mirrors the service's historical `&&` chain exactly (behavior-identical): target
 * resolution → target neutrality → the user toggle → the overlay permission → foreground neutrality.
 * [OsdGateTest] pins the first-failing-reason order.
 */
object OsdGate {

    data class Decision(val show: Boolean, val reason: String?) {
        companion object {
            val SHOW = Decision(true, null)
        }
    }

    fun decide(
        targetPkg: String?,
        targetNeutral: Boolean,
        enabled: Boolean,
        hasPermission: Boolean,
        foregroundNeutral: Boolean,
        /** The user limited the overlay to profiled apps and the target has no per-app profile. */
        unprofiledUnderProfiledOnly: Boolean = false,
        /**
         * This app's own overlay choice (GitHub #20): true = always show over it, false = never, null = follow
         * the global switches. It refines the global toggle, never overrides it — with the overlay off, no app
         * shows it.
         */
        perAppOverride: Boolean? = null,
    ): Decision = when {
        targetPkg == null -> Decision(false, "no-target")
        targetNeutral -> Decision(false, "neutral-target")
        !enabled -> Decision(false, "toggle-off")
        perAppOverride == false -> Decision(false, "per-app-off")
        perAppOverride == null && unprofiledUnderProfiledOnly -> Decision(false, "no-profile")
        !hasPermission -> Decision(false, "no-permission")
        foregroundNeutral -> Decision(false, "neutral-foreground")
        else -> Decision.SHOW
    }
}
