package dev.expensetracker.prototype.data.ledger

import dev.expensetracker.prototype.data.SignInKeeper
import dev.expensetracker.prototype.data.Web
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up tokens and a made-up sign-in service that, like the real one, accepts each renewal once. */
class FamilyAccountTest {
    private data class Request(val method: String, val url: String, val headers: Map<String, String>, val body: String?)

    private class Keeper(var kept: String? = null) : SignInKeeper {
        var full = false
        override fun read() = kept
        override fun write(value: String?) { if (full && value != null) throw IOException("full"); kept = value }
    }

    private class Time(var now: Instant = Instant.parse("2026-12-28T06:00:00Z")) : Clock() {
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
    }

    private class Service : Web {
        val requests = mutableListOf<Request>()
        var number = 0
        var trouble: FamilyReply? = null
        var offline = false
        /** Set when the server no longer accepts the current sign-in, whatever the phone thinks. */
        var refuse = setOf<String>()

        override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): FamilyReply {
            requests += Request(method, url, headers, body)
            yield()
            if (offline) throw IOException("offline")
            return when {
                url.endsWith("grant_type=id_token") -> trouble ?: granted()
                url.endsWith("grant_type=refresh_token") -> trouble ?: when {
                    "\"renewal-$number\"" in body!! -> granted()
                    else -> FamilyReply(400, """{"code":400,"error_code":"refresh_token_already_used","msg":"renewal-1"}""")
                }
                url.endsWith("/auth/v1/logout?scope=local") -> FamilyReply(204, "")
                headers["Authorization"] == "Bearer access-$number" && "access-$number" !in refuse ->
                    FamilyReply(200, """{"data":{"alias":null,"household":null}}""")
                else -> FamilyReply(401, """{"error":{"code":"SIGN_IN_REQUIRED","retryable":false}}""")
            }
        }

        private fun granted(): FamilyReply {
            number++
            return FamilyReply(
                200,
                """{"access_token":"access-$number","token_type":"bearer","expires_in":3600,"expires_at":1,
                   "refresh_token":"renewal-$number","user":{"id":"x","email":"made-up@example.com","role":"authenticated"}}""",
            )
        }

