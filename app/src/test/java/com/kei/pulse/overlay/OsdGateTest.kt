package com.kei.pulse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins [OsdGate]'s first-failing-gate reason order (the breadcrumb the durable log records). */
class OsdGateTest {

    private fun decide(
        targetPkg: String? = "app.gamenative",
        targetNeutral: Boolean = false,
        enabled: Boolean = true,
        hasPermission: Boolean = true,
        foregroundNeutral: Boolean = false,
    ) = OsdGate.decide(targetPkg, targetNeutral, enabled, hasPermission, foregroundNeutral)

    @Test
    fun allGatesOpenShows() {
        val d = decide()
        assertTrue(d.show)
        assertNull(d.reason)
    }

    @Test
    fun firstFailingGateNamesTheReason() {
        assertEquals("no-target", decide(targetPkg = null).reason)
        assertEquals("neutral-target", decide(targetNeutral = true).reason)
        assertEquals("toggle-off", decide(enabled = false).reason)
        assertEquals("no-permission", decide(hasPermission = false).reason)
        assertEquals("neutral-foreground", decide(foregroundNeutral = true).reason)
    }

    @Test
    fun reasonOrderIsFirstFailingNotAll() {
        // Everything failing at once reads as the FIRST gate in the chain — the one the service's
        // historical && chain would have short-circuited on.
        val d = decide(targetPkg = null, targetNeutral = true, enabled = false, hasPermission = false, foregroundNeutral = true)
        assertEquals("no-target", d.reason)
        // With a target present, neutrality outranks the toggle.
        assertEquals("neutral-target", decide(targetNeutral = true, enabled = false).reason)
    }
    // --- overlay scope (GitHub #14 / #20) ---

    @Test fun `profiled-only hides the overlay over an app with no profile`() {
        val d = OsdGate.decide(
            targetPkg = "com.android.chrome",
            targetNeutral = false,
            enabled = true,
            hasPermission = true,
            foregroundNeutral = false,
            unprofiledUnderProfiledOnly = true,
        )
        assertFalse(d.show)
        assertEquals("no-profile", d.reason)
    }

    @Test fun `the scope limit defaults off so the standalone overlay still shows everywhere`() {
        val d = OsdGate.decide(
            targetPkg = "com.android.chrome",
            targetNeutral = false,
            enabled = true,
            hasPermission = true,
            foregroundNeutral = false,
        )
        assertTrue(d.show)
    }

    @Test fun `the master toggle being off is reported ahead of the scope limit`() {
        val d = OsdGate.decide(
            targetPkg = "com.android.chrome",
            targetNeutral = false,
            enabled = false,
            hasPermission = true,
            foregroundNeutral = false,
            unprofiledUnderProfiledOnly = true,
        )
        assertEquals("toggle-off", d.reason)
    }

    // --- per-app overlay choice (GitHub #20) ---

    private fun gate(
        enabled: Boolean = true,
        profiledOnlyBlocks: Boolean = false,
        override: Boolean? = null,
        neutral: Boolean = false,
    ) = OsdGate.decide(
        targetPkg = "app.gamenative",
        targetNeutral = neutral,
        enabled = enabled,
        hasPermission = true,
        foregroundNeutral = false,
        unprofiledUnderProfiledOnly = profiledOnlyBlocks,
        perAppOverride = override,
    )

    @Test fun `Hide keeps the overlay off over that app`() {
        val d = gate(override = false)
        assertFalse(d.show)
        assertEquals("per-app-off", d.reason)
    }

    @Test fun `Show wins over the profiled-apps-only limit`() {
        assertTrue(gate(profiledOnlyBlocks = true, override = true).show)
    }

    @Test fun `Default follows the global scope rule`() {
        assertEquals("no-profile", gate(profiledOnlyBlocks = true, override = null).reason)
        assertTrue(gate(profiledOnlyBlocks = false, override = null).show)
    }

    @Test fun `a per-app Show never turns on an overlay switched off globally`() {
        assertEquals("toggle-off", gate(enabled = false, override = true).reason)
    }

    @Test fun `a per-app Show never draws over a system surface`() {
        assertEquals("neutral-target", gate(override = true, neutral = true).reason)
    }
}
