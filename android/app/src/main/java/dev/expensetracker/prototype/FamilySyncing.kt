package dev.expensetracker.prototype

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.expensetracker.prototype.data.ledger.Family
import dev.expensetracker.prototype.data.ledger.FamilyAccount
import dev.expensetracker.prototype.data.ledger.FamilyException
import java.io.IOException
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val MINUTE = 60_000L

/**
 * Decides when to sync: when the app opens, shortly after a shared change, on request, and now and then in the
 * background. One per process. Saving an expense never waits for any of this.
 */
class FamilySyncing(private val context: Context, val account: FamilyAccount) {
    val family: Family = context.expenses.family(account)
    private val notes = context.getSharedPreferences("family_sync", Context.MODE_PRIVATE)
    private val jobs = context.getSystemService(JobScheduler::class.java)
    // Not tied to a screen, so closing one never leaves a request half handled.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val turn = Mutex()
    private var watching: Job? = null
    private var triedAt: Long? = null

    var running by mutableStateOf(false)
        private set
    var lastSynced by mutableStateOf(notes.getLong(LAST, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli))
        private set
    /** Why the last try failed. */
    var problem by mutableStateOf<String?>(null)
        private set
    /** The last try did not reach the server at all. */
    var offline by mutableStateOf(false)
        private set
    /**
     * Something that happened to the family and stays until it is dismissed. Kept on the phone, because the background
     * job may be the one to find out, and the app is often closed again before anyone looks.
     */
    var news by mutableStateOf(if (notes.getBoolean(LOST, false)) NO_LONGER_IN else null)
        private set

    /** The sign-in stopped working without anyone signing out. Kept on the phone for the same reason as [news]. */
    var signInEnded by mutableStateOf(notes.getBoolean(ENDED, false))
        private set

    fun dismissSignInEnded() {
        notes.edit { remove(ENDED) }
        signInEnded = false
    }

    /** [SIGNED_IN] stays until someone signs out themself, so finding nobody signed in while it is set means it ended. */
    private suspend fun checkSignIn() {
        if (account.observePerson().first() != null) {
            dismissSignInEnded()
            notes.edit { putBoolean(SIGNED_IN, true) }
        } else if (notes.getBoolean(SIGNED_IN, false)) {
            notes.edit { remove(SIGNED_IN); putBoolean(ENDED, true) }
            signInEnded = true
        }
    }

    /** Signed in and in a family, as far as this phone knows. */
    fun observeActive(): Flow<Boolean> =
        combine(account.observePerson(), family.observeBelongs()) { person, belongs -> person != null && belongs }

    fun dismissNews() {
        notes.edit { remove(LOST) }
        news = null
    }

    /** For any screen that can add or change expenses. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun watch() {
        if (watching?.isActive == true) return
        watching = scope.launch {
            try {
                account.observePerson().flatMapLatest { if (it == null) flowOf(null) else family.observeUnsent() }
                    .distinctUntilChanged().collectLatest { newest ->
                        if (newest == null) return@collectLatest
                        // The system takes over if the app is closed or offline before this has worked.
                        scheduleSoon()
                        // Until Undo has gone.
                        delay(6.seconds)
                        scope.launch { sync() }
                    }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                // Saved expenses could not be opened. The home screen says so, and this starts again with the next screen.
            }
        }
    }

    fun appOpened() {
        watch()
        val last = triedAt
        if (last == null || SystemClock.elapsedRealtime() - last > MINUTE) refresh()
    }

    fun refresh() { scope.launch { sync() } }

    /** Does something on the server, then syncs even if it failed: after a lost reply only the server knows. */
    suspend fun <T> act(action: suspend Family.() -> T): T = scope.async {
        try {
            family.action()
        } finally {
            sync()
        }
    }.await()

    suspend fun signOut() = scope.async {
        notes.edit { remove(SIGNED_IN) }
        account.signOut()
        // After a sync that was still running, so what it leaves behind goes too.
        turn.withLock {
            stopJobs()
            notes.edit { remove(LAST) }
            lastSynced = null
            problem = null
            dismissNews()
            // A sync that was still running may have noted the sign-in again.
            notes.edit { remove(SIGNED_IN) }
            dismissSignInEnded()
        }
    }.await()

