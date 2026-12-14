package dev.shizzi

import android.content.Context

/**
 * Shizzi+: blocks and unblocks Wi-Fi hotspot devices by MAC through the
 * hotspot's own blocked-client list (SoftApConfiguration), which the shell may
 * edit because it holds NETWORK_SETTINGS. Every call goes through reflection:
 * these are @SystemApi methods, absent from the public SDK.
 *
 * Only Wi-Fi hotspot devices can be blocked this way; USB and Ethernet clients
 * have no equivalent list.
 */
class ClientBlocker(private val context: Context) {

    /** MACs currently on the hotspot's blocked list, or null when it cannot be read. */
    fun blockedList(): List<String>? = runCatching {
        val configuration = currentConfiguration()
        blockedOf(configuration)
    }.getOrNull()

    /** Empty when the list now matches the request; otherwise why it could not. */
    fun setBlocked(mac: String, blocked: Boolean): String = runCatching {
        val wanted = mac.lowercase()
        val configuration = currentConfiguration()
        val before = blockedOf(configuration)
        if ((wanted in before) == blocked) return@runCatching ""

        val after = if (blocked) before + wanted else before - wanted
        val updated = rebuilt(configuration, after)

        val wifi = wifiManager()
        val accepted = wifi.javaClass
            .getMethod("setSoftApConfiguration", configurationClass())
            .invoke(wifi, updated) as? Boolean

        if (accepted != true) return@runCatching "Android refused to change the hotspot's blocked list"

        val confirmed = blockedList()
        when {
            confirmed == null -> ""
            (wanted in confirmed) == blocked -> ""
            else -> "the hotspot did not keep the change to its blocked list"
        }
    }.getOrElse { failure -> "${failure.javaClass.simpleName}: ${failure.message ?: failure.cause?.message}" }

    private fun wifiManager(): Any =
        context.getSystemService("wifi") ?: error("wifi service unavailable")

    private fun configurationClass(): Class<*> = Class.forName("android.net.wifi.SoftApConfiguration")

    private fun currentConfiguration(): Any {
        val wifi = wifiManager()
        return wifi.javaClass.getMethod("getSoftApConfiguration").invoke(wifi)
            ?: error("the hotspot has no configuration")
    }

    private fun blockedOf(configuration: Any): List<String> {
        val list = configuration.javaClass.getMethod("getBlockedClientList").invoke(configuration) as? List<*>
        return list.orEmpty().map { entry -> entry.toString().lowercase() }
    }

    private fun rebuilt(configuration: Any, blocked: List<String>): Any {
        val builderClass = Class.forName("android.net.wifi.SoftApConfiguration\$Builder")
        val builder = builderClass.getConstructor(configurationClass()).newInstance(configuration)

        val macClass = Class.forName("android.net.MacAddress")
        val macs = blocked.map { entry -> macClass.getMethod("fromString", String::class.java).invoke(null, entry) }

        builderClass.getMethod("setBlockedClientList", java.util.List::class.java).invoke(builder, macs)
        return builderClass.getMethod("build").invoke(builder) ?: error("could not rebuild the hotspot configuration")
    }
}
