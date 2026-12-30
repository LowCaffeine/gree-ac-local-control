package dev.accontrol.wear

import android.content.Context
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import dev.accontrol.data.AcRepository
import dev.accontrol.data.AcUi
import dev.accontrol.link.AcSnapshot
import dev.accontrol.link.LinkJson
import dev.accontrol.link.WearLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** What the watch gets for one AC. Lig travels with the other extras. */
fun AcUi.toSnapshot() = AcSnapshot(
    mac = mac,
    name = name,
    online = online,
    pow = pow,
    mod = mod,
    setTem = setTem,
    wdSpd = wdSpd,
    temSen = temSen,
    caps = supported,
    extras = extras + ("Lig" to lig),
)

/**
 * Pushes any AC change (including ones made in the phone app) to watches that have
 * AC Control installed, while the phone app's process is alive.
 */
class WatchBridge(context: Context, private val repo: AcRepository, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val messages by lazy { Wearable.getMessageClient(app) }
    private val capabilities by lazy { Wearable.getCapabilityClient(app) }
    private var lastSent = emptyMap<String, AcSnapshot>()

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            repo.devices
                .map { list -> list.map { it.toSnapshot() } }
                .debounce(300)
                .collect { snaps ->
                    // An AC was added, removed or moved: send the whole list, in order.
                    val sendAll = snaps.map { it.mac } != lastSent.keys.toList()
                    val changed = snaps.filter { lastSent[it.mac] != it }
                    if (changed.isEmpty() && !sendAll) return@collect
                    val nodes = runCatching {
                        capabilities.getCapability(WearLink.CAP_WATCH, CapabilityClient.FILTER_REACHABLE).await().nodes
                    }.getOrDefault(emptySet())
                    if (nodes.isEmpty()) return@collect
                    val sent = nodes.map { node ->
                        runCatching {
                            if (sendAll) messages.sendMessage(node.id, WearLink.PATH_LIST, LinkJson.listReply(null, snaps)).await()
                            else for (ac in changed) messages.sendMessage(node.id, WearLink.PATH_STATUS, LinkJson.status(null, ac)).await()
                        }.isSuccess
                    }
                    if (sent.all { it }) lastSent = snaps.associateBy { it.mac } // else it goes with the next change
                }
        }
    }
}
