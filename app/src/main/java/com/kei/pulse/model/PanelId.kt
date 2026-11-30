package com.kei.pulse.model

/**
 * What a built-in screen says about itself. Two sources, both read from the device: its EDID (the 128-byte block every
 * display carries, with the resolution and a 13-character name) and, for the full name, the display driver's own
 * description of that panel. On the Odin 3 the EDID says "icna3520 amol" and the driver "icna3520 amoled panel with
 * DSC" (2026-11-28). These names give the panel's kind and the chip that runs it; who made the glass only appears when
 * the name says so. Pure; `PanelIdTest` holds it.
 */
object PanelId {
    data class Edid(val widthPx: Int, val heightPx: Int, val name: String?)

    /**
     * [type] = "AMOLED"; [chip] = "ICNA3520" made by [chipMaker]; [maker] = who made the panel, if it says; [model] =
     * the first word of the name ("AR14"), only when it names neither a chip nor a maker.
     */
    data class Panel(val type: String?, val chip: String?, val chipMaker: String?, val maker: String?, val model: String? = null)

    private const val HEADER = "00ffffffffffff00"
    private const val EDID_BYTES = 128
    private val DESCRIPTORS = listOf(54, 72, 90, 108)
    private const val TEXT_NAME = 0xFC
    private const val TEXT_OTHER = 0xFE

    /** An EDID block from its hex dump; null when it isn't one. The serial-number text (0xFF) is never read. */
    fun edid(hex: String?): Edid? {
        val h = hex?.trim()?.lowercase() ?: return null
        if (h.length < EDID_BYTES * 2 || !h.startsWith(HEADER) || h.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        val b = IntArray(EDID_BYTES) { h.substring(it * 2, it * 2 + 2).toInt(16) }
        var w = 0
        var v = 0
        val texts = mutableMapOf<Int, String>()
        for (o in DESCRIPTORS) {
            if (b[o] != 0 || b[o + 1] != 0) {
                if (w == 0) {
                    w = b[o + 2] or ((b[o + 4] shr 4) shl 8)
                    v = b[o + 5] or ((b[o + 7] shr 4) shl 8)
                }
            } else if (b[o + 3] == TEXT_NAME || b[o + 3] == TEXT_OTHER) {
                val text = (o + 5 until o + 18).map { b[it] }.takeWhile { it != 0x0A && it != 0 }
                    .map { if (it in 32..126) it.toChar() else ' ' }.joinToString("").trim()
                if (text.isNotEmpty()) texts.putIfAbsent(b[o + 3], text)
            }
        }
        return Edid(w, v, texts[TEXT_NAME] ?: texts[TEXT_OTHER])
    }

    /** The EDID of a screen [widthPx] × [heightPx] (either way round), from all the device's EDIDs. */
    fun forScreen(edids: List<Edid>, widthPx: Int, heightPx: Int): Edid? =
        edids.firstOrNull { (it.widthPx == widthPx && it.heightPx == heightPx) || (it.widthPx == heightPx && it.heightPx == widthPx) }

    /**
     * The full name of the panel whose EDID says [short], from the display driver's entries that start with it
     * ([matches] = "name=phandle;name=phandle;"). When several do (the Portal's "vtdr6130 amol" fits seven), it is the
     * one the device names as its [defaults] (the phandles of its primary and secondary panel); else [short] as it is.
     */
    fun fullName(short: String, matches: String?, defaults: List<String?>): String {
        val found = matches.orEmpty().split(';').mapNotNull { m ->
            val name = m.substringBeforeLast('=', "").trim()
            if (name.isEmpty()) null else name to m.substringAfterLast('=').trim()
        }
        val names = found.map { it.first }.distinct()
        if (names.size <= 1) return names.firstOrNull() ?: short
        val wanted = defaults.filter { !it.isNullOrBlank() }
        return found.filter { it.second in wanted }.map { it.first }.distinct().singleOrNull() ?: short
    }

    /**
     * Display-driver chips by the start of their part number, only where the maker is certain (ICNA: the Linux kernel's
     * "Chipone ICNA3512 and ICNA3520" and Chipone's own site; CH137: the kernel's "ChipWealth CH13726A"). The VTDR and
     * IL parts stay without one: nothing found says who makes those chips.
     */
    private val CHIP_MAKERS = listOf(
        "icna" to "Chipone", "icnl" to "Chipone", "ch137" to "ChipWealth", "nt3" to "Novatek", "hx8" to "Himax",
        "ili" to "ILITEK", "s6e" to "Samsung", "rm6" to "Raydium", "ft8" to "FocalTech",
    )

    /** Panel makers as display drivers spell them. */
    private val MAKERS = mapOf(
        "csot" to "TCL CSOT", "visionox" to "Visionox", "boe" to "BOE", "tianma" to "Tianma", "sharp" to "Sharp",
        "samsung" to "Samsung", "edo" to "EverDisplay", "auo" to "AU Optronics", "jdi" to "JDI", "lgd" to "LG Display",
        "innolux" to "Innolux", "truly" to "Truly",
    )

    private val CHIP = Regex("^[a-z]{1,5}[0-9][0-9a-z]{2,6}$")

    /** What [name] ("icna3520 amoled panel with DSC", or an EDID's cut-short "icna3520 amol") tells; null = nothing. */
    fun describe(name: String?): Panel? {
        val words = name?.lowercase()?.split(Regex("[^a-z0-9]+"))?.filter { it.isNotEmpty() } ?: return null
        val type = when {
            words.any { it.startsWith("amol") } -> "AMOLED"
            words.any { it == "oled" } -> "OLED"
            words.any { it == "lcd" || it == "tft" } -> "LCD"
            else -> null
        }
        // Part numbers carry at least three digits in a row or a known maker's prefix; "1080p" and "120hz" don't start with letters.
        val chip = words.firstOrNull { w -> CHIP.matches(w) && CHIP_MAKERS.any { w.startsWith(it.first) } }
            ?: words.firstOrNull { w -> CHIP.matches(w) && Regex("[0-9]{3}").containsMatchIn(w) }
        val maker = words.firstNotNullOfOrNull { MAKERS[it] }
        val model = words.firstOrNull()?.takeIf { w -> chip == null && maker == null && w.any(Char::isDigit) && w.any(Char::isLetter) }
        if (type == null && chip == null && maker == null && model == null) return null
        return Panel(type, chip?.uppercase(), chip?.let { c -> CHIP_MAKERS.firstOrNull { c.startsWith(it.first) }?.second }, maker, model?.uppercase())
    }
}
