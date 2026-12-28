package dev.expensetracker.prototype

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.lifecycleScope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import dev.expensetracker.prototype.data.ledger.FamilyAccount
import dev.expensetracker.prototype.data.ledger.FamilyException
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.launch

/** Belongs to the activity rather than the screen, so signing in finishes even if the app locks behind Google's window. */
class FamilySignIn(private val activity: ComponentActivity, private val account: FamilyAccount) {
    private val google by lazy { CredentialManager.create(activity) }
    val person = account.observePerson()
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    fun signIn() = run {
        // Google signs the scrambled number into its proof and the server gets the number itself. A stolen proof is useless.
        val nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
        val scrambled = MessageDigest.getInstance("SHA-256").digest(nonce.toByteArray()).joinToString("") { "%02x".format(it) }
        val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT).setNonce(scrambled).build()
        val answer = google.getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build()).credential
        if (answer !is CustomCredential || answer.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            return@run "Google gave an answer this app can't use. Please try again."
        }
        account.signIn(GoogleIdTokenCredential.createFrom(answer.data).idToken, nonce)
        connection()
    }

    fun check() = run { connection() }

    fun signOut() = run {
        account.signOut()
        try {
            google.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: ClearCredentialException) {
            // Google may offer the same account first next time. The sign-in itself is gone.
        }
        "Signed out."
    }

    private suspend fun connection(): String = account.me().household
        ?.let { "Connected to the family server. Your family: ${it.name}." }
        ?: "Connected to the family server. You're not in a family yet."

    /** [work] returns what to tell the user, or null for nothing. */
    private fun run(work: suspend () -> String?) {
        if (busy) return
        busy = true
        message = null
        activity.lifecycleScope.launch {
            try {
                message = work()
            } catch (_: GetCredentialCancellationException) {
                // Closing Google's window needs no comment.
            } catch (_: NoCredentialException) {
                message = "Google didn't offer an account. Check that this phone is signed in to one in its settings."
            } catch (failure: GetCredentialException) {
                message = "Google sign-in didn't work (${failure.javaClass.simpleName})."
            } catch (_: GoogleIdTokenParsingException) {
                message = "Google gave an answer this app can't use. Please try again."
            } catch (_: IOException) {
                message = "The family server can't be reached. Check your internet connection."
            } catch (failure: FamilyException) {
                message = if (failure.message == FamilyAccount.SIGN_IN_AGAIN) "Your sign-in has ended. Please sign in again."
                else "The family server didn't accept that (${failure.message})."
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun FamilySection(signIn: FamilySignIn) = Column(
    Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    val person by remember(signIn) { signIn.person }.collectAsState(null)
    Text("Family sharing (being built)")
    val who = person
    if (who == null) {
        Text(
            "Signing in gives the family server your Google name, e-mail address and picture. Your expenses stay on this phone.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = signIn::signIn, enabled = !signIn.busy) { Text("Sign in with Google") }
    } else {
        Text("Signed in as ${who.email ?: "a Google account"}", style = MaterialTheme.typography.bodySmall)
        Row {
            TextButton(onClick = signIn::check, enabled = !signIn.busy) { Text("Check connection") }
            TextButton(onClick = signIn::signOut, enabled = !signIn.busy) { Text("Sign out") }
        }
    }
    if (signIn.busy) Text("One moment…", style = MaterialTheme.typography.bodySmall)
    signIn.message?.let {
        Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall)
    }
}
