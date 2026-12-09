package com.kei.pulse.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.view.Display
import com.kei.pulse.model.DeviceBatch
import com.kei.pulse.model.DeviceBatch.Entry
import com.kei.pulse.model.DeviceProfiles
import com.kei.pulse.model.DeviceSpecs
import com.kei.pulse.model.FanHardware
import com.kei.pulse.model.PanelId
import com.kei.pulse.root.RootSupport
import java.io.File

/**
 * Reads the Device page's values on THIS unit. Public Android APIs and the nodes an app may read come first; the
 * rest (battery gauge, storage chip, GPU, USB port, fan) go through ONE root call per read ([DeviceBatch]), the
 * same root path every other PULSE read uses (PServer on AYN / Retroid, xsu on AYANEO). Nothing is written.
 * Blocking: call off the main thread. A value that can't be read stays null and the page says "not reported".
 */
object DeviceInfoReader {
    private const val FIXED_SCRIPT = "device-info.sh"
    private const val PANEL_SCRIPT = "device-panels.sh"

    /** The display driver's panel names, one file per panel it knows. */
    private const val PANEL_NAMES = "/proc/device-tree/soc/*mdss_mdp*/qcom,mdss_dsi_*/qcom,mdss-dsi-panel-name"
    private const val LIVE_SCRIPT = "device-live.sh"

    private const val DDR = "/sys/devices/system/cpu/bus_dcvs/DDR"
    private const val SOC0 = "/sys/devices/soc0"
    private const val UFS = "/sys/devices/platform/soc/*.ufshc"
    private const val BAT = "/sys/class/power_supply/battery"
    private const val USB = "/sys/class/power_supply/usb"
    private const val UCSI = "/sys/class/power_supply/ucsi-source-psy-*"

    private val FIXED = listOf(
        Entry.File("$SOC0/sku"), Entry.File("$SOC0/revision"), Entry.Prop("ro.vendor.qti.soc_name"),
        Entry.File("/sys/class/kgsl/kgsl-3d0/gpu_model"), Entry.File("/sys/class/kgsl/kgsl-3d0/max_clock_mhz"),
        Entry.File("/sys/block/sda/device/vendor"), Entry.File("/sys/block/sda/device/model"),
        Entry.File("/sys/block/sda/device/rev"), Entry.File("/sys/block/sda/size"),
        Entry.File("$UFS/device_descriptor/specification_version"),
        Entry.File("$UFS/health_descriptor/life_time_estimation_a"),
        Entry.File("$UFS/health_descriptor/life_time_estimation_b"),
        Entry.File("$UFS/health_descriptor/eol_info"),
        Entry.File("$BAT/charge_full_design"), Entry.File("$BAT/charge_full"), Entry.File("$BAT/cycle_count"),
        Entry.File("$BAT/voltage_max"),
        Entry.File("/sys/class/udc/*/maximum_speed"),
        Entry.Prop("persist.vendor.qcom.bluetooth.soc"), Entry.Prop("vendor.wlan.driver.version"),
        Entry.Hex("/sys/class/drm/card*-DSI-1/edid"), Entry.Hex("/sys/class/drm/card*-DSI-2/edid"),
    )

