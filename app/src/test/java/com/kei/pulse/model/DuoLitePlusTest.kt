package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Retroid Pocket Duo Lite Plus gets its own profile, and nothing about any other device changes. */
class DuoLitePlusTest {

    private val duoModel = "Retroid Pocket Duo Lite Plus"

    @Test fun `the Duo Lite Plus is matched by its model AND its chip`() {
        assertSame(DeviceProfiles.DUO_LITE_PLUS, DeviceProfiles.forDevice("CQ7790S") { duoModel })
        assertSame(DeviceProfiles.DUO_LITE_PLUS, DeviceProfiles.forDevice("cq7790s") { " retroid pocket duo lite plus " })
        // Another device on the same chip stays unknown hardware.
        assertSame(DeviceProfiles.UNKNOWN, DeviceProfiles.forDevice("CQ7790S") { "Some Other Handheld" })
        assertSame(DeviceProfiles.UNKNOWN, DeviceProfiles.forDevice("CQ7790S") { null })
        assertSame(DeviceProfiles.UNKNOWN, DeviceProfiles.forDevice("CQ7790S") { throw IllegalStateException("no model") })
    }

    @Test fun `every other device resolves as before, and an unreadable Odin model is an Odin 3`() {
        assertSame(DeviceProfiles.ODIN3, DeviceProfiles.forDevice("CQ8725S") { throw IllegalStateException("no model") })
        val neverRead: () -> String? = { throw AssertionError("the model must not be read for this chip") }
        assertSame(DeviceProfiles.SD8GEN2, DeviceProfiles.forDevice("QCS8550", neverRead))
        assertSame(DeviceProfiles.POCKET_FIT_ELITE, DeviceProfiles.forDevice("SM8750P", neverRead))
        assertSame(DeviceProfiles.UNKNOWN, DeviceProfiles.forDevice(null, neverRead))
    }

    @Test fun `the Duo uses unknown-hardware clock rules plus Android's per-app fps cap`() {
        val duo = DeviceProfiles.DUO_LITE_PLUS
        val unknown = DeviceProfiles.UNKNOWN
        assertEquals(CapMechanism.GAME_MODE_CUSTOM, duo.capMechanism)
        // Only the name, the cap mechanism, Retroid's mode limits and AAA / Max differ from unknown hardware: no other chip's
        // clock rules.
        assertEquals(
            unknown.copy(
                name = duo.name, capMechanism = duo.capMechanism, vendorModeLowersLimits = true,
                fullSpeedLocksCpu = true, maxTierGovernor = "Balanced",
            ),
            duo,
        )
        assertFalse(duo.appliesOdinPowerTuning)
        assertEquals(listOf(60), duo.panelRates)
    }

    @Test fun `the Duo's 60 Hz screens offer 30 and 60, the only rates that pace there`() {
        val offered = FpsEnforcementPlan.offeredTargets(DeviceProfiles.DUO_LITE_PLUS, listOf(60))
        assertTrue(offered.toString(), 30 in offered && 60 in offered)
        assertFalse(offered.toString(), 40 in offered || 45 in offered)
    }

    @Test fun `the Thor's refresh routing and heat rail stay the Thor's`() {
        assertFalse(DeviceProfiles.hasDualInternalDisplays(duoModel))
        assertTrue(DeviceProfiles.modelRails(duoModel).isEmpty())
        assertTrue(DeviceProfiles.hasDualInternalDisplays("AYN Thor"))
        assertFalse(DeviceProfiles.isDuoLitePlus("AYN Thor"))
    }
}
