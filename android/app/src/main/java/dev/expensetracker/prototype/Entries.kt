package dev.expensetracker.prototype

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.Inr
import dev.expensetracker.prototype.data.ledger.ExpenseEntry
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val STALE = "This changed in the meantime. Close and open it again."

/** One line in any list of expenses. A refund says so in words, not only with a minus sign. */
@Composable
fun EntryRow(entry: ExpenseEntry, today: LocalDate, showDate: Boolean = true, open: () -> Unit) {
    val name = entry.note ?: entry.categoryName ?: "Uncategorised"
    val refusal = LocalRefusals.current[entry.sharedId]
    AmountRow(
        if (entry.refundOf == null) name else "Refund: $name",
        listOfNotNull(
            entry.categoryName.takeIf { entry.note != null }, entry.forWhom?.let { "for $it" }, dayLabel(entry.date, today).takeIf { showDate },
            if (refusal == null) "shared".takeIf { entry.shared } else if (refusal.older) "change not shared" else "not shared",
        ).joinToString(" · ").ifEmpty { null },
        entry.effectPaise, Modifier.clickable(onClickLabel = "Open", onClick = open),
    )
}

/** Opens the right dialog for what was tapped. */
@Composable
fun EntryDialog(entry: ExpenseEntry, close: () -> Unit) =
    if (entry.refundOf == null) EditDialog(entry, close) else RefundDetails(entry, close)

private fun CoroutineScope.attempt(report: (String) -> Unit, action: suspend () -> Unit) = launch {
    try {
        action()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Exception) {
        report(problemMessage(failure))
    }
}

@Composable
private fun EditDialog(entry: ExpenseEntry, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var refunds by remember { mutableStateOf<List<ExpenseEntry>>(emptyList()) }
    var refunding by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(entry.id) { attempt({ problem = it }) { store.observeRefunds(entry.id).collect { refunds = it } } }
    val left = entry.amountPaise - refunds.sumOf { it.amountPaise }
    if (refunding) {
        RefundDialog(entry, left) { refunding = false }
        return
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Edit expense") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                var day by rememberSaveable { mutableStateOf(entry.date.toString()) }
                val date = LocalDate.parse(day)
                ExpenseForm(
                    FormStart(entry.amountPaise, entry.note, entry.categoryId, entry.forWhom),
                    dateField = { DateChooser(date) { day = it.toString() } },
                ) { paise, category, note, forWhom ->
                    if (store.edit(entry, paise, category.id, note, date, forWhom)) close() else problem = STALE
                }
                HorizontalDivider(Modifier.padding(top = 12.dp))
                refunds.forEach { AmountRow("Refunded ${dayLabel(it.date, store.today()).replaceFirstChar(Char::lowercase)}", null, it.amountPaise) }
                if (left > 0) TextButton(onClick = { refunding = true }) { Text("Got money back") }
                ShareRow(entry) { problem = it }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
        dismissButton = {
            TextButton(onClick = {
                scope.attempt({ problem = it }) { if (store.delete(entry.id, entry.version)) close() else problem = STALE }
            }) { Text(if (refunds.isEmpty()) "Delete" else "Delete with refund") }
        },
    )
}

@Composable
private fun RefundDialog(expense: ExpenseEntry, left: Long, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    var amount by rememberSaveable { mutableStateOf(AmountInput.text(left)) }
    var day by rememberSaveable { mutableStateOf(store.today().toString()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val date = LocalDate.parse(day)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Money back") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = amount, onValueChange = { typed -> AmountInput.accept(typed)?.let { amount = it; problem = null } },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Amount you got back") },
                    prefix = { Text("₹") }, isError = problem != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Text(
                    problem ?: "Up to ${Inr.formatPaise(left)}. It lowers the total of the month it arrived in.",
                    color = if (problem == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
                DateChooser(date) { day = it.toString(); problem = null }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving, onClick = {
                val paise = AmountInput.paise(amount)
                if (paise == null) problem = "Enter the amount first." else {
                    saving = true
                    scope.attempt({ problem = it }) { if (store.addRefund(expense, paise, date)) close() else problem = STALE }
                        .invokeOnCompletion { saving = false }
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Back") } },
    )
}

@Composable
private fun RefundDetails(refund: ExpenseEntry, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    var expense by remember { mutableStateOf<ExpenseEntry?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(refund.id) { attempt({ problem = it }) { expense = refund.refundOf?.let { store.expense(it) } } }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Refund of ${Inr.formatPaise(refund.amountPaise)}") },
        text = {
            Column {
                expense?.let { EntryRow(it, store.today()) {} }
                Text(problem ?: "To correct it, remove the refund and add it again from the expense.")
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
        dismissButton = {
            TextButton(onClick = {
                scope.attempt({ problem = it }) { if (store.removeRefund(refund)) close() else problem = STALE }
            }) { Text("Remove refund") }
        },
    )
}
