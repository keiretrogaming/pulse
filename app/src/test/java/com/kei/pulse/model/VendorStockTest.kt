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

    // Handing the governor back (main switch off, AutoTDP on after a tier, a game set to Stock). AAA / Max leaves
    // `performance` and Power Saving `powersave`; with no game bound there was no capture, so nothing put it back.
    private val kernel = listOf("walt", "conservative", "powersave", "performance", "schedutil")

    @Test fun `with nothing captured the vendor's own scaler comes back`() {
        org.junit.Assert.assertEquals("walt", VendorStock.handBackGovernor(kernel, vendorOwnsModes = false, modeGovernor = null, captured = null))
    }

    @Test fun `a captured leftover of PULSE's own tier is not stock`() {
        org.junit.Assert.assertEquals("walt", VendorStock.handBackGovernor(kernel, false, null, captured = "powersave"))
        org.junit.Assert.assertEquals("walt", VendorStock.handBackGovernor(kernel, false, null, captured = "performance"))
    }

    @Test fun `AYANEO keeps the governor of its own mode, and an unreadable mode keeps the captured one`() {
        org.junit.Assert.assertEquals("powersave", VendorStock.handBackGovernor(kernel, vendorOwnsModes = true, modeGovernor = "powersave", captured = "walt"))
        org.junit.Assert.assertEquals("performance", VendorStock.handBackGovernor(kernel, true, null, captured = "performance"))
    }

    @Test fun `on AYANEO walt is PULSE's own, so an unreadable mode still goes back to schedutil`() {
        org.junit.Assert.assertEquals("schedutil", VendorStock.handBackGovernor(kernel, true, null, captured = "walt"))
        org.junit.Assert.assertEquals("schedutil", VendorStock.handBackGovernor(kernel, true, null, captured = null))
        org.junit.Assert.assertNull(VendorStock.handBackGovernor(emptyList(), true, null, captured = null))
    }

    @Test fun `an unknown kernel falls back to the captured one`() {
        org.junit.Assert.assertEquals("ondemand", VendorStock.handBackGovernor(listOf("ondemand"), false, null, captured = "ondemand"))
        org.junit.Assert.assertNull(VendorStock.handBackGovernor(emptyList(), false, null, captured = null))
    }
}
