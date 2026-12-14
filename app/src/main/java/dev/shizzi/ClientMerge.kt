package dev.shizzi

/** Shizzi+: one hotspot device as the helper reports it. Counters are null when the Wi-Fi layer gave none. */
data class MergedClient(
    val mac: String,
    val ips: List<String>,
    val name: String,
    val rxBytes: Long?,
    val txBytes: Long?,
    val connectedSeconds: Long?,
) {

    /** The address to show: IPv4 first, then a non-link-local IPv6. */
    val primaryIp: String
        get() = ips.firstOrNull { ':' !in it }
            ?: ips.firstOrNull { !it.startsWith("fe80", ignoreCase = true) }
            ?: ips.firstOrNull().orEmpty()
}

private val PRESENT_NEIGHBOR_STATES = setOf("REACHABLE", "STALE", "DELAY", "PROBE")

/**
 * Joins what the Wi-Fi layer knows (associated MACs and their counters) with
 * the neighbor table (IP addresses) and tethering's hostnames. When [stations]
 * is null the neighbor table alone decides who is connected.
 */
fun mergeClients(
    stations: List<Nl80211.Station>?,
    neighbors: List<Neighbor>,
    names: Map<String, String>,
): List<MergedClient> {
    val addressesByMac = neighbors
        .filter { neighbor -> neighbor.mac != null && neighbor.state in PRESENT_NEIGHBOR_STATES }
        .groupBy({ neighbor -> neighbor.mac!!.lowercase() }, { neighbor -> neighbor.address })
        .mapValues { (_, addresses) -> addresses.distinct() }

    // An empty station list is not proof nobody is connected (wrong interface, quiet driver): fall back.
    val stationsByMac = stations?.takeIf { it.isNotEmpty() }?.associateBy { station -> station.mac.lowercase() }
    val macs = stationsByMac?.keys ?: addressesByMac.keys

    return macs
        .map { mac ->
            val station = stationsByMac?.get(mac)
            MergedClient(
                mac = mac,
                ips = addressesByMac[mac].orEmpty().sortedBy { address -> ':' in address },
                name = names[mac].orEmpty(),
                rxBytes = station?.rxBytes,
                txBytes = station?.txBytes,
                connectedSeconds = station?.connectedSeconds,
            )
        }
        .sortedWith(compareBy({ client -> client.primaryIp.isEmpty() }, { client -> client.primaryIp }, { client -> client.mac }))
}
