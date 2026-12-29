package de.matlen.bambulancontrol

import org.json.JSONObject
import java.util.Locale

enum class PrintEventKind { FINISHED, ERROR }
data class PrintEvent(val kind: PrintEventKind, val title: String, val detail: String)

/** Reducer stays alive across MQTT reconnects. Missing delta fields are not clears. */
class PrintEventDetector {
    private var watchedPrint = false
    private var rememberedFile: String? = null
    private var knownError: Long? = null
    private var knownHms = emptySet<String>()

    fun accept(status: PrinterStatus): List<PrintEvent> {
        val events = mutableListOf<PrintEvent>()
        val issues = mutableListOf<String>()
        val state = status.state
        if (state in setOf("PREPARE", "RUNNING", "PAUSE")) {
            watchedPrint = true
            rememberedFile = status.file ?: rememberedFile
        } else if (state == "FINISH" && watchedPrint) {
            events += PrintEvent(PrintEventKind.FINISHED, "Druck fertig",
                status.file ?: rememberedFile ?: "Der Drucker hat den Druck beendet.")
            watchedPrint = false
            rememberedFile = null
        } else if (state == "FAILED" && watchedPrint) {
            // Some P1 firmware also reports FAILED on manual cancellation.
            issues += "Druck fehlgeschlagen oder abgebrochen."
            watchedPrint = false
            rememberedFile = null
        } else if (state == "IDLE") {
            watchedPrint = false
            rememberedFile = null
        }

        status.error?.let { error ->
            if (error != 0L && error != knownError)
                issues += "Druckfehler: 0x" + (error and 0xFFFFFFFFL).toString(16).uppercase(Locale.ROOT)
            knownError = error
        }
        status.hmsErrors?.let { errors ->
            val newErrors = (errors - knownHms).sorted()
            if (newErrors.isNotEmpty()) issues += newErrors.map { "HMS: $it" }
            knownHms = errors
        }
        if (issues.isNotEmpty()) events += PrintEvent(PrintEventKind.ERROR,
            if (state == "FAILED") "Druck nicht erfolgreich beendet" else "Drucker meldet Fehler",
            listOfNotNull(status.file, issues.joinToString("\n")).joinToString("\n"))
        return events
    }
}

/** HMS code bits 16–31 describe severity: 1 fatal, 2 serious, 3 common, 4 information. */
internal fun JSONObject.hmsErrors(previous: Set<String>?): Set<String>? {
    val array = optJSONArray("hms") ?: return previous
    val result = mutableSetOf<String>()
    for (index in 0 until array.length()) {
        val entry = array.optJSONObject(index) ?: continue
        val attr = entry.optString("attr").toLongOrNull() ?: continue
        val code = entry.optString("code").toLongOrNull() ?: continue
        val level = ((code and 0xFFFFFFFFL) shr 16).toInt()
        if (level in 1..2) {
            result += String.format(Locale.ROOT, "%04X_%04X_%04X_%04X",
                (attr shr 16) and 0xFFFFL, attr and 0xFFFFL,
                (code shr 16) and 0xFFFFL, code and 0xFFFFL)
        }
    }
    return result
}
