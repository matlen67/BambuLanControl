package de.matlen.bambulancontrol

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AmsStatusTest {
    private fun snapshot() = PrinterStatus().merge(JSONObject("""
        {"gcode_state":"RUNNING","mc_percent":10,"ams":{"ams_exist_bits":"1","tray_exist_bits":"b","tray_now":"1",
          "ams":[{"id":"0","info":"2023","temp":"46.7","humidity":"5","humidity_raw":"17","dry_time":707,
            "tray":[{"id":"0","tray_type":"PLA","tray_color":"000000FF","tray_sub_brands":"PLA Basic"},
                    {"id":"1","tray_type":"PETG","tray_color":"FFFFFFFF"},
                    {"id":"2"},{"id":"3","tray_type":"PLA","tray_color":"F95959FF"}]}]}}
    """))

    @Test fun parsesAms2ProAndSpools() {
        val ams = snapshot().ams
        val unit = ams.units.getValue(0)
        assertEquals("AMS 2 Pro", unit.modelName)
        assertEquals(46.7, unit.temperature!!, 0.001)
        assertEquals(17.0, unit.humidityPercent!!, 0.001)
        assertEquals(1, unit.humidityLevel)
        assertEquals(2, unit.dryingState)
        assertEquals(707, unit.dryingMinutes)
        assertEquals(0L, unit.trays[0]?.rgb)
        assertEquals(0xFFFFFFL, unit.trays[1]?.rgb)
        assertEquals(false, unit.trays[2]?.present)
        assertEquals("PLA Basic", unit.trays[0]?.name)
        assertTrue(ams.isActive(0, 1))
        assertFalse(ams.isActive(0, 0))
    }

    @Test fun preservesNestedDeltasAndPrinterData() {
        val next = snapshot().merge(JSONObject("""
            {"ams":{"ams":[{"id":"0","humidity_raw":"19","tray":[{"id":"3","tray_color":"00FF00FF"}]}]}}
        """))
        val unit = next.ams.units.getValue(0)
        assertEquals(19.0, unit.humidityPercent!!, 0.001)
        assertEquals(46.7, unit.temperature!!, 0.001)
        assertEquals("PLA", unit.trays[3]?.material)
        assertEquals(0x00FF00L, unit.trays[3]?.rgb)
        assertEquals("PETG", unit.trays[1]?.material)
        assertTrue(next.ams.isActive(0, 1))
        assertEquals(10, next.progress)
        assertEquals("RUNNING", next.state)
    }

    @Test fun removalMaskClearsCachedFilamentEvenWithoutTrayArray() {
        val next = snapshot().merge(JSONObject("""{"ams":{"tray_exist_bits":"9","tray_now":"255"}}""")).ams
        assertEquals(false, next.units[0]?.trays?.get(1)?.present)
        assertNull(next.units[0]?.trays?.get(1)?.material)
        assertNull(next.units[0]?.trays?.get(1)?.rgb)
        assertFalse(next.isActive(0, 1))
        assertTrue(next.merge(JSONObject("""{"ams_exist_bits":"0"}""")).units.isEmpty())
    }

    @Test fun newSlotWithUnknownProfileRemainsUnknown() {
        val next = snapshot().merge(JSONObject("""{"ams":{"tray_exist_bits":"f"}}""")).ams
        assertEquals(true, next.units[0]?.trays?.get(2)?.present)
        assertNull(next.units[0]?.trays?.get(2)?.material)
        assertNull(next.units[0]?.trays?.get(2)?.rgb)
    }

    @Test fun noInventedPercentageOrColour() {
        val unit = AmsStatus().merge(JSONObject("""
            {"ams":[{"id":"0","humidity":"2","tray":[{"id":"0","tray_color":"00000000","tray_type":""}]}]}
        """)).units.getValue(0)
        assertNull(unit.humidityPercent)
        assertEquals(4, unit.humidityLevel)
        assertNull(unit.trays[0]?.rgb)
        assertNull(unit.trays[0]?.material)
        assertNull(unit.dryingState)
        assertNull(unit.dryingMinutes)
    }

    @Test fun flatSlotIdAndExternalSpool() {
        val status = AmsStatus().merge(JSONObject("""
            {"ams_exist_bits":"3","tray_exist_bits":"20","tray_now":"5"}
        """))
        assertTrue(status.isActive(1, 1))
        assertFalse(status.isActive(0, 1))
        assertFalse(status.merge(JSONObject("""{"tray_now":"254"}""")).isActive(1, 1))
    }

    @Test fun noAmsDeltaKeepsPreviousAms() {
        val initial = snapshot()
        assertEquals(initial.ams, initial.merge(JSONObject("""{"mc_percent":11}""")).ams)
    }
}
