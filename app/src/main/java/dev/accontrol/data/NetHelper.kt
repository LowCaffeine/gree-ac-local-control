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
        // A VPN running over Wi-Fi can report the Wi-Fi transport too, but can't reach the ACs.
        fun NetworkCapabilities.isWifi() =
            hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        cm.activeNetwork?.let { n -> if (cm.getNetworkCapabilities(n)?.isWifi() == true) return n }
        return cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
            c.isWifi() && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } ?: cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.isWifi() == true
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

    /** Every other address on the Wi-Fi link, or none if the network is unusually large. */
    fun hostAddresses(): List<InetAddress> {
        val la = wifiNetwork()?.let { cm.getLinkProperties(it) }?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address } ?: return emptyList()
        return hostsIn(la.address.address, la.prefixLength).map { InetAddress.getByAddress(it) }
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
    private val _network = MutableStateFlow<Network?>(null)
    /** The Wi-Fi connection itself; changes with every new connection, even when the name is hidden. */
    val network: StateFlow<Network?> = _network
    private var watcher: ConnectivityManager.NetworkCallback? = null

    /** Wi-Fi networks connected right now, and the names read for them. A network never gets another one's name. */
    private val connected = LinkedHashSet<Network>()
    private val names = HashMap<Network, String>()

    /**
     * Follows the Wi-Fi connection (including moves between the router and the extender).
     * Android only reveals the Wi-Fi name to apps with location access that are on screen;
     * call again when that may have changed.
     */
    @Synchronized
    fun watchWifi() {
        watcher?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        connected.clear()
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) // skips the AC's own hotspot during setup
            .build()
        val cb = if (Build.VERSION.SDK_INT >= 31) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = update(this, n, c)
                override fun onLost(n: Network) = lost(this, n)
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = update(this, n, c)
                override fun onLost(n: Network) = lost(this, n)
            }
        }
        watcher = cb
        runCatching { cm.registerNetworkCallback(req, cb) }
        // Networks already connected are reported right away; without any, nothing is.
        if (!isOnWifi()) publish()
    }

    @Synchronized
    private fun update(from: ConnectivityManager.NetworkCallback, n: Network, c: NetworkCapabilities) {
        if (from !== watcher) return
        connected += n
        val name = if (Build.VERSION.SDK_INT >= 31) (c.transportInfo as? WifiInfo)?.ssid?.let(::clean) else currentSsid()
        if (name != null) names[n] = name
        publish()
    }

    @Synchronized
    private fun lost(from: ConnectivityManager.NetworkCallback, n: Network) {
        if (from !== watcher) return
        connected -= n
        names -= n
        publish()
    }

    private fun publish() {
        val current = wifiNetwork()?.takeIf { it in connected } ?: connected.lastOrNull()
        _wifiName.value = current?.let { names[it] }
        _onWifi.value = current != null
        _network.value = current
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

/** The usable IPv4 addresses in the network of [ip] with [prefix], without [ip] itself. Empty beyond 510 hosts. */
internal fun hostsIn(ip: ByteArray, prefix: Int): List<ByteArray> {
    if (prefix !in 23..30) return emptyList()
    val self = ip.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xff) }
    val base = self and (-1 shl (32 - prefix))
    return (1 until (1 shl (32 - prefix)) - 1).map { base + it }.filter { it != self }
        .map { byteArrayOf((it ushr 24).toByte(), (it ushr 16).toByte(), (it ushr 8).toByte(), it.toByte()) }
}
