package dev.expensetracker.prototype

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.Inr
import dev.expensetracker.model.MonthlyDue
import dev.expensetracker.prototype.data.ledger.RepeatingExpense
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

private const val STALE = "This changed in the meantime. Close and open it again."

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

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            AmountRow(entry.title, "Due ${dayLabel(entry.nextDue, store.today()).replaceFirstChar { it.lowercase() }}", entry.amountPaise)
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    act { store.confirmRepeating(entry, entry.amountPaise, entry.categoryId, entry.note.orEmpty(), entry.nextDue) }
                }) { Text("Add") }
                TextButton(enabled = !busy, onClick = { changing = true }) { Text("Change") }
                TextButton(enabled = !busy, onClick = { act { store.skipRepeating(entry) } }) { Text("Skip") }
            }
        }
    }
    if (changing) {
        var day by rememberSaveable { mutableStateOf(entry.nextDue.toString()) }
        val date = LocalDate.parse(day)
        FormDialog("Add ${entry.title}", close = { changing = false }) {
            ExpenseForm(
                FormStart(entry.amountPaise, entry.note, entry.categoryId),
                dateField = { DateChooser(date) { day = it.toString() } },
            ) { paise, category, note, forWhom ->
                store.confirmRepeating(entry, paise, category.id, note, date, forWhom)
                changing = false
            }
        }
    }
}

@Composable
fun RepeatingList(entries: List<RepeatingExpense>) {
    val today = LocalContext.current.expenses.today()
    var open by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RepeatingExpense?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) {
        Text(if (open) "Hide repeating expenses" else "Repeating expenses (${entries.size})")
    }
    if (open) {
        Column(Modifier.padding(bottom = 12.dp)) {
            Text(
                "Rent, bills and subscriptions. When one is due you choose to add it, change it or skip that month.",
                style = MaterialTheme.typography.bodySmall,
            )
            entries.forEach { entry ->
                AmountRow(
                    entry.title, "Every month on day ${entry.dayOfMonth} · next ${dayLabel(entry.nextDue, today).replaceFirstChar { it.lowercase() }}",
                    entry.amountPaise, Modifier.clickable(onClickLabel = "Edit") { editing = entry },
                )
            }
            OutlinedButton(onClick = { adding = true }) { Text("Add a repeating expense") }
        }
    }
    if (adding) RepeatingDialog(null, today.dayOfMonth) { adding = false }
    editing?.let { RepeatingDialog(it, it.dayOfMonth) { editing = null } }
}

@Composable
private fun RepeatingDialog(entry: RepeatingExpense?, startDay: Int, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    var day by rememberSaveable { mutableStateOf(startDay.toString()) }
    var problem by remember { mutableStateOf<String?>(null) }
    FormDialog(
        if (entry == null) "New repeating expense" else "Edit repeating expense", close,
        delete = entry?.let {
            {
                scope.launch {
                    try {
                        if (store.deleteRepeating(it)) close() else problem = STALE
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        problem = problemMessage(failure)
                    }
                }
            }
        },
    ) {
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        // Above the form, where the keyboard cannot cover it.
        OutlinedTextField(
            value = day, onValueChange = { typed -> if (typed.length <= 2 && typed.all { it in '0'..'9' }) day = typed },
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), singleLine = true,
            label = { Text("Day of the month, 1 to 31") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        ExpenseForm(
            entry?.let { FormStart(it.amountPaise, it.note, it.categoryId) }, openKeyboard = false, askFor = false,
        ) { paise, category, note, _ ->
            val chosen = (day.toIntOrNull() ?: 0).also(MonthlyDue::requireDay)
            if (entry == null) {
                store.addRepeating(paise, category.id, note, chosen)
                close()
            } else if (store.editRepeating(entry, paise, category.id, note, chosen)) close() else problem = STALE
        }
    }
}

@Composable
private fun FormDialog(title: String, close: () -> Unit, delete: (() -> Unit)? = null, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { content() } },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
        dismissButton = delete?.let { { TextButton(onClick = it) { Text("Delete") } } },
    )
}
