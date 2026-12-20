package dev.accontrol.gree

/**
 * Tiny JSON writer for outgoing packets. org.json escapes "/" as "\/", which some
 * embedded parsers don't understand (it matters for Wi-Fi passwords), so we write
 * our own minimal, compact output.
 */
internal object Json {
    fun obj(vararg pairs: Pair<String, Any?>): String = buildString {
        append('{')
        pairs.forEachIndexed { i, (k, v) ->
            if (i > 0) append(',')
            str(k); append(':'); value(v)
        }
        append('}')
    }

    private fun StringBuilder.value(v: Any?) {
        when (v) {
            null -> append("null")
            is Raw -> append(v.json)
            is String -> str(v)
            is Number, is Boolean -> append(v.toString())
            is Collection<*> -> {
                append('[')
                v.forEachIndexed { i, e -> if (i > 0) append(','); value(e) }
                append(']')
            }
            else -> str(v.toString())
        }
    }

    private fun StringBuilder.str(s: String) {
        append('"')
        for (ch in s) when {
            ch == '"' -> append("\\\"")
            ch == '\\' -> append("\\\\")
            ch == '\n' -> append("\\n")
            ch == '\r' -> append("\\r")
            ch == '\t' -> append("\\t")
            ch < ' ' -> append(String.format("\\u%04x", ch.code))
            else -> append(ch)
        }
        append('"')
    }

    /** Already-encoded JSON to embed as-is. */
    class Raw(val json: String)
}
