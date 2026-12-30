package dev.accontrol.link

/**
 * Tracks changes that are shown on screen but not yet confirmed by the AC, per AC and field.
 * Newest wins: an older command that is still waiting can be skipped, and when a command
 * fails it only takes back a field nobody has changed since, to the last confirmed value.
 */
class PendingWrites {
    private class Slot(var confirmed: Int, var latest: Long = 0, var open: Int = 0)

    private val slots = HashMap<Pair<String, String>, Slot>()
    private var seq = 0L

    /** Registers a change; [current] gives the value on screen before it. Returns the change's id. */
    @Synchronized
    fun begin(mac: String, fields: Set<String>, current: (String) -> Int): Long {
        val id = ++seq
        for (f in fields) slots.getOrPut(mac to f) { Slot(current(f)) }.apply { latest = id; open++ }
        return id
    }

    /** True when every field of this change has been changed again since. */
    @Synchronized
    fun isSuperseded(mac: String, fields: Set<String>, id: Long): Boolean =
        fields.all { (slots[mac to it]?.latest ?: id) != id }

    @Synchronized
    fun isPending(mac: String): Boolean = slots.keys.any { it.first == mac }

    @Synchronized
    fun succeed(mac: String, values: Map<String, Int>) {
        for ((f, v) in values) slots[mac to f]?.let { it.confirmed = v; close(mac, f, it) }
    }

    /** Ends a failed (or skipped) change. Returns the fields to put back, with their confirmed values. */
    @Synchronized
    fun fail(mac: String, fields: Set<String>, id: Long): Map<String, Int> {
        val restore = LinkedHashMap<String, Int>()
        for (f in fields) {
            val s = slots[mac to f] ?: continue
            if (s.latest == id) restore[f] = s.confirmed
            close(mac, f, s)
        }
        return restore
    }

    private fun close(mac: String, f: String, s: Slot) {
        if (--s.open <= 0) slots.remove(mac to f)
    }
}
