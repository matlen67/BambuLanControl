package de.matlen.bambulancontrol

import org.json.JSONObject

enum class PrinterAction(
    val group: String, val wireCommand: String, val label: String
) {
    LIGHT_ON("system", "ledctrl", "Licht einschalten"),
    LIGHT_OFF("system", "ledctrl", "Licht ausschalten"),
    PAUSE("print", "pause", "Druck pausieren"),
    RESUME("print", "resume", "Druck fortsetzen"),
    STOP("print", "stop", "Druck abbrechen");

    fun payload(sequence: String): JSONObject {
        val body = JSONObject().put("sequence_id", sequence).put("command", wireCommand)
        if (group == "system") {
            body.put("led_node", "chamber_light")
                .put("led_mode", if (this == LIGHT_ON) "on" else "off")
                .put("led_on_time", 500).put("led_off_time", 500)
                .put("loop_times", 1).put("interval_time", 1000)
        } else body.put("param", "")
        return JSONObject().put(group, body)
    }

    fun allowed(status: PrinterStatus): Boolean = when (this) {
        LIGHT_ON -> status.lightOn != true
        LIGHT_OFF -> status.lightOn != false
        PAUSE -> status.state == "RUNNING"
        RESUME -> status.state == "PAUSE"
        STOP -> status.state in setOf("RUNNING", "PAUSE", "PREPARE")
    }

    // Only an explicit field in a new status report confirms a change, never cached data.
    fun confirmedBy(report: JSONObject): Boolean = when (this) {
        LIGHT_ON -> report.chamberLight() == true
        LIGHT_OFF -> report.chamberLight() == false
        PAUSE -> report.optString("gcode_state") == "PAUSE"
        RESUME -> report.optString("gcode_state") == "RUNNING"
        STOP -> report.optString("gcode_state") in setOf("IDLE", "FAILED")
    }

    val confirmation: String
        get() = when (this) {
            LIGHT_ON -> "Drucker meldet: Licht an."
            LIGHT_OFF -> "Drucker meldet: Licht aus."
            PAUSE -> "Drucker meldet: Druck pausiert."
            RESUME -> "Drucker meldet: Druck läuft."
            STOP -> "Drucker meldet: Druck nicht mehr aktiv."
        }
}

internal fun JSONObject.hasChamberLight(): Boolean {
    val lights = optJSONArray("lights_report") ?: return false
    return (0 until lights.length()).any { lights.optJSONObject(it)?.optString("node") == "chamber_light" }
}

internal fun JSONObject.chamberLight(): Boolean? {
    val lights = optJSONArray("lights_report") ?: return null
    for (index in 0 until lights.length()) {
        val light = lights.optJSONObject(index) ?: continue
        if (light.optString("node") == "chamber_light") return when (light.optString("mode")) {
            "on" -> true
            "off" -> false
            else -> null
        }
    }
    return null
}

enum class CommandPhase { IDLE, SENDING, WAITING, ACCEPTED, CONFIRMED, REJECTED, UNCONFIRMED }

data class CommandFeedback(
    val phase: CommandPhase = CommandPhase.IDLE,
    val action: PrinterAction? = null,
    val sequence: String = "",
    val connectionId: String? = null,
    val startedAt: Long = 0L,
    val message: String = ""
) {
    val pending: Boolean get() = phase in setOf(CommandPhase.SENDING, CommandPhase.WAITING, CommandPhase.ACCEPTED)

    fun observe(root: JSONObject): CommandFeedback {
        val command = action ?: return this
        if (!pending) return this
        val ack = root.optJSONObject(command.group)
        if (ack != null && ack.optString("command") == command.wireCommand &&
            ack.optString("sequence_id") == sequence && ack.has("result")) {
            return if (ack.optString("result").equals("success", ignoreCase = true))
                copy(phase = CommandPhase.ACCEPTED, message = "Drucker hat Befehl quittiert. Warte auf Status.")
            else copy(phase = CommandPhase.REJECTED, message = "Befehl abgelehnt. Druckerzustand und Developer Mode prüfen.")
        }
        val report = root.optJSONObject("print") ?: return this
        if (report.has("command") && report.optString("command") != "push_status") return this
        return if (command.confirmedBy(report)) copy(phase = CommandPhase.CONFIRMED, message = command.confirmation)
            else this
    }

    fun timeout(): CommandFeedback = if (!pending) this else copy(
        phase = CommandPhase.UNCONFIRMED,
        message = if (phase == CommandPhase.ACCEPTED) "Befehl quittiert, Änderung noch nicht bestätigt. Drucker prüfen."
        else "Keine Bestätigung erhalten. Druckerzustand prüfen."
    )
}

/** Guards against acting on a different print job after a dialog or connection change. */
fun PrinterStatus.samePrintAs(previous: PrinterStatus): Boolean =
    state == previous.state && file == previous.file &&
        jobId == previous.jobId && jobStartedAt == previous.jobStartedAt
