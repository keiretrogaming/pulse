package com.kei.pulse.model

import java.util.Locale

/**
 * The Device page ("Under the Hood" + the spec sheet): turns what THIS unit reports about itself into the page's
 * readings. Pure, so every rule is unit-tested.
 *
 * The rule the page lives by: a value is shown only when a source on this device proves it. No per-device spec
 * tables (a table is how a 90 Hz mode no panel has once reached the app). A reading that can't be proven shows as
 * "not reported", with where PULSE looked. Serial numbers and other IDs are never read.
 */
object DeviceSpecs {

    // ── Raw readings ───────────────────────────────────────────────────────────────────────────────────────────

    /** One screen as the Android display API describes it. */
    data class DisplayRaw(
        /** True for the main screen; the Thor's second screen is false. */
        val main: Boolean,
        val widthPx: Int,
        val heightPx: Int,
        /** Every refresh rate the panel offers at its current resolution. */
        val modesHz: List<Float>,
        /** Android's HDR type ids (Display.HdrCapabilities). */
        val hdrTypes: List<Int>,
        /** The panel's 3-letter maker ID (DeviceProductInfo), or null. */
        val pnpId: String?,
        /** The panel's own name (its EDID, completed from the display driver's list), or null. See [PanelId]. */
        val panelName: String? = null,
    )

    /** One CPU cluster: how many cores and its top clock in kHz. */
    data class Cluster(val cores: Int, val maxKhz: Long)

    /** Everything the page reads once when it opens. Any field may be null (not readable on this device). */
    data class Fixed(
        val manufacturer: String? = null,
        val model: String? = null,
        val socModel: String? = null,
        val socSku: String? = null,
        val socRevision: String? = null,
        val socCodename: String? = null,
        val clusters: List<Cluster> = emptyList(),
        val gpuModel: String? = null,
        val gpuMaxMhz: String? = null,
        val memTotalBytes: Long? = null,
        val ddrMaxKhz: Long? = null,
        val storageVendor: String? = null,
        val storageModel: String? = null,
        val storageRev: String? = null,
        val storageSectors: Long? = null,
        val ufsSpec: String? = null,
        val ufsLifeA: String? = null,
        val ufsLifeB: String? = null,
        val ufsEol: String? = null,
        /** The month the chip itself was made, "0x1023" = October 2023. See [ufsMade]. */
        val ufsMade: String? = null,
        val displays: List<DisplayRaw> = emptyList(),
        val batteryDesignUah: Long? = null,
        val batteryFullUah: Long? = null,
        val batteryCycles: Int? = null,
        val batteryTech: String? = null,
        val batteryVmaxUv: Long? = null,
        val usbMaxSpeed: String? = null,
        val btChip: String? = null,
        val wifiDriver: String? = null,
        val firmware: String? = null,
        val buildTimeMs: Long? = null,
        val android: String? = null,
        val securityPatch: String? = null,
        val kernel: String? = null,
    )

    /** What changes while the page is open (read every second). */
    data class Live(
        /** The refresh rate each screen runs right now, in [Fixed.displays] order. */
        val refreshHz: List<Float?> = emptyList(),
        val ddrCurKhz: Long? = null,
        val fanDuty: Long? = null,
        val fanPeriod: Long? = null,
        /** A real RPM reading, only on fans whose sensor works (AYANEO); null elsewhere. */
        val fanRpm: Int? = null,
        val plugged: Boolean? = null,
        val full: Boolean = false,
        val usbVoltageUv: Long? = null,
        val usbCurrentUa: Long? = null,
        /** `power_supply/usb/usb_type`: the active type is the one in brackets ("SDP [PD] DCP"). */
        val usbType: String? = null,
        /** The USB-C controller's agreed contract with the charger (UCSI source: 9 V at up to 3 A). */
        val contractUv: Long? = null,
        val contractUa: Long? = null,
        val batteryTempC: Float? = null,
        val cpuTempC: Int? = null,
        val gpuTempC: Int? = null,
    )

    // ── The page's model ───────────────────────────────────────────────────────────────────────────────────────

    enum class Health { GOOD, FAIR, POOR }

