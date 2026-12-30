package dev.accontrol.gree

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * Gree local protocol over UDP. Only scan / bind / status / cmd / wlan are
 * implemented: there is deliberately no firmware-update message anywhere.
 *
 * @param prepare called on every socket before use (e.g. to bind it to the Wi-Fi network).
 */
class GreeClient(
    private val port: Int = 7000,
    private val prepare: (DatagramSocket) -> Unit = {},
) {
    class NoReply : IOException("No reply from AC")
    class BadKey : IOException("Could not decrypt the AC's reply")

    data class Found(
        val ip: String,
        val mac: String,
        val name: String,
        val ver: String,
        val mid: String,
        val gcm: Boolean,
    )

    data class Bound(val key: String, val gcm: Boolean)

    private fun now() = System.currentTimeMillis()

    /**
     * Broadcast (and unicast to known IPs) a scan and collect replies for [windowMs]. [sweep]
     * lists addresses to ask one by one as well, for networks that don't pass broadcasts on.
     */
    suspend fun scan(
        targets: Collection<InetAddress>, windowMs: Long = 2500, sweep: List<InetAddress> = emptyList(),
    ): List<Found> =
        withContext(Dispatchers.IO) {
            val found = LinkedHashMap<String, Found>()
            DatagramSocket().use { s ->
                s.broadcast = true
                prepare(s)
                val msg = """{"t":"scan"}""".toByteArray()
                fun blast() = targets.forEach { a ->
                    runCatching { s.send(DatagramPacket(msg, msg.size, a, port)) }
                }
                blast()
                // Spread out: addresses nobody uses hold up the sending buffer for a moment.
                val sweeping = launch {
                    sweep.chunked(16).forEach { part ->
                        part.forEach { a -> runCatching { s.send(DatagramPacket(msg, msg.size, a, port)) } }
                        delay(60)
                    }
                }
                val start = now()
                var resent = false
                val buf = ByteArray(8192)
                while (now() - start < windowMs) {
                    if (!resent && now() - start > 700) { blast(); resent = true }
                    s.soTimeout = 250
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                    val ip = p.address.hostAddress ?: continue
                    parseScanReply(String(p.data, 0, p.length, Charsets.UTF_8), ip)
                        ?.let { found.putIfAbsent(it.mac, it) }
                }
                sweeping.cancel()
            }
            found.values.toList()
        }

    internal fun parseScanReply(text: String, ip: String): Found? {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (obj.optString("t") != "pack") return null
        val pack = obj.optString("pack").ifEmpty { return null }
        val tag = obj.optString("tag")
        var gcm = false
        val innerText = if (tag.isNotEmpty()) {
            runCatching { GreeCrypto.decryptGcm(pack, tag, GreeCrypto.GENERIC_GCM_KEY) }
                .onSuccess { gcm = true }.getOrNull()
                ?: runCatching { GreeCrypto.decryptEcb(pack, GreeCrypto.GENERIC_KEY) }.getOrNull()
        } else {
            runCatching { GreeCrypto.decryptEcb(pack, GreeCrypto.GENERIC_KEY) }.getOrNull()
        } ?: return null
        val inner = runCatching { JSONObject(innerText) }.getOrNull() ?: return null
        if (inner.optString("t").let { it.isNotEmpty() && it != "dev" }) return null
        val mac = inner.optString("mac").ifEmpty { obj.optString("cid") }.lowercase()
        if (mac.isBlank()) return null
        return Found(
            ip = ip,
            mac = mac,
            name = inner.optString("name"),
            ver = inner.optString("ver"),
            mid = inner.optString("mid"),
            gcm = gcm,
        )
    }

    /** Gets the per-device key. Tries ECB first, then GCM (like greeclimate does). */
    suspend fun bind(ip: String, mac: String, preferGcm: Boolean = false): Bound {
        val inner = Json.obj("mac" to mac, "t" to "bind", "uid" to 0)
        val order = if (preferGcm) listOf(true, false) else listOf(false, true)
        for (gcm in order) {
            val key = if (gcm) GreeCrypto.GENERIC_GCM_KEY else GreeCrypto.GENERIC_KEY
            try {
                val r = exchange(ip, mac, inner, key, gcm, i = 1, timeoutMs = 1500, tries = 2)
                val devKey = r.optString("key")
                if (r.optString("t") == "bindok" && devKey.isNotEmpty()) return Bound(devKey, gcm)
            } catch (_: IOException) {
                // try the other cipher
            }
        }
        throw NoReply()
    }

    suspend fun status(
        ip: String, mac: String, key: String, gcm: Boolean, cols: List<String>,
    ): Map<String, Int> {
        val inner = Json.obj("cols" to cols, "mac" to mac, "t" to "status")
        val r = exchange(ip, mac, inner, key, gcm, i = 0, timeoutMs = 1200, tries = 2)
        val c = r.optJSONArray("cols") ?: throw IOException("Bad status reply")
        val d = r.optJSONArray("dat") ?: throw IOException("Bad status reply")
        val out = HashMap<String, Int>()
        for (n in 0 until minOf(c.length(), d.length())) {
            val v = d.opt(n)
            out[c.optString(n)] = when (v) {
                is Number -> v.toInt()
                is String -> v.toIntOrNull() ?: continue
                else -> continue
            }
        }
        return out
    }

    suspend fun command(
        ip: String, mac: String, key: String, gcm: Boolean, opts: List<String>, values: List<Int>,
    ): Boolean {
        val inner = Json.obj("opt" to opts, "p" to values, "t" to "cmd", "mac" to mac)
        val r = exchange(ip, mac, inner, key, gcm, i = 0, timeoutMs = 1500, tries = 2)
        return r.optInt("r", 200) == 200
    }

    private suspend fun exchange(
        ip: String, mac: String, inner: String, key: String, gcm: Boolean,
        i: Int, timeoutMs: Int, tries: Int,
    ): JSONObject = withContext(Dispatchers.IO) {
        val envelope = if (gcm) {
            val sealed = GreeCrypto.encryptGcm(inner, key)
            Json.obj("cid" to "app", "i" to i, "t" to "pack", "tcid" to mac, "uid" to 0,
                "pack" to sealed.pack, "tag" to sealed.tag)
        } else {
            Json.obj("cid" to "app", "i" to i, "t" to "pack", "tcid" to mac, "uid" to 0,
                "pack" to GreeCrypto.encryptEcb(inner, key))
        }
        val bytes = envelope.toByteArray(Charsets.UTF_8)
        val addr = InetAddress.getByName(ip)
        val buf = ByteArray(8192)
        DatagramSocket().use { s ->
            prepare(s)
            repeat(tries) {
                s.send(DatagramPacket(bytes, bytes.size, addr, port))
                val deadline = now() + timeoutMs
                while (true) {
                    val left = deadline - now()
                    if (left <= 0) break
                    s.soTimeout = left.toInt().coerceAtLeast(1)
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { break }
                    if (p.address != addr) continue
                    val obj = runCatching {
                        JSONObject(String(p.data, 0, p.length, Charsets.UTF_8))
                    }.getOrNull() ?: continue
                    val pack = obj.optString("pack")
                    if (pack.isEmpty()) continue
                    val text = try {
                        if (gcm) GreeCrypto.decryptGcm(pack, obj.optString("tag"), key)
                        else GreeCrypto.decryptEcb(pack, key)
                    } catch (_: Exception) {
                        throw BadKey()
                    }
                    return@withContext runCatching { JSONObject(text) }.getOrNull() ?: throw BadKey()
                }
            }
        }
        throw NoReply()
    }

    /**
     * Step 1 of setup: tell an unpaired module (reached on its own hotspot) to join
     * the home Wi-Fi. Plain, unencrypted JSON. Returns the reply text if any.
     */
    suspend fun sendWlan(
        target: InetAddress, ssid: String, password: String, socketPrep: (DatagramSocket) -> Unit,
    ): String? = withContext(Dispatchers.IO) {
        val msg = Json.obj("psw" to password, "ssid" to ssid, "t" to "wlan").toByteArray(Charsets.UTF_8)
        val buf = ByteArray(4096)
        DatagramSocket().use { s ->
            socketPrep(s)
            repeat(3) {
                runCatching { s.send(DatagramPacket(msg, msg.size, target, port)) }
                s.soTimeout = 1500
                val p = DatagramPacket(buf, buf.size)
                try {
                    s.receive(p)
                    return@withContext String(p.data, 0, p.length, Charsets.UTF_8)
                } catch (_: SocketTimeoutException) {
                } catch (_: IOException) {
                    // the hotspot may vanish as soon as the module accepts the details
                    return@withContext null
                }
            }
        }
        null
    }

    companion object {
        val CORE_COLS = listOf("Pow", "Mod", "SetTem", "WdSpd", "TemSen", "Lig")
        val ADVANCED_COLS = listOf("SwUpDn", "SwingLfRig", "Tur", "Quiet", "SwhSlp", "SlpMod", "Health", "Air", "Blo")
        val STATUS_COLS = CORE_COLS + ADVANCED_COLS
    }
}
