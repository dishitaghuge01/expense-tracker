package dev.expensetracker.prototype

import android.os.Build
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.expensetracker.prototype.data.ledger.RepeatingExpense
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ReminderState(val enabled: Boolean, val time: LocalTime, val blocked: Boolean)

/** Everything that is set up once and then left alone. */
@Composable
fun SettingsPage(
    month: YearMonth, repeating: List<RepeatingExpense>, backup: BackupActions, export: (YearMonth) -> Unit, onLimitSet: () -> Unit,
    offerTile: () -> Unit, back: () -> Unit, switches: @Composable () -> Unit, family: @Composable () -> Unit,
) {
    val today = LocalContext.current.expenses.today()
    var shortcuts by rememberSaveable { mutableStateOf(false) }
    ListPage("Settings", back) {
        section("Money")
        item(key = "limits") { LimitList(onLimitSet) }
        item(key = "repeating") { RepeatingList(repeating) }
        item(key = "categories") { CategoryList() }
        section("This phone")
        item(key = "shortcuts") {
            Fold("Faster ways to add an expense", null, shortcuts) { shortcuts = !shortcuts }
            if (shortcuts) ShortcutHelp(offerTile)
        }
        item(key = "switches") { switches() }
        section("Your data")
        item(key = "backup") { BackupSection(backup, today) }
        item(key = "export") { LinkRow("Export to a spreadsheet") { export(month) } }
        section("Family")
        item(key = "family") { family() }
    }
}

/** A row that opens what is under it. */
@Composable
fun Fold(title: String, status: String?, open: Boolean, toggle: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClickLabel = if (open) "Close" else "Open", role = Role.Button, onClick = toggle)
        .semantics { stateDescription = if (open) "Open" else "Closed" },
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
    status?.let { Text(it, color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium) }
    Icon(DownIcon, null, Modifier.size(20.dp).rotate(if (open) 180f else 0f))
}

@Composable
private fun LinkRow(title: String, open: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = open), verticalAlignment = Alignment.CenterVertically,
) {
    Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
    Icon(DownIcon, null, Modifier.size(20.dp).rotate(-90f))
}

@Composable
fun SwitchRow(title: String, detail: String?, on: Boolean, enabled: Boolean = true, set: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = set).padding(vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, fontWeight = FontWeight.SemiBold)
        detail?.let { Text(it, color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium) }
    }
    SwitchBox(on)
}

@Composable
fun ReminderRow(state: ReminderState, setEnabled: (Boolean) -> Unit, pickTime: () -> Unit, openSettings: () -> Unit) {
    val context = LocalContext.current
    Column {
        SwitchRow("Evening reminder", "Asks once a day if you paid for anything.", state.enabled, set = setEnabled)
        if (state.enabled) {
            if (state.blocked) {
                Text("Notifications are off for this app, so the reminder can't show.", color = Meter.colors.bad, style = MaterialTheme.typography.bodyMedium)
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
            LineButton("Add the Quick Settings button", onClick = offerTile)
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
