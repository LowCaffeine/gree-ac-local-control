package dev.accontrol.link

import org.json.JSONArray
import org.json.JSONObject

/**
 * Phone <-> watch protocol over the Wearable Data Layer (MessageClient).
 * The watch never talks UDP: it asks the phone, which owns discovery, keys and commands.
 *
 *  watch -> phone  /ac/list    {"id"}                          ask for a fresh list
 *  phone -> watch  /ac/list    {"id","acs":[AC…]}               the list
 *  watch -> phone  /ac/set     {"id","mac","opt","val"}         change one field
 *  phone -> watch  /ac/status  {"id"?, "ac":AC}                 reply to /ac/set, or a change pushed by the phone
 *  phone -> watch  /ac/error   {"id","mac","error","ac"?}       the AC didn't answer, or refused
 */
object WearLink {
    const val PATH_LIST = "/ac/list"
    const val PATH_SET = "/ac/set"
    const val PATH_STATUS = "/ac/status"
    const val PATH_ERROR = "/ac/error"

    /** Capability names declared in each app's res/values/wear.xml. */
    const val CAP_PHONE = "ac_control_phone"
    const val CAP_WATCH = "ac_control_watch"

    const val ERR_AC = "ac_not_responding"
    const val ERR_REFUSED = "ac_refused"

    /** Fields the watch may change. Anything else is ignored by the phone. */
    val SETTABLE = setOf(
        "Pow", "Mod", "SetTem", "WdSpd", "Lig",
        "SwUpDn", "SwingLfRig", "Tur", "Quiet", "SwhSlp", "Health", "Air", "Blo",
    )
}

/** One AC as the watch sees it. [extras] holds Lig and the advanced fields; [caps] the fields it reports. */
data class AcSnapshot(
    val mac: String,
    val name: String,
    val online: Boolean,
    val pow: Int,
    val mod: Int,
    val setTem: Int,
    val wdSpd: Int,
    val temSen: Int?,
    val caps: Set<String> = emptySet(),
    val extras: Map<String, Int> = emptyMap(),
) {
    val running get() = online && pow == 1
    fun supports(field: String) = field in caps

    fun value(field: String): Int = when (field) {
        "Pow" -> pow
        "Mod" -> mod
        "SetTem" -> setTem
        "WdSpd" -> wdSpd
        else -> extras[field] ?: 0
    }

    fun with(field: String, v: Int): AcSnapshot = when (field) {
        "Pow" -> copy(pow = v)
        "Mod" -> copy(mod = v)
        "SetTem" -> copy(setTem = v)
        "WdSpd" -> copy(wdSpd = v)
        else -> copy(extras = extras + (field to v))
    }
}

data class SetRequest(val id: String, val mac: String, val opt: String, val value: Int)

/** JSON encoding shared by both apps. */
object LinkJson {
    fun acToJson(a: AcSnapshot) = JSONObject().apply {
        put("mac", a.mac); put("name", a.name); put("online", a.online)
        put("pow", a.pow); put("mod", a.mod); put("setTem", a.setTem); put("wdSpd", a.wdSpd)
        a.temSen?.let { put("temSen", it) }
        put("caps", JSONArray(a.caps.sorted()))
        put("extras", JSONObject().apply { a.extras.forEach { (k, v) -> put(k, v) } })
    }

    fun acFromJson(o: JSONObject) = AcSnapshot(
        mac = o.getString("mac"),
        name = o.optString("name", o.getString("mac")),
        online = o.optBoolean("online"),
        pow = o.optInt("pow"),
        mod = o.optInt("mod", 1),
        setTem = o.optInt("setTem", 24),
        wdSpd = o.optInt("wdSpd"),
        temSen = if (o.has("temSen")) o.optInt("temSen") else null,
        caps = o.optJSONArray("caps")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty(),
        extras = o.optJSONObject("extras")?.let { e -> e.keys().asSequence().associateWith { e.getInt(it) } }.orEmpty(),
    )

    fun listToJson(acs: List<AcSnapshot>) = JSONArray().apply { acs.forEach { put(acToJson(it)) } }
    fun listFromJson(a: JSONArray) = (0 until a.length()).map { acFromJson(a.getJSONObject(it)) }

    private fun bytes(o: JSONObject) = o.toString().toByteArray(Charsets.UTF_8)
    private fun obj(b: ByteArray): JSONObject? = runCatching { JSONObject(String(b, Charsets.UTF_8)) }.getOrNull()

    fun listRequest(id: String) = bytes(JSONObject().put("id", id))
    fun listReply(id: String?, acs: List<AcSnapshot>) = bytes(JSONObject().put("id", id ?: "").put("acs", listToJson(acs)))
    fun setRequest(r: SetRequest) =
        bytes(JSONObject().put("id", r.id).put("mac", r.mac).put("opt", r.opt).put("val", r.value))
    fun status(id: String?, ac: AcSnapshot) = bytes(JSONObject().put("id", id ?: "").put("ac", acToJson(ac)))
    fun error(id: String, mac: String, error: String, ac: AcSnapshot?) = bytes(
        JSONObject().put("id", id).put("mac", mac).put("error", error).apply { ac?.let { put("ac", acToJson(it)) } }
    )

    fun id(b: ByteArray): String? = obj(b)?.optString("id")?.ifEmpty { null }

    fun parseSet(b: ByteArray): SetRequest? {
        val o = obj(b) ?: return null
        val opt = o.optString("opt")
        if (opt !in WearLink.SETTABLE || !o.has("val")) return null
        return SetRequest(o.optString("id"), o.optString("mac").ifEmpty { return null }, opt, o.getInt("val"))
    }

    fun parseList(b: ByteArray): List<AcSnapshot>? = obj(b)?.optJSONArray("acs")?.let { runCatching { listFromJson(it) }.getOrNull() }
    fun parseStatus(b: ByteArray): AcSnapshot? = obj(b)?.optJSONObject("ac")?.let { runCatching { acFromJson(it) }.getOrNull() }
    fun parseError(b: ByteArray): String? = obj(b)?.optString("error")?.ifEmpty { null }
}
