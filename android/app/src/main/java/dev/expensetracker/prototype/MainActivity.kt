package dev.expensetracker.prototype

import android.Manifest
import android.app.StatusBarManager
import android.app.TimePickerDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.Inr
import dev.expensetracker.prototype.data.ledger.ExpenseEntry
import dev.expensetracker.prototype.data.ledger.MonthView
import dev.expensetracker.prototype.data.ledger.RepeatingExpense
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

internal val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

private data class ReminderState(val enabled: Boolean, val time: LocalTime, val blocked: Boolean)

class MainActivity : ComponentActivity() {
    private val lock by lazy { (application as ExpenseApplication).lock }
    private val prompt by lazy { UnlockPrompt(this) }
    private var unlockProblem by mutableStateOf<String?>(null)
    // Asked once each time the app is opened. After Cancel the Unlock button asks again.
    private var askOnResume = false
    private var timePicker: TimePickerDialog? = null
    private val reminder by lazy { EveningReminder(this) }
    private var reminderState by mutableStateOf(ReminderState(false, LocalTime.MIDNIGHT, false))
    private val askToNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { readReminder() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                // Outside the lock, so a backup or export finishes even if the app locks behind the file picker.
                val backup = rememberBackupActions(showDialogs = !lock.locked)
                val export = rememberExport(showDialogs = !lock.locked)
                val home = rememberSaveableStateHolder()
                if (lock.locked) {
                    LockScreen(unlockProblem, ::askToUnlock, ::openQuickAdd)
                } else {
                    home.SaveableStateProvider("home") {
                        HomeScreen(::openQuickAdd, ::offerTile, ::allowNotifications, backup, export) {
                            LockRow(lock, ::setLock)
                            ReminderRow(reminderState, ::setReminder, ::pickTime, ::openNotificationSettings)
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lock.entering()
        if (lock.locked) {
            timePicker?.dismiss()
            askOnResume = !prompt.showing
        }
    }

    /** Notifications can be blocked from the phone's settings while this screen is in the background. */
    override fun onResume() {
        super.onResume()
        readReminder()
        if (lock.locked && askOnResume) askToUnlock()
        askOnResume = false
    }

    override fun onStop() {
        lock.leaving()
        super.onStop()
    }

    override fun onDestroy() {
        prompt.dismiss()
        super.onDestroy()
    }

    private fun askToUnlock() {
        unlockProblem = null
        prompt.show("Unlock your expenses") { success, problem -> if (success) lock.unlock() else unlockProblem = problem }
    }

    /** Turning it off asks again, so someone handed the open app cannot remove the lock. */
    private fun setLock(on: Boolean) {
        if (on) lock.turn(true) else prompt.show("Turn off app lock") { success, _ ->
            if (success) {
                lock.turn(false)
                // The app may have locked while the prompt was open.
                lock.unlock()
            }
        }
    }

    private fun readReminder() {
        reminderState = ReminderState(reminder.enabled, reminder.time, reminder.blocked())
    }

    private fun setReminder(enabled: Boolean) {
        reminder.set(enabled, reminder.time)
        readReminder()
        if (enabled) allowNotifications()
    }

    /** Asked only once there is something to notify about: the reminder or a monthly limit. */
    private fun allowNotifications() {
        if (reminder.blocked() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun pickTime() {
        timePicker = TimePickerDialog(
            this,
            { _, hour, minute ->
                reminder.set(reminder.enabled, LocalTime.of(hour, minute))
                readReminder()
            },
            reminder.time.hour, reminder.time.minute, DateFormat.is24HourFormat(this),
        ).also { it.show() }
    }

    private fun openNotificationSettings() = startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
    )

    private fun openQuickAdd() = startActivity(Intent(this, QuickAddActivity::class.java))

    private fun offerTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, QuickAddTileService::class.java), getString(R.string.quick_add),
            Icon.createWithResource(this, R.drawable.ic_add), mainExecutor,
        ) { }
    }
}

@Composable
private fun HomeScreen(
    openQuickAdd: () -> Unit, offerTile: () -> Unit, onLimitSet: () -> Unit, backup: BackupActions,
    export: (YearMonth) -> Unit, settings: @Composable () -> Unit,
) {
    val store = LocalContext.current.expenses
    val today = store.today()
    var shownMonth by rememberSaveable { mutableStateOf(YearMonth.from(today).toString()) }
    val month = YearMonth.parse(shownMonth)
    var view by remember(month) { mutableStateOf<MonthView?>(null) }
    var repeating by remember { mutableStateOf<List<RepeatingExpense>>(emptyList()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ExpenseEntry?>(null) }
    var showShortcuts by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(month) {
        try {
            store.observeMonth(month).collect { view = it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            problem = problemMessage(failure)
        }
    }

    LaunchedEffect(Unit) {
        try {
            store.observeRepeating().collect { repeating = it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            problem = problemMessage(failure)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            Button(onClick = openQuickAdd, modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                Text("Add expense")
            }
        },
    ) { insets ->
        LazyColumn(
            Modifier.padding(insets).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Keys keep an open section open when rows appear or disappear above it.
            item(key = "month") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { shownMonth = month.minusMonths(1).toString() }) { Text("Earlier") }
                    TextButton(
                        enabled = month < YearMonth.from(today),
                        onClick = { shownMonth = month.plusMonths(1).toString() },
                    ) { Text("Later") }
                }
                Text(monthFormat.format(month), style = MaterialTheme.typography.titleMedium)
                Text(
                    view?.let { Inr.formatPaise(it.netPaise) } ?: problem ?: "Opening your expenses…",
                    style = MaterialTheme.typography.headlineLarge,
                )
                Text("Only what you have added. Private to this phone.", style = MaterialTheme.typography.bodySmall)
            }
            items(repeating.filter { it.isDue(today) }, key = { "due-${it.id}" }) { DueCard(it) }
            items(view?.categories.orEmpty(), key = { "total-${it.categoryId}" }) { CategoryRow(it) }
            item(key = "sections") {
                TextButton(onClick = { showShortcuts = !showShortcuts }) {
                    Text(if (showShortcuts) "Hide shortcut setup" else "Set up a faster way to open this")
                }
                if (showShortcuts) ShortcutHelp(offerTile)
                RepeatingList(repeating)
                LimitList(onLimitSet)
                CategoryList()
                BackupSection(backup, today)
                TextButton(onClick = { export(month) }) { Text("Export to a spreadsheet") }
                settings()
                HorizontalDivider()
            }
            val entries = view?.entries.orEmpty()
            if (view != null && entries.isEmpty()) item { Text("Nothing added for this month yet.") }
            items(entries, key = { it.id.toString() }) { entry ->
                AmountRow(
                    entry.note ?: entry.categoryName ?: "Uncategorised",
                    listOfNotNull(entry.categoryName.takeIf { entry.note != null }, dayLabel(entry.date, today))
                        .joinToString(" · "),
                    entry.amountPaise, Modifier.clickable(onClickLabel = "Edit") { editing = entry },
                )
            }
        }
    }
    editing?.let { EditDialog(it, close = { editing = null }) }
}

@Composable
internal fun AmountRow(title: String, detail: String?, paise: Long, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Text(Inr.formatPaise(paise))
    }
}

