package com.kei.pulse.model

/**
 * The one-shot capability/identity record written at the top of every durable session log (tag `PulseSession`)
 * — the Android analog of PULSE Desktop's black-box `header`. It lets a handed-over log SELF-DESCRIBE the
 * device, firmware, app build, and which levers/subsystems were available, so a diagnosis never has to guess
 * what hardware produced the log (the "which device is this, and could it even tune?" friction).
 *
 * Pure + unit-tested: the service gathers the raw values (a couple via a one-shot read at session start) and
 * this formats the single space-free `key=value` line. GPU is intentionally omitted — [soc] fully determines
 * it on every supported device (Dragonwing Q8 ⇒ Adreno 830; SD 8 Gen 2 ⇒ Adreno 740), so a separate GPU field
 * would be redundant and risk a wrong/ambiguous number.
 */
data class SessionHeader(
    val versionName: String,
    val versionCode: Int,
    val model: String,
    val soc: String,
    val sdk: Int,
    val pserver: Boolean,      // the PServer root channel answered — false ⇒ PULSE cannot tune this session
    val dualPanel: Boolean,    // dual-internal display (the Thor Screen-2 refresh hazard applies)
    val customFan: Boolean,    // the MAX31760 custom-fan node is present
    val comboEnabled: Boolean, // the Quick Access controller-combo is enabled this session
) {
    /** Space-free `key=value` line (values sanitized) — the durable log's one-record-per-line format. */
    fun serialize(): String = listOf(
        "ver=${clean(versionName)}",
        "vc=$versionCode",
        "model=${clean(model)}",
        "soc=${clean(soc)}",
        "sdk=$sdk",
        "pserver=$pserver",
        "dualPanel=$dualPanel",
        "customFan=$customFan",
        "combo=$comboEnabled",
    ).joinToString(" ")

    // A value may carry spaces ("AYN Odin3", "Dragonwing Q8") — collapse them so the token count is stable and
    // a value can never split the space-delimited line. Blank ⇒ the "-" sentinel (never an empty token).
    private fun clean(s: String): String = s.trim().ifBlank { "-" }.replace(' ', '_')

    companion object {
        const val TAG = "PulseSession"
        const val FIELD_COUNT = 9
    }
}
