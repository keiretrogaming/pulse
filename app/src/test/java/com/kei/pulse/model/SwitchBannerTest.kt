package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SwitchBannerTest {

    @Test
    fun autoTdpEntrySaysTheBiasAndTarget() {
        assertEquals(
            SwitchBanner("Coffee Talk Tokyo", "AutoTDP · Efficient · 60 fps"),
            SwitchBanner.autoTdpEntry("Coffee Talk Tokyo", AutoTdpBias.EFFICIENT, 60),
        )
    }

    @Test
    fun profileEntryListsWhatWasApplied() {
        assertEquals(
            SwitchBanner("Subnautica", "Balanced · Fan Smart · 120Hz"),
            SwitchBanner.profileEntry("Subnautica", listOf("Balanced", "Fan Smart", "120Hz")),
        )
    }

    @Test
    fun exitNamesTheModeTheDeviceIsBackOn() {
        assertEquals(SwitchBanner("Back to Custom", SwitchBanner.EXIT_DETAIL), SwitchBanner.exit(globalAutoTdp = false, tierLabel = "Custom"))
        assertEquals(SwitchBanner("Back to AAA / Max", SwitchBanner.EXIT_DETAIL), SwitchBanner.exit(false, "AAA / Max"))
    }

    @Test
    fun exitWithAutoTdpForEveryGameSaysAutoTdp() {
        // Between games the Tune screen shows AutoTDP, not the tier saved underneath it.
        assertEquals(SwitchBanner("Back to AutoTDP", SwitchBanner.EXIT_DETAIL), SwitchBanner.exit(globalAutoTdp = true, tierLabel = "Custom"))
    }

    @Test
    fun exitWithNoKnownModeStillSaysWhatHappened() {
        assertEquals(SwitchBanner("Settings restored", SwitchBanner.EXIT_DETAIL), SwitchBanner.exit(false, null))
        assertEquals(SwitchBanner("Settings restored", SwitchBanner.EXIT_DETAIL), SwitchBanner.exit(false, " "))
    }

    @Test
    fun fanTileOverride() {
        assertEquals(
            SwitchBanner("Fan kept on Custom", "Put back after the fan tile changed it"),
            SwitchBanner.fanReapplied("Custom"),
        )
    }

    @Test
    fun theToastFallbackKeepsTheOldWording() {
        assertEquals("PULSE · Coffee Talk Tokyo: AutoTDP · Efficient · 60 fps", SwitchBanner.autoTdpEntry("Coffee Talk Tokyo", AutoTdpBias.EFFICIENT, 60).toastText())
        assertEquals("PULSE · Back to Custom", SwitchBanner.exit(false, "Custom").toastText())
    }
}
