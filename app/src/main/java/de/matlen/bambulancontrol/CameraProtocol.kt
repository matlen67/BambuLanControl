package de.matlen.bambulancontrol

import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

object CameraProtocol {
    fun authentication(code: String): ByteArray {
        require(code.matches(Regex("[!-~]{8}")))
        return ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(64); putInt(0x3000); putInt(0); putInt(0)
            put("bblp".toByteArray(Charsets.US_ASCII))
            position(48)
            put(code.toByteArray(Charsets.US_ASCII))
        }.array()
    }

    fun readFrame(input: DataInputStream): ByteArray {
        val header = ByteArray(16)
        input.readFully(header)
        val length = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).int
        if (length !in 4..4_194_304) throw IOException("Invalid camera frame length")
        val jpeg = ByteArray(length)
        input.readFully(jpeg)
        if (jpeg[0] != 0xff.toByte() || jpeg[1] != 0xd8.toByte() ||
            jpeg[length - 2] != 0xff.toByte() || jpeg[length - 1] != 0xd9.toByte())
            throw IOException("Invalid JPEG frame")
        return jpeg
    }
}
