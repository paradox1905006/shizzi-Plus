package dev.shizzi

import org.json.JSONArray
import org.json.JSONObject

/** Shizzi+: what the app remembers about one hotspot device, saved between runs. */
data class KnownDevice(
    val mac: String,
    val hostname: String = "",
    val nickname: String = "",
    val lastIp: String = "",
    val lastSeen: Long = 0,
    val totalRx: Long = 0,
    val totalTx: Long = 0,
    val sessionRx: Long = 0,
    val sessionTx: Long = 0,
    val limitBytes: Long = 0,
    val isBlocked: Boolean = false,
    val isBlockedByLimit: Boolean = false,
    val hasRaw: Boolean = false,
    val rawRx: Long = 0,
    val rawTx: Long = 0,
    val rawConnected: Long = 0,
) {

    val totalBytes: Long get() = totalRx + totalTx

    val raw: RawCounters? get() = if (hasRaw) RawCounters(rawRx, rawTx, rawConnected) else null

    /** Nickname, then the name the device gave, then a short MAC. */
    val title: String
        get() = nickname.ifBlank { hostname }.ifBlank { "Unknown device ${mac.takeLast(5)}" }

    fun toJson(): JSONObject = JSONObject().apply {
        put("mac", mac)
        put("hostname", hostname)
        put("nickname", nickname)
        put("lastIp", lastIp)
        put("lastSeen", lastSeen)
        put("totalRx", totalRx)
        put("totalTx", totalTx)
        put("sessionRx", sessionRx)
        put("sessionTx", sessionTx)
        put("limit", limitBytes)
        put("blocked", isBlocked)
        put("blockedByLimit", isBlockedByLimit)
        put("hasRaw", hasRaw)
        put("rawRx", rawRx)
        put("rawTx", rawTx)
        put("rawConnected", rawConnected)
    }

    companion object {
        fun fromJson(json: JSONObject): KnownDevice = KnownDevice(
            mac = json.getString("mac"),
            hostname = json.optString("hostname"),
            nickname = json.optString("nickname"),
            lastIp = json.optString("lastIp"),
            lastSeen = json.optLong("lastSeen"),
            totalRx = json.optLong("totalRx"),
            totalTx = json.optLong("totalTx"),
            sessionRx = json.optLong("sessionRx"),
            sessionTx = json.optLong("sessionTx"),
            limitBytes = json.optLong("limit"),
            isBlocked = json.optBoolean("blocked"),
            isBlockedByLimit = json.optBoolean("blockedByLimit"),
            hasRaw = json.optBoolean("hasRaw"),
            rawRx = json.optLong("rawRx"),
            rawTx = json.optLong("rawTx"),
            rawConnected = json.optLong("rawConnected"),
        )
    }
}

/** One device's share of a finished session. [rx] is its upload, [tx] its download. */
data class HistoryDevice(val mac: String, val name: String, val rx: Long, val tx: Long)

/** Shizzi+: one finished hotspot session. */
data class HistoryEntry(
    val startedAt: Long,
    val endedAt: Long,
    val bytesDown: Long,
    val bytesUp: Long,
    val peakDevices: Int,
    val endReason: String,
    val devices: List<HistoryDevice>,
) {

    val durationMs: Long get() = (endedAt - startedAt).coerceAtLeast(0)

    fun toJson(): JSONObject = JSONObject().apply {
        put("start", startedAt)
        put("end", endedAt)
        put("down", bytesDown)
        put("up", bytesUp)
        put("peak", peakDevices)
        put("reason", endReason)
        put(
            "devices",
            JSONArray(
                devices.map { device ->
                    JSONObject().apply {
                        put("mac", device.mac)
                        put("name", device.name)
                        put("rx", device.rx)
                        put("tx", device.tx)
                    }
                },
            ),
        )
    }

    companion object {
        fun fromJson(json: JSONObject): HistoryEntry {
            val array = json.optJSONArray("devices") ?: JSONArray()
            return HistoryEntry(
                startedAt = json.optLong("start"),
                endedAt = json.optLong("end"),
                bytesDown = json.optLong("down"),
                bytesUp = json.optLong("up"),
                peakDevices = json.optInt("peak"),
                endReason = json.optString("reason"),
                devices = (0 until array.length()).map { index ->
                    val device = array.getJSONObject(index)
                    HistoryDevice(
                        mac = device.optString("mac"),
                        name = device.optString("name"),
                        rx = device.optLong("rx"),
                        tx = device.optLong("tx"),
                    )
                },
            )
        }
    }
}

/** The helper's answer to getClients, parsed. */
data class ClientSnapshot(
    val interfaceName: String?,
    val usageAvailable: Boolean,
    val usageNote: String,
    val blockAvailable: Boolean,
    val blockNote: String,
    val blockedMacs: Set<String>?,
    val clients: List<SnapshotClient>,
    val error: String?,
    val debug: String,
)

data class SnapshotClient(
    val mac: String,
    val ip: String,
    val name: String,
    val hasStats: Boolean,
    val rx: Long,
    val tx: Long,
    val connectedSeconds: Long,
)

fun parseSnapshot(text: String): ClientSnapshot {
    val json = JSONObject(text)
    val error = json.optString("error").takeIf { json.has("error") && it.isNotEmpty() }
    val clients = json.optJSONArray("clients") ?: JSONArray()
    val blocked = json.optJSONArray("blockedMacs")

    return ClientSnapshot(
        interfaceName = json.optString("iface").takeIf { json.has("iface") && !json.isNull("iface") },
        usageAvailable = json.optBoolean("usageAvailable"),
        usageNote = json.optString("usageNote"),
        blockAvailable = json.optBoolean("blockAvailable"),
        blockNote = json.optString("blockNote"),
        blockedMacs = blocked?.let { array -> (0 until array.length()).map { array.getString(it).lowercase() }.toSet() },
        error = error,
        debug = json.optString("debug"),
        clients = (0 until clients.length()).map { index ->
            val client = clients.getJSONObject(index)
            SnapshotClient(
                mac = client.getString("mac").lowercase(),
                ip = client.optString("ip"),
                name = client.optString("name"),
                hasStats = client.optBoolean("hasStats"),
                rx = client.optLong("rx"),
                tx = client.optLong("tx"),
                connectedSeconds = client.optLong("connected"),
            )
        },
    )
}
