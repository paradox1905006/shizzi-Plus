package dev.shizzi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClientMergeTest {

    private val neighbors = listOf(
        Neighbor("192.168.43.10", "aa:bb:cc:dd:ee:01", "REACHABLE"),
        Neighbor("fe80::1", "aa:bb:cc:dd:ee:01", "STALE"),
        Neighbor("192.168.43.11", "aa:bb:cc:dd:ee:02", "FAILED"),
        Neighbor("192.168.43.12", null, "INCOMPLETE"),
    )

    @Test
    fun `stations decide who is connected and neighbors add addresses`() {
        val stations = listOf(
            Nl80211.Station("AA:BB:CC:DD:EE:01", 10, 20, 30),
            Nl80211.Station("aa:bb:cc:dd:ee:02", 1, 2, 3),
        )

        val merged = mergeClients(stations, neighbors, mapOf("aa:bb:cc:dd:ee:01" to "Pixel"))

        assertEquals(listOf("aa:bb:cc:dd:ee:01", "aa:bb:cc:dd:ee:02"), merged.map(MergedClient::mac))
        assertEquals("192.168.43.10", merged[0].primaryIp)
        assertEquals("Pixel", merged[0].name)
        assertEquals(10L, merged[0].rxBytes)
        assertEquals("", merged[1].primaryIp)
    }

    @Test
    fun `without stations the neighbor table decides and counters are absent`() {
        val merged = mergeClients(null, neighbors, emptyMap())

        assertEquals(listOf("aa:bb:cc:dd:ee:01"), merged.map(MergedClient::mac))
        assertNull(merged[0].rxBytes)
    }

    @Test
    fun `an empty station list falls back to the neighbor table`() {
        val merged = mergeClients(emptyList(), neighbors, emptyMap())

        assertEquals(listOf("aa:bb:cc:dd:ee:01"), merged.map(MergedClient::mac))
    }
}
