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
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

internal val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

enum class Page { HOME, WEEK, SEARCH, FAMILY, SETTINGS }

class MainActivity : ComponentActivity() {
    private val lock by lazy { (application as ExpenseApplication).lock }
    private val prompt by lazy { UnlockPrompt(this) }
    private var unlockProblem by mutableStateOf<String?>(null)
    // Asked once each time the app is opened. After Cancel the Unlock button asks again.
    private var askOnResume = false
    private var timePicker: TimePickerDialog? = null
    private val reminder by lazy { EveningReminder(this) }
    private var reminderState by mutableStateOf(ReminderState(false, LocalTime.MIDNIGHT, false))
    private val familySignIn by lazy { (application as ExpenseApplication).family?.let { FamilySignIn(this, it) } }
    private val askToNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { readReminder() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            MeterTheme {
                // Outside the lock, so a backup or export finishes even if the app locks behind the file picker.
                val backup = rememberBackupActions(showDialogs = !lock.locked)
                val export = rememberExport(showDialogs = !lock.locked)
                val home = rememberSaveableStateHolder()
                if (lock.locked) {
                    LockScreen(unlockProblem, ::askToUnlock, ::openQuickAdd)
                } else {
                    home.SaveableStateProvider("home") {
                        HomeScreen(
                            ::openQuickAdd, ::offerTile, ::allowNotifications, backup, export,
                            switches = {
                                Column {
                                    LockRow(lock, ::setLock)
                                    ReminderRow(reminderState, ::setReminder, ::pickTime, ::openNotificationSettings)
                                }
                            },
                        ) { openFamily -> familySignIn?.let { FamilySection(it, openFamily) } ?: Text("Family sharing is not part of this build.") }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lock.entering()
        family?.appOpened()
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
    openQuickAdd: () -> Unit, offerTile: () -> Unit, onLimitSet: () -> Unit, backup: BackupActions, export: (YearMonth) -> Unit,
    switches: @Composable () -> Unit, family: @Composable (openFamily: () -> Unit) -> Unit,
) {
    val store = LocalContext.current.expenses
    val today = store.today()
    var shownMonth by rememberSaveable { mutableStateOf(YearMonth.from(today).toString()) }
    val month = YearMonth.parse(shownMonth)
    // The home page reports it if saved expenses cannot be opened.
    val repeating = latest(Unit, {}) { store.observeRepeating() }.orEmpty()
    val syncing = LocalContext.current.family
    // Null until it is known, so coming back to the family's side does not show your own for a moment.
    val sharing = if (syncing == null) false else latest(Unit, {}) { syncing.observeActive() }
    var familyShown by rememberSaveable { mutableStateOf(false) }
    // Another family later starts on your own side again.
    LaunchedEffect(sharing) { if (sharing == false) familyShown = false }
    // The page on top is last. Each keeps its own place, so coming back lands where you left it.
    var open by rememberSaveable { mutableStateOf(listOf(Page.HOME)) }
    val places = rememberSaveableStateHolder()
    val page = open.last()
    fun show(next: Page) { open = open + next }
    fun leave() {
        places.removeState(page)
        open = open.dropLast(1)
    }
    val refusals = syncing?.let { latest(Unit, {}) { it.family.observeRefusals() } }.orEmpty()
    CompositionLocalProvider(LocalRefusals provides refusals) {
        places.SaveableStateProvider(page) {
            when (page) {
                Page.SEARCH -> SearchPage(::leave)
                Page.FAMILY -> syncing?.let { FamilyPage(it, ::leave) { family {} } }
                Page.WEEK -> WeekPage(repeating.count { it.isDue(today) }, ::leave)
                Page.SETTINGS -> SettingsPage(month, repeating, backup, export, onLimitSet, offerTile, ::leave, switches) { family { show(Page.FAMILY) } }
                Page.HOME -> HomePage(month, repeating, backup.due(today), syncing, sharing ?: familyShown, familyShown, { familyShown = it }, { shownMonth = it.toString() }, ::show, openQuickAdd)
            }
        }
    }
}
