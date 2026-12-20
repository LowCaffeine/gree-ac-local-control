package dev.accontrol.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Finds unpaired Gree modules by their hotspot names. */
class HotspotScanner(context: Context) {
    private val app = context.applicationContext
    private val wm = app.getSystemService(WifiManager::class.java)

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(
            Manifest.permission.NEARBY_WIFI_DEVICES,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) else arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )

    /** Scan results need NEARBY_WIFI_DEVICES on 13+, fine location before that. */
    fun hasPermission(): Boolean {
        val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
        else Manifest.permission.ACCESS_FINE_LOCATION
        return app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    suspend fun scan(waitMs: Long = 4000): List<Hotspot> {
        if (!hasPermission()) return emptyList()
        withTimeoutOrNull(waitMs) {
            suspendCancellableCoroutine { cont ->
                val rx = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, i: Intent) {
                        runCatching { app.unregisterReceiver(this) }
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
                val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(rx, filter, Context.RECEIVER_NOT_EXPORTED)
                else app.registerReceiver(rx, filter)
                cont.invokeOnCancellation { runCatching { app.unregisterReceiver(rx) } }
                // Throttled by Android (4 scans / 2 min); cached results are used if refused.
                val started = runCatching { wm.startScan() }.getOrDefault(false)
                if (!started) {
                    runCatching { app.unregisterReceiver(rx) }
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
        val results = runCatching { wm.scanResults }.getOrNull().orEmpty()
        return results
            .mapNotNull { r ->
                val ssid = r.SSID?.trim()?.removeSurrounding("\"").orEmpty()
                if (ssid.isNotEmpty() && Hotspot.looksLikeGree(ssid)) Hotspot(ssid, r.level) else null
            }
            .groupBy { it.ssid }.map { (_, v) -> v.maxBy { it.rssi } }
            .sortedByDescending { it.rssi }
    }
}
