package de.matlen.bambulancontrol

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ProtocolTest {
    @Test fun cameraAuthenticationLayout() {
        val auth = CameraProtocol.authentication("Abcd1234")
        assertEquals(80, auth.size)
        val header = ByteBuffer.wrap(auth).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, header.int)
        assertEquals(0x3000, header.int)
        assertEquals(0, header.int)
        assertEquals(0, header.int)
        assertArrayEquals("bblp".toByteArray(), auth.copyOfRange(16, 20))
        assertTrue(auth.copyOfRange(20, 48).all { it == 0.toByte() })
        assertArrayEquals("Abcd1234".toByteArray(), auth.copyOfRange(48, 56))
        assertTrue(auth.copyOfRange(56, 80).all { it == 0.toByte() })
    }

    @Test fun readsFrameAcrossShortReads() {
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0x42, 0xff.toByte(), 0xd9.toByte())
        val header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(jpeg.size).array()
        val split = object : ByteArrayInputStream(header + jpeg) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(2, len))
        }
        assertArrayEquals(jpeg, CameraProtocol.readFrame(DataInputStream(split)))
    }
    @Test(expected = IOException::class) fun rejectsHugeFrame() {
        val header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(Int.MAX_VALUE).array()
        CameraProtocol.readFrame(DataInputStream(ByteArrayInputStream(header)))
    }
    @Test(expected = IOException::class) fun rejectsInvalidJpeg() {
        val header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(4).array()
        CameraProtocol.readFrame(DataInputStream(ByteArrayInputStream(header + ByteArray(4))))
    }
    @Test fun mergesPartialStatus() {
        val first = PrinterStatus().merge(JSONObject("""{"gcode_state":"RUNNING","mc_percent":42,"nozzle_temper":219.5,"mc_remaining_time":24,"cooling_fan_speed":"15"}"""))
        val next = first.merge(JSONObject("""{"mc_percent":43,"layer_num":12}"""))
        assertEquals("RUNNING", next.state)
        assertEquals(43, next.progress)
        assertEquals(219.5, next.nozzle!!, 0.001)
        assertEquals(24, next.remainingMinutes)
        assertEquals(100, next.fan)
        assertEquals(12, next.layer)
        assertNull(next.bed)
    }
    @Test fun invalidDeltaDoesNotOverwriteGoodValue() {
        val s = PrinterStatus(progress = 55, nozzle = 20.0)
            .merge(JSONObject("""{"mc_percent":-1,"nozzle_temper":"NaN"}"""))
        assertEquals(55, s.progress)
        assertEquals(20.0, s.nozzle!!, 0.001)
    }
    @Test fun validatesPrivateIpAndCode() {
        assertNull(PrinterConfig("192.168.178.100", "01S123456789", "Abcd1234").validationError())
        assertNotNull(PrinterConfig("8.8.8.8", "01S123456789", "Abcd1234").validationError())
        assertNotNull(PrinterConfig("192.168.178.999", "01S123456789", "Abcd1234").validationError())
        assertNotNull(PrinterConfig("192.168.178.100", "bad/#", "Abcd1234").validationError())
        assertNotNull(PrinterConfig("192.168.178.100", "01S123456789", "short").validationError())
    }
}