        fun count(ending: String) = requests.count { it.url.endsWith(ending) }
    }

    private val address = FamilyAddress("https://family.example", "sb_publishable_made_up")
    private val service = Service()
    private val keeper = Keeper()
    private val time = Time()
    private fun account() = FamilyAccount(address, service, keeper, time)
    private fun code(work: suspend () -> Unit) = assertThrows(FamilyException::class.java) { runBlocking { work() } }

    @Test fun `signing in sends Google's proof once and keeps the result`() = runBlocking {
        val account = account()
        assertNull(account.observePerson().first())
        account.signIn("google-proof", "number")
        val sent = service.requests.single()
        assertEquals("https://family.example/auth/v1/token?grant_type=id_token", sent.url)
        assertEquals("""{"provider":"google","id_token":"google-proof","nonce":"number"}""", sent.body)
        assertEquals("sb_publishable_made_up", sent.headers["apikey"])
        assertFalse("Authorization" in sent.headers)
        assertEquals("made-up@example.com", account.observePerson().first()?.email)
        // After a restart it is still there, and Google's proof was not kept.
        assertEquals("made-up@example.com", account().observePerson().first()?.email)
        assertFalse("google-proof" in keeper.kept!!)
        assertNull(account().me().household)
        val asked = service.requests.last()
        assertEquals("GET https://family.example/functions/v1/api/v1/me", "${asked.method} ${asked.url}")
        assertEquals("Bearer access-1", asked.headers["Authorization"])
    }

    @Test fun `a refused sign-in changes nothing and repeats no message`() = runBlocking {
        service.trouble = FamilyReply(400, """{"code":400,"error_code":"bad_id_token","msg":"google-proof was bad"}""")
        val account = account()
        val failure = code { account.signIn("google-proof", "number") }
        assertEquals("bad_id_token", failure.message)
        assertFalse(failure.retryable)
        service.trouble = FamilyReply(400, """{"error":"invalid request","error_description":"Bad ID token"}""")
        assertEquals("SIGN_IN_400", code { account.signIn("google-proof", "number") }.message)
        service.trouble = FamilyReply(400, """{"error_code":"Look at google-proof"}""")
        assertEquals("SIGN_IN_400", code { account.signIn("google-proof", "number") }.message)
        service.trouble = FamilyReply(200, "<html>")
        assertEquals("UNREADABLE_ANSWER", code { account.signIn("google-proof", "number") }.message)
        assertNull(account.observePerson().first())
        assertNull(keeper.kept)
    }

    @Test fun `it renews shortly before running out, once, for everyone waiting`() = runBlocking {
        val account = account()
        account.signIn("google-proof", "number")
        time.now = time.now.plusSeconds(3600 - 61)
        account.me()
        assertEquals(0, service.count("refresh_token"))
        time.now = time.now.plusSeconds(2)
        List(5) { async { account.me() } }.awaitAll()
        assertEquals(1, service.count("refresh_token"))
        assertTrue("renewal-2" in keeper.kept!!)
        assertEquals("made-up@example.com", account.observePerson().first()?.email)
    }

    @Test fun `a sign-in the server no longer accepts is renewed even if the phone's clock says it is fine`() = runBlocking {
        val account = account()
        account.signIn("google-proof", "number")
        service.refuse = setOf("access-1")
        account.me()
        assertEquals(2, service.number)
        // Refused even when new: say so instead of trying for ever.
        service.refuse = setOf("access-2", "access-3")
        assertEquals("SIGN_IN_REQUIRED", code { account.me() }.message)
        assertEquals(3, service.number)
    }

    @Test fun `trouble or no internet while renewing keeps the sign-in, a refusal ends it`() = runBlocking {
        val account = account()
        account.signIn("google-proof", "number")
        time.now = time.now.plusSeconds(4000)
        service.offline = true
        assertThrows(IOException::class.java) { runBlocking { account.me() } }
        service.offline = false
        for (status in listOf(429, 500, 503)) {
            service.trouble = FamilyReply(status, "busy")
            assertTrue(code { account.me() }.retryable)
        }
        service.trouble = null
        account.me()
        assertEquals(2, service.number)
        // Used up elsewhere, for example by an older copy of the app's files.
        service.number = 9
        time.now = time.now.plusSeconds(4000)
        assertEquals(FamilyAccount.SIGN_IN_AGAIN, code { account.me() }.message)
        assertNull(account.observePerson().first())
        assertNull(keeper.kept)
        val before = service.requests.size
        assertEquals(FamilyAccount.SIGN_IN_AGAIN, code { account.me() }.message)
        assertEquals(before, service.requests.size)
    }

    @Test fun `signing out ends it here even without internet, and at the server when it can`() = runBlocking {
        val account = account()
        account.signIn("google-proof", "number")
        account.signOut()
        assertEquals("Bearer access-1", service.requests.last().headers["Authorization"])
        assertEquals(1, service.count("/auth/v1/logout?scope=local"))
        assertNull(keeper.kept)
        account.signIn("google-proof", "number")
        service.offline = true
        account.signOut()
        assertNull(account.observePerson().first())
        assertNull(keeper.kept)
        // One that had run out is renewed first, or the server would not know which to end. The renewal is not kept.
        service.offline = false
        account.signIn("google-proof", "number")
        time.now = time.now.plusSeconds(4000)
        account.signOut()
        assertEquals("Bearer access-${service.number}", service.requests.last().headers["Authorization"])
        assertNull(keeper.kept)
        account.signOut()
    }

    @Test fun `a full phone reports it but the renewed sign-in keeps working`() = runBlocking {
        val account = account()
        account.signIn("google-proof", "number")
        time.now = time.now.plusSeconds(4000)
        keeper.full = true
        assertThrows(IOException::class.java) { runBlocking { account.me() } }
        account.me()
        assertEquals(2, service.number)
    }

    @Test fun `something unreadable where the sign-in was kept only means signing in again`() = runBlocking {
        keeper.kept = "{\"access\":1"
        assertNull(account().observePerson().first())
    }
}
