package dev.accontrol.data

/** How the app is reaching the ACs right now; drives the footer on Home. */
sealed interface ControlPath {
    /** Direct UDP on the home Wi-Fi. [network] is null when Android hides the name. */
    data class Local(val network: String?) : ControlPath

    /** Reserved for a future remote mode (e.g. through Home Assistant or a cloud service). */
    data object Cloud : ControlPath

    /** Phone isn't on Wi-Fi, so local control can't reach the ACs. */
    data object NoWifi : ControlPath

    val label: String
        get() = when (this) {
            is Local -> "Local control · ${network ?: "Wi‑Fi"}"
            Cloud -> "Cloud control · via internet"
            NoWifi -> "Not on Wi‑Fi · local control paused"
        }
}
