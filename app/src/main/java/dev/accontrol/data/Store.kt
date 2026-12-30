package dev.accontrol.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Saved on the phone, keyed by MAC: known ACs (last IP, key, cipher, your name, supported fields) and the home Wi-Fi name. */
class Store(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ac", Context.MODE_PRIVATE)

    data class Saved(
        val mac: String, val ip: String, val key: String?, val gcm: Boolean, val name: String, val caps: Set<String>,
    )

    fun load(): List<Saved> {
        val raw = prefs.getString("devices", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Saved(
                    mac = o.getString("mac"),
                    ip = o.optString("ip"),
                    key = o.optString("key").ifEmpty { null },
                    gcm = o.optBoolean("gcm"),
                    name = o.optString("name"),
                    caps = o.optJSONArray("caps")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun save(list: List<AcUi>) {
        val arr = JSONArray()
        list.forEach { d ->
            arr.put(JSONObject().apply {
                put("mac", d.mac); put("ip", d.ip); put("key", d.key ?: "")
                put("gcm", d.gcm); put("name", d.name)
                put("caps", JSONArray(d.supported.sorted()))
            })
        }
        prefs.edit().putString("devices", arr.toString()).apply()
    }

    /** Last Wi-Fi name the app could read, shown when Android hides the current one. */
    var lastSsid: String?
        get() = prefs.getString("lastSsid", null)
        set(v) = prefs.edit().putString("lastSsid", v).apply()

    /** Names of the Wi-Fi networks where your ACs have answered. */
    var acNetworks: Set<String>
        get() = prefs.getStringSet("acNetworks", null)?.toSet().orEmpty()
        set(v) = prefs.edit().putStringSet("acNetworks", v).apply()

    /** ACs you removed. They stay away until you search yourself or add them again. */
    var removed: Set<String>
        get() = prefs.getStringSet("removed", null)?.toSet().orEmpty()
        set(v) = prefs.edit().putStringSet("removed", v).apply()

    /**
     * Your names for ACs, keyed by the end of the MAC (as it appears in the AC's
     * hotspot name, e.g. "a1b2c3d4" or "e5f6"). Used for new ACs and hotspot labels.
     */
    fun knownNames(): Map<String, String> {
        val raw = prefs.getString("knownNames", null) ?: return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            o.keys().asSequence().associateWith { o.getString(it) }
        }.getOrDefault(emptyMap())
    }

    fun saveKnownNames(m: Map<String, String>) {
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, v) }
        prefs.edit().putString("knownNames", o.toString()).apply()
    }

    /** Runs [block] once per [flag] for the lifetime of the install. */
    fun once(flag: String, block: () -> Unit) {
        if (prefs.getBoolean(flag, false)) return
        block()
        prefs.edit().putBoolean(flag, true).apply()
    }

    var homeSsid: String?
        get() = prefs.getString("homeSsid", null)
        set(v) = prefs.edit().putString("homeSsid", v).apply()
}