@Composable
private fun ReminderRow(
    state: ReminderState, setEnabled: (Boolean) -> Unit, pickTime: () -> Unit, openSettings: () -> Unit,
) {
    val context = LocalContext.current
    Column(Modifier.padding(bottom = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().toggleable(state.enabled, role = Role.Switch, onValueChange = setEnabled)
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Evening reminder")
                Text("Asks once a day if you paid for anything.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = state.enabled, onCheckedChange = null)
        }
        if (state.enabled) {
            if (state.blocked) {
                Text(
                    "Notifications are off for this app, so the reminder can't show.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = openSettings) { Text("Turn on notifications") }
            } else {
                val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
                TextButton(onClick = pickTime) {
                    Text("Around ${DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(state.time)} · Change")
                }
            }
        }
    }
}

@Composable
private fun ShortcutHelp(offerTile: () -> Unit) {
    Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Quick Settings: swipe down from the top and tap “Add expense”.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            OutlinedButton(onClick = offerTile) { Text("Add the Quick Settings button") }
        } else {
            Text("To add it, swipe down twice, edit the buttons and drag “Add expense” in.")
        }
        Text("Home screen: long-press an empty space, choose Widgets and add “Add expense”.")
        Text(
            "Phone gesture: some phones can open an app with a back tap, a button press or a letter drawn on the " +
                "screen. Search your phone’s settings for “gesture” or “shortcut” and pick “Add expense”.",
        )
    }
}

@Composable
private fun EditDialog(entry: ExpenseEntry, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    val stale = "This expense changed in the meantime. Close and open it again."
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Edit expense") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                var day by rememberSaveable { mutableStateOf(entry.date.toString()) }
                val date = LocalDate.parse(day)
                ExpenseForm(
                    FormStart(entry.amountPaise, entry.note, entry.categoryId),
                    dateField = { DateChooser(date) { day = it.toString() } },
                ) { paise, category, note ->
                    if (store.edit(entry, paise, category.id, note, date)) close() else problem = stale
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
        dismissButton = {
            TextButton(onClick = {
                scope.launch {
                    try {
                        if (store.delete(entry.id, entry.version)) close() else problem = stale
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        problem = problemMessage(failure)
                    }
                }
            }) { Text("Delete") }
        },
    )
}
