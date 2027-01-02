package dev.expensetracker.prototype

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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

/** What the settings page's backup section can do. The pickers and dialogs live outside the scrolling list. */
class BackupActions(val lastMade: Instant?, val make: () -> Unit, val restore: () -> Unit) {
    fun due(today: LocalDate) = lastMade == null || dateOf(lastMade).isBefore(today.minusDays(REMIND_AFTER_DAYS))
}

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
    result?.takeIf { showDialogs }?.let { message -> MessageSheet(message) { result = null } }
    return BackupActions(lastMade, make = { making = true }, restore = { chooseBackup.launch(arrayOf("*/*")) })
}

@Composable
fun BackupSection(actions: BackupActions, today: LocalDate) {
    var open by rememberSaveable { mutableStateOf(false) }
    val made = actions.lastMade?.let(::dateOf)
    val status = when {
        made == null -> "None yet"
        actions.due(today) -> "Time for a new one"
        else -> dayLabel(made, today)
    }
    Fold("Backup", status, open) { open = !open }
    if (open) {
        Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Your expenses are only on this phone. If it is lost or the app is uninstalled, a backup is the only way " +
                    "to get them back. Save it somewhere else, such as Google Drive.",
                color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
            )
            made?.let { Text("Last backup: ${dayLabel(it, today)}. Anything added since is not in it.", color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium) }
            LineButton("Make a backup", onClick = actions.make)
            LineButton("Restore a backup", onClick = actions.restore)
        }
    }
}

@Composable
private fun MakeDialog(files: BackupFiles, close: () -> Unit, ready: () -> Unit) {
    val store = LocalContext.current.expenses
    val sheet = rememberSheet(close)
    // Passwords are never put in saved state, which Android may write to disk.
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }

    fun make() {
        sheet.problem = when {
            password.length < ExpenseStore.MIN_BACKUP_PASSWORD -> "Use at least ${ExpenseStore.MIN_BACKUP_PASSWORD} characters."
            password != again -> "The two passwords are different."
            else -> null
        }
        if (sheet.problem != null) return
        sheet.act({ files.clear(); backupProblem(it) }) {
            files.prepare()
            store.makeBackup(password, files.outgoing)
            ready()
        }
    }

    Sheet(sheet, "Make a backup", SheetButton("Choose where to save", onClick = ::make), draft = true) {
        Text("Choose a password for this backup. You need it to restore, and nobody can recover it for you, so write it down.")
        PasswordBox("Password", password, visible) { password = it; sheet.problem = null }
        PasswordBox("Same password again", again, visible) { again = it; sheet.problem = null }
        ShowPassword(visible) { visible = it }
        if (sheet.busy) Working("Preparing your backup…")
    }
}

/** Password first, then what is in the backup and what it will replace, then the restore itself. */
@Composable
private fun RestoreDialog(files: BackupFiles, made: LocalDate, finish: (message: String?) -> Unit) {
    val store = LocalContext.current.expenses
    val sheet = rememberSheet { finish(null) }
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<Pair<LedgerContents, LedgerContents>?>(null) }
    val ready = found
    Sheet(
        sheet, "Restore a backup",
        if (ready == null) {
            SheetButton("Continue") {
                if (password.isEmpty()) sheet.problem = "Enter the password first." else {
                    sheet.act(::backupProblem) { found = store.backupContents(files.incoming, password) to store.contents() }
                }
            }
        } else {
            SheetButton(if (ready.second.isEmpty) "Restore" else "Delete and restore") {
                sheet.act(::backupProblem) {
                    // A rotation must not hide whether it finished.
                    withContext(NonCancellable) {
                        store.restoreBackup(files.incoming, password)
                        finish("Restored ${describe(ready.first)}.")
                    }
                }
            }
        },
        draft = true,
    ) {
        if (ready == null) {
            Text("Enter the password for the backup made ${dayLabel(made, store.today()).replaceFirstChar { it.lowercase() }}.")
            PasswordBox("Password", password, visible) { password = it; sheet.problem = null }
            ShowPassword(visible) { visible = it }
        } else {
            val (backup, phone) = ready
            Text("This backup has ${describe(backup)}.")
            if (!phone.isEmpty) {
                Text(
                    "Restoring deletes what is on this phone now: ${describe(phone)}. This can't be undone.",
                    Modifier.padding(top = 8.dp), color = Meter.colors.bad, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (sheet.busy) Working("Working…")
    }
}

@Composable
private fun PasswordBox(label: String, value: String, visible: Boolean, change: (String) -> Unit) = Field(
    label, value, keys = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password), secret = !visible, set = change,
)

@Composable
private fun ShowPassword(visible: Boolean, change: (Boolean) -> Unit) = SwitchRow("Show password", null, visible, set = change)

@Composable
private fun Working(text: String) = Text(text, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Meter.colors.ink2)
