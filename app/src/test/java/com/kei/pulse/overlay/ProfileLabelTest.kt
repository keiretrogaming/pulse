package com.kei.pulse.overlay

import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PowerTier
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileLabelTest {

    private val noProfiles: (String) -> String? = { null }

    @Test fun `field bug - Stock after Power Saving shows Stock, not the stale tier`() {
        // The per-game Power Saving apply had left the global label at "Power Saving".
        assertEquals(
            "Stock",
            ProfileLabel.resolve(false, PerAppConfig.AUTO_OFF_BINDING, PowerTier.POWER_SAVING.label, noProfiles),
        )
    }

    @Test fun `a tier binding shows that tier`() {
        assertEquals(
            PowerTier.BALANCED.label,
            ProfileLabel.resolve(false, PerAppConfig.tierBinding(PowerTier.BALANCED), PowerTier.CUSTOM.label, noProfiles),
        )
    }

    @Test fun `a saved profile binding shows the profile's name`() {
        assertEquals("Quiet handheld", ProfileLabel.resolve(false, "p1", "Custom") { if (it == "p1") "Quiet handheld" else null })
    }

    @Test fun `an unbound game shows the global tier it follows`() {
        assertEquals(PowerTier.CUSTOM.label, ProfileLabel.resolve(false, null, PowerTier.CUSTOM.label, noProfiles))
    }

    @Test fun `a running AutoTDP session wins over any binding`() {
        assertEquals("AutoTDP", ProfileLabel.resolve(true, PerAppConfig.AUTO_OFF_BINDING, "Custom", noProfiles))
    }

    @Test fun `an unknown binding falls back to the global tier`() {
        assertEquals("Custom", ProfileLabel.resolve(false, "deleted-profile", "Custom", noProfiles))
    }
}
