package com.kei.pulse.data

import com.kei.pulse.model.PerAppConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonPrimitive

/**
 * The per-app profile list's on-disk form, decoded ONE ENTRY AT A TIME (C5, 2026-11-14 audit).
 *
 * The list used to be decoded all-or-nothing: one entry this build can't read — a bias name added by a newer
 * build and then downgraded, a hand-edited value, a type change — made the WHOLE list read as empty, so the
 * UI showed no profiles and the next save (or the per-game draw tracker) wrote `[]` back: every profile gone.
 * Now a bad entry costs only itself, and it is CARRIED through every write untouched so a build that can read
 * it still finds it. Pure (kotlinx.serialization only) and unit-tested.
 */
object PerAppConfigCodec {

    class Decoded(
        /** Every entry this build could read, in stored order. */
        val configs: List<PerAppConfig>,
        /** Entries it could NOT read, kept verbatim so a write never drops them. */
        val kept: List<JsonElement>,
        /** The raw text when it wasn't even a JSON array (nothing could be read); null otherwise. */
        val unreadable: String?,
    )

    fun decode(json: Json, raw: String?): Decoded {
        if (raw.isNullOrBlank()) return Decoded(emptyList(), emptyList(), null)
        val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
            ?: return Decoded(emptyList(), emptyList(), unreadable = raw)
        val configs = mutableListOf<PerAppConfig>()
        val kept = mutableListOf<JsonElement>()
        array.forEach { element ->
            runCatching { json.decodeFromJsonElement<PerAppConfig>(element) }
                .onSuccess { configs += it }
                .onFailure { kept += element }
        }
        return Decoded(configs, kept, null)
    }

    /**
     * Write [configs] back, followed by the [kept] entries this build couldn't read — except any for a package
     * in [replacedPackages] (the user just saved or removed that app's profile, so its old unreadable entry is
     * superseded and must not resurface as a duplicate in a build that can read it).
     */
    fun encode(
        json: Json,
        configs: List<PerAppConfig>,
        kept: List<JsonElement>,
        replacedPackages: Set<String> = emptySet(),
    ): String {
        val carried = kept.filterNot { packageOf(it) in replacedPackages }
        return json.encodeToString(JsonArray.serializer(), JsonArray(configs.map { json.encodeToJsonElement(it) } + carried))
    }

    /** The `packageName` of a raw entry, or null if it has none (then it is never treated as replaced). */
    fun packageOf(element: JsonElement): String? =
        runCatching { (element as? JsonObject)?.get("packageName")?.jsonPrimitive?.contentOrNull }.getOrNull()
}
