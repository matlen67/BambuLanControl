package de.matlen.bambulancontrol

import org.json.JSONObject

data class PrinterStatus(
    val state: String? = null,
    val file: String? = null,
    val progress: Int? = null,
    val remainingMinutes: Int? = null,
    val layer: Int? = null,
    val totalLayers: Int? = null,
    val nozzle: Double? = null,
    val nozzleTarget: Double? = null,
    val bed: Double? = null,
    val bedTarget: Double? = null,
    val fan: Int? = null,
    val speed: Int? = null,
    val error: Long? = null,
    val ams: AmsStatus = AmsStatus(),
    val lightOn: Boolean? = null,
    val jobId: String? = null,
    val jobStartedAt: String? = null,
    val hmsErrors: Set<String>? = null
) {
    // P1 sends deltas, so missing fields must retain the previous value.
    fun merge(report: JSONObject): PrinterStatus {
        fun str(key: String, old: String?) = if (report.has(key) && !report.isNull(key))
            report.optString(key).ifBlank { null } else old
        fun num(key: String, old: Int?, range: IntRange): Int? =
            report.optString(key).toIntOrNull()?.takeIf { it in range } ?: old
        fun temp(key: String, old: Double?): Double? =
            report.optString(key).toDoubleOrNull()?.takeIf { it.isFinite() && it in -50.0..500.0 } ?: old
        return copy(
            state = str("gcode_state", state),
            file = str("subtask_name", str("gcode_file", file)),
            progress = num("mc_percent", progress, 0..100),
            remainingMinutes = num("mc_remaining_time", remainingMinutes, 0..100000),
            layer = num("layer_num", layer, 0..1000000),
            totalLayers = num("total_layer_num", totalLayers, 0..1000000),
            nozzle = temp("nozzle_temper", nozzle),
            nozzleTarget = temp("nozzle_target_temper", nozzleTarget),
            bed = temp("bed_temper", bed),
            bedTarget = temp("bed_target_temper", bedTarget),
            fan = num("cooling_fan_speed", null, 0..15)?.let { (it * 100 + 7) / 15 } ?: fan,
            speed = num("spd_lvl", speed, 1..4),
            error = report.optString("print_error").toLongOrNull() ?: error,
            ams = report.optJSONObject("ams")?.let { ams.merge(it) } ?: ams,
            lightOn = if (report.hasChamberLight()) report.chamberLight() else lightOn,
            jobId = str("subtask_id", jobId),
            jobStartedAt = str("gcode_start_time", jobStartedAt),
            hmsErrors = report.hmsErrors(hmsErrors)
        )
    }
}
