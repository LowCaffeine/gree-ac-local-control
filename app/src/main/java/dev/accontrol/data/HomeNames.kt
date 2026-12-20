package dev.accontrol.data

/**
 * Optional starting names for your ACs, keyed by the end of each module's MAC address
 * (the same hex that appears in its hotspot name). Written into the phone's saved
 * name table once; after that, renaming an AC in the app is what counts.
 *
 * Empty by default. To pre-name your own units in a personal build, add entries like:
 *
 *     "a1b2c3d4" to "Room 1",
 *     "e5f6" to "Room 2",
 */
object HomeNames {
    val SEED: Map<String, String> = emptyMap()
}
