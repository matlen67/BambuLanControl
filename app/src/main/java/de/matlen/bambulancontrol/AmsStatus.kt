package de.matlen.bambulancontrol

import org.json.JSONObject

/** Read-only AMS status from print.ams. P1 messages can be partial at every nesting level. */
data class AmsTray(
    val id: Int,
    val present: Boolean? = null,
    val material: String? = null,
    val name: String? = null,
    val rgb: Long? = null
) {
    fun merge(report: JSONObject): AmsTray {
        val nextMaterial = report.text("tray_type", material)
        val profileCleared = report.has("tray_type") && nextMaterial == null
        val cleared = if (profileCleared) copy(material = null, name = null, rgb = null) else this
        // Explicit presence bits are applied by the parent after merging metadata.
        return cleared.copy(
            material = nextMaterial,
            name = report.text("tray_sub_brands", cleared.name),
            rgb = if (report.has("tray_color")) parseRgb(report.optString("tray_color")) else cleared.rgb,
            present = present ?: if (nextMaterial != null) true else null
        )
    }

    fun withPresence(value: Boolean): AmsTray =
        if (value) copy(present = true) else AmsTray(id, present = false)

    companion object {
        // Wire order is RRGGBBAA, not Android AARRGGBB; zero alpha means no known colour.
        fun parseRgb(value: String): Long? {
            val hex = value.removePrefix("#")
            if (!hex.matches(Regex("[0-9a-fA-F]{6}([0-9a-fA-F]{2})?"))) return null
            if (hex.length == 8 && hex.endsWith("00")) return null
            return hex.take(6).toLongOrNull(16)
        }
    }
}

data class AmsUnit(
    val id: Int,
    val trays: Map<Int, AmsTray> = emptyMap(),
    val humidityPercent: Double? = null,
    val humidityLevel: Int? = null,
    val temperature: Double? = null,
    val model: Int? = null,
    val dryingState: Int? = null,
    val dryingMinutes: Int? = null
) {
    val modelName: String
        get() = when (model) {
            1 -> "AMS"
            2 -> "AMS lite"
            3 -> "AMS 2 Pro"
            else -> "AMS"
        }

    fun merge(report: JSONObject): AmsUnit {
        val info = report.hex("info")
        val mergedTrays = trays.toMutableMap()
        report.optJSONArray("tray")?.let { array ->
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                val trayId = row.optString("id").toIntOrNull()?.takeIf { it in 0..3 } ?: continue
                mergedTrays[trayId] = (mergedTrays[trayId] ?: AmsTray(trayId)).merge(row)
            }
        }
        return copy(
            trays = mergedTrays,
            humidityPercent = report.doubleField("humidity_raw", humidityPercent, 0.0..100.0),
            // Legacy protocol is 5 = dry, 1 = humid; display as 1 = dry, 5 = humid.
            humidityLevel = if (report.has("humidity"))
                report.optString("humidity").toIntOrNull()?.takeIf { it in 1..5 }?.let { 6 - it }
            else humidityLevel,
            temperature = report.doubleField("temp", temperature, -50.0..100.0),
            model = info?.let { (it and 0xFL).toInt() } ?: model,
            dryingState = info?.let { ((it shr 4) and 0xFL).toInt() } ?: dryingState,
            dryingMinutes = if (report.has("dry_time"))
                report.optString("dry_time").toIntOrNull()?.takeIf { it in 0..100_000 }
            else dryingMinutes
        )
    }
}

data class AmsStatus(
    val units: Map<Int, AmsUnit> = emptyMap(),
    val activeTray: Int? = null,
    val reported: Boolean = false
) {
    fun merge(report: JSONObject): AmsStatus {
        val next = units.toMutableMap()
        report.optJSONArray("ams")?.let { array ->
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                // The P1 supports standard four-slot units numbered 0–3. HT is not yet supported.
                val id = row.optString("id").toIntOrNull()?.takeIf { it in 0..3 } ?: continue
                next[id] = (next[id] ?: AmsUnit(id)).merge(row)
            }
        }
        report.hex("ams_exist_bits")?.let { mask ->
            for (id in 0..3) {
                if ((mask and (1L shl id)) != 0L) next.putIfAbsent(id, AmsUnit(id))
                else next.remove(id)
            }
        }
        report.hex("tray_exist_bits")?.let { mask ->
            // The mask applies to all slots, including those omitted from an incremental array.
            next.keys.toList().forEach { id ->
                val unit = next.getValue(id)
                val trays = unit.trays.toMutableMap()
                for (slot in 0..3) {
                    val present = (mask and (1L shl (id * 4 + slot))) != 0L
                    trays[slot] = (trays[slot] ?: AmsTray(slot)).withPresence(present)
                }
                next[id] = unit.copy(trays = trays)
            }
        }
        return copy(
            units = next,
            activeTray = if (report.has("tray_now"))
                report.optString("tray_now").toIntOrNull()?.takeIf { it in 0..255 }
            else activeTray,
            reported = true
        )
    }

    fun isActive(unitId: Int, trayId: Int): Boolean =
        activeTray == unitId * 4 + trayId && units[unitId]?.trays?.get(trayId)?.present != false
}

private fun JSONObject.text(key: String, previous: String?): String? =
    if (has(key)) optString(key, "").trim().takeIf { it.isNotBlank() && it != "null" } else previous

private fun JSONObject.doubleField(key: String, previous: Double?, range: ClosedFloatingPointRange<Double>): Double? =
    if (has(key)) optString(key).toDoubleOrNull()?.takeIf { it.isFinite() && it in range } else previous

/** Hexadecimal strings from the printer; actual JSON numbers are already numeric. */
private fun JSONObject.hex(key: String): Long? {
    val value = opt(key) ?: return null
    return when (value) {
        is Number -> value.toLong().takeIf { it in 0L..0xFFFFFFFFL }
        is String -> value.removePrefix("0x").removePrefix("0X").toLongOrNull(16)
            ?.takeIf { it in 0L..0xFFFFFFFFL }
        else -> null
    }
}
