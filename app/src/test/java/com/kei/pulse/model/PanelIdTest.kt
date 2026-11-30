package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PanelIdTest {
    @Test
    fun readsTheOdin3sScreen() {
        val hex = ODIN3_EDID
        val e = PanelId.edid(hex)!!
        assertEquals(1080, e.widthPx)
        assertEquals(1920, e.heightPx)
        assertEquals("icna3520 amol", e.name)
        assertEquals(PanelId.Panel("AMOLED", "ICNA3520", "Chipone", null), PanelId.describe(e.name))
        assertEquals(PanelId.Panel("AMOLED", "ICNA3520", "Chipone", null), PanelId.describe("icna3520 amoled panel with DSC"))
    }

    @Test
    fun theScreenIsMatchedByItsResolutionEitherWayRound() {
        val main = PanelId.Edid(1080, 1920, "icna3520 amol")
        val second = PanelId.Edid(1080, 1240, "other")
        assertEquals(second, PanelId.forScreen(listOf(main, second), 1240, 1080))
        assertEquals(main, PanelId.forScreen(listOf(main, second), 1080, 1920))
        assertNull(PanelId.forScreen(listOf(main), 960, 1280))
    }

    @Test
    fun namesThePanelsMakerOnlyWhenTheNameDoes() {
        assertEquals(PanelId.Panel("AMOLED", "NT37801", "Novatek", "TCL CSOT"), PanelId.describe("nt37801 amoled cmd mode dsi csot panel with DSC"))
        // The five devices' own names (adb, 2026-11-28).
        assertEquals(PanelId.Panel("AMOLED", "VTDR6130", null, "Visionox"), PanelId.describe("vtdr6130 amoled cmd mode dsi visionox 1080p panel with DSC"))
        assertEquals(PanelId.Panel(null, "CH13726A", "ChipWealth", "BOE"), PanelId.describe("ch13726a video mode dsi boe panel with DSC"))
        assertEquals(PanelId.Panel("AMOLED", "IL97680A", null, null), PanelId.describe("il97680a amoled panel without DSC"))
        assertEquals(PanelId.Panel(null, null, null, null, "AR14"), PanelId.describe("ar14 1080p 144hz video mode dsi panel"))
        assertEquals(PanelId.Panel(null, null, null, "Sharp"), PanelId.describe("Sharp 4k cmd mode dsc dsi panel"))
        assertEquals(PanelId.Panel("LCD", "NT36672E", "Novatek", null), PanelId.describe("nt36672e lcd video mode dsi novatek panel with DSC"))
        assertNull(PanelId.describe("sharq 1080p 120hz dsi panel"))
        assertNull(PanelId.describe(null))
    }

    @Test
    fun theFullNameIsTheDevicesOwnPanel() {
        val portal = "vtdr6130 amoled cmd mode dsi visionox 1080p panel with DSC=0000073b;" +
            "vtdr6130 amoled cmd mode 120hz dsi visionox panel with DSC=0000074d;vtdr6130 amoled video mode dsi visionox panel with DSC=0000074c;"
        assertEquals("vtdr6130 amoled cmd mode dsi visionox 1080p panel with DSC", PanelId.fullName("vtdr6130 amol", portal, listOf("0000073b", null)))
        // Several fit and the device doesn't say which: the short name, never a guess.
        assertEquals("vtdr6130 amol", PanelId.fullName("vtdr6130 amol", portal, listOf(null, null)))
        assertEquals("vtdr6130 amol", PanelId.fullName("vtdr6130 amol", portal, listOf("0000073b", "0000074d")))
        // Only one fits: that one, whatever the default says (the AYANEO's default is another panel).
        assertEquals("ar14 1080p 144hz video mode dsi panel", PanelId.fullName("ar14 1080p 14", "ar14 1080p 144hz video mode dsi panel=00000748;", listOf("00000738")))
        assertEquals("icna3520 amol", PanelId.fullName("icna3520 amol", null, emptyList()))
        assertEquals("icna3520 amol", PanelId.fullName("icna3520 amol", "", emptyList()))
    }

    @Test
    fun rejectsWhatIsNotAnEdid() {
        assertNull(PanelId.edid(null))
        assertNull(PanelId.edid(""))
        assertNull(PanelId.edid("00ffffffffffff00"))
        assertNull(PanelId.edid("ff".repeat(128)))
        assertNull(PanelId.edid(ODIN3_EDID.replaceRange(40, 42, "zz")))
    }

    @Test
    fun theSerialNumberTextIsNeverRead() {
        // The same block with its text marked as a serial number (0xFF) instead.
        val i = ODIN3_EDID.lastIndexOf("fe0069")
        assertNull(PanelId.edid(ODIN3_EDID.replaceRange(i, i + 2, "ff"))!!.name)
    }

    companion object {
        /** The Odin 3's own EDID (adb, 2026-11-28). */
        val ODIN3_EDID: String =
            "00ffffffffffff00446d0100010000001b100103800000780a0dc9a057479827" +
            "12484c000000010101010101010101010101010101017c233831408039701801" +
            "c104000000000000312438314080f17718014104000000000000000000000000" +
            "000000000000000000000000000000fe0069636e613335323020616d6f6c00da"
    }
}
