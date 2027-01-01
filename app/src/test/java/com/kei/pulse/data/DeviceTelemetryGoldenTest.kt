package com.kei.pulse.data

import com.kei.pulse.model.TimeLeftDisplay
import com.kei.pulse.overlay.TimeLeftTracker
import com.kei.pulse.root.FakeHandheldTransport
import com.kei.pulse.root.FakeHandheldTransport.Mode
import com.kei.pulse.root.HostShell
import com.kei.pulse.root.RootSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The battery chip's raw files in, the hours on screen out, through PULSE's real read path: root channel, telemetry script,
 * watts, battery size, time left. A unit slip anywhere (mA for uA, a stray / 10, minutes for hours) shows up here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceTelemetryGoldenTest {
    @get:Rule val tmp = TemporaryFolder()

    @Before fun needsAShell() = assumeTrue("no POSIX shell on this PC", HostShell.path != null)

    private fun handheld(mode: Mode, vararg battery: Pair<String, String>, settings: Map<String, String> = emptyMap()) =
        FakeHandheldTransport(
            mode,
            tmp.newFolder(),
            battery.associate { (k, v) -> "/sys/class/power_supply/battery/$k" to v } +
                mapOf("/sys/class/thermal/thermal_zone0/type" to "cpu-0-0", "/sys/class/thermal/thermal_zone1/type" to "gpuss-0"),
            settings,
        )

    private class Reading(val capWh: Float?, val snap: TelemetrySnapshot, val shownMinutes: Int?, val trackerW: Float?)

    private fun read(device: FakeHandheldTransport): Reading = RootSupport.withTransportForTest(device) {
        val snap = TelemetryReader(scriptDir = tmp.newFolder()).read(emptyList())
        assertTrue("telemetry came from the one-call script", device.commands.any { it.endsWith(TelemetryBatch.SCRIPT_NAME) })
        val capWh = BatteryReader.capacityWh()
        val tracker = TimeLeftTracker()
        repeat(TimeLeftDisplay.MIN_SAMPLES) {
            tracker.update(snap.batteryDrawW, snap.isDischarging, dtSec = 1.5f, capacityWh = capWh, percent = snap.batteryPercent)
        }
        Reading(capWh, snap, tracker.shown, BatteryReader.drawSnapshot().first)
    }

    private val droidDeckIdle = arrayOf("status" to "Discharging", "current_now" to "-480000", "voltage_now" to "4180000")

    private fun assertHours(range: ClosedFloatingPointRange<Double>, r: Reading) {
        assertEquals(2.006f, r.snap.batteryDrawW!!, 0.01f)
        assertEquals("the per-game tracker reads the same watts", r.snap.batteryDrawW!!, r.trackerW!!, 0f)
        assertTrue("${r.shownMinutes} min, ${r.capWh} Wh", r.shownMinutes!! / 60.0 in range)
    }

    @Test fun `Odin 3 Portal idling in DroidDeck reads about 17 hours, never 2`() {
        val r = read(handheld(Mode.PSERVER, "charge_full" to "10546000", "capacity" to "85", *droidDeckIdle))
        assertEquals(40.60f, r.capWh!!, 0.05f)
        assertHours(15.0..19.0, r)
    }

    @Test fun `Odin 3 Portal with the rating its chip really reports`() {
        // Its chip claims 11,142 mAh of a 9,281 mAh battery (2026-12-22).
        val r = read(
            handheld(Mode.PSERVER, "charge_full" to "11142000", "charge_full_design" to "9281000", "capacity" to "85", *droidDeckIdle),
        )
        assertEquals(35.73f, r.capWh!!, 0.05f)
        assertHours(15.0..16.0, r)
    }

    @Test fun `AYANEO idling in DroidDeck reads 14 to 16 hours, from either battery file`() {
        assertHours(14.0..16.0, read(handheld(Mode.XSU, "energy_full" to "32340000", "capacity" to "90", *droidDeckIdle)))
        assertHours(14.0..16.0, read(handheld(Mode.XSU, "charge_full" to "8600000", "capacity" to "90", *droidDeckIdle)))
        // Its chip claims 9,681 mAh of an 8,400 mAh battery, which its own current sensor contradicts (2026-12-22).
        val r = read(handheld(Mode.XSU, "charge_full" to "9681000", "charge_full_design" to "8400000", "capacity" to "90", *droidDeckIdle))
        assertEquals(32.34f, r.capWh!!, 0.05f)
        assertHours(14.0..16.0, r)
    }

    @Test fun `a heavy game really is about 2 hours`() {
        val r = read(
            handheld(Mode.PSERVER, "charge_full" to "10546000", "capacity" to "85", "status" to "Discharging",
                "current_now" to "-4500000", "voltage_now" to "4100000"),
        )
        assertEquals(18.45f, r.snap.batteryDrawW!!, 0.01f)
        assertTrue("${r.shownMinutes}", r.shownMinutes!! in 105..120)
    }

    @Test fun `plugged in shows no time left`() {
        val r = read(handheld(Mode.PSERVER, "charge_full" to "10546000", "capacity" to "85", "status" to "Charging",
            "current_now" to "3000000", "voltage_now" to "4300000"))
        assertFalse(r.snap.isDischarging)
        assertNull(r.shownMinutes)
    }

    @Test fun `the render scale change counts as done though it prints nothing, on both root channels`() {
        for (mode in Mode.entries) RootSupport.withTransportForTest(handheld(mode)) {
            val display = DisplayController()
            assertTrue("$mode", display.applyScale(DisplayController.DisplaySpec(1080, 1920, 369), 75))
            assertTrue("$mode", display.reset())
        }
    }

    @Test fun `a refresh rate that was never set is recognised on both root channels`() {
        for (mode in Mode.entries) {
            RootSupport.withTransportForTest(handheld(mode)) { assertTrue("$mode", RefreshRateController().peakSettingUnset()) }
            RootSupport.withTransportForTest(handheld(mode, settings = mapOf("peak_refresh_rate" to "120.0"))) {
                assertFalse("$mode", RefreshRateController().peakSettingUnset())
            }
        }
    }
}