    /** One spec-sheet row: [value] null = not reported. [source] is where PULSE read it (or looked). */
    data class Row(val label: String, val value: String?, val source: String, val note: String)

    data class Section(val name: String, val rows: List<Row>) {
        val read: Int get() = rows.count { it.value != null }
    }

    data class Battery(
        val percent: Float,
        val health: Health,
        val fullMah: Int,
        val designMah: Int,
        val cycles: Int?,
    ) {
        /** Holds more than the design figure (common on newer cells; shown as read, never capped). */
        val aboveDesign: Boolean get() = percent > 100f
        val wornMah: Int get() = (designMah - fullMah).coerceAtLeast(0)
    }

    data class StorageWear(
        /** The UFS life estimate step, 1..11 (1 = 0–10 % used, 11 = past its rated life). */
        val step: Int,
        val health: Health,
        /** A plain word for the step ("Nearly new"): the chip only reports 10 % steps, so a word reads truer than a range. */
        val word: String,
        /** "Under 10 % of rated life used", "30–40 % of rated life used", "Past its rated life". */
        val used: String,
    ) {
        /** Lit segments of a 10-step meter. */
        val litSteps: Int get() = step.coerceIn(1, 10)

        /** The step beside the meter: "under 10 %", "30–40 %", "past rated life". */
        val meterLabel: String get() = when (step) {
            1 -> "under 10 %"
            11 -> "past rated life"
            else -> "${(step - 1) * 10}–${step * 10} %"
        }
    }

    data class Report(
        /** "AYN Odin 3 Portal". */
        val deviceName: String,
        /** "CQ8725S · 12 GB LPDDR5X · 256 GB UFS 4.0"; null when nothing is known. */
        val summary: String?,
        val battery: Battery?,
        val storage: StorageWear?,
        /** "SK hynix UFS 4.0, 256 GB". */
        val storageLine: String?,
        val usbLine: String?,
        val sections: List<Section>,
    ) {
        val totalRows: Int get() = sections.sumOf { it.rows.size }
        val totalRead: Int get() = sections.sumOf { it.read }
    }

    // ── Building it ────────────────────────────────────────────────────────────────────────────────────────────

    fun report(f: Fixed): Report {
        val ram = ramLine(f.memTotalBytes, f.ddrMaxKhz)
        val storageCap = storageCapacity(f.storageSectors)
        val ufs = ufsVersion(f.ufsSpec)
        val summary = listOfNotNull(
            f.socModel?.trim()?.takeIf { it.isNotEmpty() && it != "unknown" },
            ram,
            listOfNotNull(storageCap?.let { "$it GB" }, ufs?.let { "UFS $it" }).joinToString(" ").takeIf { it.isNotEmpty() },
        ).joinToString(" · ").takeIf { it.isNotEmpty() }
        return Report(
            deviceName = deviceName(f.manufacturer, f.model),
            summary = summary,
            battery = battery(f.batteryFullUah, f.batteryDesignUah, f.batteryCycles),
            storage = storageWear(f.ufsLifeA, f.ufsLifeB, f.ufsEol),
            storageLine = listOfNotNull(
                storageMaker(f.storageVendor),
                ufs?.let { "UFS $it" },
            ).joinToString(" ").takeIf { it.isNotEmpty() }
                ?.let { line -> storageCap?.let { "$line, $it GB" } ?: line }
                ?: storageCap?.let { "$it GB" },
            usbLine = usbSpeedShort(f.usbMaxSpeed),
            sections = sections(f),
        )
    }

