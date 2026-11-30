package com.kei.pulse.model

/**
 * What the device runs with PULSE out of the way — the A/B tool's STOCK arm (2026-11-23, user: "build the stock setup
 * into the test tool"). Earlier STOCK arms restored the user's ambient state instead, which was their Custom tier on
 * the Portal and, once, a heat-captured snapshot (main 2.23 GHz): PULSE-like clocks judged as "stock". The clocks go
 * back through the Stock profile (uncapped, writability handed back to the vendor); the governor is the vendor's own
 * scaler: walt on these Qualcomm kernels (read on the Odin 3 and the Portal with PULSE off), schedutil the mainline
 * fallback. Pure + test-pinned.
 */
object VendorStock {

    private val GOVERNORS = listOf("walt", "schedutil")

    /** The vendor's governor among [available] (`scaling_available_governors`); null = unknown, leave it alone. */
    fun governor(available: List<String>): String? = GOVERNORS.firstOrNull { it in available }
}
