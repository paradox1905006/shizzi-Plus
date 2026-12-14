package dev.shizzi

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Shizzi+: devices, limits, the master cap and session history, kept in app-private storage. */
class ClientStore(context: Context) {

    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun devices(): Map<String, KnownDevice> = runCatching {
        val array = JSONArray(prefs.getString(KEY_DEVICES, "[]"))
        (0 until array.length())
            .map { index -> KnownDevice.fromJson(array.getJSONObject(index)) }
            .associateBy(KnownDevice::mac)
    }.getOrDefault(emptyMap())

    fun saveDevices(devices: Collection<KnownDevice>) {
        prefs.edit().putString(KEY_DEVICES, JSONArray(devices.map(KnownDevice::toJson)).toString()).apply()
    }

    var masterCapBytes: Long
        get() = prefs.getLong(KEY_CAP, 0)
        set(value) = prefs.edit().putLong(KEY_CAP, value).apply()

    fun history(): List<HistoryEntry> = runCatching {
        val array = JSONArray(prefs.getString(KEY_HISTORY, "[]"))
        (0 until array.length()).map { index -> HistoryEntry.fromJson(array.getJSONObject(index)) }
    }.getOrDefault(emptyList())

    /** Newest first, keeping the last [MAX_HISTORY]. */
    fun addHistory(entry: HistoryEntry) {
        val updated = (listOf(entry) + history()).take(MAX_HISTORY)
        prefs.edit().putString(KEY_HISTORY, JSONArray(updated.map(HistoryEntry::toJson)).toString()).apply()
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    private companion object {
        const val FILE = "shizzi_plus_clients"
        const val KEY_DEVICES = "devices"
        const val KEY_CAP = "master_cap_bytes"
        const val KEY_HISTORY = "history"
        const val MAX_HISTORY = 50
    }
}
