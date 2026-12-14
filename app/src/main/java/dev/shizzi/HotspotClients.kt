package dev.shizzi

import android.content.Context
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shizzi+: runs in the Shizuku shell process and answers what the app asks about
 * hotspot devices. It is stateless apart from a hostname cache, so the app does
 * all accounting.
 */
class HotspotClients(private val context: Context) {

    private val inspector = UpstreamInspector()
    private val directory = ClientDirectory(context)
    private val stations = StationReader()
    private val blocker = ClientBlocker(context)

    fun snapshotJson(): String {
        runCatching { directory.ensureRegistered() }

        val tethering = inspector.observe()
        val tethered = if (tethering.didTimeout) emptyMap() else typedTetheredInterfacesOrGuess(tethering.rawOutput)
        val candidates = hotspotInterfaces(tethered)

        val neighbors = candidates.flatMap { name ->
            runCatching { parseNeighbors(inspector.observeNeighbors(name).rawOutput) }.getOrDefault(emptyList())
        }

        var stationInterface: String? = null
        var stationList: List<Nl80211.Station>? = null
        var stationError: String? = null
        for (name in candidates) {
            val result = stations.read(name)
            val list = result.getOrNull()
            if (list == null) {
                stationError = stationError ?: result.exceptionOrNull()?.message
                continue
            }
            if (stationList == null || (stationList.isEmpty() && list.isNotEmpty())) {
                stationList = list
                stationInterface = name
            }
        }

        val clients = mergeClients(stationList, neighbors, directory.names())
        val blocked = blocker.blockedList()

        val debug = "tethered=$tethered, hotspot interfaces=$candidates, neighbors=${neighbors.size}, " +
            when {
                stationList != null -> "wifi stations=${stationList.size} on $stationInterface"
                else -> "wifi stations unavailable (${stationError ?: "no interface"})"
            }

        return JSONObject().apply {
            put("iface", stationInterface ?: candidates.firstOrNull() ?: JSONObject.NULL)
            put("usageAvailable", stationList != null)
            put("usageNote", usageNote(candidates, stationError))
            put("blockAvailable", blocked != null)
            put(
                "blockNote",
                if (blocked != null) "" else "This device does not let the shell read the hotspot's blocked list.",
            )
            put("blockedMacs", blocked?.let { JSONArray(it) } ?: JSONObject.NULL)
            put("debug", debug)
            put("clients", JSONArray(clients.map(::clientJson)))
        }.toString()
    }

    /**
     * Tethering's own typing first; interfaces it could not type (or typed as
     * Ethernet because no regex claimed them) are kept when their name looks
     * like a hotspot, and /sys/class/net is the last resort.
     */
    private fun hotspotInterfaces(tethered: Map<String, TetheringType?>): List<String> {
        val typed = tethered.filterValues { type -> type == TetheringType.WIFI }.keys.toList()
        if (typed.isNotEmpty()) return typed

        val named = tethered.keys.filter { name -> HOTSPOT_NAME.matches(name) }
        if (named.isNotEmpty()) return named

        val untyped = tethered.filterValues { type -> type == null }.keys.toList()
        if (untyped.isNotEmpty()) return untyped

        return java.io.File("/sys/class/net").list().orEmpty()
            .filter { name -> HOTSPOT_NAME.matches(name) }
            .filter { name -> runCatching { java.io.File("/sys/class/net/$name/operstate").readText().trim() }.getOrNull() != "down" }
    }

    fun setBlocked(mac: String, blocked: Boolean): String = blocker.setBlocked(mac, blocked)

    private fun usageNote(candidates: List<String>, stationError: String?): String = when {
        candidates.isEmpty() -> "The Wi-Fi hotspot is off, or its interface could not be found."
        stationError != null -> "Per-device data usage is unavailable: $stationError"
        else -> ""
    }

    private companion object {
        val HOTSPOT_NAME = Regex("""^(ap\d+|swlan\d+|softap\d*|wlan[1-9]\d*)$""")
    }

    private fun clientJson(client: MergedClient): JSONObject = JSONObject().apply {
        put("mac", client.mac)
        put("ip", client.primaryIp)
        put("name", client.name)
        put("hasStats", client.rxBytes != null && client.txBytes != null)
        put("rx", client.rxBytes ?: 0L)
        put("tx", client.txBytes ?: 0L)
        put("connected", client.connectedSeconds ?: 0L)
    }
}

/** Hostnames tethering learned from DHCP, keyed by lower-case MAC, from TetheringEventCallback.onClientsChanged. */
class ClientDirectory(private val context: Context) {

    @Volatile
    private var known = emptyMap<String, String>()

    private var callback: Any? = null

    fun names(): Map<String, String> = known

    fun ensureRegistered() {
        if (callback != null) return

        val callbackClass = Class.forName(CALLBACK_CLASS)
        val proxy = Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { self, method, args ->
            when (method.name) {
                "onClientsChanged" -> runCatching { known = namesIn(args?.firstOrNull() as? Collection<*>) }
                "hashCode" -> return@newProxyInstance System.identityHashCode(self)
                "equals" -> return@newProxyInstance self === args?.firstOrNull()
                "toString" -> return@newProxyInstance "ClientDirectory"
            }
            null
        }

        val manager = context.getSystemService("tethering") ?: error("tethering service unavailable")
        manager.javaClass
            .getMethod("registerTetheringEventCallback", Executor::class.java, callbackClass)
            .invoke(manager, Executor { command -> command.run() }, proxy)
        callback = proxy
    }

    private fun namesIn(clients: Collection<*>?): Map<String, String> {
        val result = mutableMapOf<String, String>()
        clients.orEmpty().filterNotNull().forEach { client ->
            val mac = client.javaClass.getMethod("getMacAddress").invoke(client)?.toString()?.lowercase()
                ?: return@forEach
            val addresses = client.javaClass.getMethod("getAddresses").invoke(client) as? List<*>
            val hostname = addresses.orEmpty().filterNotNull().firstNotNullOfOrNull { info ->
                (info.javaClass.getMethod("getHostname").invoke(info) as? String)?.takeIf(String::isNotBlank)
            }
            if (hostname != null) result[mac] = hostname
        }
        return result
    }

    private companion object {
        const val CALLBACK_CLASS = "android.net.TetheringManager\$TetheringEventCallback"
    }
}
