package dev.accontrol.wear

import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import dev.accontrol.AcApp
import dev.accontrol.data.SendResult
import dev.accontrol.link.LinkJson
import dev.accontrol.link.WearLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * Wakes the phone app when the watch asks for something. Runs the request with the same
 * repository the phone UI uses (discovery, keys by MAC, status, commands) and replies.
 * No UI. onMessageReceived runs on a background thread, so blocking here is fine.
 */
class PhoneWearService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val repo = (application as AcApp).repo
        val node = event.sourceNodeId
        when (event.path) {
            WearLink.PATH_LIST -> {
                val id = LinkJson.id(event.data)
                runBlocking { repo.refreshForRemote() } // short: a change from the watch may be waiting behind it
                reply(node, WearLink.PATH_LIST, LinkJson.listReply(id, repo.devices.value.map { it.toSnapshot() }))
            }
            WearLink.PATH_SET -> {
                val r = LinkJson.parseSet(event.data) ?: return
                val job = (application as AcApp).scope.launch(Dispatchers.IO) {
                    // Long enough for most retries, and with the last packet still under the watch's 20 s.
                    val expiresAt = SystemClock.elapsedRealtime() + 15_000
                    val result = withTimeoutOrNull(15_000) { repo.applyRemote(r.mac, r.opt, r.value, expiresAt) }
                    val ac = repo.device(r.mac)?.toSnapshot()
                    if ((result == SendResult.Ok || result == SendResult.Superseded) && ac != null) reply(node, WearLink.PATH_STATUS, LinkJson.status(r.id, ac))
                    else {
                        val why = if (result == SendResult.Rejected) WearLink.ERR_REFUSED else WearLink.ERR_AC
                        reply(node, WearLink.PATH_ERROR, LinkJson.error(r.id, r.mac, why, ac))
                    }
                }
                // Most finish well within this. One that doesn't carries on by itself, so an AC
                // that's offline can't hold up changes to the others.
                runBlocking { withTimeoutOrNull(3_000) { job.join() } }
            }
        }
    }

    private fun reply(node: String, path: String, data: ByteArray) {
        runCatching { Tasks.await(Wearable.getMessageClient(this).sendMessage(node, path, data), 5, TimeUnit.SECONDS) }
    }
}
