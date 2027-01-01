package com.kei.pulse.model

import com.kei.pulse.model.DeviceSpecs.Cluster
import com.kei.pulse.model.DeviceSpecs.DisplayRaw
import com.kei.pulse.model.DeviceSpecs.Fixed
import com.kei.pulse.model.DeviceSpecs.Health
import com.kei.pulse.model.DeviceSpecs.Live
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSpecsTest {

    /** Read off the Odin 3 Portal over adb on 2026-11-27. */
    private val portal = Fixed(
        manufacturer = "ayn", model = "Odin3 Portal", socModel = "CQ8725S",
        socSku = "CQ8725S-3-AA", socRevision = "2.0", socCodename = "sun",
        clusters = listOf(Cluster(6, 3_532_800), Cluster(2, 4_320_000)),
        gpuModel = "Adreno830", gpuMaxMhz = "1100",
        memTotalBytes = 11_418_300L * 1024, ddrMaxKhz = 4_761_000,
        storageVendor = "SKhynix ", storageModel = "HN8T174EJKX075  ", storageRev = "X101", storageSectors = 474_349_568,
        ufsSpec = "0x0400", ufsLifeA = "0x01", ufsLifeB = "0x01", ufsEol = "0x01", ufsMade = "0x1224",
        displays = listOf(DisplayRaw(true, 1080, 1920, listOf(120.00001f, 60.000004f), listOf(2, 3), "QCM")),
        batteryDesignUah = 9_281_000, batteryFullUah = 10_546_000, batteryCycles = 8,
        batteryTech = "Li-ion", batteryVmaxUv = 4_500_000,
        usbMaxSpeed = "super-speed-plus", btChip = "ganges", wifiDriver = "5.2.1.123",
        firmware = "Odin3Portal_V1.0.0.245_20261029_191107_user", android = "15", securityPatch = "2025-06-05",
        kernel = "6.6.87-android15-8-maybe-dirty-4k",
    )

    /** Read off the AYANEO Pocket FIT Elite the same day. */
    private val ayaneo = portal.copy(
        manufacturer = "AYANEO", model = "Pocket FIT Elite", socModel = "SM8750P",
        gpuModel = "Adreno830v2", storageModel = "HN8T274EJKX130  ", storageRev = "A100", storageSectors = 974_192_640,
        displays = listOf(DisplayRaw(true, 1080, 1920, listOf(144f, 120f, 90f, 60f), listOf(2, 3), "QCM")),
        batteryDesignUah = 8_400_000, batteryFullUah = 9_664_000, batteryCycles = 4, ufsMade = "0x0223",
    )

    @Test fun deviceName_capsShortMakerAndSpacesModel() {
        assertEquals("AYN Odin 3 Portal", DeviceSpecs.deviceName("ayn", "Odin3 Portal"))
        assertEquals("AYANEO Pocket FIT Elite", DeviceSpecs.deviceName("AYANEO", "Pocket FIT Elite"))
        assertEquals("Retroid Pocket Nova", DeviceSpecs.deviceName("Retroid", "Retroid Pocket Nova"))
        assertEquals("Retroid Pocket Nova", DeviceSpecs.deviceName("Moorechip", "Retroid Pocket Nova")) // the Nova, 2026-11-27
        assertEquals("AYN Thor", DeviceSpecs.deviceName("AYN", "AYN Thor"))
        assertEquals("10 Gbps", DeviceSpecs.usbSpeedShort("super-speed-plus"))
        assertEquals("This device", DeviceSpecs.deviceName(null, null))
    }

    @Test fun summary_namesChipRamAndStorage() {
        assertEquals("CQ8725S · 12 GB LPDDR5X · 256 GB UFS 4.0", DeviceSpecs.report(portal).summary)
        assertEquals("SM8750P · 12 GB LPDDR5X · 512 GB UFS 4.0", DeviceSpecs.report(ayaneo).summary)
    }

    @Test fun installedRam_isTheNextStandardSizeUp() {
        assertEquals(12, DeviceSpecs.installedGb(11_418_300L * 1024))
        assertEquals(16, DeviceSpecs.installedGb(15_400_000L * 1024))
        assertEquals(8, DeviceSpecs.installedGb(7_600_000L * 1024))
        assertNull(DeviceSpecs.installedGb(0))
    }

    @Test fun memoryType_onlyNamedWhenTheSpeedProvesIt() {
        assertEquals(9522, DeviceSpecs.mtps(4_761_000))
        assertEquals("LPDDR5X", DeviceSpecs.memoryType(4_761_000))
        assertEquals("LPDDR5X", DeviceSpecs.memoryType(4_224_000)) // Thor: 8,448 MT/s
        assertNull(DeviceSpecs.memoryType(3_200_000)) // 6,400 MT/s: LPDDR5 or a slow LPDDR5X — can't tell
        assertNull(DeviceSpecs.memoryType(null))
        assertEquals("12 GB", DeviceSpecs.ramLine(11_418_300L * 1024, null))
    }

    @Test fun storage_capacityClassVersionAndMaker() {
        assertEquals(256, DeviceSpecs.storageCapacity(474_349_568))
        assertEquals(512, DeviceSpecs.storageCapacity(974_192_640))
        assertNull(DeviceSpecs.storageCapacity(0))
        assertEquals("4.0", DeviceSpecs.ufsVersion("0x0400"))
        assertEquals("3.1", DeviceSpecs.ufsVersion("0x0310"))
        assertEquals("2.2", DeviceSpecs.ufsVersion("0x0220"))
        assertNull(DeviceSpecs.ufsVersion("0x0000"))
        assertNull(DeviceSpecs.ufsVersion("garbage"))
        assertEquals("SK hynix", DeviceSpecs.storageMaker("SKhynix "))
        assertEquals("ACME", DeviceSpecs.storageMaker("ACME"))
        assertEquals("SK hynix UFS 4.0, 256 GB", DeviceSpecs.report(portal).storageLine)
    }

    @Test fun storageWear_takesTheWorseCounterAndTheEolFlag() {
        val fresh = DeviceSpecs.storageWear("0x01", "0x01", "0x01")!!
        assertEquals("Nearly new", fresh.word)
        assertEquals("Under 10 % of rated life used", fresh.used)
        assertEquals(Health.GOOD, fresh.health)
        assertEquals(1, fresh.litSteps)
        val mid = DeviceSpecs.storageWear("0x01", "0x04", "0x01")!!
        assertEquals("Some wear", mid.word)
        assertEquals("30–40 % of rated life used", mid.used)
        assertEquals(Health.FAIR, DeviceSpecs.storageWear("0x06", null, null)!!.health)
        assertEquals(Health.POOR, DeviceSpecs.storageWear("0x0A", null, null)!!.health)
        assertEquals("Past its rated life", DeviceSpecs.storageWear("0x0B", "0x02", null)!!.used)
        assertEquals(10, DeviceSpecs.storageWear("0x0B", null, null)!!.litSteps)
        assertEquals(Health.FAIR, DeviceSpecs.storageWear("0x01", null, "0x02")!!.health)
        assertEquals(Health.POOR, DeviceSpecs.storageWear("0x01", null, "0x03")!!.health)
        assertNull(DeviceSpecs.storageWear("0x00", "0x00", null)) // 0 = not reported
        assertNull(DeviceSpecs.storageWear(null, null, null))
    }

    /** The Odin 3's own chip, 2026-12-26: made well before the handheld, hardly used. */
    @Test fun storage_showsBothCountersTheWarningAndWhenTheChipWasMade() {
        val odin = portal.copy(storageVendor = "KIOXIA  ", storageModel = "THGJFJT2T85BAT0C", ufsMade = "0x1023")
        val rows = DeviceSpecs.report(odin).sections.first { it.name == "Storage" }.rows.associate { it.label to it.value }
        assertEquals("October 2023", rows["Made"])
        assertEquals("0–10 % used", rows["Wear, counter A"])
        assertEquals("0–10 % used", rows["Wear, counter B"])
        assertEquals("None", rows["End-of-life warning"])
        // what a device doesn't report is a dash, never a guess
        val silent = DeviceSpecs.report(Fixed()).sections.first { it.name == "Storage" }.rows
        assertTrue(silent.all { it.value == null })
    }

    @Test fun storage_wearCountersInTheirTenPercentSteps() {
        assertEquals("30–40 % used", DeviceSpecs.wearBand("0x04"))
        assertEquals("90–100 % used", DeviceSpecs.wearBand("0x0A"))
        assertEquals("Past its rated life", DeviceSpecs.wearBand("0x0B"))
        for (none in listOf(null, "", "0x00", "0x0C", "garbage")) assertNull(DeviceSpecs.wearBand(none))
        assertEquals("Warning: 80 % of its spare blocks are used", DeviceSpecs.eolWarning("0x02"))
        assertEquals("Critical: 90 % of its spare blocks are used", DeviceSpecs.eolWarning("0x03"))
        for (none in listOf(null, "0x00", "0x04", "garbage")) assertNull(DeviceSpecs.eolWarning(none))
    }

    @Test fun storage_manufactureDateIsMonthThenYear() {
        assertEquals("October 2023", DeviceSpecs.ufsMade("0x1023"))
        assertEquals("Oct 2023", DeviceSpecs.ufsMade("0x1023", short = true))
        assertEquals("January 2024", DeviceSpecs.ufsMade(" 0x0124 "))
        // The other four, 2026-12-26: Portal and AYANEO (SK hynix), Nova (YMTC), Duo (SK hynix)
        assertEquals(
            listOf("December 2024", "February 2023", "March 2026", "August 2021"),
            listOf("0x1224", "0x0223", "0x0326", "0x0821").map { DeviceSpecs.ufsMade(it) },
        )
        // not filled in, or no month there is: nothing is shown
        for (none in listOf(null, "", "0x0000", "0x1323", "0x0A23", "0x102", "garbage")) assertNull(none, DeviceSpecs.ufsMade(none))
    }

    @Test fun storage_theCountersInOneSentence() {
        assertEquals("Both of the chip's wear counters read 0–10 % used", DeviceSpecs.wearSentence("0x01", "0x01"))
        assertEquals("The chip's wear counters read 0–10 % used (A) and 30–40 % used (B)", DeviceSpecs.wearSentence("0x01", "0x04"))
        assertEquals("The chip's wear counter reads 50–60 % used", DeviceSpecs.wearSentence("0x06", "0x00"))
        assertEquals("The chip's wear counter reads past its rated life", DeviceSpecs.wearSentence(null, "0x0B"))
        assertNull(DeviceSpecs.wearSentence("0x00", null))
    }

    @Test fun battery_healthIsShownAsReadEvenAbove100() {
        val b = DeviceSpecs.report(portal).battery!!
        assertEquals(113.6f, b.percent, 0.05f)
        assertTrue(b.aboveDesign)
        assertEquals(Health.GOOD, b.health)
        assertEquals(10_546, b.fullMah)
        assertEquals(9_281, b.designMah)
        assertEquals(0, b.wornMah)
        val worn = DeviceSpecs.battery(7_505_000, 7_838_000, 120)!!
        assertEquals(95.8f, worn.percent, 0.05f)
        assertFalse(worn.aboveDesign)
        assertEquals(333, worn.wornMah)
        assertEquals(Health.FAIR, DeviceSpecs.battery(8_500, 10_000, null)!!.health)
        assertEquals(Health.POOR, DeviceSpecs.battery(7_900, 10_000, null)!!.health)
        assertNull(DeviceSpecs.battery(null, 10_000, null))
        assertNull(DeviceSpecs.battery(10_000, 0, null))
    }

    @Test fun chipLines() {
        assertEquals("6 cores to 3.53 GHz, 2 to 4.32 GHz", DeviceSpecs.cpuLine(portal.clusters))
        assertEquals(
            "3 cores to 2.02 GHz, 4 to 2.80 GHz, 1 to 3.19 GHz",
            DeviceSpecs.cpuLine(listOf(Cluster(1, 3_187_200), Cluster(3, 2_016_000), Cluster(4, 2_803_200))),
        )
        assertNull(DeviceSpecs.cpuLine(emptyList()))
        assertEquals("Adreno 830, up to 1,100 MHz", DeviceSpecs.gpuLine("Adreno830", "1100"))
        assertEquals("Adreno 830v2, up to 1,100 MHz", DeviceSpecs.gpuLine("Adreno830v2", "1100"))
        assertNull(DeviceSpecs.gpuLine(null, null))
        assertEquals("CQ8725S-3-AA, revision 2.0", DeviceSpecs.variant("CQ8725S-3-AA", "2.0"))
        val chip = DeviceSpecs.report(portal).sections.first { it.name == "Chip" }
        assertEquals("Dragonwing Q8 (CQ8725S)", chip.rows.first { it.label == "Model" }.value)
    }

    @Test fun display_rowsAndPlaceholderMaker() {
        assertEquals("1920 × 1080", DeviceSpecs.resolution(1080, 1920))
        assertEquals("60 and 120 Hz", DeviceSpecs.hzList(listOf(120.00001f, 60.000004f)))
        assertEquals("60, 90, 120 and 144 Hz", DeviceSpecs.hzList(listOf(144f, 120f, 90f, 60f)))
        assertEquals("HDR10, HLG", DeviceSpecs.hdrList(listOf(3, 2)))
        assertEquals("None declared", DeviceSpecs.hdrList(emptyList()))
        assertNull(DeviceSpecs.panelMaker("QCM"))
        assertEquals("Samsung Display", DeviceSpecs.panelMaker("SDC"))
        val rows = DeviceSpecs.report(portal).sections.first { it.name == "Display" }.rows
        assertNull(rows.first { it.label == "Panel maker" }.value)
        assertTrue(rows.first { it.label == "Panel maker" }.source.endsWith("= QCM"))
    }

    @Test fun display_twoScreensAreListedSeparately() {
        val thor = portal.copy(
            displays = listOf(
                DisplayRaw(true, 1080, 1920, listOf(60f, 120f), listOf(2), "QCM"),
                DisplayRaw(false, 1080, 1240, listOf(120f, 60f), emptyList(), null),
            ),
        )
        val labels = DeviceSpecs.report(thor).sections.first { it.name == "Display" }.rows.map { it.label }
        assertEquals(
            listOf("Main resolution", "Main refresh modes", "Main HDR", "Main panel maker", "Second resolution", "Second refresh modes", "Second HDR"),
            labels,
        )
    }

    /** The Odin 3 (2026-11-28): the panel names its kind and its chip, not who made its glass. */
    @Test fun display_panelNameGivesItsKindAndChip() {
        fun rows(name: String?) = DeviceSpecs.report(
            portal.copy(displays = listOf(DisplayRaw(true, 1080, 1920, listOf(120f, 60f), listOf(2, 3), "QCM", name))),
        ).sections.first { it.name == "Display" }.rows.associate { it.label to it }

        val odin = rows("icna3520 amoled panel with DSC")
        assertEquals("AMOLED", odin["Panel type"]?.value)
        assertEquals("Chipone ICNA3520", odin["Panel chip"]?.value)
        assertTrue(odin["Panel chip"]!!.source.contains("icna3520 amoled panel with DSC"))
        assertTrue(odin["Panel chip"]!!.note.contains("doesn't report who made its glass"))
        assertFalse("no empty maker row once the panel says something", odin.containsKey("Panel maker"))

        val csot = rows("nt37801 amoled cmd mode dsi csot panel with DSC")
        assertEquals("TCL CSOT", csot["Panel maker"]?.value)
        assertEquals("Novatek NT37801", csot["Panel chip"]?.value)
        assertFalse(csot["Panel chip"]!!.note.contains("glass"))

        val nova = rows("il97680a amoled panel without DSC")["Panel chip"]!!
        assertEquals("IL97680A", nova.value)
        assertFalse("no maker shown, so no word about one", nova.note.contains("who makes"))

        assertNull(rows(null)["Panel maker"]!!.value)
    }

    @Test fun ports_softwareAndCounts() {
        assertEquals("SuperSpeed+, 10 Gbps", DeviceSpecs.usbSpeed("super-speed-plus"))
        assertNull(DeviceSpecs.usbSpeed("UNKNOWN"))
        assertEquals("6.6.87", DeviceSpecs.kernelVersion("6.6.87-android15-8-maybe-dirty-4k"))
        val r = DeviceSpecs.report(portal)
        assertEquals(1, r.totalRows - r.totalRead) // the panel maker
    }

    @Test fun unreadableDevice_showsDashesNotGuesses() {
        val r = DeviceSpecs.report(Fixed(model = "Mystery"))
        assertNull(r.summary)
        assertNull(r.battery)
        assertNull(r.storage)
        assertEquals(0, r.totalRead)
    }

    /** The Display card's line and the spec sheet name the same maker (Portal, 2026-11-29: the card said "isn't shown"). */
    @Test fun displayCard_namesThePanelMakerTheSpecSheetNames() {
        val raw = DisplayRaw(true, 1080, 1920, listOf(120f, 60f), listOf(2, 3), "QCM")
        fun note(d: DisplayRaw?) = DeviceSpecs.panelMakerNote(d)
        fun sheet(d: DisplayRaw) = DeviceSpecs.report(portal.copy(displays = listOf(d))).sections
            .first { it.name == "Display" }.rows.firstOrNull { it.label == "Panel maker" }?.value
        val visionox = raw.copy(panelName = "vtdr6130 amoled cmd mode dsi visionox 1080p panel with DSC")
        assertEquals("Visionox", sheet(visionox))
        assertEquals("Panel by Visionox.", note(visionox))
        // The Odin 3's panel gives its type and chip, not who made its glass.
        val odin = raw.copy(panelName = "icna3520 amoled panel with DSC")
        assertNull(sheet(odin))
        assertEquals("The panel doesn't report who made its glass.", note(odin))
        // No name of its own: the 3-letter maker ID, when it is a real one.
        assertEquals("Panel by BOE.", note(raw.copy(pnpId = "BOE")))
        assertEquals("The panel reports a placeholder maker ID, so its maker isn't shown.", note(raw))
        assertEquals("The panel doesn't report its maker.", note(raw.copy(pnpId = null)))
        assertEquals("The panel doesn't report its maker.", note(null))
    }

    @Test fun charger_wattsTypeAndUnplugged() {
        val c = DeviceSpecs.charger(Live(plugged = true, usbVoltageUv = 9_000_000, usbCurrentUa = 2_000_000, usbType = "SDP DCP [PD] PD_PPS"))!!
        assertEquals(18f, c.watts!!, 0.01f)
        assertEquals("USB PD", c.type)
        assertNull(DeviceSpecs.charger(Live(plugged = true, usbVoltageUv = 79_000, usbCurrentUa = 0))!!.watts)
        // The Portal on its charger, 2026-11-27: measured 8.624 V × 2.94 A in, contract 9 V × 3 A.
        val portal = DeviceSpecs.charger(
            Live(
                plugged = true, usbVoltageUv = 8_624_000, usbCurrentUa = 2_940_000,
                usbType = "Unknown SDP DCP CDP ACA C [PD] PD_DRP PD_PPS BrickID", contractUv = 9_000_000, contractUa = 3_000_000,
            ),
        )!!
        assertEquals(25.35f, portal.watts!!, 0.01f)
        assertEquals(27f, portal.contractWatts!!, 0.001f)
        assertEquals("USB PD", portal.type)
        assertNull(DeviceSpecs.charger(Live(plugged = true, contractUv = 9_000_000))!!.contractWatts)
        assertFalse(DeviceSpecs.charger(Live(plugged = false))!!.plugged)
        assertNull(DeviceSpecs.charger(Live()))
        assertNull(DeviceSpecs.usbType("[Unknown] SDP DCP"))
        assertEquals(46, DeviceSpecs.fanPercent(23_000, 50_000))
        assertEquals(100, DeviceSpecs.fanPercent(255, 255))
        assertNull(DeviceSpecs.fanPercent(10, 0))
    }
}
