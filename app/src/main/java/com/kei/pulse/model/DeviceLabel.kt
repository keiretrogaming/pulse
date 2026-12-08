package com.kei.pulse.model

/**
 * The device line under a 2.0 screen title ("ODIN 3 · DRAGONWING Q8"). Pure so it is unit-tested; the caller
 * passes `Build.MODEL` and `Build.SOC_MODEL`.
 */
object DeviceLabel {
    private val socNames = mapOf(
        "SG8275" to "Snapdragon G3x Gen 2",
        "CQ8725S" to "Dragonwing Q8",
        "QCS8550" to "Snapdragon 8 Gen 2",
        "SM8550" to "Snapdragon 8 Gen 2",
        "SM8650" to "Snapdragon 8 Gen 3",
        "SM8750" to "Snapdragon 8 Elite",
        "SM8750P" to "Snapdragon 8 Elite",
    )

    /** "Odin3" → "Odin 3", "Odin3 Portal" → "Odin 3 Portal"; other names pass through trimmed. */
    fun modelName(model: String?): String? =
        model?.trim()?.takeIf { it.isNotEmpty() }?.replace(Regex("(?<=[A-Za-z])(?=\\d)"), " ")

    /** The marketing name for a known SoC, or the raw model string. */
    fun socName(socModel: String?): String? {
        val soc = socModel?.trim()?.takeIf { it.isNotEmpty() && it != "unknown" } ?: return null
        return socNames[soc.uppercase()] ?: soc
    }

    /** "Odin 3 · Dragonwing Q8"; either half may be missing; null when both are. */
    fun line(model: String?, socModel: String?): String? =
        listOfNotNull(modelName(model), socName(socModel)).joinToString(" · ").takeIf { it.isNotEmpty() }
}
