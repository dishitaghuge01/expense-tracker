package dev.expensetracker.prototype

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.ReportingDates
import dev.expensetracker.prototype.data.BackupException
import dev.expensetracker.prototype.data.BackupFailure
import dev.expensetracker.prototype.data.EncryptedStorageException
import dev.expensetracker.prototype.data.ledger.ExpenseStore
import dev.expensetracker.prototype.data.ledger.LedgerContents
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val REMIND_AFTER_DAYS = 30L

private fun backupProblem(failure: Exception): String = when ((failure as? BackupException)?.reason) {
    BackupFailure.NOT_A_BACKUP -> "That file isn't a backup from this app."
    BackupFailure.DAMAGED -> "That backup is damaged or incomplete."
    BackupFailure.NEWER_VERSION -> "That backup is from a newer version of this app. Update the app, then try again."
    BackupFailure.WRONG_PASSWORD -> "That password doesn't open this backup."
    null -> if (failure is EncryptedStorageException) problemMessage(failure) else "That didn't work. Please try again."
}

private fun dateOf(moment: Instant): LocalDate = ReportingDates.today(Clock.fixed(moment, ZoneOffset.UTC))

private fun describe(contents: LedgerContents): String {
    val parts = listOf(
        contents.expenses to "expense", contents.repeating to "repeating expense", contents.limits to "monthly limit",
        contents.categories to "category change",
    ).filter { it.first > 0 }.map { (number, name) -> "$number $name${if (number == 1) "" else "s"}" }
    return if (parts.size < 2) parts.firstOrNull() ?: "no expenses" else parts.dropLast(1).joinToString() + " and " + parts.last()
}

/** What the home screen's backup section can do. The pickers and dialogs live outside the scrolling list. */
class BackupActions(val lastMade: Instant?, val make: () -> Unit, val restore: () -> Unit)

@Composable
fun rememberBackupActions(showDialogs: Boolean): BackupActions {
    val context = LocalContext.current
    val files = remember { BackupFiles(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var lastMade by remember { mutableStateOf(files.lastMade) }
    var making by rememberSaveable { mutableStateOf(false) }
    // When the chosen backup was made, in epoch seconds, while its password is being asked for.
    var restoring by rememberSaveable { mutableStateOf<Long?>(null) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }

    val chooseWhere = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { file ->
        scope.launch {
            result = try {
                if (file == null) "No backup was saved." else {
                    files.save(file)
                    lastMade = files.lastMade
                    "Backup saved and checked. Keep the password somewhere safe: without it the backup can't be opened."
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                "The backup couldn't be saved there. Delete the unfinished file and try another place."
            }
            files.clear()
        }
    }
    val chooseBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) scope.launch {
            try {
                restoring = files.load(file).epochSecond
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                files.clear()
                result = if (failure is BackupException) backupProblem(failure) else "That file couldn't be read. Please try again."
            }
        }
    }

    if (showDialogs && making) {
        MakeDialog(files, close = { making = false }) {
            making = false
            chooseWhere.launch("Expenses ${context.expenses.today()}.expensebackup")
        }
    }
    restoring?.takeIf { showDialogs }?.let { made ->
        RestoreDialog(files, dateOf(Instant.ofEpochSecond(made))) { message ->
            restoring = null
            files.clear()
            result = message
        }
    }
    result?.takeIf { showDialogs }?.let { message ->
        AlertDialog(
            onDismissRequest = { result = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { result = null }) { Text("OK") } },
        )
    }
    return BackupActions(lastMade, make = { making = true }, restore = { chooseBackup.launch(arrayOf("*/*")) })
}

