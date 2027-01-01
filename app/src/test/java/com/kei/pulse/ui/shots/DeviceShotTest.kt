package com.kei.pulse.ui.shots

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.DeviceSpecs
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.ui.shots.ShotSupport.shoot
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.v2.AdaptiveUiScale
import com.kei.pulse.ui.v2.DevicePage
import com.kei.pulse.ui.v2.DevicePageState
import com.kei.pulse.ui.v2.NavDest
import com.kei.pulse.ui.v2.PulsePages
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Device page (Under the Hood + the spec sheet) and the four-item rail, at the Portal's real size — run with
 * -Ppulse.shots=1. The readings are the Portal's own (adb, 2026-11-27).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = ShotScreens.DEVICE_QUALIFIERS)
class DeviceShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun gate() = ShotSupport.requireShots()

    private val portal = DeviceSpecs.Fixed(
        manufacturer = "ayn", model = "Odin3 Portal", socModel = "CQ8725S",
        socSku = "CQ8725S-3-AA", socRevision = "2.0", socCodename = "sun",
        clusters = listOf(DeviceSpecs.Cluster(6, 3_532_800), DeviceSpecs.Cluster(2, 4_320_000)),
        gpuModel = "Adreno830", gpuMaxMhz = "1100",
        memTotalBytes = 11_418_300L * 1024, ddrMaxKhz = 4_761_000,
        storageVendor = "SKhynix ", storageModel = "HN8T174EJKX075  ", storageRev = "X101", storageSectors = 474_349_568,
        ufsSpec = "0x0400", ufsLifeA = "0x01", ufsLifeB = "0x01", ufsEol = "0x01", ufsMade = "0x1224",
        displays = listOf(DeviceSpecs.DisplayRaw(true, 1080, 1920, listOf(120f, 60f), listOf(2, 3), "QCM")),
        batteryDesignUah = 9_281_000, batteryFullUah = 10_546_000, batteryCycles = 8,
        batteryTech = "Li-ion", batteryVmaxUv = 4_500_000,
        usbMaxSpeed = "super-speed-plus", btChip = "ganges", wifiDriver = "5.2.1.123",
        firmware = "Odin3Portal_V1.0.0.245_20261029_191107_user", buildTimeMs = 1_761_735_067_000, android = "15",
        securityPatch = "2025-06-05", kernel = "6.6.87-android15-8-maybe-dirty-4k",
    )

    private val idle = DeviceSpecs.Live(
        refreshHz = listOf(120f), ddrCurKhz = 2_092_000, fanDuty = 23_000, fanPeriod = 50_000,
        plugged = false, batteryTempC = 22.0f, cpuTempC = 47, gpuTempC = 44,
    )

    @Composable
    private fun Device(settings: AppSettings, fixed: DeviceSpecs.Fixed, live: DeviceSpecs.Live, state: DevicePageState) {
        PulseTheme(settings = settings) {
            AdaptiveUiScale {
                Surface {
                    PulsePages(
                        selected = NavDest.DEVICE,
                        onNavigate = {},
                        linked = true,
                        railFooter = { com.kei.pulse.ui.v2.RailBattery(78, 130, false) },
                        tune = {},
                        games = {},
                        settings = {},
                        device = { DevicePage(state, readFixed = { fixed }, readLive = { live }) },
                        badges = setOf(NavDest.DEVICE),
                    )
                }
            }
        }
    }

    private fun render(
        name: String,
        theme: PulseThemeId,
        fixed: DeviceSpecs.Fixed = portal,
        live: DeviceSpecs.Live = idle,
        sheet: Boolean = false,
        section: Int = 0,
    ) {
        rule.mainClock.autoAdvance = false
        val state = DevicePageState()
        if (sheet) state.openSheet()
        state.section = section
        rule.setContent { Device(AppSettings(themeId = theme), fixed, live, state) }
        repeat(3) { rule.mainClock.advanceTimeBy(1_000) }
        rule.shoot(name)
    }

    @Test fun hoodAdAstra() = render("device_hood_adastra", PulseThemeId.ADASTRA)
    @Test fun hoodEclipse() = render("device_hood_eclipse", PulseThemeId.ECLIPSE)
    @Test fun sheetEclipse() = render("device_sheet_eclipse", PulseThemeId.ECLIPSE, sheet = true, section = 1)
    @Test fun hoodSignal() = render("device_hood_signal", PulseThemeId.SIGNAL)
    @Test fun hoodCrimson() = render("device_hood_crimson", PulseThemeId.CRIMSON)
    @Test fun hoodCyberpunk() = render("device_hood_cyberpunk", PulseThemeId.CYBERPUNK)
    @Test fun hoodRonin() = render("device_hood_ronin", PulseThemeId.RONIN)

    @Test fun sheetAdAstra() = render("device_sheet_adastra", PulseThemeId.ADASTRA, sheet = true, section = 1)
    @Test fun sheetSignal() = render("device_sheet_signal", PulseThemeId.SIGNAL, sheet = true, section = 6)
    @Test fun sheetRoninDisplay() = render("device_sheet_ronin", PulseThemeId.RONIN, sheet = true, section = 3)

    /** A worn battery and well-used storage, charging over USB PD: amber health, the hatched worn share, watts in. */
    @Test fun hoodWornCharging() = render(
        "device_hood_worn_charging",
        PulseThemeId.SIGNAL,
        fixed = portal.copy(batteryFullUah = 7_900_000, batteryCycles = 412, ufsLifeA = "0x06"),
        live = idle.copy(plugged = true, usbVoltageUv = 9_000_000, usbCurrentUa = 2_950_000, usbType = "SDP DCP [PD] PD_PPS", fanDuty = 0),
    )

    /** The Thor: two screens. */
    @Test fun hoodThor() = render(
        "device_hood_thor",
        PulseThemeId.CYBERPUNK,
        fixed = portal.copy(
            manufacturer = "AYN", model = "AYN Thor", socModel = "QCS8550",
            displays = listOf(
                DeviceSpecs.DisplayRaw(true, 1080, 1920, listOf(60f, 120f), listOf(2, 3), "QCM"),
                DeviceSpecs.DisplayRaw(false, 1080, 1240, listOf(120f, 60f), emptyList(), null),
            ),
            batteryFullUah = 6_050_000, batteryDesignUah = 6_000_000,
        ),
        live = idle.copy(refreshHz = listOf(120f, 60f)),
    )

    /** The Odin 3's storage (2026-12-26): both wear counters, the warning, and a chip made in October 2023. */
    @Test fun sheetStorage() = render(
        "device_sheet_storage",
        PulseThemeId.ECLIPSE,
        fixed = portal.copy(
            model = "Odin3", storageVendor = "KIOXIA  ", storageModel = "THGJFJT2T85BAT0C", storageRev = "0300",
            storageSectors = 974_192_640, ufsMade = "0x1023",
        ),
        sheet = true,
        section = 2,
    )

    /** The status bar takes ~24 dp on the Portal: the rail must still fit its four items without cutting anything. */
    @Test @Config(qualifiers = "w832dp-h444dp-land-xhdpi")
    fun railShortScreen() = render("device_rail_444", PulseThemeId.ADASTRA)

    /** The Portal with BOTH the status bar and the gesture bar showing (~420 dp): the whole page must still fit. */
    @Test @Config(qualifiers = "w832dp-h420dp-land-xhdpi")
    fun portalBothBars() = render("device_hood_420", PulseThemeId.ADASTRA)

    /** The AYANEO: four refresh modes and a fan with a working RPM sensor. */
    @Test @Config(qualifiers = "w832dp-h444dp-land-xhdpi")
    fun hoodAyaneo() = render(
        "device_hood_ayaneo",
        PulseThemeId.ADASTRA,
        fixed = portal.copy(
            manufacturer = "AYANEO", model = "Pocket FIT Elite", socModel = "SM8750P", memTotalBytes = 15_400_000L * 1024,
            storageSectors = 974_192_640, batteryDesignUah = 8_400_000, batteryFullUah = 9_664_000, batteryCycles = 4,
            displays = listOf(DeviceSpecs.DisplayRaw(true, 1080, 1920, listOf(144f, 120f, 90f, 60f), listOf(2, 3), "QCM")),
        ),
        live = idle.copy(refreshHz = listOf(144f), fanDuty = 56, fanPeriod = 255, fanRpm = 2255),
    )

    /** A much shorter window (split screen): the rail scrolls rather than clip. */
    @Test @Config(qualifiers = "w832dp-h360dp-land-xhdpi")
    fun railVeryShort() = render("device_rail_360", PulseThemeId.SIGNAL)

    /** A narrow window: the tiles stack. */
    @Test @Config(qualifiers = "w520dp-h900dp-port-xhdpi")
    fun hoodNarrow() = render("device_hood_narrow", PulseThemeId.ADASTRA)
}
