package dev.accontrol.data

/** What the UI shows for one AC. */
data class AcUi(
    val mac: String,
    val ip: String,
    val key: String?,
    val gcm: Boolean,
    val name: String,
    /** true once a status reply arrived recently. */
    val online: Boolean = false,
    /** true until the first status attempt finishes. */
    val connecting: Boolean = true,
    val hasStatus: Boolean = false,
    val pow: Int = 0,
    val mod: Int = 1,
    val setTem: Int = 24,
    val wdSpd: Int = 0,
    val temSen: Int? = null,
    val lig: Int = 1,
    /** Advanced fields (SwUpDn, SwingLfRig, Tur, Quiet, SwhSlp, SlpMod, Health, Air, Blo). */
    val extras: Map<String, Int> = emptyMap(),
    /** Fields this AC returned in its last full status reply (cached per MAC). */
    val supported: Set<String> = emptySet(),
) {
    fun supports(field: String) = field in supported
    fun value(field: String): Int = when (field) {
        "Pow" -> pow
        "Mod" -> mod
        "SetTem" -> setTem
        "WdSpd" -> wdSpd
        "Lig" -> lig
        else -> extras[field] ?: 0
    }

    /** Returns a copy with protocol field values applied. */
    fun with(values: Map<String, Int>): AcUi {
        var d = this
        val ex = extras.toMutableMap()
        for ((k, v) in values) when (k) {
            "Pow" -> d = d.copy(pow = v)
            "Mod" -> d = d.copy(mod = v)
            "SetTem" -> d = d.copy(setTem = v)
            "WdSpd" -> d = d.copy(wdSpd = v)
            "Lig" -> d = d.copy(lig = v)
            "TemUn", "TemSen" -> Unit
            else -> ex[k] = v
        }
        return d.copy(extras = ex)
    }

    val running get() = online && pow == 1
    val shortId get() = mac.takeLast(4)
}

/** An unpaired Gree module's own hotspot, seen in a Wi-Fi scan. */
data class Hotspot(val ssid: String, val rssi: Int) {
    val strength: Strength
        get() = when {
            rssi >= -60 -> Strength.Strong
            rssi >= -75 -> Strength.Good
            else -> Strength.Weak
        }

    enum class Strength { Strong, Good, Weak }

    /** Last hex digits of the module's MAC encoded in the hotspot name, if any. */
    val macHint: String?
        get() {
            if (HEX8.matches(ssid)) return ssid.lowercase()
            return HEX4_PART.findAll(ssid).lastOrNull()?.groupValues?.get(1)?.lowercase()
        }

    companion object {
        private val HEX8 = Regex("^[0-9a-fA-F]{8}$")
        private val HEX4_PART = Regex("_([0-9a-fA-F]{4})(?=_|$)")

        fun looksLikeGree(ssid: String): Boolean =
            HEX8.matches(ssid) || ssid.startsWith("GR-AC", ignoreCase = true)
    }
}
