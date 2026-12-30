package dev.accontrol.setup

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import dev.accontrol.data.AcRepository
import dev.accontrol.data.Hotspot
import dev.accontrol.data.joinedAc
import dev.accontrol.data.setupFailure
import dev.accontrol.gree.GreeClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.coroutines.resume

sealed interface SetupState {
    data object Idle : SetupState
    data class Working(val step: Int, val text: String) : SetupState
    data class Done(val mac: String, val name: String) : SetupState
    data class Failed(val message: String) : SetupState
}

/**
 * "Add an AC": joins the module's own hotspot, sends the home Wi-Fi details
 * with the plain `wlan` message, goes back to home Wi-Fi and waits for the AC
 * to answer a scan there. Lives at app level so rotation doesn't cancel it.
 */
class SetupController(context: Context, private val repo: AcRepository, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val wm = app.getSystemService(WifiManager::class.java)
    private val gree = GreeClient()

    private val _state = MutableStateFlow<SetupState>(SetupState.Idle)
    val state: StateFlow<SetupState> = _state

    private val _hotspots = MutableStateFlow<List<Hotspot>>(emptyList())
    val hotspots: StateFlow<List<Hotspot>> = _hotspots
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching

    private var job: Job? = null

    fun refreshHotspots() {
        if (_searching.value) return
        scope.launch {
            _searching.value = true
            try { _hotspots.value = repo.hotspots.scan() } finally { _searching.value = false }
        }
    }

    fun reset() {
        job?.cancel()
        _state.value = SetupState.Idle
    }

    fun start(hotspot: String, ssid: String, password: String) {
        if (job?.isActive == true) return
        job = scope.launch {
            try {
                run(hotspot, ssid, password)
            } catch (e: CancellationException) {
                throw e // left the screen: nothing went wrong
            } catch (e: Exception) {
                if (_state.value !is SetupState.Done) _state.value = SetupState.Failed(e.message ?: "Something went wrong")
            }
        }
    }

    private suspend fun run(hotspotSsid: String, ssid: String, password: String) {
        if (!wm.isWifiEnabled) {
            _state.value = SetupState.Failed("Turn on Wi‑Fi and try again.")
            return
        }
        val knownBefore = repo.devices.value.map { it.mac }.toSet()
        val hint = Hotspot(hotspotSsid, 0).macHint

        _state.value = SetupState.Working(1, "Joining $hotspotSsid… If your phone asks to connect, tap Connect.")
        val link = join(hotspotSsid)
        if (link == null) {
            _state.value = SetupState.Failed(
                "Couldn't join $hotspotSsid. Check the AC is in pairing mode (hold MODE + WiFi until it beeps) and try again."
            )
            return
        }
        var acknowledged = false // did the AC reply to the Wi-Fi details?
        try {
            _state.value = SetupState.Working(2, "Sending your Wi‑Fi details to the AC…")
            val targets = linkedSetOf<InetAddress>()
            link.gateway?.let { targets += it }
            targets += InetAddress.getByName("192.168.1.1")
            // Not caught: without this the password would go out on another network.
            for (t in targets) {
                acknowledged = gree.sendWlan(t, ssid, password) { s -> link.network.bindSocket(s) } != null
                if (acknowledged) break // its hotspot may be gone already
            }
        } finally {
            link.release()
        }

        _state.value = SetupState.Working(3, "Waiting for the AC to join $ssid… (up to 90 s)")
        delay(6000) // let the phone return to home Wi-Fi
        val deadline = System.currentTimeMillis() + 90_000
        var backOnWifi = false
        while (System.currentTimeMillis() < deadline) {
            if (repo.net.isOnWifi()) {
                backOnWifi = true
                val macs = repo.scan(restore = { hint == null || it.endsWith(hint) })
                val match = joinedAc(macs, knownBefore, hint)
                if (match != null) {
                    repo.homeSsid = ssid // this name works, so suggest it next time
                    // Added again: its saved key may be from before the reset.
                    var fresh = match !in knownBefore || repo.rebind(match)
                    // give bind a moment if the first attempt raced the module boot
                    repeat(3) {
                        if (!fresh) { delay(2000); fresh = repo.rebind(match) }
                        else if (repo.device(match)?.key == null) { delay(2000); repo.scan() }
                    }
                    val d = repo.device(match)
                    _state.value = SetupState.Done(match, d?.name ?: "AC ${match.takeLast(4)}")
                    repo.refreshNearby()
                    return
                }
            }
            delay(4000)
        }
        val visible = if (backOnWifi) repo.hotspots.stillVisible(hotspotSsid) else null
        _state.value = SetupState.Failed(setupFailure(ssid, hotspotSsid, backOnWifi, acknowledged, visible))
    }

    private class Link(val network: Network, val gateway: InetAddress?, val release: () -> Unit)

    private suspend fun join(hotspot: String): Link? =
        if (Build.VERSION.SDK_INT >= 29) joinQ(hotspot, "12345678")
        else joinLegacy(hotspot)

    private fun gatewayOf(lp: LinkProperties?): InetAddress? =
        lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
            ?: lp?.dhcpServerAddressCompat()

    private fun LinkProperties.dhcpServerAddressCompat(): InetAddress? =
        if (Build.VERSION.SDK_INT >= 30) dhcpServerAddress else null

    /** Android 10+: temporary, app-only connection to the hotspot. */
    @SuppressLint("NewApi")
    private suspend fun joinQ(hotspot: String, pass: String): Link? {
        val spec = WifiNetworkSpecifier.Builder().setSsid(hotspot).setWpa2Passphrase(pass).build()
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()
        var cb: ConnectivityManager.NetworkCallback? = null
        val network = withTimeoutOrNull(70_000) {
            suspendCancellableCoroutine<Network?> { cont ->
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { if (cont.isActive) cont.resume(network) }
                    override fun onUnavailable() { if (cont.isActive) cont.resume(null) }
                }
                cb = callback
                cm.requestNetwork(req, callback, 60_000)
                cont.invokeOnCancellation { runCatching { cm.unregisterNetworkCallback(callback) } }
            }
        }
        val callback = cb
        if (network == null) {
            callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
            return null
        }
        delay(1500) // DHCP on the module can lag behind onAvailable
        return Link(network, gatewayOf(cm.getLinkProperties(network))) {
            callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        }
    }

    /** Android 8–9: add the hotspot as a saved network, then put things back. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun joinLegacy(hotspot: String): Link? {
        val conf = WifiConfiguration().apply {
            SSID = "\"$hotspot\""
            preSharedKey = "\"12345678\""
        }
        val id = wm.addNetwork(conf)
        if (id == -1) return null
        fun restore() {
            runCatching { wm.removeNetwork(id) }
            runCatching { wm.configuredNetworks?.forEach { wm.enableNetwork(it.networkId, false) } }
            runCatching { wm.reconnect() }
        }
        wm.disconnect()
        wm.enableNetwork(id, true)
        wm.reconnect()
        val net = withTimeoutOrNull(30_000) {
            while (true) {
                val cur = wm.connectionInfo?.ssid?.removeSurrounding("\"")
                if (cur == hotspot) {
                    val n = cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                    if (n != null && cm.getLinkProperties(n)?.linkAddresses?.any { it.address is Inet4Address } == true) return@withTimeoutOrNull n
                }
                delay(700)
            }
            @Suppress("UNREACHABLE_CODE") null
        }
        if (net == null) { restore(); return null }
        return Link(net, gatewayOf(cm.getLinkProperties(net))) { restore() }
    }
}
