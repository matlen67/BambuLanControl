package de.matlen.bambulancontrol

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PrinterCommandTest {
    @Test fun printCommandsUseExplicitEmptyParameter() {
        for (command in listOf(PrinterAction.PAUSE, PrinterAction.RESUME, PrinterAction.STOP)) {
            val body = command.payload("123").getJSONObject("print")
            assertEquals(command.wireCommand, body.getString("command"))
            assertEquals("123", body.getString("sequence_id"))
            assertEquals("", body.getString("param"))
        }
    }

    @Test fun lightsUseChamberLight() {
        for ((action, mode) in listOf(PrinterAction.LIGHT_ON to "on", PrinterAction.LIGHT_OFF to "off")) {
            val body = action.payload("42").getJSONObject("system")
            assertEquals("ledctrl", body.getString("command"))
            assertEquals("chamber_light", body.getString("led_node"))
            assertEquals(mode, body.getString("led_mode"))
        }
    }

    @Test fun lightDeltaKeepsPreviousValueWhenMissing() {
        val s = PrinterStatus().merge(JSONObject("""{"lights_report":[{"node":"chamber_light","mode":"on"}]}"""))
        assertEquals(true, s.lightOn)
        assertEquals(true, s.merge(JSONObject("""{"mc_percent":12}""")).lightOn)
        assertEquals(false, s.merge(JSONObject("""{"lights_report":[{"node":"chamber_light","mode":"off"}]}""")).lightOn)
    }

    @Test fun printActionsOnlyEnabledInSuitableStates() {
        val running = PrinterStatus(state = "RUNNING")
        val paused = PrinterStatus(state = "PAUSE")
        val idle = PrinterStatus(state = "IDLE")
        assertTrue(PrinterAction.PAUSE.allowed(running))
        assertFalse(PrinterAction.RESUME.allowed(running))
        assertTrue(PrinterAction.RESUME.allowed(paused))
        assertTrue(PrinterAction.STOP.allowed(paused))
        assertFalse(PrinterAction.STOP.allowed(idle))
        assertFalse(PrinterAction.PAUSE.allowed(idle))
    }

    @Test fun ackAloneDoesNotConfirmAction() {
        val pending = CommandFeedback(CommandPhase.WAITING, PrinterAction.PAUSE, "42")
        val accepted = pending.observe(JSONObject("""{"print":{"command":"pause","sequence_id":"42","result":"success"}}"""))
        assertEquals(CommandPhase.ACCEPTED, accepted.phase)
        val confirmed = accepted.observe(JSONObject("""{"print":{"command":"push_status","gcode_state":"PAUSE"}}"""))
        assertEquals(CommandPhase.CONFIRMED, confirmed.phase)
    }

    @Test fun unrelatedAckDoesNotChangeFeedback() {
        val pending = CommandFeedback(CommandPhase.WAITING, PrinterAction.PAUSE, "42")
        val other = JSONObject("""{"print":{"command":"pause","sequence_id":"43","result":"success"}}""")
        assertEquals(pending, pending.observe(other))
    }

    @Test fun rejectionAndTimeoutNotSuccess() {
        val pending = CommandFeedback(CommandPhase.WAITING, PrinterAction.STOP, "7")
        val denied = pending.observe(JSONObject("""{"print":{"command":"stop","sequence_id":"7","result":"fail"}}"""))
        assertEquals(CommandPhase.REJECTED, denied.phase)
        assertEquals(CommandPhase.UNCONFIRMED, pending.timeout().phase)
        assertEquals(pending, pending.observe(JSONObject("""{"print":{"command":"push_status","gcode_state":"FINISH"}}""")))
    }

    @Test fun lightsRequireCorrectNodeAndActualStatus() {
        val pending = CommandFeedback(CommandPhase.WAITING, PrinterAction.LIGHT_ON, "42")
        val unrelated = JSONObject("""{"print":{"lights_report":[{"node":"work_light","mode":"on"}]}}""")
        assertEquals(pending, pending.observe(unrelated))
        val relevant = JSONObject("""{"print":{"lights_report":[{"node":"chamber_light","mode":"on"}]}}""")
        assertEquals(CommandPhase.CONFIRMED, pending.observe(relevant).phase)
    }

    @Test fun capturedJobMustStillMatch() {
        val old = PrinterStatus(state = "RUNNING", file = "test.3mf", jobId = "22", jobStartedAt = "100")
        assertTrue(old.copy(progress = 12).samePrintAs(old))
        assertFalse(old.copy(jobId = "23").samePrintAs(old))
        assertFalse(old.copy(jobStartedAt = "200").samePrintAs(old))
        assertFalse(old.copy(state = "PAUSE").samePrintAs(old))
    }
}
