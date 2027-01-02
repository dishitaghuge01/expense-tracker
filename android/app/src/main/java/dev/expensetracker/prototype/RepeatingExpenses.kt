package dev.expensetracker.prototype

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.Inr
import dev.expensetracker.model.MonthlyDue
import dev.expensetracker.prototype.data.ledger.RepeatingExpense
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

fun RepeatingExpense.isDue(today: LocalDate): Boolean = !nextDue.isAfter(today)
private val RepeatingExpense.title: String get() = note ?: categoryName ?: "Repeating expense"

/** For people who only ever use the shortcut: tells them something is waiting on the home screen. */
@Composable
fun DueLink(openHome: () -> Unit) {
    val store = LocalContext.current.expenses
    var due by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        try {
            store.observeRepeating().collect { all -> due = all.count { it.isDue(store.today()) } }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // The form below already reports that saved expenses could not be opened.
        }
    }
    if (due > 0) TextButton(onClick = openHome) { Text("$due due") }
}

/** One month waiting for a decision. Nothing is added until the user says so. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DueCard(entry: RepeatingExpense) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    var changing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun act(action: suspend () -> Unit) {
        busy = true
        problem = null
        scope.launch {
            try {
                action()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                problem = problemMessage(failure)
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        FlowRow(
            Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val due = dayLabel(entry.nextDue, store.today()).replaceFirstChar { it.lowercase() }
            // Wide enough to read; with large text the buttons move below it.
            Column(Modifier.weight(1f).widthIn(min = 130.dp).clickable(!busy, onClickLabel = "Change", role = Role.Button) { changing = true }) {
                Text(entry.title)
                Text("Due $due, ${Inr.short(entry.amountPaise)}", color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
                Text("Change", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LineButton("Skip", enabled = !busy) { act { store.skipRepeating(entry) } }
                LineButton("Add", enabled = !busy) {
                    act { store.confirmRepeating(entry, entry.amountPaise, entry.categoryId, entry.note.orEmpty(), entry.nextDue) }
                }
            }
        }
        problem?.let { Text(it, Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Meter.colors.bad) }
        HorizontalDivider(thickness = 2.dp, color = Meter.colors.ink)
    }
    if (changing) {
        var day by rememberSaveable { mutableStateOf(entry.nextDue.toString()) }
        val date = LocalDate.parse(day)
        ExpenseSheet(
            "Add ${entry.title}", FormStart(entry.amountPaise, entry.note, entry.categoryId), { changing = false }, "Add",
            day = { DateChooser(date) { day = it.toString() } },
        ) { paise, category, note, forWhom ->
            store.confirmRepeating(entry, paise, category, note, date, forWhom)
            true
        }
    }
}

@Composable
fun RepeatingList(entries: List<RepeatingExpense>) {
    val today = LocalContext.current.expenses.today()
    var open by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RepeatingExpense?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    Fold("Repeating expenses", if (entries.isEmpty()) "None" else "${entries.size}", open) { open = !open }
    if (open) {
        Column(Modifier.padding(bottom = 12.dp)) {
            Text(
                "Rent, bills and subscriptions. When one is due you choose to add it, change it or skip that month.",
                color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
            )
            entries.forEach { entry ->
                AmountRow(
                    entry.title, "Every month on day ${entry.dayOfMonth} · next ${dayLabel(entry.nextDue, today).replaceFirstChar { it.lowercase() }}",
                    entry.amountPaise, Modifier.clickable(onClickLabel = "Edit") { editing = entry },
                )
            }
            LineButton("Add a repeating expense") { adding = true }
        }
    }
    if (adding) RepeatingDialog(null, today.dayOfMonth) { adding = false }
    editing?.let { RepeatingDialog(it, it.dayOfMonth) { editing = null } }
}

@Composable
private fun RepeatingDialog(entry: RepeatingExpense?, startDay: Int, close: () -> Unit) {
    val store = LocalContext.current.expenses
    var day by rememberSaveable { mutableStateOf(startDay.toString()) }
    ExpenseSheet(
        if (entry == null) "New repeating expense" else "Edit repeating expense",
        entry?.let { FormStart(it.amountPaise, it.note, it.categoryId) }, close, askFor = false,
        remove = entry?.let { Removal("Delete", "Delete this repeating expense? Expenses it already added stay in your list.") { store.deleteRepeating(it) } },
        day = {
            Field("Day of the month, 1 to 31", day, keys = KeyboardOptions(keyboardType = KeyboardType.Number)) { typed ->
                if (typed.length <= 2 && typed.all { it in '0'..'9' }) day = typed
            }
        },
    ) { paise, category, note, _ ->
        val chosen = (day.toIntOrNull() ?: 0).also(MonthlyDue::requireDay)
        if (entry != null) store.editRepeating(entry, paise, category, note, chosen) else {
            store.addRepeating(paise, category, note, chosen)
            true
        }
    }
}
