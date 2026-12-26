package dev.expensetracker.prototype

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.annotation.RequiresPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.expensetracker.model.LockRule

/**
 * Hides the home screen until the phone's owner unlocks it. One per process, so closing the app locks it.
 * This guards the screen only. The database has its own key, which stays usable for quick entry and limit alerts.
 */
class AppLock(context: Context) {
    private val settings = context.getSharedPreferences("app_lock", Context.MODE_PRIVATE)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private var unlocked = false
    private var leftAt: Long? = null

    var enabled by mutableStateOf(settings.getBoolean(ENABLED, true))
        private set
    /** False when the phone has no PIN, pattern, password or fingerprint to ask for. */
    var available by mutableStateOf(keyguard.isDeviceSecure)
        private set
    var locked by mutableStateOf(true)
        private set

    fun entering() {
        available = keyguard.isDeviceSecure
        val required = enabled && available
        if (LockRule.mustUnlock(required, unlocked, leftAt?.let { SystemClock.elapsedRealtime() - it })) {
            unlocked = false
            locked = true
        } else {
            unlock()
        }
    }

    fun leaving() {
        if (!locked) leftAt = SystemClock.elapsedRealtime()
    }

    fun unlock() {
        unlocked = true
        leftAt = null
        locked = false
    }

    fun turn(on: Boolean) {
        settings.edit { putBoolean(ENABLED, on) }
        enabled = on
    }

    private companion object {
        const val ENABLED = "enabled"
    }
}

/** Android's own prompt. The app only learns whether it succeeded, never a fingerprint or PIN. */
class UnlockPrompt(private val activity: Activity) {
    private var cancel: CancellationSignal? = null
    val showing get() = cancel != null

    /** [done] gets true, or false with a message when there is something to explain. */
    @RequiresPermission(Manifest.permission.USE_BIOMETRIC)
    fun show(title: String, done: (success: Boolean, problem: String?) -> Unit) {
        if (showing) return
        val signal = CancellationSignal().also { cancel = it }
        val prompt = BiometricPrompt.Builder(activity).setTitle(title).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            } else {
                @Suppress("DEPRECATION") setDeviceCredentialAllowed(true)
            }
        }.build()
        prompt.authenticate(
            signal, activity.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finish(true, null)

                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    val chosen = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                        code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                    finish(false, if (chosen) null else message.toString())
                }

                private fun finish(success: Boolean, problem: String?) {
                    // A prompt that was dismissed with its screen has nothing left to answer to.
                    if (cancel !== signal) return
                    cancel = null
                    done(success, problem)
                }
            },
        )
    }

    fun dismiss() {
        val signal = cancel
        cancel = null
        signal?.cancel()
    }
}

@Composable
fun LockScreen(problem: String?, unlock: () -> Unit, openQuickAdd: () -> Unit) = Surface(Modifier.fillMaxSize()) {
    Column(
        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Locked", style = MaterialTheme.typography.headlineLarge)
        Text("Use your fingerprint or your phone's PIN, pattern or password to see your expenses.")
        problem?.let {
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = unlock, modifier = Modifier.fillMaxWidth()) { Text("Unlock") }
        OutlinedButton(onClick = openQuickAdd, modifier = Modifier.fillMaxWidth()) { Text("Add expense without unlocking") }
    }
}

@Composable
fun LockRow(lock: AppLock, turn: (on: Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth()
        .toggleable(lock.enabled && lock.available, enabled = lock.available, role = Role.Switch, onValueChange = turn)
        .padding(vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text("App lock")
        Text(
            if (lock.available) {
                "Asks for your fingerprint or phone PIN after a minute away. Adding an expense stays open."
            } else {
                "Set a screen lock in your phone's settings to use this."
            },
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Switch(checked = lock.enabled && lock.available, onCheckedChange = null, enabled = lock.available)
}
