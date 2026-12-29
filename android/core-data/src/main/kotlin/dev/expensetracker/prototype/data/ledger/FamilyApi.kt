package dev.expensetracker.prototype.data.ledger

import dev.expensetracker.model.TransactionKind
import java.time.OffsetDateTime
import java.util.Locale
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class FamilyReply(val status: Int, val body: String)

/** Carries one request to the family API and adds the sign-in. [FamilyAccount] is the real one. */
fun interface FamilyConnection {
    suspend fun call(method: String, path: String, body: String?): FamilyReply
}

/** [message] is the server's short code. */
class FamilyException(code: String, val retryable: Boolean) : Exception(code)

@Serializable
data class FamilyMe(val alias: String? = null, val household: Household? = null) {
    @Serializable
    data class Household(val id: String, val name: String, val role: String, val memberId: String, val members: Int)
}

/** The only fields of an expense that ever leave the phone. */
@Serializable
internal data class SharedExpense(
    val kind: String, val amountPaise: Long, val reportDate: String, val label: String? = null, val categoryId: String,
    val forWhom: String? = null, val refundOfId: String? = null,
) {
    companion object {
        fun of(row: LocalTransactionEntity, categoryId: String, refundOf: String?) = SharedExpense(
            row.kind.name.lowercase(Locale.ROOT), row.amountPaise, row.reportDate.toString(), row.merchantLabel, categoryId,
            row.beneficiaryLabel, refundOf,
        ).also { require(row.kind == TransactionKind.EXPENSE || row.kind == TransactionKind.REFUND) { "NOT_AN_EXPENSE" } }
    }
}

@Serializable
internal data class FamilyChange(
    val seq: String, val entity: String, val id: String, val op: String, val value: JsonObject? = null,
)

@Serializable
internal data class FamilyPage(val changes: List<FamilyChange>, val nextCursor: String, val hasMore: Boolean)

@Serializable
internal data class FamilyMutation(
    val mutationId: String, val entity: String, val operation: String, val id: String, val baseVersion: Long,
    val value: JsonElement? = null,
)

@Serializable
internal data class FamilyResult(val mutationId: String, val status: String, val code: String? = null)

internal class FamilyApi(private val connection: FamilyConnection) {
    @Serializable private class Answer<T>(val data: T)
    @Serializable private class Refusal(val error: Reason)
    @Serializable private class Reason(val code: String, val retryable: Boolean = false)
    @Serializable private class Mutations(val mutations: List<FamilyMutation>)
    @Serializable private class Alias(val alias: String)
    @Serializable private class Named(val name: String)
    @Serializable private class Code(val code: String)
    @Serializable private class Invite(val code: String, val expiresAt: String)
    @Serializable private class Results(val results: List<FamilyResult>)

    suspend fun me(): FamilyMe = ask("GET", "/v1/me", null, Answer.serializer(FamilyMe.serializer()))

    suspend fun setAlias(alias: String): FamilyMe =
        ask("PATCH", "/v1/me", json.encodeToString(Alias.serializer(), Alias(alias)), Answer.serializer(FamilyMe.serializer()))

    suspend fun create(name: String): FamilyMe =
        ask("POST", "/v1/households", json.encodeToString(Named.serializer(), Named(name)), Answer.serializer(FamilyMe.serializer()))

    suspend fun join(code: String): FamilyMe =
        ask("POST", "/v1/households/join", json.encodeToString(Code.serializer(), Code(code)), Answer.serializer(FamilyMe.serializer()))

    suspend fun invite(household: String): FamilyInvite =
        ask("POST", "/v1/households/$household/invites", "{}", Answer.serializer(Invite.serializer()))
            .let { FamilyInvite(it.code, OffsetDateTime.parse(it.expiresAt).toInstant()) }

    suspend fun leave(household: String) {
        ask("POST", "/v1/households/$household/leave", "{}", Answer.serializer(JsonObject.serializer()))
    }

    suspend fun remove(household: String, member: String) {
        ask("DELETE", "/v1/households/$household/members/$member", null, Answer.serializer(JsonObject.serializer()))
    }

    suspend fun pull(household: String, cursor: Long): FamilyPage =
        ask("GET", "/v1/households/$household/sync?cursor=$cursor&limit=200", null, Answer.serializer(FamilyPage.serializer()))

    suspend fun push(household: String, mutations: List<FamilyMutation>): List<FamilyResult> =
        ask("POST", "/v1/households/$household/sync", encode(mutations), Answer.serializer(Results.serializer())).results

    private suspend fun <T> ask(method: String, path: String, body: String?, answer: DeserializationStrategy<Answer<T>>): T {
        val reply = connection.call(method, path, body)
        // Never pass on the parser's message: it quotes the text it could not read.
        try {
            if (reply.status == 200) return json.decodeFromString(answer, reply.body).data
            val error = json.decodeFromString(Refusal.serializer(), reply.body).error
            throw FamilyException(error.code, error.retryable)
        } catch (_: SerializationException) {
            throw FamilyException("UNREADABLE_ANSWER", retryable = reply.status >= 500)
        }
    }

    companion object {
        /** A newer server may add fields. An empty field is left out rather than sent as null. */
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

        fun encode(mutations: List<FamilyMutation>): String = json.encodeToString(Mutations.serializer(), Mutations(mutations))
    }
}
