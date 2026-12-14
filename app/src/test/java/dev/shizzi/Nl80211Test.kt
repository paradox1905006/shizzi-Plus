package dev.shizzi

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Nl80211Test {

    private fun attribute(type: Int, value: ByteArray, isNested: Boolean = false): ByteArray {
        val length = 4 + value.size
        val buffer = ByteBuffer.allocate((length + 3) and 3.inv()).order(ByteOrder.nativeOrder())
        buffer.putShort(length.toShort())
        buffer.putShort((type or if (isNested) 0x8000 else 0).toShort())
        buffer.put(value)
        return buffer.array()
    }

    private fun message(type: Int, payload: ByteArray): ByteArray {
        val buffer = ByteBuffer.allocate(16 + payload.size).order(ByteOrder.nativeOrder())
        buffer.putInt(16 + payload.size).putShort(type.toShort()).putShort(2).putInt(1).putInt(0).put(payload)
        return buffer.array()
    }

    private fun u32(value: Long) = ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).putInt(value.toInt()).array()
    private fun u64(value: Long) = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(value).array()

    @Test
    fun `family request carries the name`() {
        val request = Nl80211.buildGetFamily(7, "nl80211")
        assertEquals(request.size, ByteBuffer.wrap(request).order(ByteOrder.nativeOrder()).int)
        assertTrue(String(request, Charsets.US_ASCII).contains("nl80211"))
    }

    @Test
    fun `station dump prefers 64-bit counters`() {
        val info = attribute(16, u32(120)) + attribute(2, u32(1)) + attribute(3, u32(2)) +
            attribute(23, u64(5_000_000_000)) + attribute(24, u64(7_000_000_000))
        val payload = byteArrayOf(19, 0, 0, 0) +
            attribute(6, byteArrayOf(0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte(), 0xdd.toByte(), 0xee.toByte(), 0xff.toByte())) +
            attribute(21, info, isNested = true)

        val parsed = Nl80211.parseStations(message(0x1c, payload) + message(3, u32(0)))

        assertTrue(parsed.isDone)
        assertEquals(listOf(Nl80211.Station("aa:bb:cc:dd:ee:ff", 5_000_000_000, 7_000_000_000, 120)), parsed.stations)
    }

    @Test
    fun `kernel refusal is reported as errno`() {
        val parsed = Nl80211.parseStations(message(2, u32(-1) + ByteArray(16)))
        assertEquals(1, parsed.errno)
        assertNull(Nl80211.parseFamilyId(message(2, u32(-2) + ByteArray(16))))
    }
}