    private fun sections(f: Fixed): List<Section> = listOf(
        Section(
            "Chip",
            listOf(
                Row("Model", f.socModel?.trim()?.takeIf { it.isNotEmpty() && it != "unknown" }?.let { soc ->
                    DeviceLabel.socName(soc)?.takeIf { it != soc }?.let { "$it ($soc)" } ?: soc
                }, "ro.soc.model", "The chip model the firmware reports."),
                Row(
                    "Variant",
                    variant(f.socSku, f.socRevision),
                    "/sys/devices/soc0/sku, revision",
                    "The chip's exact version and revision. It tells versions apart, not how good this particular chip is.",
                ),
                Row("Codename", clean(f.socCodename), "ro.vendor.qti.soc_name", "Qualcomm's platform codename."),
                Row("CPU", cpuLine(f.clusters), "cpufreq policy*/related_cpus, cpuinfo_max_freq", "Each cluster's core count and top clock, from the kernel."),
                Row("GPU", gpuLine(f.gpuModel, f.gpuMaxMhz), "kgsl-3d0/gpu_model, max_clock_mhz", "The GPU's own name and its top clock."),
            ),
        ),
        Section(
            "Memory",
            listOf(
                Row(
                    "Installed",
                    f.memTotalBytes?.let { bytes ->
                        val usable = gib(bytes)
                        installedGb(bytes)?.let { "$it GB, ${usable} GB usable" } ?: "$usable GB usable"
                    },
                    "/proc/meminfo MemTotal",
                    "Usable is what Android sees after the system reserves its share; installed is the next standard size up.",
                ),
                Row(
                    "Type",
                    memoryType(f.ddrMaxKhz),
                    "bus_dcvs/DDR/hw_max_freq",
                    "Worked out from the top memory speed: past 6,400 MT/s it can only be LPDDR5X. Slower memory isn't named, because the speed alone can't tell the types apart.",
                ),
                Row(
                    "Speed",
                    f.ddrMaxKhz?.takeIf { it > 0 }?.let { "Up to ${group(mtps(it))} MT/s (${group(it / 1000)} MHz)" },
                    "bus_dcvs/DDR/hw_max_freq",
                    "The memory clock's ceiling. Data moves twice per clock.",
                ),
            ),
        ),
        Section(
            "Storage",
            listOf(
                Row(
                    "Chip",
                    listOfNotNull(storageMaker(f.storageVendor), clean(f.storageModel)).joinToString(" ").takeIf { it.isNotEmpty() },
                    "/sys/block/sda/device/vendor, model",
                    "Maker and part number, as the storage chip reports them.",
                ),
                Row(
                    "Made",
                    ufsMade(f.ufsMade),
                    "ufshc device_descriptor/manufacturing_date",
                    "When the chip itself was made, often a while before the device. An old chip that is also well worn in a new device may have been used before.",
                ),
                Row("Standard", ufsVersion(f.ufsSpec)?.let { "UFS $it" }, "ufshc device_descriptor/specification_version", "The UFS version the chip declares."),
                Row(
                    "Capacity",
                    storageCapacity(f.storageSectors)?.let { cap ->
                        "$cap GB (${f.storageSectors?.let { gb(it * 512) }} GB main area)"
                    },
                    "/sys/block/sda/size",
                    "The chip's size class, worked out from its main storage area. The rest holds the system's own partitions.",
                ),
                Row(
                    "Wear, counter A",
                    wearBand(f.ufsLifeA),
                    "ufshc health_descriptor/life_time_estimation_a",
                    "UFS chips count their own wear, only in 10 % steps, on two counters. What each one covers is up to the maker.",
                ),
                Row(
                    "Wear, counter B",
                    wearBand(f.ufsLifeB),
                    "ufshc health_descriptor/life_time_estimation_b",
                    "The second counter. The two don't add up: the more worn one is what counts.",
                ),
                Row(
                    "End-of-life warning",
                    eolWarning(f.ufsEol),
                    "ufshc health_descriptor/eol_info",
                    "Raised by the chip itself when its spare blocks run low.",
                ),
                Row("Firmware", clean(f.storageRev), "/sys/block/sda/device/rev", "The storage chip's own firmware revision."),
            ),
        ),
        Section("Display", displayRows(f.displays)),
        Section(
            "Battery",
            listOf(
                Row("Design capacity", f.batteryDesignUah?.takeIf { it > 0 }?.let { "${group(it / 1000)} mAh" }, "power_supply/battery/charge_full_design", "What the battery's fuel gauge says the cell was built to hold."),
                Row(
                    "Holds now",
                    battery(f.batteryFullUah, f.batteryDesignUah, f.batteryCycles)?.let { "${group(it.fullMah.toLong())} mAh (${pct1(it.percent)} %)" }
                        ?: f.batteryFullUah?.takeIf { it > 0 }?.let { "${group(it / 1000)} mAh" },
                    "power_supply/battery/charge_full",
                    "The fuel gauge's latest estimate of a full charge.",
                ),
                Row("Charge cycles", f.batteryCycles?.takeIf { it >= 0 }?.toString(), "power_supply/battery/cycle_count", "Counted by the battery's fuel gauge."),
                Row(
                    "Chemistry",
                    listOfNotNull(clean(f.batteryTech), f.batteryVmaxUv?.takeIf { it > 0 }?.let { "${volts3(it)} V max" }).joinToString(", ").takeIf { it.isNotEmpty() },
                    "power_supply/battery/technology, voltage_max",
                    "Cell type and its full-charge voltage.",
                ),
            ),
        ),
        Section(
            "Ports and radios",
            listOf(
                Row("USB-C data", usbSpeed(f.usbMaxSpeed), "/sys/class/udc/*/maximum_speed", "The fastest USB mode the port's controller supports."),
                Row("Bluetooth chip", clean(f.btChip)?.let { "Qualcomm, codename $it" }, "persist.vendor.qcom.bluetooth.soc", "The radio chip's codename."),
                Row("Wi-Fi driver", clean(f.wifiDriver), "vendor.wlan.driver.version", "The Wi-Fi driver build."),
            ),
        ),
        Section(
            "Software",
            listOf(
                Row(
                    "Firmware",
                    clean(f.firmware)?.let { fw -> f.buildTimeMs?.takeIf { it > 0 }?.let { "$fw, built ${isoDate(it)}" } ?: fw },
                    "ro.build.display.id",
                    "The maker's firmware build.",
                ),
                Row(
                    "Android",
                    clean(f.android)?.let { a -> clean(f.securityPatch)?.let { "$a, security patch $it" } ?: a },
                    "ro.build.version.release, security_patch",
                    "Android version and security patch level.",
                ),
                Row("Kernel", kernelVersion(f.kernel), "uname -r", "The Linux kernel version."),
            ),
        ),
    )

