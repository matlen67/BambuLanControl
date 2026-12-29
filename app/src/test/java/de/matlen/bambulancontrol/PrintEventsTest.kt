package de.matlen.bambulancontrol

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PrintEventsTest {
    @Test fun oldFinishAtStartupDoesNotNotify() {
        val detector = PrintEventDetector()
        assertTrue(detector.accept(PrinterStatus(state = "FINISH", file = "old.3mf")).isEmpty())
    }

    @Test fun finishNotifiesOncePerObservedPrint() {
        val detector = PrintEventDetector()
        assertTrue(detector.accept(PrinterStatus(state = "RUNNING", file = "test.3mf")).isEmpty())
        val finished = PrinterStatus(state = "FINISH", file = "test.3mf")
        val event = detector.accept(finished).single()
        assertEquals(PrintEventKind.FINISHED, event.kind)
        assertEquals("test.3mf", event.detail)
        assertTrue(detector.accept(finished).isEmpty())
        detector.accept(PrinterStatus(state = "RUNNING", file = "test.3mf"))
        assertEquals(PrintEventKind.FINISHED, detector.accept(finished).single().kind)
    }

    @Test fun pauseAndReconnectDoNotResetWatchedPrint() {
        val detector = PrintEventDetector()
        detector.accept(PrinterStatus(state = "RUNNING", file = "test.3mf"))
        detector.accept(PrinterStatus(state = "PAUSE"))
        detector.accept(PrinterStatus())
        assertEquals("test.3mf", detector.accept(PrinterStatus(state = "FINISH")).single().detail)
    }

    @Test fun idleAfterCancelDoesNotProduceFinish() {
        val detector = PrintEventDetector()
        detector.accept(PrinterStatus(state = "RUNNING"))
        detector.accept(PrinterStatus(state = "IDLE"))
        assertTrue(detector.accept(PrinterStatus(state = "FINISH")).isEmpty())
    }

    @Test fun repeatedErrorOnlyNotifiesOnceUntilCleared() {
        val detector = PrintEventDetector()
        val error = PrinterStatus(error = 1234L)
        assertEquals(PrintEventKind.ERROR, detector.accept(error).single().kind)
        assertTrue(detector.accept(error).isEmpty())
        detector.accept(PrinterStatus())
        assertTrue(detector.accept(error).isEmpty())
        assertTrue(detector.accept(PrinterStatus(error = 0L)).isEmpty())
        assertEquals(PrintEventKind.ERROR, detector.accept(error).single().kind)
    }

    @Test fun failureAndErrorInOneReportProduceOneEvent() {
        val detector = PrintEventDetector()
        detector.accept(PrinterStatus(state = "RUNNING"))
        val events = detector.accept(PrinterStatus(state = "FAILED", error = 12L))
        assertEquals(1, events.size)
        assertEquals(PrintEventKind.ERROR, events[0].kind)
        assertTrue(events[0].detail.contains("abgebrochen"))
        assertTrue(events[0].detail.contains("0xC"))
    }

    @Test fun hmsSeriousAndFatalOnlyAndMissingArrayIsNotAClear() {
        val initial = PrinterStatus().merge(JSONObject("""
            {"hms":[{"attr":50336256,"code":131073},{"attr":50336256,"code":196609},{"attr":50336256,"code":262145}]}
        """))
        assertEquals(setOf("0300_1200_0002_0001"), initial.hmsErrors)
        val detector = PrintEventDetector()
        assertEquals(PrintEventKind.ERROR, detector.accept(initial).single().kind)
        val next = initial.merge(JSONObject("""{"mc_percent":12}"""))
        assertEquals(initial.hmsErrors, next.hmsErrors)
        assertTrue(detector.accept(next).isEmpty())
        val cleared = next.merge(JSONObject("""{"hms":[]}"""))
        assertTrue(cleared.hmsErrors!!.isEmpty())
        assertTrue(detector.accept(cleared).isEmpty())
        assertEquals(PrintEventKind.ERROR, detector.accept(initial).single().kind)
    }
}