    /** The once-per-visit values. */
    fun readFixed(context: Context): DeviceSpecs.Fixed {
        val writtenPath = dataWrittenPath()
        val root = rootBatch(context, FIXED_SCRIPT, FIXED + listOfNotNull(writtenPath?.let { Entry.File(it) }))
        fun r(i: Int): String? = root?.getOrNull(i)
        val battery = batteryIntent(context)
        return DeviceSpecs.Fixed(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            socModel = Build.SOC_MODEL,
            socSku = appRead("$SOC0/sku") ?: r(0),
            socRevision = appRead("$SOC0/revision") ?: r(1),
            socCodename = r(2),
            clusters = clusters(),
            gpuModel = r(3),
            gpuMaxMhz = r(4),
            memTotalBytes = runCatching {
                val mi = ActivityManager.MemoryInfo()
                context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(mi)
                mi.totalMem.takeIf { it > 0 }
            }.getOrNull(),
            ddrMaxKhz = appRead("$DDR/hw_max_freq")?.toLongOrNull(),
            storageVendor = r(5),
            storageModel = r(6),
            storageRev = r(7),
            storageSectors = r(8)?.toLongOrNull(),
            ufsSpec = r(9),
            ufsLifeA = r(10),
            ufsLifeB = r(11),
            ufsEol = r(12),
            dataWrittenKb = writtenPath?.let { appRead(it) ?: r(FIXED.size) }?.toLongOrNull(),
            displays = displays(context, panelNames(context, listOf(r(20), r(21)))),
            batteryDesignUah = r(13)?.toLongOrNull(),
            batteryFullUah = r(14)?.toLongOrNull(),
            batteryCycles = r(15)?.toIntOrNull() ?: battery?.let { cycleCount(it) },
            batteryTech = battery?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
            batteryVmaxUv = r(16)?.toLongOrNull(),
            usbMaxSpeed = r(17),
            btChip = r(18),
            wifiDriver = r(19),
            firmware = Build.DISPLAY,
            buildTimeMs = Build.TIME,
            android = Build.VERSION.RELEASE,
            securityPatch = Build.VERSION.SECURITY_PATCH,
            kernel = System.getProperty("os.version"),
        )
    }

