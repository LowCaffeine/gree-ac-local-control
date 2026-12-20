package dev.accontrol.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress

class NetHelper(context: Context) {
    private val app = context.applicationContext
    val cm = app.getSystemService(ConnectivityManager::class.java)
    val wm = app.getSystemService(WifiManager::class.java)

    /** The home Wi-Fi network (preferring the active one), so sockets skip mobile data / VPN routing. */
    @Suppress("DEPRECATION")
    fun wifiNetwork(): Network? {
        cm.activeNetwork?.let { n ->
            if (cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) return n
        }
        return cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } ?: cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    fun isOnWifi(): Boolean = wifiNetwork() != null

    fun bindToWifi(s: DatagramSocket) {
        val n = wifiNetwork() ?: return
        runCatching { n.bindSocket(s) }
    }

    /** Subnet broadcast address(es) of the Wi-Fi link, plus the limited broadcast. */
    fun broadcastTargets(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        wifiNetwork()?.let { n ->
            cm.getLinkProperties(n)?.linkAddresses?.forEach { la ->
                val a = la.address
                if (a is Inet4Address && la.prefixLength in 8..30) {
                    val ip = a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xff) }
                    val mask = if (la.prefixLength == 0) 0 else (-1 shl (32 - la.prefixLength))
                    val bc = ip or mask.inv()
                    out += InetAddress.getByAddress(
                        byteArrayOf((bc ushr 24).toByte(), (bc ushr 16).toByte(), (bc ushr 8).toByte(), bc.toByte())
                    )
                }
            }
        }
        out += InetAddress.getByName("255.255.255.255")
        return out.toList()
    }

    /** Needed on many phones to receive replies to a broadcast. */
    suspend fun <T> withMulticastLock(block: suspend () -> T): T {
        val lock = wm.createMulticastLock("ac-control-scan").apply { setReferenceCounted(false) }
        runCatching { lock.acquire() }
        try {
            return block()
        } finally {
            runCatching { if (lock.isHeld) lock.release() }
        }
    }

    private val _wifiName = MutableStateFlow<String?>(null)
    /** Name of the home Wi-Fi the phone is on right now; null if unknown or not on Wi-Fi. */
    val wifiName: StateFlow<String?> = _wifiName
    private val _onWifi = MutableStateFlow(false)
    val onWifi: StateFlow<Boolean> = _onWifi
    private var watcher: ConnectivityManager.NetworkCallback? = null

    /**
     * Follows the Wi-Fi connection (including moves between the router and the extender).
     * Android only reveals the Wi-Fi name to apps with location access; call again after
     * that permission is granted.
     */
    fun watchWifi() {
        watcher?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) // skips the AC's own hotspot during setup
            .build()
        val cb = if (Build.VERSION.SDK_INT >= 31) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = update(c)
                override fun onLost(n: Network) = lost()
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = update(c)
                override fun onLost(n: Network) = lost()
            }
        }
        watcher = cb
        runCatching { cm.registerNetworkCallback(req, cb) }
        _onWifi.value = isOnWifi()
        if (_onWifi.value) currentSsid()?.let { _wifiName.value = it }
    }

    private fun update(c: NetworkCapabilities) {
        _onWifi.value = true
        val fromCaps = if (Build.VERSION.SDK_INT >= 29) (c.transportInfo as? WifiInfo)?.ssid?.let(::clean) else null
        (fromCaps ?: currentSsid())?.let { _wifiName.value = it }
    }

    private fun lost() {
        _onWifi.value = isOnWifi()
        if (!_onWifi.value) _wifiName.value = null
    }

    private fun clean(raw: String): String? {
        val s = raw.trim().removeSurrounding("\"")
        return s.takeUnless { it.isBlank() || it == "<unknown ssid>" || it == "0x" }
    }

    /** Current Wi-Fi name, or null when unknown (needs location permission). */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun currentSsid(): String? {
        val raw = runCatching { wm.connectionInfo?.ssid }.getOrNull() ?: return null
        return clean(raw)
    }
}