    /** False when it is worth trying again by itself. */
    private suspend fun sync(): Boolean = turn.withLock {
        running = true
        try {
            checkSignIn()
            if (account.observePerson().first() == null) {
                stopJobs()
                return@withLock true
            }
            triedAt = SystemClock.elapsedRealtime()
            if (family.sync() != null) {
                notes.edit { putBoolean(LOST, true) }
                news = NO_LONGER_IN
            }
            lastSynced = Instant.now()
            notes.edit { putLong(LAST, lastSynced!!.toEpochMilli()) }
            problem = null
            if (family.observeBelongs().first()) {
                // Old news once they are in a family again.
                dismissNews()
                keepSyncing()
            } else {
                stopJobs()
            }
            true
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            problem = familyProblem(failure)
            offline = failure is IOException
            if (failure is FamilyException) checkSignIn()
            failure is FamilyException && !failure.retryable
        } finally {
            running = false
        }
    }

    /** Called by the system. [regular] is the half-hourly one. */
    internal fun runJob(regular: Boolean, finished: (tryAgain: Boolean) -> Unit): Job = scope.launch {
        try {
            val done = (!regular && family.observeUnsent().first() == null) || sync()
            // The regular one comes back anyway.
            finished(!done && !regular)
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            finished(false)
        }
    }

    private fun job(id: Int) = JobInfo.Builder(id, ComponentName(context, FamilySyncJob::class.java))
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)

    private fun scheduleSoon() {
        jobs.schedule(
            job(SOON).setMinimumLatency(15_000).setBackoffCriteria(15_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build(),
        )
    }

    private fun keepSyncing() {
        if (jobs.getPendingJob(REGULAR) == null) jobs.schedule(job(REGULAR).setPeriodic(30 * MINUTE).build())
    }

    private fun stopJobs() {
        jobs.cancel(SOON)
        jobs.cancel(REGULAR)
    }

    internal companion object {
        private const val LAST = "last"
        private const val LOST = "lost"
        private const val SIGNED_IN = "signed_in"
        private const val ENDED = "ended"
        // Without the family's name, which stays in the encrypted storage.
        private const val NO_LONGER_IN =
            "You're no longer in the family. Its shared expenses are gone from this phone. Your own list is unchanged."
        // The evening reminder uses 1 and 2.
        private const val SOON = 10
        const val REGULAR = 11
    }
}

class FamilySyncJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(parameters: JobParameters): Boolean {
        val syncing = (application as ExpenseApplication).family ?: return false
        work = syncing.runJob(parameters.jobId == FamilySyncing.REGULAR) { jobFinished(parameters, it) }
        return true
    }

    /** The internet went away or time is up. Stopping is safe at any point, and the system tries again. */
    override fun onStopJob(parameters: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}

/** What to tell the user. The server's codes are listed in its family.ts. */
fun familyProblem(failure: Exception): String = when {
    failure is IOException -> "No connection to the family server. Check your internet; it also tries again by itself."
    failure !is FamilyException -> when (failure.message) {
        "INVALID_NAME" -> "Enter a name of one line, up to 40 letters for you and 60 for the family."
        else -> problemMessage(failure)
    }
    else -> when (failure.message) {
        FamilyAccount.SIGN_IN_AGAIN, "AUTH_REQUIRED" -> "Your sign-in has ended. Sign in again to keep sharing."
        "INVITE_INVALID" -> "This code is wrong, already used or too old. Ask for a new one."
        "ALREADY_MEMBER" -> "You're already in a family."
        "HOUSEHOLD_FULL" -> "A family can have five people, and this one is full."
        "TRANSFER_REQUIRED" -> "You started this family, so you can only leave after everyone else has."
        "RATE_LIMITED" -> "That was tried too often. Wait a while and try again."
        "INVALID_LABEL" -> "Use a short name without phone numbers, account numbers or UPI IDs."
        "FORBIDDEN" -> "Only the person who started the family can do that."
        "NOT_FOUND" -> "That is no longer there."
        "TEMPORARILY_UNAVAILABLE" -> "The family server is busy. It tries again by itself."
        else -> "The family server didn't accept that (${failure.message})."
    }
}

/** Why one shared expense was refused. */
fun refusalReason(code: String): String = when (code) {
    "INVALID_LABEL" -> "its note or person looks like it holds a number that shouldn't be shared. Edit it and it goes again."
    "CATEGORY_UNAVAILABLE" -> "the family no longer uses that category. Edit it and it goes again."
    else -> "the server refused it ($code). Edit it to try again, or stop sharing it."
}
