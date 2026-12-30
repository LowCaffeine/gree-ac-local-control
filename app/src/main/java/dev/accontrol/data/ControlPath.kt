package dev.accontrol.data

/** How the app is reaching the ACs right now; drives the footer on Home. */
sealed interface ControlPath {
    /**
     * Direct UDP on the Wi-Fi the phone is on. [network] is null when Android hides the name.
     * [reachable] is false when none of your ACs answer there, e.g. on someone else's Wi-Fi.
     */
    data class Local(val network: String?, val reachable: Boolean = true) : ControlPath

    /** Phone isn't on Wi-Fi, so local control can't reach the ACs. */
    data object NoWifi : ControlPath

    val label: String
        get() = when (this) {
            is Local -> if (reachable) "Local control · ${network ?: "Wi‑Fi"}" else "On ${network ?: "Wi‑Fi"} · your ACs aren't reachable here"
            NoWifi -> "Not on Wi‑Fi · local control paused"
        }
}
