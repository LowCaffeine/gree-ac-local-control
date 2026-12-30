package dev.accontrol.data

import android.content.Context
import android.net.Network
import android.os.SystemClock
import dev.accontrol.gree.GreeClient
import dev.accontrol.link.PendingWrites
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
    @Volatile private var lastSweep = 0L
    private val fails = ConcurrentHashMap<String, Int>()
    private val suppressUntil = ConcurrentHashMap<String, Long>()
    private val pending = PendingWrites()
    /** One command at a time per AC, so an old retry can't land after a newer command. */
    private val commandLocks = ConcurrentHashMap<String, Mutex>()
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
        scope.launch { net.network.collect { if (visible && networkChanged()) pollAll() } }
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

    /**
     * Forgets an AC and its key. Its name is kept for if it comes back, which happens only when
     * you search yourself or add it again: background searches skip it.
     */
    fun remove(mac: String) {
        device(mac)?.let { rememberName(mac, it.name) }
        store.removed += mac
        _devices.update { list -> list.filter { it.mac != mac } }
        listOf(fails, suppressUntil, lastBindTry).forEach { it.remove(mac) }
        persist()
    }

    fun device(mac: String): AcUi? = _devices.value.firstOrNull { it.mac == mac }

    private fun edit(mac: String, f: (AcUi) -> AcUi) =
        _devices.update { list -> list.map { if (it.mac == mac) f(it) else it } }

    private fun persist() = store.save(_devices.value)

    // ---------------------------------------------------------------- foreground loop

    /** Runs while the app is on screen: discovery on launch, then status polling. */
    suspend fun runWhileVisible() = try {
        visible = true
        networkChanged()
        pollWhileVisible()
    } finally {
        visible = false
    }

    private suspend fun pollWhileVisible() = coroutineScope {
        launch { pollAll() }
        launch { scan(userInitiated = _devices.value.isEmpty()); refreshNearby() }
        var tick = 0
        while (isActive) {
            delay(POLL_MS)
            // Each on its own, so one that doesn't answer can't hold up the others.
            for (d in _devices.value) if (polling.add(d.mac)) launch { try { pollOne(d) } finally { polling.remove(d.mac) } }
            tick++
            val anyOffline = _devices.value.any { !it.online }
            if (tick % 12 == 0 || (anyOffline && tick % 4 == 0)) launch { scan() }
            if (tick % 24 == 0) launch { refreshNearby() } else showNearby()
        }
    }

    @Volatile private var visible = false
    private val polling = ConcurrentHashMap.newKeySet<String>()
    private var lastNetwork: Network? = null

    /**
     * On another Wi-Fi (or none) than last time, nothing known about the ACs holds any more: they
     * show as connecting, or offline without Wi-Fi, until they answer. Returns whether it changed.
     */
    @Synchronized
    private fun networkChanged(): Boolean {
        val now = net.network.value
        val before = lastNetwork
        if (now == before) return false
        lastNetwork = now
        fails.clear()
        _devices.update { list ->
            list.map { d ->
                val online = d.online && before == null // at app start one may have answered already
                d.copy(online = online && now != null, connecting = !online && now != null)
            }
        }
        return true
    }

    /** Pull-to-refresh / refresh button. */
    fun refresh() {
        if (_scanning.value) return
        scope.launch { scan(userInitiated = true, restore = { true }); pollAll(); refreshNearby() }
    }

    /** While "Add an AC" is open it does its own searching: Android allows only 4 scans per 2 minutes. */
    @Volatile var setupOpen = false
    @Volatile private var lastHotspots: List<Hotspot> = emptyList()

    suspend fun refreshNearby() {
        if (!setupOpen) lastHotspots = hotspots.scan() // empty without permission
        showNearby()
    }

    private fun showNearby() {
        // A known AC that's offline and showing its own hotspot needs adding again, so it's listed.
        val connected = _devices.value.filter { it.online }.map { it.mac }
        // Weak unknown hotspots are probably a neighbour's; they still show in "Add an AC".
        _nearby.value = lastHotspots.filter { h ->
            if (h.strength == Hotspot.Strength.Weak && hotspotName(h) == null) return@filter false
            val hint = h.macHint
            hint == null || connected.none { it.endsWith(hint) }
        }
    }

    // ---------------------------------------------------------------- discovery

    /**
     * Scans the LAN, updates IPs by MAC and binds anything new. Returns the MACs that
     * answered. If a scan is already running, waits for it instead of starting another, unless
     * [restore] is given: that says which removed ACs may come back, and always runs its own scan.
     */
    suspend fun scan(userInitiated: Boolean = false, restore: ((String) -> Boolean)? = null): List<String> {
        if (!userInitiated) return scanInTurn(restore)
        _scanning.value = true // at once, even if it has to wait for a background search
        try { return scanInTurn(restore) } finally { _scanning.value = false }
    }

    private suspend fun scanInTurn(restore: ((String) -> Boolean)?): List<String> {
        while (!scanGate.compareAndSet(false, true)) {
            while (scanGate.get()) delay(100)
            if (restore == null) return emptyList()
        }
        try {
            val targets = net.broadcastTargets() +
                _devices.value.mapNotNull { d -> d.ip.takeIf { it.isNotBlank() }?.let { runCatching { InetAddress.getByName(it) }.getOrNull() } }
            // Some extenders and routers don't pass broadcasts on: then ask every address in turn.
            // When you search or add an AC; by itself only on a network where your ACs have answered,
            // and only now and then. Never probe someone else's Wi-Fi.
            val missing = net.wifiName.value in store.acNetworks && _devices.value.any { !it.online } && System.currentTimeMillis() - lastSweep > SWEEP_MS
            val sweep = if (restore != null || missing) net.hostAddresses() else emptyList()
            if (sweep.isNotEmpty()) lastSweep = System.currentTimeMillis()
            val answered = net.withMulticastLock {
                client.scan(targets.distinct(), windowMs = if (sweep.isEmpty()) 2500 else 4000, sweep = sweep)
            }
            val back = returningAcs(answered.map { it.mac }, store.removed, restore)
            if (back.isNotEmpty()) store.removed -= back
            val found = answered.filter { it.mac !in store.removed }
            var changed = false
            for (f in found) {
                if (f.mac in store.removed) continue // removed while this scan was running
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
                // It answers searches but not status calls: its key has probably changed.
                val keyStale = rebindDue(fails[f.mac] ?: 0, sinceBindTry(f.mac))
                if (d.key == null || keyStale) {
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
            scanGate.set(false)
        }
    }

    private fun sinceBindTry(mac: String) = System.currentTimeMillis() - (lastBindTry[mac] ?: 0)

    /** Gets a fresh key for an AC that was just added again. */
    suspend fun rebind(mac: String): Boolean {
        if (device(mac)?.let { bindDevice(it) } != true) return false
        device(mac)?.let { pollOne(it, mayRebind = false) }
        return true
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

    // ---------------------------------------------------------------- watch requests

    /**
     * For the watch: make the list fresh, but don't keep it waiting for ACs that don't answer.
     * The search for those carries on, and [dev.accontrol.wear.WatchBridge] sends what it finds.
     */
    suspend fun refreshForRemote() {
        networkChanged()
        val known = _devices.value.isNotEmpty()
        val poll = scope.launch { if (known) pollAll() else scan() }
        if (known) scope.launch { poll.join(); if (_devices.value.any { !it.online }) scan() }
        withTimeoutOrNull(if (known) 2_500 else 6_000) { poll.join() }
    }

    /**
     * For the watch: set one field and wait for the AC to confirm (re-discovering and
     * re-binding if needed). If that fails, the old value is restored. Nothing is sent after
     * [expiresAt] (elapsed real time), even if Android paused the app meanwhile.
     */
    internal suspend fun applyRemote(mac: String, opt: String, value: Int, expiresAt: Long): SendResult {
        val d = device(mac) ?: return SendResult.NoReply
        val values = linkedMapOf<String, Int>()
        when (opt) {
            "SetTem" -> { values["TemUn"] = 0; values["SetTem"] = value.coerceIn(16, 30) }
            "SwhSlp" -> { values["SwhSlp"] = value; if (d.supports("SlpMod")) values["SlpMod"] = value }
            else -> values[opt] = value
        }
        val id = show(d, values)
        val result = deliver(mac, id, values, expiresAt) // puts the old value back if it fails or is cancelled
        if (result != SendResult.Ok) return result
        // Re-read when the unit may change other settings too (e.g. Turbo cancelling Quiet).
        if (opt == "Tur" || opt == "Quiet" || opt == "Mod") {
            delay(500)
            suppressUntil[mac] = 0
            device(mac)?.let { pollOne(it) }
        }
        return result
    }

    // ---------------------------------------------------------------- status

    private suspend fun pollAll() = coroutineScope {
        _devices.value.map { async { pollOne(it) } }.awaitAll()
    }

    /** [mayRebind] is false when the key was only just renewed, so one poll never renews it twice. */
    private suspend fun pollOne(d: AcUi, mayRebind: Boolean = true) {
        if (d.ip.isBlank()) return
        val key = d.key
        if (key == null) {
            if (mayRebind && sinceBindTry(d.mac) > 20_000) {
                if (bindDevice(d)) device(d.mac)?.let { pollOne(it, mayRebind = false) }
            }
            return
        }
        try {
            val m = client.status(d.ip, d.mac, key, d.gcm, GreeClient.STATUS_COLS)
            fails[d.mac] = 0
            net.wifiName.value?.let { if (it !in store.acNetworks) store.acNetworks += it }
            val quiet = pending.isPending(d.mac) || System.currentTimeMillis() < (suppressUntil[d.mac] ?: 0)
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
            if (!mayRebind) { statusFailed(d, mayRebind = false); return }
            // Key no longer valid (module re-paired?) — get a fresh one.
            edit(d.mac) { it.copy(key = null) }
            if (bindDevice(d.copy(key = null))) device(d.mac)?.let { pollOne(it, mayRebind = false) }
        } catch (_: Exception) {
            statusFailed(d, mayRebind)
        }
    }

    private suspend fun statusFailed(d: AcUi, mayRebind: Boolean) {
        val n = (fails[d.mac] ?: 0) + 1
        fails[d.mac] = n
        if (n >= 2 || d.connecting) edit(d.mac) { it.copy(online = false, connecting = false) }
        if (n == 1) scope.launch { scan() } // timed out: re-discover, maybe its IP changed
        else if (mayRebind && rebindDue(n, sinceBindTry(d.mac))) {
            // Still failing: re-bind, and keep trying now and then until it's back.
            device(d.mac)?.let { if (bindDevice(it)) device(d.mac)?.let { fresh -> pollOne(fresh, mayRebind = false) } }
        }
    }

    // ---------------------------------------------------------------- commands

    /** Flips the latest value, not the one last drawn, so two quick taps are on then off. */
    fun togglePower(mac: String) {
        val d = device(mac) ?: return
        set(mac, mapOf("Pow" to if (d.pow == 1) 0 else 1))
    }
    fun setMode(mac: String, mode: Int) = set(mac, mapOf("Mod" to mode))
    fun setFan(mac: String, speed: Int) = set(mac, mapOf("WdSpd" to speed))

    /** Swing pickers: field SwUpDn or SwingLfRig, value 0 off, 1 swing, 2–6 fixed. */
    fun setSwing(mac: String, field: String, value: Int) = set(mac, mapOf(field to value))

    /** Extras toggles (Tur, Quiet, SwhSlp, Lig, Health, Air, Blo). */
    fun toggle(mac: String, field: String) {
        val d = device(mac) ?: return
        val v = if (d.value(field) > 0) 0 else 1
        val values = linkedMapOf(field to v)
        if (field == "SwhSlp" && d.supports("SlpMod")) values["SlpMod"] = v
        // Turbo and Quiet cancel each other on most units: re-read what it actually did.
        set(mac, values, refreshAfter = field == "Tur" || field == "Quiet")
    }

    /** One degree up or down from the latest value, so quick taps all count. */
    fun stepTemp(mac: String, dir: Int) {
        device(mac)?.let { setTemp(mac, it.setTem + dir) }
    }

    /** Updates the screen at once; the packet goes out after taps stop for a moment. */
    fun setTemp(mac: String, t: Int) {
        val d = device(mac) ?: return
        val values = linkedMapOf("TemUn" to 0, "SetTem" to t.coerceIn(16, 30))
        val id = show(d, values)
        scope.launch {
            delay(450) // a newer tap in the meantime supersedes this one
            sendNow(mac, id, values, refreshAfter = false)
        }
    }

    fun rename(mac: String, name: String) {
        val n = name.trim().ifEmpty { return }
        edit(mac) { it.copy(name = n) }
        persist()
        rememberName(mac, n)
    }

    /** Keeps the saved name table in step, so hotspot labels and ACs that come back get your name. */
    private fun rememberName(mac: String, name: String) {
        val names = store.knownNames()
        val key = names.keys.firstOrNull { mac.lowercase().endsWith(it.lowercase()) } ?: mac.lowercase()
        store.saveKnownNames(names + (key to name))
    }

    /** Optimistic update, then send; on failure the old values come back. */
    private fun set(mac: String, values: Map<String, Int>, refreshAfter: Boolean = false) {
        val d = device(mac) ?: return
        val id = show(d, values)
        scope.launch { sendNow(mac, id, values, refreshAfter) }
    }

    /** Shows a change on screen before the AC confirms it. Returns its id for [deliver]. */
    private fun show(d: AcUi, values: Map<String, Int>): Long {
        val id = pending.begin(d.mac, values.keys) { d.value(it) }
        edit(d.mac) { it.with(values) }
        return id
    }

    private suspend fun sendNow(mac: String, id: Long, values: Map<String, Int>, refreshAfter: Boolean) {
        val result = deliver(mac, id, values)
        val name = device(mac)?.name ?: return
        when (result) {
            SendResult.Superseded -> Unit
            SendResult.Ok -> if (refreshAfter) {
                delay(900)
                suppressUntil[mac] = 0
                device(mac)?.let { pollOne(it) }
            }
            else -> {
                _messages.tryEmit(if (result == SendResult.Rejected) "$name didn't accept that change" else "Couldn't reach $name")
                device(mac)?.let { pollOne(it) }
            }
        }
    }

    /**
     * Sends a change shown with [show], one at a time per AC. If it fails, or the caller is
     * cancelled (the watch's time limit), the last confirmed values come back on screen.
     */
    private suspend fun deliver(mac: String, id: Long, values: Map<String, Int>, expiresAt: Long = Long.MAX_VALUE): SendResult {
        var result = SendResult.NoReply
        try {
            result = commandLocks.getOrPut(mac) { Mutex() }.withLock {
                if (pending.isSuperseded(mac, values.keys, id)) SendResult.Superseded
                else commandWithRecovery(mac, values.keys.toList(), values.values.toList(), expiresAt)
            }
        } finally {
            if (result == SendResult.Ok) {
                edit(mac) { it.copy(online = true) }
                // A status reply already on its way may still carry the old values.
                suppressUntil[mac] = System.currentTimeMillis() + 1500
                pending.succeed(mac, values)
            } else {
                val restore = pending.fail(mac, values.keys, id)
                if (restore.isNotEmpty()) edit(mac) { it.with(restore) }
            }
        }
        return result
    }

    /** Send; on timeout re-discover (fresh IP) and retry; still failing, re-bind and retry once. */
    private suspend fun commandWithRecovery(mac: String, opts: List<String>, values: List<Int>, expiresAt: Long): SendResult {
        suspend fun attempt(): SendResult {
            if (SystemClock.elapsedRealtime() > expiresAt) return SendResult.NoReply
            val d = device(mac) ?: return SendResult.NoReply
            val key = d.key ?: return SendResult.NoReply
            return try {
                if (client.command(d.ip, d.mac, key, d.gcm, opts, values)) SendResult.Ok else SendResult.Rejected
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                SendResult.NoReply
            }
        }
        attempt().let { if (it != SendResult.NoReply) return it }
        scan()
        attempt().let { if (it != SendResult.NoReply) return it }
        val d = device(mac) ?: return SendResult.NoReply
        return if (bindDevice(d)) attempt() else SendResult.NoReply
    }

    companion object {
        const val POLL_MS = 5000L
        const val SWEEP_MS = 60_000L
    }
}
