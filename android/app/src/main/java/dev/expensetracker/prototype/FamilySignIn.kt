package dev.expensetracker.prototype

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import dev.expensetracker.prototype.data.ledger.FamilyException
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.launch

/** Belongs to the activity rather than the screen, so signing in finishes even if the app locks behind Google's window. */
class FamilySignIn(private val activity: ComponentActivity, private val syncing: FamilySyncing) {
    private val google by lazy { CredentialManager.create(activity) }
    val person = syncing.account.observePerson()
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
        syncing.account.signIn(GoogleIdTokenCredential.createFrom(answer.data).idToken, nonce)
        syncing.refresh()
        null
    }

    fun signOut() = run {
        syncing.signOut()
        try {
            google.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: ClearCredentialException) {
            // Google may offer the same account first next time. The sign-in itself is gone.
        }
        "Signed out."
    }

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
            } catch (failure: IOException) {
                message = familyProblem(failure)
            } catch (failure: FamilyException) {
                message = familyProblem(failure)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun FamilySection(signIn: FamilySignIn, openFamily: () -> Unit) = Column(
    Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    val person by remember(signIn) { signIn.person }.collectAsState(null)
    val who = person
    if (who == null) {
        Text(
            "Signing in gives the family server your Google name, e-mail address and picture. Expenses stay on this phone unless you share them.",
            color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
        )
        LineButton("Sign in with Google", enabled = !signIn.busy, onClick = signIn::signIn)
    } else {
        Text("Signed in as ${who.email ?: "a Google account"}", color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            LineButton(if (rememberFamilyActive()) "Family members" else "Start or join a family", onClick = openFamily)
            TextButton(onClick = signIn::signOut, enabled = !signIn.busy) { Text("Sign out") }
        }
    }
    if (signIn.busy) Text("One moment…", color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
    signIn.message?.let {
        Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
    }
}
