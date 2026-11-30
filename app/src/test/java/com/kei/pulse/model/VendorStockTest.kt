package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The A/B tool's STOCK arm = what the device runs with PULSE out of the way (2026-11-23, user: "build the stock setup
 * into the test tool"): every clock uncapped and the vendor's own governor. On these Qualcomm kernels that is walt
 * (read on the Odin 3 and the Portal with PULSE off); schedutil is the mainline fallback.
 */
class VendorStockTest {

    @Test fun `the vendor governor is walt where the kernel has it`() {
        assertEquals("walt", VendorStock.governor(listOf("conservative", "powersave", "performance", "schedutil", "walt")))
    }

    @Test fun `a kernel without walt falls back to schedutil`() {
        assertEquals("schedutil", VendorStock.governor(listOf("performance", "schedutil", "powersave")))
    }

    @Test fun `an unreadable or unknown list leaves the governor alone`() {
        assertNull(VendorStock.governor(emptyList()))
        assertNull(VendorStock.governor(listOf("performance", "powersave")))
    }
}
