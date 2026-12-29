package dev.expensetracker.prototype.data.ledger

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same samples are sent to, and compared with, the real server by tests/helpers/family_flow.ts. */
class FamilyApiTest {
    private val home = "00000000-0000-4000-8000-000000000001"
    private val category = "10000000-0000-4000-8000-000000000001"
    private fun sample(name: String) = File("../../fixtures/sync/$name.json").readText()
    private fun api(status: Int, body: String) = FamilyApi { _, _, _ -> FamilyReply(status, body) }
    private fun failure(status: Int, body: String) =
        assertThrows(FamilyException::class.java) { runBlocking { api(status, body).me() } }

    private fun mutation(number: Int, item: Int, base: Long, value: SharedExpense?) = FamilyMutation(
        "30000000-0000-4000-8000-00000000000$number", "transaction", if (value == null) "delete" else "upsert",
        "20000000-0000-4000-8000-00000000000$item", base,
        value?.let { FamilyApi.json.encodeToJsonElement(SharedExpense.serializer(), it) },
    )

    @Test fun thePhoneWritesExactlyWhatTheServerAccepts() {
        val today = LocalDate.of(2026, 12, 26)
        val now = Instant.parse("2026-12-26T09:30:00Z")
        val expense = ManualEntry.create(18_600, UUID.randomUUID(), "दूध", today, now, "School")
        val refund = ManualEntry.refund(expense, 2_000, today, now).copy(merchantLabel = null, beneficiaryLabel = null)
        val body = FamilyApi.encode(
            listOf(
                mutation(1, 1, 0, SharedExpense.of(expense, category, null)),
                mutation(2, 2, 0, SharedExpense.of(refund, category, "20000000-0000-4000-8000-000000000001")),
                mutation(3, 2, 1, null),
            ),
        )
        assertEquals(Json.parseToJsonElement(sample("push")), Json.parseToJsonElement(body))
        // Neither the entry's own ID nor its personal category leaves the phone.
        for (private in listOf(expense.id, refund.id, expense.categoryId)) assertFalse(body.contains(private.toString()))
    }

    @Test fun aRefundOfASharedExpenseStartsPrivate() {
        val now = Instant.parse("2026-12-26T09:30:00Z")
        val expense = ManualEntry.create(100, UUID.randomUUID(), "", LocalDate.of(2026, 12, 26), now)
            .copy(sharedId = UUID.randomUUID(), shareVersion = 3, shareState = "shared")
        val refund = ManualEntry.refund(expense, 50, LocalDate.of(2026, 12, 26), now)
        assertEquals(listOf(null, null, "private"), listOf(refund.sharedId, refund.shareVersion, refund.shareState))
    }

    @Test fun thePhoneReadsWhatTheServerSendsAndIgnoresNewFields() = runBlocking {
        val newer = sample("pull").replaceFirst("\"changes\"", "\"addedLater\": {}, \"changes\"")
        for (body in listOf(sample("pull"), newer)) {
            val page = api(200, body).pull(home, 0)
            assertEquals("7" to false, page.nextCursor to page.hasMore)
            assertEquals(listOf("household", "member", "category", "budget", "transaction", "transaction"), page.changes.map { it.entity })
            assertEquals(
                SharedExpense("expense", 18_600, "2026-12-26", "दूध", category, "School"),
                FamilyApi.json.decodeFromJsonElement(SharedExpense.serializer(), page.changes[4].value!!),
            )
            assertEquals(null, page.changes[5].value)
        }
    }

    @Test fun requestsGoToTheRightPlace() = runBlocking {
        val asked = mutableListOf<Triple<String, String, JsonElement?>>()
        val api = FamilyApi { method, path, body ->
            asked += Triple(method, path, body?.let(Json::parseToJsonElement))
            FamilyReply(200, """{"data":{"alias":null,"household":null,"results":[],"changes":[],"nextCursor":"0","hasMore":false}}""")
        }
        assertEquals(FamilyMe(), api.me())
        api.pull(home, 12)
        api.push(home, emptyList())
        assertEquals(
            listOf<Any?>(
                "GET" to "/v1/me", "GET" to "/v1/households/$home/sync?cursor=12&limit=200", "POST" to "/v1/households/$home/sync",
            ),
            asked.map { it.first to it.second },
        )
    }

    @Test fun familyActionsSendExactlyTheFieldsTheServerAccepts() = runBlocking {
        val asked = mutableListOf<String>()
        val api = FamilyApi { method, path, body ->
            asked += listOfNotNull(method, path, body).joinToString(" ")
            FamilyReply(
                200,
                if (path.endsWith("/invites")) """{"data":{"inviteId":"x","expiresAt":"2027-01-01T10:00:00.123456+00:00","code":"ABCD-EFGH-JKMN-PQRS"}}"""
                else """{"data":{}}""",
            )
        }
        api.setAlias("आशा")
        api.create("घर")
        api.join("abcd efgh jkmn pqrs")
        assertEquals(FamilyInvite("ABCD-EFGH-JKMN-PQRS", Instant.parse("2027-01-01T10:00:00.123456Z")), api.invite(home))
        api.remove(home, category)
        api.leave(home)
        assertEquals(
            listOf(
                """PATCH /v1/me {"alias":"आशा"}""", """POST /v1/households {"name":"घर"}""",
                """POST /v1/households/join {"code":"abcd efgh jkmn pqrs"}""", "POST /v1/households/$home/invites {}",
                "DELETE /v1/households/$home/members/$category", "POST /v1/households/$home/leave {}",
            ),
            asked,
        )
    }

    @Test fun refusalsKeepOnlyTheirCode() {
        val refused = failure(403, """{"error":{"code":"FORBIDDEN","message":"m","retryable":false},"requestId":"r"}""")
        assertEquals("FORBIDDEN" to false, refused.message to refused.retryable)
        assertTrue(failure(503, """{"error":{"code":"TEMPORARILY_UNAVAILABLE","message":"m","retryable":true}}""").retryable)
        // A page from a hotel's Wi-Fi, or half an answer.
        for (body in listOf("<html>synthetic-secret</html>", """{"data":{"household":{"name":"synthetic-secret"""", "")) {
            val unreadable = failure(200, body)
            assertEquals(listOf("UNREADABLE_ANSWER", null), listOf(unreadable.message, unreadable.cause))
        }
        assertTrue(failure(502, "Bad gateway").retryable)
    }
}