    private fun displayRows(displays: List<DisplayRaw>): List<Row> {
        if (displays.isEmpty()) {
            return listOf(Row("Resolution", null, "Display API", "Android didn't describe the screen."))
        }
        val two = displays.size > 1
        return displays.flatMap { d ->
            val prefix = if (!two) "" else if (d.main) "Main " else "Second "
            // "Main refresh modes", but "Main HDR" (an acronym keeps its caps).
            val cap = { s: String ->
                if (prefix.isEmpty() || s.getOrNull(1)?.isUpperCase() == true) prefix + s else prefix + s.replaceFirstChar { it.lowercase() }
            }
            buildList {
                add(Row(cap("Resolution"), resolution(d.widthPx, d.heightPx), "Display.getMode()", "Pixels across and down, from the Android display API."))
                add(Row(cap("Refresh modes"), hzList(d.modesHz), "Display.getSupportedModes()", "Every rate the panel offers. These are the rates PULSE can run it at."))
                add(Row(cap("HDR"), hdrList(d.hdrTypes), "Display.getHdrCapabilities()", "HDR formats the panel declares."))
                val panel = PanelId.describe(d.panelName)
                val said = "the panel's own name: \"${d.panelName}\""
                if (panel?.type != null) {
                    add(Row(cap("Panel type"), panel.type, "EDID + display driver: $said", "The kind of screen, from the name the panel reports."))
                }
                if (panel?.chip != null) {
                    add(
                        Row(
                            cap("Panel chip"),
                            listOfNotNull(panel.chipMaker, panel.chip).joinToString(" "),
                            "EDID + display driver: $said",
                            (if (panel.chipMaker != null) "The display driver chip built into the panel, and who makes that chip." else "The display driver chip built into the panel.") +
                                if (panelMakerOf(d) == null) " The panel doesn't report who made its glass." else "",
                        ),
                    )
                }
                if (panel?.model != null) {
                    add(Row(cap("Panel model"), panel.model, "EDID + display driver: $said", "The name the panel reports for itself."))
                }
                val maker = panelMakerOf(d)
                // An empty maker row only when the panel says nothing at all.
                if (maker != null || (panel == null && d.main)) {
                    add(
                        Row(
                            cap("Panel maker"),
                            maker,
                            if (panel?.maker != null) "EDID + display driver: $said" else "DeviceProductInfo manufacturer ID" + (d.pnpId?.let { " = $it" } ?: ""),
                            if (maker == null) "The panel reports a placeholder ID instead of a real maker." else "The maker the panel reports.",
                        ),
                    )
                }
            }
        }
    }

