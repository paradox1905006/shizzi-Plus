package dev.shizzi

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Shizzi+: reads per-station byte counters for the Wi-Fi hotspot over generic
 * netlink (the same data `iw dev <iface> station dump` prints). Pure byte
 * building and parsing lives here so it can be unit tested; the socket is in
 * [StationReader].
 *
 * These counters are kept by the Wi-Fi layer per associated MAC, so they are
 * not affected by the NAT that hides hotspot clients from the datapath.
 */
object Nl80211 {

    const val NLM_F_REQUEST = 0x1
    const val NLM_F_DUMP = 0x300

    private const val NLMSG_ERROR = 2
    private const val NLMSG_DONE = 3
    private const val GENL_ID_CTRL = 0x10
    private const val CTRL_CMD_GETFAMILY = 3
    private const val CTRL_ATTR_FAMILY_ID = 1
    private const val CTRL_ATTR_FAMILY_NAME = 2

    private const val NL80211_CMD_GET_STATION = 17
    private const val NL80211_ATTR_IFINDEX = 3
    private const val NL80211_ATTR_MAC = 6
    private const val NL80211_ATTR_STA_INFO = 21

    private const val STA_INFO_RX_BYTES = 2
    private const val STA_INFO_TX_BYTES = 3
    private const val STA_INFO_CONNECTED_TIME = 16
    private const val STA_INFO_RX_BYTES64 = 23
    private const val STA_INFO_TX_BYTES64 = 24

    private const val NLA_TYPE_MASK = 0x3fff
    private const val HEADER_SIZE = 16
    private const val GENL_HEADER_SIZE = 4

    /** One associated station. [rxBytes] came from the device (its upload); [txBytes] went to it (its download). */
    data class Station(val mac: String, val rxBytes: Long, val txBytes: Long, val connectedSeconds: Long)

    /** [errno] is positive when the kernel refused the request (for example 1 = EPERM). */
    data class Parsed(val stations: List<Station>, val isDone: Boolean, val errno: Int?)

    fun buildGetFamily(seq: Int, name: String): ByteArray {
        val nameBytes = name.toByteArray(Charsets.US_ASCII) + 0
        return message(
            type = GENL_ID_CTRL,
            flags = NLM_F_REQUEST,
            seq = seq,
            cmd = CTRL_CMD_GETFAMILY,
            version = 1,
            attributes = attribute(CTRL_ATTR_FAMILY_NAME, nameBytes),
        )
    }

