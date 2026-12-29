package dev.expensetracker.prototype.data.ledger

import java.io.IOException
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

internal const val CODE = "ABCD-EFGH-JKMN-PQRS"

/** Follows the server's rules closely enough to test the phone. The real server has its own tests. */
internal class MadeUpFamilyServer {
    val home = UUID.randomUUID().toString()
    val groceries = UUID.randomUUID().toString()
    val transport = UUID.randomUUID().toString()
    private class Item(val entity: String, val id: String, var seq: Long, var value: JsonObject?)

    private val items = mutableListOf<Item>()
    private val members = mutableSetOf<String>()
    private val answered = mutableMapOf<String, Pair<JsonElement, JsonObject>>()
    private var seq = 0L
    /** Pages this small, so that reading takes several. */
    var pageSize = 2
    /** The request is handled, but its answer never arrives. */
    var loseNextPushReply = false
    /** Something that happens on the server just before the next push arrives. */
    var beforeNextPush: (() -> Unit)? = null
    var pushes = 0
        private set

    init {
        note("household", home, buildJsonObject { put("name", "घर") })
        note("category", groceries, category("Groceries", "groceries"))
        note("category", transport, category("Transport", "transport"))
    }

    fun category(name: String, seed: String?) = buildJsonObject {
        put("name", name); seed?.let { put("seedCode", it) }; put("archived", false); put("version", 1)
    }

    fun join(alias: String): FamilyConnection {
        val me = UUID.randomUUID().toString()
        members += me
        note("member", me, buildJsonObject { put("alias", alias); put("role", "member"); put("joinedAt", "2026-12-26T09:30:00+00:00") })
        return FamilyConnection { method, path, body -> answer(me, method, path, body) }
    }

    /** Someone signed in who is in no family yet. They can choose a name, join with [CODE] and leave. */
    fun stranger(): FamilyConnection {
        val me = UUID.randomUUID().toString()
        var alias: String? = null
        return FamilyConnection { method, path, body ->
            fun sent(name: String) = Json.parseToJsonElement(body!!).jsonObject.text(name)
            when {
                method == "PATCH" && path == "/v1/me" -> { alias = sent("alias"); answer(me, "GET", path, null) }
                path == "/v1/households/join" && sent("code") != CODE -> error(410, "INVITE_INVALID")
                path == "/v1/households/join" -> {
                    members += me
                    note("member", me, buildJsonObject { put("alias", alias!!); put("role", "member"); put("joinedAt", "2026-12-26T09:30:00+00:00") })
                    answer(me, "GET", "/v1/me", null)
                }
                path == "/v1/households/$home/leave" -> { remove(alias!!); data(JsonObject(emptyMap())) }
                else -> answer(me, method, path, body)
            }
        }
    }

    fun note(entity: String, id: String, value: JsonObject?) {
        val item = items.firstOrNull { it.entity == entity && it.id == id }
        if (item == null) items += Item(entity, id, ++seq, value) else { item.seq = ++seq; item.value = value }
    }

    fun expenses(): Map<String, JsonObject> =
        items.filter { it.entity == "transaction" && it.value != null }.associate { it.id to it.value!! }

    fun remove(alias: String) {
        val member = items.single { it.entity == "member" && it.value?.text("alias") == alias }.id
        members -= member
        items.filter { it.entity == "transaction" && it.value?.text("payerMemberId") == member }.forEach { note("transaction", it.id, null) }
        note("member", member, null)
    }

    /** As if the server had been put back to an earlier day. */
    fun forgetEverythingAfter(position: Long) {
        items.removeAll { it.seq > position }
        seq = position
    }

    fun position() = seq

    private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.content
    private fun data(value: JsonElement) = FamilyReply(200, JsonObject(mapOf("data" to value)).toString())
    private fun error(status: Int, code: String) =
        FamilyReply(status, """{"error":{"code":"$code","message":"m","retryable":false},"requestId":"r"}""")

    private fun answer(me: String, method: String, path: String, body: String?): FamilyReply = when {
        path == "/v1/me" -> data(buildJsonObject {
            put("alias", "synthetic")
            put("household", if (me !in members) JsonNull else buildJsonObject {
                put("id", home); put("name", "घर"); put("role", "member"); put("memberId", me); put("members", members.size)
            })
        })
        me !in members || !path.startsWith("/v1/households/$home/sync") -> error(404, "NOT_FOUND")
        method == "GET" -> pull(path.substringAfter("cursor=").substringBefore('&').toLong())
        else -> {
            pushes++
            beforeNextPush?.also { beforeNextPush = null }?.invoke()
            val results = Json.parseToJsonElement(body!!).jsonObject.getValue("mutations").jsonArray.map { change(me, it.jsonObject) }
            if (loseNextPushReply) {
                loseNextPushReply = false
                throw IOException("synthetic lost connection")
            }
            data(buildJsonObject { put("results", JsonArray(results)) })
        }
    }

    private fun pull(cursor: Long): FamilyReply {
        if (cursor > seq) return error(409, "CURSOR_AHEAD")
        val page = items.filter { it.seq > cursor }.sortedBy { it.seq }.take(pageSize)
        val next = page.lastOrNull()?.seq ?: seq
        return data(buildJsonObject {
            put("changes", JsonArray(page.map { item ->
                buildJsonObject {
                    put("seq", item.seq.toString()); put("entity", item.entity); put("id", item.id)
                    put("op", if (item.value == null) "delete" else "upsert")
                    item.value?.let { put("value", it) }
                }
            }))
            put("nextCursor", next.toString()); put("hasMore", next < seq); put("head", seq.toString())
        })
    }

    private fun change(me: String, sent: JsonObject): JsonObject {
        val mutation = sent.text("mutationId")!!
        answered[mutation]?.let { (before, answer) ->
            check(before == sent) { "A repeated change must be exactly the same" }
            return JsonObject(answer + ("status" to JsonPrimitive("replayed")))
        }
        val id = sent.text("id")!!
        val base = sent.getValue("baseVersion").jsonPrimitive.long
        val value = sent["value"]?.jsonObject
        val known = items.firstOrNull { it.entity == "transaction" && it.id == id }
        val old = known?.value
        fun refuse(code: String) = buildJsonObject {
            put("mutationId", mutation); put("status", if (code == "VERSION_CONFLICT") "conflict" else "rejected"); put("code", code)
        }
        if (known != null && old == null) return refuse("SHARE_WITHDRAWN")
        if (old == null && (value == null || base != 0L)) return refuse("NOT_FOUND")
        if (old != null && old.text("payerMemberId") != me) return refuse("FORBIDDEN")
        if (old != null && old.getValue("version").jsonPrimitive.long != base) return refuse("VERSION_CONFLICT")
        val refunds = expenses().filter { it.value.text("refundOfId") == id }
        if (value == null) {
            (refunds.keys + id).forEach { note("transaction", it, null) }
        } else {
            val original = value.text("refundOfId")
            if (original != null && original !in expenses()) return refuse("INVALID_REFUND_LINK")
            if (value.text("label") == "refuse me") return refuse("INVALID_LABEL")
            refunds.forEach { (refund, was) ->
                note("transaction", refund, JsonObject(was + ("version" to JsonPrimitive(was.getValue("version").jsonPrimitive.long + 1))))
            }
            note("transaction", id, JsonObject(value + ("payerMemberId" to JsonPrimitive(me)) + ("version" to JsonPrimitive(base + 1))))
        }
        return buildJsonObject { put("mutationId", mutation); put("status", "applied") }.also { answered[mutation] = sent to it }
    }
}
