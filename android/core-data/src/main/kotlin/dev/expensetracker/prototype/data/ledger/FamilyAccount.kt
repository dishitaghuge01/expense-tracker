package dev.expensetracker.prototype.data.ledger

import android.content.Context
import dev.expensetracker.prototype.data.Https
import dev.expensetracker.prototype.data.SignInFile
import dev.expensetracker.prototype.data.SignInKeeper
import dev.expensetracker.prototype.data.Web
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where the family server is. [publicKey] is the publishable one, which every copy of the app contains. */
data class FamilyAddress(val url: String, val publicKey: String)

/** Who is signed in to family sharing on this phone. */
data class FamilyPerson(val email: String?)

/**
 * The sign-in for family sharing. It adds it to every request, renews it before it runs out, and keeps it encrypted.
 * Personal expenses never need it.
 */
class FamilyAccount internal constructor(
    private val address: FamilyAddress, private val web: Web, private val keeper: SignInKeeper, private val clock: Clock,
) : FamilyConnection {
    constructor(context: Context, address: FamilyAddress) : this(address, Https, SignInFile(context), Clock.systemUTC())

    @Serializable
    private data class Session(val access: String, val renewal: String, val endsAt: Long, val email: String? = null)

    @Serializable
    private class Granted(
        @SerialName("access_token") val access: String, @SerialName("refresh_token") val renewal: String,
        @SerialName("expires_in") val seconds: Long, val user: User? = null,
    )
    @Serializable private class User(val email: String? = null)
    @Serializable private class Refusal(@SerialName("error_code") val code: String? = null)

    // One at a time: a renewal can be used only once, so two at the same moment would end the sign-in.
    private val turn = Mutex()
    private var loaded = false
    private var session: Session? = null
    private val person = MutableStateFlow<FamilyPerson?>(null)

    /** Null while signed out. */
    fun observePerson(): Flow<FamilyPerson?> = flow {
        turn.withLock { current() }
        emitAll(person)
    }

    /** [googleToken] is Google's proof of who this is, and [nonce] what it was asked for with. */
    suspend fun signIn(googleToken: String, nonce: String) = withContext(NonCancellable) {
        turn.withLock {
            current()
            save(
                grant("id_token") {
                    put("provider", "google")
                    put("id_token", googleToken)
                    put("nonce", nonce)
                },
            )
        }
    }

    /** Works without internet too. The server is told if it can be reached. */
    suspend fun signOut() = withContext(NonCancellable) {
        turn.withLock {
            val last = current() ?: return@withLock
            save(null)
            try {
                val live = if (runsOut(last)) renewed(last) else last
                web.send("POST", "${address.url}/auth/v1/logout?scope=local", headers(live.access), "{}")
            } catch (_: IOException) {
                // It is gone from this phone, which is what was asked.
            } catch (_: FamilyException) {
            }
        }
    }

    suspend fun me(): FamilyMe = FamilyApi(this).me()

    override suspend fun call(method: String, path: String, body: String?): FamilyReply {
        val token = token(refused = null)
        val reply = send(method, path, body, token)
        // The phone's clock may be wrong, so the server decides whether a sign-in still counts.
        return if (reply.status == 401) send(method, path, body, token(refused = token)) else reply
    }

    private suspend fun send(method: String, path: String, body: String?, token: String) =
        web.send(method, "${address.url}/functions/v1/api$path", headers(token), body)

    // NonCancellable: the old renewal is spent once the server answers, so its replacement must be saved.
    private suspend fun token(refused: String?): String = withContext(NonCancellable) {
        turn.withLock {
            val now = current() ?: throw FamilyException(SIGN_IN_AGAIN, retryable = false)
            if (now.access != refused && !runsOut(now)) return@withLock now.access
            val next = try {
                renewed(now)
            } catch (failure: FamilyException) {
                if (!failure.retryable) {
                    save(null)
                    throw FamilyException(SIGN_IN_AGAIN, retryable = false)
                }
                throw failure
            }
            save(next)
            next.access
        }
    }

    private fun runsOut(session: Session) = session.endsAt - clock.instant().epochSecond < EARLY_SECONDS

    private suspend fun renewed(session: Session) = grant("refresh_token") { put("refresh_token", session.renewal) }
        .let { if (it.email == null) it.copy(email = session.email) else it }

    private suspend fun grant(kind: String, fields: JsonObjectBuilder.() -> Unit): Session {
        val reply = web.send(
            "POST", "${address.url}/auth/v1/token?grant_type=$kind", headers(null), buildJsonObject(fields).toString(),
        )
        try {
            if (reply.status == 200) {
                val granted = FamilyApi.json.decodeFromString(Granted.serializer(), reply.body)
                return Session(
                    granted.access, granted.renewal, clock.instant().epochSecond + granted.seconds, granted.user?.email,
                )
            }
        } catch (_: SerializationException) {
            throw FamilyException("UNREADABLE_ANSWER", retryable = true)
        }
        // Too many tries or trouble at the server says nothing about the sign-in itself.
        val refused = reply.status in setOf(400, 401, 403, 422)
        throw FamilyException(reason(reply.body) ?: "SIGN_IN_${reply.status}", retryable = !refused)
    }

    /** The service's short code only. Its message could repeat what was sent. */
    private fun reason(body: String): String? = try {
        FamilyApi.json.decodeFromString(Refusal.serializer(), body).code?.takeIf { shortCode.matches(it) }
    } catch (_: SerializationException) {
        null
    }

    private fun headers(token: String?) = buildMap {
        put("apikey", address.publicKey)
        put("Accept", "application/json")
        token?.let { put("Authorization", "Bearer $it") }
    }

    private suspend fun current(): Session? {
        if (!loaded) {
            session = withContext(Dispatchers.IO) { keeper.read() }?.let {
                try {
                    FamilyApi.json.decodeFromString(Session.serializer(), it)
                } catch (_: SerializationException) {
                    null
                }
            }
            loaded = true
            person.value = session?.let { FamilyPerson(it.email) }
        }
        return session
    }

    private suspend fun save(next: Session?) {
        // Used from memory even if saving fails, so a full phone does not end a working sign-in at once.
        session = next
        person.value = next?.let { FamilyPerson(it.email) }
        withContext(Dispatchers.IO) { keeper.write(next?.let { FamilyApi.json.encodeToString(Session.serializer(), it) }) }
    }

    companion object {
        /** The [FamilyException] code when there is no sign-in, or it has ended. */
        const val SIGN_IN_AGAIN = "SIGN_IN_AGAIN"
        private const val EARLY_SECONDS = 60
        private val shortCode = Regex("[a-z0-9_]{1,64}")
    }
}