    /** The once-a-second values. [cpuTempC] / [gpuTempC] come from PULSE's own telemetry poll. */
    fun readLive(context: Context, displayCount: Int, cpuTempC: Int?, gpuTempC: Int?): DeviceSpecs.Live {
        val fan = FanHardware.current
        val entries = buildList {
            add(Entry.File(fan.dutyPath))
            add(Entry.File(fan.periodPath ?: fan.dutyPath))
            add(Entry.File(fan.speedPath))
            add(Entry.File("$USB/voltage_now"))
            add(Entry.File("$USB/current_now"))
            add(Entry.File("$USB/usb_type"))
            // The USB-C controller's view of the charger: the voltage and current it agreed to (PD contract).
            add(Entry.File("$UCSI/voltage_now"))
            add(Entry.File("$UCSI/current_now"))
        }
        val root = rootBatch(context, LIVE_SCRIPT, entries)
        fun r(i: Int): String? = root?.getOrNull(i)
        val battery = batteryIntent(context)
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)?.takeIf { it >= 0 }?.let { it != 0 }
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val fanPeriod = if (fan.periodPath != null) r(1)?.toLongOrNull() else fan.fixedPeriod.toLong()
        return DeviceSpecs.Live(
            refreshHz = liveRefresh(context, displayCount),
            ddrCurKhz = appRead("$DDR/cur_freq")?.toLongOrNull(),
            fanDuty = fanPeriod?.let { period -> r(0)?.toLongOrNull()?.let { fan.normalizedDuty(it, period) } },
            fanPeriod = fanPeriod,
            // AYN's tach reads 0 most of the time (unreliable); only a fan without vendor modes (AYANEO) has a real one.
            fanRpm = if (!fan.hasVendorModes) r(2)?.toIntOrNull() else null,
            plugged = plugged,
            full = status == BatteryManager.BATTERY_STATUS_FULL,
            usbVoltageUv = r(3)?.toLongOrNull(),
            usbCurrentUa = r(4)?.toLongOrNull(),
            usbType = r(5),
            contractUv = r(6)?.toLongOrNull()?.takeIf { plugged == true },
            contractUa = r(7)?.toLongOrNull()?.takeIf { plugged == true },
            batteryTempC = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?.takeIf { it != Int.MIN_VALUE }?.let { it / 10f },
            cpuTempC = cpuTempC,
            gpuTempC = gpuTempC,
        )
    }

    private fun rootBatch(context: Context, name: String, entries: List<Entry>): List<String?>? {
        val script = DeviceBatch.script(entries) ?: return null
        val reply = RootSupport.runGeneratedScriptResult(context, name, script).getOrNull()
        val values = DeviceBatch.parse(reply, entries.size)
        if (values == null) PulseLog.w("PulseDevice", "device read $name failed (reply ${reply?.length ?: -1} chars)")
        return values
    }

    /**
     * The data partition's f2fs "lifetime kilobytes written" node: `/data`'s block device from the mount table
     * ("/dev/block/dm-54" → `/sys/fs/f2fs/dm-54/lifetime_write_kbytes`). Null when /data isn't f2fs.
     */
    private fun dataWrittenPath(): String? = runCatching {
        File("/proc/self/mounts").readLines()
            .map { it.split(' ') }
            .firstOrNull { it.size >= 3 && it[1] == "/data" && it[2] == "f2fs" }
            ?.get(0)?.substringAfterLast('/')
            ?.takeIf { Regex("^[A-Za-z0-9_.-]+$").matches(it) }
            ?.let { "/sys/fs/f2fs/$it/lifetime_write_kbytes" }
    }.getOrNull()

    private fun appRead(path: String): String? =
        runCatching { File(path).readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** The CPU clusters from cpufreq (readable by apps): cores per policy and each policy's top clock. */
    private fun clusters(): List<DeviceSpecs.Cluster> =
        runCatching {
            File("/sys/devices/system/cpu/cpufreq").listFiles { f -> f.name.startsWith("policy") }.orEmpty()
                .mapNotNull { dir ->
                    val cores = appRead("${dir.path}/related_cpus")?.split(Regex("\\s+"))?.count { it.isNotEmpty() } ?: return@mapNotNull null
                    val max = appRead("${dir.path}/cpuinfo_max_freq")?.toLongOrNull() ?: return@mapNotNull null
                    DeviceSpecs.Cluster(cores, max)
                }
        }.getOrDefault(emptyList())

    /** The main screen, plus the second built-in screen on a dual-screen device (the Thor). */
    private fun screens(context: Context): List<Display> {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return emptyList()
        val main = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return emptyList()
        if (!DeviceProfiles.hasDualInternalDisplays(Build.MODEL)) return listOf(main)
        val second = dm.displays.filter { it.displayId != Display.DEFAULT_DISPLAY }
            .sortedByDescending { it.name == "Screen-2" }
            .firstOrNull()
        return listOfNotNull(main, second)
    }

    /**
     * Each built-in screen's EDID with its name completed: the EDID cuts it at 13 characters, and the display driver's
     * own list of panels has it in full ([PanelId.fullName]).
     */
    private fun panelNames(context: Context, edidHex: List<String?>): List<PanelId.Edid> {
        val edids = edidHex.mapNotNull { PanelId.edid(it) }
        val named = edids.filter { it.name != null }
        if (named.isEmpty()) return edids
        val entries = named.map { Entry.Match(PANEL_NAMES, it.name!!) } +
            listOf("primary", "secondary").map { Entry.Hex("/proc/device-tree/soc/qcom,dsi-display-$it/qcom,dsi-default-panel") }
        val read = if (entries.all(DeviceBatch::isSafe)) rootBatch(context, PANEL_SCRIPT, entries) else null
        val defaults = read?.takeLast(2).orEmpty()
        return edids.map { e ->
            val short = e.name ?: return@map e
            e.copy(name = PanelId.fullName(short, read?.getOrNull(named.indexOf(e)), defaults))
        }
    }

    private fun displays(context: Context, panels: List<PanelId.Edid>): List<DeviceSpecs.DisplayRaw> = runCatching {
        screens(context).mapIndexed { i, d ->
            val mode = d.mode
            @Suppress("DEPRECATION")
            DeviceSpecs.DisplayRaw(
                main = i == 0,
                widthPx = mode.physicalWidth,
                heightPx = mode.physicalHeight,
                modesHz = d.supportedModes
                    .filter { it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }
                    .map { it.refreshRate },
                hdrTypes = d.hdrCapabilities?.supportedHdrTypes?.toList().orEmpty(),
                pnpId = d.deviceProductInfo?.manufacturerPnpId,
                panelName = PanelId.forScreen(panels, mode.physicalWidth, mode.physicalHeight)?.name,
            )
        }
    }.getOrDefault(emptyList())

    private fun liveRefresh(context: Context, count: Int): List<Float?> = runCatching {
        val s = screens(context)
        List(count) { i -> s.getOrNull(i)?.refreshRate }
    }.getOrDefault(emptyList())

    private fun batteryIntent(context: Context): Intent? =
        runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()

    private fun cycleCount(intent: Intent): Int? =
        if (Build.VERSION.SDK_INT >= 34) {
            intent.getIntExtra("android.os.extra.CYCLE_COUNT", -1).takeIf { it >= 0 }
        } else {
            null
        }
}