    // ── Rules (each unit-tested) ───────────────────────────────────────────────────────────────────────────────

    /** Makers whose devices are sold under another name (the Retroid Pocket line reports its maker, Moorechip). */
    private val MAKER_BRANDS = mapOf("moorechip" to "Retroid")

    /** "AYN Odin 3 Portal", "AYANEO Pocket FIT Elite". The maker in caps when it's a short brand ("ayn"). */
    fun deviceName(manufacturer: String?, model: String?): String {
        val m = DeviceLabel.modelName(model)
        val maker = manufacturer?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() != "unknown" }
            ?.let { MAKER_BRANDS[it.lowercase()] ?: it }
            ?.let { if (it.length <= 4 || it.uppercase() == it) it.uppercase() else it }
        return when {
            maker != null && m != null && !m.startsWith(maker, ignoreCase = true) -> "$maker $m"
            m != null -> m
            maker != null -> maker
            else -> "This device"
        }
    }

    /** "12 GB LPDDR5X", "12 GB" when the type can't be proven; null when the size is unknown. */
    fun ramLine(totalBytes: Long?, ddrMaxKhz: Long?): String? {
        val installed = totalBytes?.let { installedGb(it) } ?: return null
        return listOfNotNull("$installed GB", memoryType(ddrMaxKhz)).joinToString(" ")
    }

    private val RAM_SIZES = listOf(2, 3, 4, 6, 8, 10, 12, 16, 18, 20, 24, 32, 48, 64)

    /** The installed RAM size class (GB): the smallest standard size the usable total fits in. */
    fun installedGb(totalBytes: Long): Int? {
        if (totalBytes <= 0) return null
        return RAM_SIZES.firstOrNull { it.toLong() * 1024 * 1024 * 1024 >= totalBytes }
    }

    /** Megatransfers per second from the memory clock in kHz (two transfers per clock). */
    fun mtps(khz: Long): Long = khz / 500

    /** LPDDR5X past 6,400 MT/s (LPDDR5's ceiling); anything slower is not named — the speed alone can't tell. */
    fun memoryType(ddrMaxKhz: Long?): String? = ddrMaxKhz?.takeIf { mtps(it) > 6400 }?.let { "LPDDR5X" }

    /** The marketed size class (GB, a power of two) of a chip whose main area holds [sectors] 512-byte sectors. */
    fun storageCapacity(sectors: Long?): Int? {
        val bytes = sectors?.takeIf { it > 0 }?.times(512) ?: return null
        var gb = 16L
        while (gb * 1_000_000_000L < bytes && gb < 8192) gb *= 2
        return gb.toInt()
    }

    /** "0x0400" → "4.0", "0x0310" → "3.1"; null when unreadable. */
    fun ufsVersion(spec: String?): String? {
        val v = hexOrDec(spec)?.takeIf { it > 0 } ?: return null
        val major = v shr 8
        val minor = (v shr 4) and 0xF
        return if (major in 1..9) "$major.$minor" else null
    }

    /**
     * The worse of the two UFS life counters (1 = 0–10 % used … 10 = 90–100 %, 11 = past its rated life), raised by
     * the pre-end-of-life flag (2 = warning, 3 = urgent). Null when neither counter reads (0 = not reported).
     */
    fun storageWear(lifeA: String?, lifeB: String?, eol: String?): StorageWear? {
        val step = listOfNotNull(hexOrDec(lifeA), hexOrDec(lifeB)).filter { it in 1..11 }.maxOrNull() ?: return null
        val eolLevel = hexOrDec(eol) ?: 0
        val base = when {
            step >= 9 -> Health.POOR
            step >= 6 -> Health.FAIR
            else -> Health.GOOD
        }
        val health = when {
            eolLevel >= 3 -> Health.POOR
            eolLevel == 2 && base == Health.GOOD -> Health.FAIR
            else -> base
        }
        val word = when (step) {
            1 -> "Nearly new"
            2, 3 -> "Lightly worn"
            4, 5 -> "Some wear"
            6, 7, 8 -> "Well worn"
            9, 10 -> "Near end of life"
            else -> "Past rated life"
        }
        val used = when (step) {
            1 -> "Under 10 % of rated life used"
            11 -> "Past its rated life"
            else -> "${(step - 1) * 10}–${step * 10} % of rated life used"
        }
        return StorageWear(step, health, word, used)
    }

    /** One UFS life counter as its 10 % step: "0x04" -> "30–40 % used". Null when the chip doesn't report it (0). */
    fun wearBand(raw: String?): String? = when (val step = hexOrDec(raw)) {
        in 1..10 -> "${(step!! - 1) * 10}–${step * 10} % used"
        11 -> "Past its rated life"
        else -> null
    }

    /** Both life counters in one sentence, without its full stop; null when neither reads. */
    fun wearSentence(lifeA: String?, lifeB: String?): String? {
        val a = wearBand(lifeA)?.replaceFirstChar { it.lowercase() }
        val b = wearBand(lifeB)?.replaceFirstChar { it.lowercase() }
        return when {
            a != null && a == b -> "Both of the chip's wear counters read $a"
            a != null && b != null -> "The chip's wear counters read $a (A) and $b (B)"
            else -> (a ?: b)?.let { "The chip's wear counter reads $it" }
        }
    }

    /** The UFS pre-end-of-life flag: "None", or how far the chip's spare blocks are used up. */
    fun eolWarning(raw: String?): String? = when (hexOrDec(raw)) {
        1 -> "None"
        2 -> "Warning: 80 % of its spare blocks are used"
        3 -> "Critical: 90 % of its spare blocks are used"
        else -> null
    }

    /** When the chip was made: UFS stores the month and the year as digits, "0x1023" -> "October 2023" ("Oct 2023" [short]). */
    fun ufsMade(raw: String?, short: Boolean = false): String? {
        val digits = raw?.trim()?.lowercase()?.removePrefix("0x")?.takeIf { Regex("[0-9]{4}").matches(it) } ?: return null
        val month = digits.take(2).toInt().takeIf { it in 1..12 } ?: return null
        val style = if (short) java.time.format.TextStyle.SHORT else java.time.format.TextStyle.FULL
        return "${java.time.Month.of(month).getDisplayName(style, Locale.US)} 20${digits.drop(2)}"
    }

    /** Battery health from the fuel gauge (charge_full ÷ charge_full_design). Above 100 % is shown as read. */
    fun battery(fullUah: Long?, designUah: Long?, cycles: Int?): Battery? {
        val full = fullUah?.takeIf { it > 0 } ?: return null
        val design = designUah?.takeIf { it > 0 } ?: return null
        val pct = full * 100f / design
        val health = when {
            pct >= 90f -> Health.GOOD
            pct >= 80f -> Health.FAIR
            else -> Health.POOR
        }
        return Battery(pct, health, (full / 1000).toInt(), (design / 1000).toInt(), cycles?.takeIf { it >= 0 })
    }

    /** "6 cores to 3.53 GHz, 2 to 4.32 GHz", fastest cluster last. */
    fun cpuLine(clusters: List<Cluster>): String? {
        val cs = clusters.filter { it.cores > 0 && it.maxKhz > 0 }.sortedBy { it.maxKhz }
        if (cs.isEmpty()) return null
        return cs.mapIndexed { i, c ->
            val ghz = String.format(Locale.US, "%.2f", c.maxKhz / 1_000_000.0)
            if (i == 0) "${c.cores} ${if (c.cores == 1) "core" else "cores"} to $ghz GHz" else "${c.cores} to $ghz GHz"
        }.joinToString(", ")
    }

    /** "Adreno830v2" + "1100" → "Adreno 830v2, up to 1,100 MHz". */
    fun gpuLine(model: String?, maxMhz: String?): String? {
        val name = clean(model)?.replaceFirst(Regex("^([A-Za-z]+)(\\d)"), "$1 $2")
        val mhz = maxMhz?.trim()?.toLongOrNull()?.takeIf { it > 0 }
        return when {
            name != null && mhz != null -> "$name, up to ${group(mhz)} MHz"
            name != null -> name
            mhz != null -> "Up to ${group(mhz)} MHz"
            else -> null
        }
    }

    /** "CQ8725S-3-AA" + "2.0" → "CQ8725S-3-AA, revision 2.0". */
    fun variant(sku: String?, revision: String?): String? {
        val s = clean(sku)
        val r = clean(revision)
        return when {
            s != null && r != null -> "$s, revision $r"
            s != null -> s
            r != null -> "Revision $r"
            else -> null
        }
    }

    private val STORAGE_MAKERS = mapOf(
        "SKHYNIX" to "SK hynix", "HYNIX" to "SK hynix", "SAMSUNG" to "Samsung", "KIOXIA" to "KIOXIA",
        "TOSHIBA" to "Toshiba", "MICRON" to "Micron", "WDC" to "Western Digital", "YMTC" to "YMTC",
    )

    /** The storage maker as people write it ("SKhynix" → "SK hynix"); unknown names pass through trimmed. */
    fun storageMaker(vendor: String?): String? {
        val v = clean(vendor) ?: return null
        return STORAGE_MAKERS[v.uppercase().replace(" ", "")] ?: v
    }

    /** Just the speed ("10 Gbps"), for a narrow tile; the spec sheet keeps the full name. */
    fun usbSpeedShort(maximumSpeed: String?): String? = usbSpeed(maximumSpeed)?.substringAfter(", ")

    /** "super-speed-plus" → "SuperSpeed+, 10 Gbps" (the Linux names of the USB modes). */
    fun usbSpeed(maximumSpeed: String?): String? = when (maximumSpeed?.trim()?.lowercase()) {
        "super-speed-plus" -> "SuperSpeed+, 10 Gbps"
        "super-speed" -> "SuperSpeed, 5 Gbps"
        "high-speed" -> "High Speed, 480 Mbps"
        "full-speed" -> "Full Speed, 12 Mbps"
        else -> null
    }

    /** "1920 × 1080", the long side first (the panels report portrait sizes). */
    fun resolution(w: Int, h: Int): String? =
        if (w <= 0 || h <= 0) null else "${maxOf(w, h)} × ${minOf(w, h)}"

    /** "60 and 120 Hz", "60, 90, 120 and 144 Hz" (rounded, unique, ascending). */
    fun hzList(modes: List<Float>): String? {
        val hz = modes.filter { it > 0f }.map { Math.round(it) }.distinct().sorted()
        return when (hz.size) {
            0 -> null
            1 -> "${hz[0]} Hz"
            else -> hz.dropLast(1).joinToString(", ") + " and ${hz.last()} Hz"
        }
    }

    private val HDR_NAMES = mapOf(1 to "Dolby Vision", 2 to "HDR10", 3 to "HLG", 4 to "HDR10+")

    /** "HDR10, HLG"; "None declared" when the panel lists none. */
    fun hdrList(types: List<Int>): String {
        val names = types.distinct().sorted().mapNotNull { HDR_NAMES[it] }
        return if (names.isEmpty()) "None declared" else names.joinToString(", ")
    }

    private val PANEL_MAKERS = mapOf(
        "SDC" to "Samsung Display", "BOE" to "BOE", "CSO" to "CSOT", "TMA" to "Tianma", "VXN" to "Visionox",
        "AUO" to "AU Optronics", "LGD" to "LG Display", "SHP" to "Sharp", "JDI" to "JDI",
    )

    /** The panel maker from its PnP ID; null for Qualcomm's placeholder "QCM" (what these panels report) or none. */
    /** Who made the panel: from its own name ([PanelId]), else its 3-letter maker ID. */
    private fun panelMakerOf(d: DisplayRaw): String? = PanelId.describe(d.panelName)?.maker ?: panelMaker(d.pnpId)

    /** The Display card's line about the maker; it names the same one as the spec sheet. */
    fun panelMakerNote(d: DisplayRaw?): String {
        val maker = d?.let(::panelMakerOf)
        return when {
            maker != null -> "Panel by $maker."
            PanelId.describe(d?.panelName) != null -> "The panel doesn't report who made its glass."
            d?.pnpId != null -> "The panel reports a placeholder maker ID, so its maker isn't shown."
            else -> "The panel doesn't report its maker."
        }
    }

    fun panelMaker(pnpId: String?): String? {
        val id = pnpId?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "QCM" } ?: return null
        return PANEL_MAKERS[id] ?: id
    }

    /** "6.6.87-android15-8-maybe-dirty-4k" → "6.6.87". */
    fun kernelVersion(raw: String?): String? = clean(raw)?.substringBefore('-')?.takeIf { it.isNotEmpty() }

    // ── Live readings ──────────────────────────────────────────────────────────────────────────────────────────

    /**
     * The charger: plugged or not; [watts] = what is coming in right now (the port's measured volts × amps); its
     * agreed contract ([contractVolts] × [contractAmps] = [contractWatts], the charger's speed for this device); and
     * its type ("USB PD").
     */
    data class Charger(
        val plugged: Boolean,
        val full: Boolean,
        val watts: Float?,
        val volts: Float?,
        val amps: Float?,
        val type: String?,
        val contractVolts: Float? = null,
        val contractAmps: Float? = null,
    ) {
        val contractWatts: Float? get() = if (contractVolts != null && contractAmps != null) contractVolts * contractAmps else null
    }

    fun charger(live: Live): Charger? {
        val plugged = live.plugged ?: return null
        if (!plugged) return Charger(false, false, null, null, null, null)
        val v = live.usbVoltageUv?.takeIf { it > 1_000_000 }?.let { it / 1_000_000f }
        val a = live.usbCurrentUa?.let { kotlin.math.abs(it) }?.takeIf { it > 0 }?.let { it / 1_000_000f }
        val w = if (v != null && a != null) v * a else null
        val cv = live.contractUv?.takeIf { it > 1_000_000 }?.let { it / 1_000_000f }
        val ca = live.contractUa?.takeIf { it > 0 }?.let { it / 1_000_000f }
        return Charger(true, live.full, w, v, a, usbType(live.usbType), cv?.takeIf { ca != null }, ca?.takeIf { cv != null })
    }

    private val USB_TYPE_NAMES = mapOf(
        "PD" to "USB PD", "PD_PPS" to "USB PD (PPS)", "PD_DRP" to "USB PD", "DCP" to "USB charger", "CDP" to "USB port",
        "SDP" to "USB port", "C" to "USB-C", "UFCS" to "UFCS",
    )

    /** The bracketed (active) entry of `usb_type` ("SDP [PD] DCP" → "USB PD"); null when Unknown or none. */
    fun usbType(raw: String?): String? {
        val active = raw?.let { Regex("\\[([^\\]]+)]").find(it)?.groupValues?.get(1) }?.trim() ?: return null
        if (active.equals("Unknown", ignoreCase = true)) return null
        return USB_TYPE_NAMES[active.uppercase()] ?: active
    }

    /** Fan duty as a percent of its scale; null when either half is missing. */
    fun fanPercent(duty: Long?, period: Long?): Int? {
        val d = duty ?: return null
        val p = period?.takeIf { it > 0 } ?: return null
        return ((d * 100) / p).toInt().coerceIn(0, 100)
    }

    // ── Formatting ─────────────────────────────────────────────────────────────────────────────────────────────

    private fun clean(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) }

    private fun hexOrDec(s: String?): Int? {
        val t = s?.trim()?.lowercase() ?: return null
        return if (t.startsWith("0x")) t.substring(2).toIntOrNull(16) else t.toIntOrNull()
    }

    fun group(v: Long): String = String.format(Locale.US, "%,d", v)

    private fun gib(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024 * 1024))

    private fun gb(bytes: Long): String = String.format(Locale.US, "%.0f", bytes / 1_000_000_000.0)

    fun pct1(v: Float): String = String.format(Locale.US, "%.1f", v)

    private fun volts3(uv: Long): String = String.format(Locale.US, "%.3f", uv / 1_000_000.0).trimEnd('0').trimEnd('.')

    private fun isoDate(ms: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(ms))
}