@Composable
fun BackupSection(actions: BackupActions, today: LocalDate) {
    var open by rememberSaveable { mutableStateOf(false) }
    val made = actions.lastMade?.let(::dateOf)
    TextButton(onClick = { open = !open }) {
        Text(
            when {
                open -> "Hide backup"
                made == null -> "Backup (none yet)"
                made.isBefore(today.minusDays(REMIND_AFTER_DAYS)) -> "Backup (time for a new one)"
                else -> "Backup (${dayLabel(made, today).replaceFirstChar { it.lowercase() }})"
            },
        )
    }
    if (open) {
        Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Your expenses are only on this phone. If it is lost or the app is uninstalled, a backup is the only way " +
                    "to get them back. Save it somewhere else, such as Google Drive.",
                style = MaterialTheme.typography.bodySmall,
            )
            made?.let { Text("Last backup: ${dayLabel(it, today)}. Anything added since is not in it.", style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(onClick = actions.make) { Text("Make a backup") }
            OutlinedButton(onClick = actions.restore) { Text("Restore a backup") }
        }
    }
}

@Composable
private fun MakeDialog(files: BackupFiles, close: () -> Unit, ready: () -> Unit) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    // Passwords are never put in saved state, which Android may write to disk.
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun make() {
        problem = when {
            password.length < ExpenseStore.MIN_BACKUP_PASSWORD -> "Use at least ${ExpenseStore.MIN_BACKUP_PASSWORD} characters."
            password != again -> "The two passwords are different."
            else -> null
        }
        if (problem != null) return
        busy = true
        scope.launch {
            try {
                files.prepare()
                store.makeBackup(password, files.outgoing)
                ready()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                files.clear()
                problem = backupProblem(failure)
            }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("Make a backup") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Choose a password for this backup. You need it to restore, and nobody can recover it for you, so write it down.")
                PasswordBox("Password", password, visible) { password = it; problem = null }
                PasswordBox("Same password again", again, visible) { again = it; problem = null }
                ShowPassword(visible) { visible = it }
                Status(problem, if (busy) "Preparing your backup…" else null)
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = ::make) { Text("Choose where to save") } },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("Close") } },
    )
}

/** Password first, then what is in the backup and what it will replace, then the restore itself. */
@Composable
private fun RestoreDialog(files: BackupFiles, made: LocalDate, finish: (message: String?) -> Unit) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<Pair<LedgerContents, LedgerContents>?>(null) }

    fun act(action: suspend () -> Unit) {
        busy = true
        problem = null
        scope.launch {
            try {
                action()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                problem = backupProblem(failure)
            }
            busy = false
        }
    }

    val ready = found
    AlertDialog(
        onDismissRequest = { if (!busy) finish(null) },
        title = { Text("Restore a backup") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (ready == null) {
                    Text("Enter the password for the backup made ${dayLabel(made, store.today()).replaceFirstChar { it.lowercase() }}.")
                    PasswordBox("Password", password, visible) { password = it; problem = null }
                    ShowPassword(visible) { visible = it }
                } else {
                    val (backup, phone) = ready
                    Text("This backup has ${describe(backup)}.")
                    if (!phone.isEmpty) {
                        Text(
                            "Restoring deletes what is on this phone now: ${describe(phone)}. This can't be undone.",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                Status(problem, if (busy) "Working…" else null)
            }
        },
        confirmButton = {
            if (ready == null) {
                TextButton(enabled = !busy && password.isNotEmpty(), onClick = {
                    act { found = store.backupContents(files.incoming, password) to store.contents() }
                }) { Text("Continue") }
            } else {
                TextButton(enabled = !busy, onClick = {
                    act {
                        // A rotation must not hide whether it finished.
                        withContext(NonCancellable) {
                            store.restoreBackup(files.incoming, password)
                            finish("Restored ${describe(ready.first)}.")
                        }
                    }
                }) { Text(if (ready.second.isEmpty) "Restore" else "Delete and restore") }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { finish(null) }) { Text("Close") } },
    )
}

@Composable
private fun PasswordBox(label: String, value: String, visible: Boolean, change: (String) -> Unit) = OutlinedTextField(
    value = value, onValueChange = change, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
)

@Composable
private fun ShowPassword(visible: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(visible, role = Role.Checkbox, onValueChange = change).padding(vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(checked = visible, onCheckedChange = null)
    Text("Show password")
}

@Composable
private fun Status(problem: String?, progress: String?) {
    val message = problem ?: progress ?: return
    Text(
        message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (problem == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
    )
}
