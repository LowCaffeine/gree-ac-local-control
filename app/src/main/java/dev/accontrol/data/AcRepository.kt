package dev.accontrol.data

import android.content.Context
import dev.accontrol.gree.GreeClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Everything is keyed by MAC (the module's cid), never by IP: names, device keys
 * and supported fields survive DHCP changes. IPs are refreshed from scan replies.
 */
class AcRepository(context: Context, private val scope: CoroutineScope) {
    private val store = Store(context)
    val net = NetHelper(context)
    private val client = GreeClient(prepare = net::bindToWifi)
    val hotspots = HotspotScanner(context)

    private val _devices = MutableStateFlow(
        store.load().map {
            AcUi(mac = it.mac, ip = it.ip, key = it.key, gcm = it.gcm, name = it.name, supported = it.caps)
        }
    )
    val devices: StateFlow<List<AcUi>> = _devices

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning

    /** True after the first scan finished, so "no ACs found" isn't shown too early. */
    private val _scannedOnce = MutableStateFlow(false)
    val scannedOnce: StateFlow<Boolean> = _scannedOnce

    private val _nearby = MutableStateFlow<List<Hotspot>>(emptyList())
    val nearby: StateFlow<List<Hotspot>> = _nearby

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    private val scanGate = AtomicBoolean(false)
    private val fails = ConcurrentHashMap<String, Int>()
    private val suppressUntil = ConcurrentHashMap<String, Long>()
    private val tempJobs = ConcurrentHashMap<String, Job>()
    private val tempBefore = ConcurrentHashMap<String, Int>()
    private val lastBindTry = ConcurrentHashMap<String, Long>()

    var homeSsid: String?
        get() = store.homeSsid
        set(v) { store.homeSsid = v }

    init {
        // One-time: put this home's AC names into the saved table and onto ACs already known.
        store.once("seed_home_names_v1") {
            store.saveKnownNames(store.knownNames() + HomeNames.SEED)
            _devices.update { list -> list.map { d -> knownName(d.mac)?.let { d.copy(name = it) } ?: d } }
            persist()
        }
        net.watchWifi()
        scope.launch { net.wifiName.collect { n -> if (n != null) store.lastSsid = n } }
    }

    /** Last Wi-Fi name seen (live one is in [NetHelper.wifiName]). */
    val lastWifiName: String? get() = store.lastSsid ?: store.homeSsid

    /** Your saved name for an AC, matched by the end of its MAC. */
    fun knownName(mac: String): String? =
        store.knownNames().entries.firstOrNull { mac.lowercase().endsWith(it.key.lowercase()) }?.value

    /** Your saved name for an unpaired AC's hotspot (e.g. a1b2c3d4 → Room 1). */
    fun hotspotName(h: Hotspot): String? {
        val hint = h.macHint ?: return null
        return store.knownNames().entries.firstOrNull { (k, _) ->
            val key = k.lowercase()
            key == hint || key.endsWith(hint) || hint.endsWith(key)
        }?.value
    }

    /** Saves a new card order (from reorder mode). ACs not in [macs] keep their place at the end. */
    fun reorder(macs: List<String>) {
        _devices.update { list ->
            val byMac = list.associateBy { it.mac }
            macs.mapNotNull { byMac[it] } + list.filter { it.mac !in macs }
        }
        persist()
    }

    fun device(mac: String): AcUi? = _devices.value.firstOrNull { it.mac == mac }

    private fun edit(mac: String, f: (AcUi) -> AcUi) =
        _devices.update { list -> list.map { if (it.mac == mac) f(it) else it } }

    private fun persist() = store.save(_devices.value)

    // ---------------------------------------------------------------- foreground loop

    /** Runs while the app is on screen: discovery on launch, then status polling. */
    suspend fun runWhileVisible() = coroutineScope {
        launch { pollAll() }
        launch { scan(userInitiated = _devices.value.isEmpty()); refreshNearby() }
        var tick = 0
        while (isActive) {
            delay(POLL_MS)
            pollAll()
            tick++
            val anyOffline = _devices.value.any { !it.online }
            if (tick % 12 == 0 || (anyOffline && tick % 4 == 0)) launch { scan() }
            if (tick % 6 == 0) launch { refreshNearby() }
        }
    }

    /** Pull-to-refresh / refresh button. */
    fun refresh() {
        scope.launch { scan(userInitiated = true); pollAll(); refreshNearby() }
    }

    suspend fun refreshNearby() {
        if (!hotspots.hasPermission()) { _nearby.value = emptyList(); return }
        val known = _devices.value.map { it.mac }
        // Weak unknown hotspots are probably a neighbour's; they still show in "Add an AC".
        _nearby.value = hotspots.scan().filter { h ->
            if (h.strength == Hotspot.Strength.Weak && hotspotName(h) == null) return@filter false
            val hint = h.macHint
            hint == null || known.none { it.endsWith(hint) }
        }
    }

    // ---------------------------------------------------------------- discovery

    /**
     * Scans the LAN, updates IPs by MAC and binds anything new. Returns the MACs that
     * answered. If a scan is already running, waits for it instead of starting another.
     */
    suspend fun scan(userInitiated: Boolean = false): List<String> {
        if (!scanGate.compareAndSet(false, true)) {
            while (scanGate.get()) delay(100)
            return emptyList()
        }
        if (userInitiated) _scanning.value = true
        try {
            val targets = net.broadcastTargets() +
                _devices.value.mapNotNull { d -> d.ip.takeIf { it.isNotBlank() }?.let { runCatching { InetAddress.getByName(it) }.getOrNull() } }
            val found = net.withMulticastLock { client.scan(targets.distinct()) }
            var changed = false
            for (f in found) {
                val existing = device(f.mac)
                if (existing == null) {
                    val name = knownName(f.mac)
                        ?: f.name.takeIf { it.isNotBlank() && !it.equals(f.mac, true) }
                        ?: "AC ${f.mac.takeLast(4)}"
                    _devices.update { it + AcUi(mac = f.mac, ip = f.ip, key = null, gcm = f.gcm, name = name) }
                    changed = true
                } else if (existing.ip != f.ip) {
                    edit(f.mac) { it.copy(ip = f.ip) }
                    changed = true
                }
                val d = device(f.mac) ?: continue
                if (d.key == null) {
                    if (bindDevice(d)) changed = true
                }
            }
            if (changed) persist()
            if (found.isNotEmpty()) coroutineScope {
                found.mapNotNull { device(it.mac) }.filter { it.key != null }.map { async { pollOne(it) } }.awaitAll()
            }
            return found.map { it.mac }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList()
        } finally {
            _scannedOnce.value = true
            _scanning.value = false
            scanGate.set(false)
        }
    }

    private suspend fun bindDevice(d: AcUi): Boolean {
        lastBindTry[d.mac] = System.currentTimeMillis()
        return try {
            val b = client.bind(d.ip, d.mac, preferGcm = d.gcm)
            edit(d.mac) { it.copy(key = b.key, gcm = b.gcm) }
            persist()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            edit(d.mac) { it.copy(connecting = false, online = false) }
            false
        }
    }

    // ---------------------------------------------------------------- status

    private suspend fun pollAll() = coroutineScope {
        _devices.value.map { async { pollOne(it) } }.awaitAll()
    }

    private suspend fun pollOne(d: AcUi) {
        if (d.ip.isBlank()) return
        val key = d.key
        if (key == null) {
            val last = lastBindTry[d.mac] ?: 0
            if (System.currentTimeMillis() - last > 20_000) {
                if (bindDevice(d)) device(d.mac)?.let { pollOne(it) }
            }
            return
        }
        try {
            val m = client.status(d.ip, d.mac, key, d.gcm, GreeClient.STATUS_COLS)
            fails[d.mac] = 0
            val quiet = System.currentTimeMillis() < (suppressUntil[d.mac] ?: 0)
            // Room temperature: only when reported and non-zero; ≥40 means +40 offset.
            val room = m["TemSen"]?.takeIf { it != 0 }?.let { if (it >= 40) it - 40 else it }?.takeIf { it in 1..60 }
            val caps = m.keys.toSet()
            var capsChanged = false
            edit(d.mac) { cur ->
                capsChanged = caps.isNotEmpty() && caps != cur.supported
                val base = cur.copy(
                    online = true, connecting = false, temSen = room,
                    supported = if (caps.isNotEmpty()) caps else cur.supported,
                )
                if (quiet) base
                else base.with(m.filterKeys { it != "SetTem" || m[it] in 16..30 }).copy(hasStatus = true)
            }
            if (capsChanged) persist()
        } catch (e: CancellationException) {
            throw e
        } catch (_: GreeClient.BadKey) {
            // Key no longer valid (module re-paired?) — get a fresh one.
            edit(d.mac) { it.copy(key = null) }
            if (bindDevice(d.copy(key = null))) device(d.mac)?.let { pollOne(it) }
        } catch (_: Exception) {
            val n = (fails[d.mac] ?: 0) + 1
            fails[d.mac] = n
            if (n >= 2 || d.connecting) edit(d.mac) { it.copy(online = false, connecting = false) }
            when (n) {
                1 -> scope.launch { scan() }               // timed out: re-discover, maybe its IP changed
                2 -> device(d.mac)?.let { bindDevice(it) } // still failing: re-bind
            }
        }
    }

    // ---------------------------------------------------------------- commands

    fun setPower(mac: String, on: Boolean) = set(mac, mapOf("Pow" to if (on) 1 else 0))
    fun setMode(mac: String, mode: Int) = set(mac, mapOf("Mod" to mode))
    fun setFan(mac: String, speed: Int) = set(mac, mapOf("WdSpd" to speed))

    /** Swing pickers: field SwUpDn or SwingLfRig, value 0 off, 1 swing, 2–6 fixed. */
    fun setSwing(mac: String, field: String, value: Int) = set(mac, mapOf(field to value))

    /** Extras toggles (Tur, Quiet, SwhSlp, Lig, Health, Air, Blo). */
    fun setToggle(mac: String, field: String, on: Boolean) {
        val v = if (on) 1 else 0
        val d = device(mac) ?: return
        val values = linkedMapOf(field to v)
        if (field == "SwhSlp" && d.supports("SlpMod")) values["SlpMod"] = v
        // Turbo and Quiet cancel each other on most units: re-read what it actually did.
        set(mac, values, refreshAfter = field == "Tur" || field == "Quiet")
    }

    /** Updates the screen at once; the packet goes out after taps stop for a moment. */
    fun setTemp(mac: String, t: Int) {
        val v = t.coerceIn(16, 30)
        device(mac)?.let { tempBefore.putIfAbsent(mac, it.setTem) }
        edit(mac) { it.copy(setTem = v) }
        suppressUntil[mac] = System.currentTimeMillis() + 4000
        tempJobs.remove(mac)?.cancel()
        tempJobs[mac] = scope.launch {
            delay(450)
            val before = tempBefore.remove(mac) ?: v
            sendNow(mac, linkedMapOf("TemUn" to 0, "SetTem" to v), mapOf("SetTem" to before), refreshAfter = false)
        }
    }

    fun rename(mac: String, name: String) {
        val n = name.trim().ifEmpty { return }
        edit(mac) { it.copy(name = n) }
        persist()
        // Keep the saved name table in step, so hotspot labels match after re-pairing.
        val names = store.knownNames()
        names.keys.firstOrNull { mac.lowercase().endsWith(it.lowercase()) }?.let { store.saveKnownNames(names + (it to n)) }
    }

    /** Optimistic update, then send; on failure the old values come back. */
    private fun set(mac: String, values: Map<String, Int>, refreshAfter: Boolean = false) {
        val d = device(mac) ?: return
        val before = values.keys.associateWith { d.value(it) }
        edit(mac) { it.with(values) }
        suppressUntil[mac] = System.currentTimeMillis() + 4000
        scope.launch { sendNow(mac, values, before, refreshAfter) }
    }

    private suspend fun sendNow(mac: String, values: Map<String, Int>, before: Map<String, Int>, refreshAfter: Boolean) {
        val name = device(mac)?.name ?: return
        val ok = commandWithRecovery(mac, values.keys.toList(), values.values.toList())
        if (ok) {
            edit(mac) { it.copy(online = true) }
            if (refreshAfter) {
                delay(900)
                suppressUntil[mac] = 0
                device(mac)?.let { pollOne(it) }
            } else {
                suppressUntil[mac] = System.currentTimeMillis() + 1500
            }
        } else {
            suppressUntil[mac] = 0
            edit(mac) { it.with(before) }
            _messages.tryEmit("Couldn't reach $name")
            device(mac)?.let { pollOne(it) }
        }
    }

    /** Send; on timeout re-discover (fresh IP) and retry; still failing, re-bind and retry once. */
    private suspend fun commandWithRecovery(mac: String, opts: List<String>, values: List<Int>): Boolean {
        suspend fun attempt(): Boolean {
            val d = device(mac) ?: return false
            val key = d.key ?: return false
            return try {
                client.command(d.ip, d.mac, key, d.gcm, opts, values)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
        if (attempt()) return true
        scan()
        if (attempt()) return true
        val d = device(mac) ?: return false
        return bindDevice(d) && attempt()
    }

    companion object {
        const val POLL_MS = 5000L
    }
}