    fun buildDumpStations(familyId: Int, seq: Int, ifindex: Int): ByteArray {
        val index = ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).putInt(ifindex).array()
        return message(
            type = familyId,
            flags = NLM_F_REQUEST or NLM_F_DUMP,
            seq = seq,
            cmd = NL80211_CMD_GET_STATION,
            version = 0,
            attributes = attribute(NL80211_ATTR_IFINDEX, index),
        )
    }

    /** The family id in a GETFAMILY reply, or null when the reply is an error or has none. */
    fun parseFamilyId(response: ByteArray): Int? {
        var id: Int? = null
        forEachMessage(response) { type, payload ->
            if (type == GENL_ID_CTRL && payload.size >= GENL_HEADER_SIZE) {
                forEachAttribute(payload, GENL_HEADER_SIZE) { attrType, value ->
                    if (attrType == CTRL_ATTR_FAMILY_ID && value.size >= 2) {
                        id = value.u16(0)
                    }
                }
            }
        }
        return id
    }

    /** Parses one datagram of a station dump; call again with each further datagram until [Parsed.isDone]. */
    fun parseStations(response: ByteArray): Parsed {
        val stations = mutableListOf<Station>()
        var isDone = false
        var errno: Int? = null

        forEachMessage(response) { type, payload ->
            when (type) {
                NLMSG_DONE -> isDone = true
                NLMSG_ERROR -> {
                    val code = if (payload.size >= 4) payload.i32(0) else 0
                    if (code < 0) errno = -code
                    isDone = true
                }
                else -> if (payload.size >= GENL_HEADER_SIZE) {
                    stationIn(payload)?.let(stations::add)
                }
            }
        }
        return Parsed(stations, isDone, errno)
    }

    private fun stationIn(payload: ByteArray): Station? {
        var mac: String? = null
        var info: ByteArray? = null
        forEachAttribute(payload, GENL_HEADER_SIZE) { type, value ->
            when (type) {
                NL80211_ATTR_MAC -> if (value.size >= 6) mac = macString(value)
                NL80211_ATTR_STA_INFO -> info = value
            }
        }
        val address = mac ?: return null

        var rx32 = 0L
        var tx32 = 0L
        var rx64: Long? = null
        var tx64: Long? = null
        var connected = 0L
        info?.let { nested ->
            forEachAttribute(nested, 0) { type, value ->
                when (type) {
                    STA_INFO_RX_BYTES -> if (value.size >= 4) rx32 = value.u32(0)
                    STA_INFO_TX_BYTES -> if (value.size >= 4) tx32 = value.u32(0)
                    STA_INFO_RX_BYTES64 -> if (value.size >= 8) rx64 = value.u64(0)
                    STA_INFO_TX_BYTES64 -> if (value.size >= 8) tx64 = value.u64(0)
                    STA_INFO_CONNECTED_TIME -> if (value.size >= 4) connected = value.u32(0)
                }
            }
        }
        return Station(address, rx64 ?: rx32, tx64 ?: tx32, connected)
    }

    private fun message(type: Int, flags: Int, seq: Int, cmd: Int, version: Int, attributes: ByteArray): ByteArray {
        val total = HEADER_SIZE + GENL_HEADER_SIZE + attributes.size
        val buffer = ByteBuffer.allocate(total).order(ByteOrder.nativeOrder())
        buffer.putInt(total)
        buffer.putShort(type.toShort())
        buffer.putShort(flags.toShort())
        buffer.putInt(seq)
        buffer.putInt(0)
        buffer.put(cmd.toByte())
        buffer.put(version.toByte())
        buffer.putShort(0)
        buffer.put(attributes)
        return buffer.array()
    }

    private fun attribute(type: Int, value: ByteArray): ByteArray {
        val length = 4 + value.size
        val padded = (length + 3) and 3.inv()
        val buffer = ByteBuffer.allocate(padded).order(ByteOrder.nativeOrder())
        buffer.putShort(length.toShort())
        buffer.putShort(type.toShort())
        buffer.put(value)
        return buffer.array()
    }

    /** Calls [onMessage] with each message's type and payload (everything after the 16-byte header). */
    private fun forEachMessage(data: ByteArray, onMessage: (type: Int, payload: ByteArray) -> Unit) {
        var offset = 0
        while (offset + HEADER_SIZE <= data.size) {
            val length = data.u32(offset).toInt()
            if (length < HEADER_SIZE || offset + length > data.size) return
            val type = data.u16(offset + 4)
            onMessage(type, data.copyOfRange(offset + HEADER_SIZE, offset + length))
            offset += (length + 3) and 3.inv()
        }
    }

    private fun forEachAttribute(data: ByteArray, start: Int, onAttribute: (type: Int, value: ByteArray) -> Unit) {
        var offset = start
        while (offset + 4 <= data.size) {
            val length = data.u16(offset)
            if (length < 4 || offset + length > data.size) return
            val type = data.u16(offset + 2) and NLA_TYPE_MASK
            onAttribute(type, data.copyOfRange(offset + 4, offset + length))
            offset += (length + 3) and 3.inv()
        }
    }

    private fun macString(value: ByteArray): String =
        (0 until 6).joinToString(":") { index -> "%02x".format(value[index].toInt() and 0xff) }

    private fun ByteArray.buffer(offset: Int) = ByteBuffer.wrap(this).order(ByteOrder.nativeOrder()).position(offset)
    private fun ByteArray.u16(offset: Int): Int = (buffer(offset) as ByteBuffer).short.toInt() and 0xffff
    private fun ByteArray.i32(offset: Int): Int = (buffer(offset) as ByteBuffer).int
    private fun ByteArray.u32(offset: Int): Long = (buffer(offset) as ByteBuffer).int.toLong() and 0xffffffffL
    private fun ByteArray.u64(offset: Int): Long = (buffer(offset) as ByteBuffer).long
}
