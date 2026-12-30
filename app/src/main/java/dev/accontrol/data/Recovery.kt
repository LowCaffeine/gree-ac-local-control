package dev.accontrol.data

/** Result of sending one change to an AC. */
internal enum class SendResult { Ok, Rejected, NoReply, Superseded }

/**
 * After [fails] status failures in a row, is it time to fetch a new key? Starts at the second
 * failure, then keeps retrying with a growing pause (10 s, 20 s, … up to 60 s).
 */
internal fun rebindDue(fails: Int, sinceLastTryMs: Long): Boolean =
    fails >= 2 && sinceLastTryMs >= minOf(10_000L * (fails - 1), 60_000L)

/**
 * Which of the ACs that answered ([macs]) is the one just added? [hint] is the end of its MAC,
 * from its hotspot name: a match counts even if the AC was already known (it's being re-added
 * after a Wi-Fi change). Without a match, only an AC the app has never seen counts.
 */
internal fun joinedAc(macs: List<String>, knownBefore: Set<String>, hint: String?): String? =
    macs.firstOrNull { hint != null && it.endsWith(hint) } ?: macs.firstOrNull { it !in knownBefore }

/** Which [removed] ACs come back after a search: those that answered and that [restore] allows. Background searches pass null. */
internal fun returningAcs(answered: List<String>, removed: Set<String>, restore: ((String) -> Boolean)?): Set<String> =
    if (restore == null) emptySet() else answered.filter { it in removed && restore(it) }.toSet()

/** Network name to suggest in "Add an AC". ACs can't join 5 GHz, so prefer one that worked over a "5G" name. */
internal fun suggestedSsid(current: String?, lastWorked: String?, lastSeen: String?): String {
    val usable = current?.takeUnless { it.contains("5g", ignoreCase = true) }
    return usable ?: lastWorked ?: current ?: lastSeen ?: ""
}

/**
 * Why adding an AC didn't work, from what was seen on the way: [backOnWifi] the phone returned to
 * Wi-Fi, [acknowledged] the AC replied to the Wi-Fi details, [hotspotVisible] its own hotspot is
 * still there afterwards (null if unknown).
 */
internal fun setupFailure(
    ssid: String, hotspot: String, backOnWifi: Boolean, acknowledged: Boolean, hotspotVisible: Boolean?,
): String = when {
    !backOnWifi -> "Your phone didn't return to Wi‑Fi, so it couldn't look for the AC. Connect it to $ssid, then tap ⟳ on Home."
    hotspotVisible == true && !acknowledged ->
        "The AC didn't reply when sent your Wi‑Fi details, and $hotspot is still on. Stand closer, put it in pairing mode again and retry."
    hotspotVisible == true ->
        "The AC got your Wi‑Fi details but couldn't join $ssid: $hotspot is still on. Check the password and that $ssid is a 2.4 GHz network, then retry."
    hotspotVisible == false ->
        "The AC left pairing mode, so it has probably joined $ssid, but your phone can't reach it. Connect the phone to $ssid itself (not a guest network), then tap ⟳ on Home. Restarting the router or extender can help."
    else -> "The AC didn't show up on $ssid. Check the password and that it's the 2.4 GHz network, then put the AC in pairing mode again and retry."
}
