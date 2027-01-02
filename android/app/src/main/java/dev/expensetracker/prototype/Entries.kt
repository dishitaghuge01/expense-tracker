package dev.expensetracker.prototype

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.Inr
import dev.expensetracker.prototype.data.ledger.ExpenseEntry
import java.time.LocalDate
import kotlinx.coroutines.flow.flow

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

@Composable
private fun EditDialog(entry: ExpenseEntry, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val refunds = latest(entry.id, {}) { store.observeRefunds(entry.id) }.orEmpty()
    var refunding by rememberSaveable { mutableStateOf(false) }
    var day by rememberSaveable { mutableStateOf(entry.date.toString()) }
    val date = LocalDate.parse(day)
    val left = entry.amountPaise - refunds.sumOf { it.amountPaise }
    val name = entry.note ?: entry.categoryName ?: "this expense"
    ExpenseSheet(
        "Edit expense", FormStart(entry.amountPaise, entry.note, entry.categoryId, entry.forWhom), close,
        remove = Removal(
            "Delete", "Delete ${Inr.formatPaise(entry.amountPaise)} for $name${if (refunds.isEmpty()) "" else " and its refund"}? This can't be undone.",
        ) { store.delete(entry.id, entry.version) },
        day = { DateChooser(date) { day = it.toString() } },
        more = { report ->
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(thickness = 2.dp, color = Meter.colors.ink)
            ShareRow(entry, report)
            refunds.forEach { AmountRow("Refunded ${dayLabel(it.date, store.today()).replaceFirstChar(Char::lowercase)}", null, it.amountPaise) }
            if (left > 0) LineButton("Got money back", Modifier.padding(top = 12.dp)) { refunding = true }
        },
    ) { paise, category, note, forWhom -> store.edit(entry, paise, category, note, date, forWhom) }
    // On top, so what was changed underneath is still there afterwards.
    if (refunding) RefundSheet(entry, left) { refunding = false }
}

@Composable
private fun RefundSheet(expense: ExpenseEntry, left: Long, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val sheet = rememberSheet(close)
    var amount by rememberSaveable { mutableStateOf(AmountInput.text(left)) }
    var keys by rememberSaveable { mutableStateOf(false) }
    var day by rememberSaveable { mutableStateOf(store.today().toString()) }
    val date = LocalDate.parse(day)
    Sheet(sheet, "Money back", SheetButton("Save") {
        val paise = AmountInput.paise(amount)
        if (paise == null) sheet.problem = "Enter the amount first." else {
            sheet.act { if (store.addRefund(expense, paise, date)) sheet.leave() else sheet.problem = STALE }
        }
    }, draft = true) {
        AmountEditor(amount, keys, { keys = it }) { amount = it; sheet.problem = null }
        DateChooser(date) { day = it.toString(); sheet.problem = null }
        Text("Up to ${Inr.formatPaise(left)}. It lowers the total of the month it arrived in.", Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun RefundDetails(refund: ExpenseEntry, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val sheet = rememberSheet(close)
    val expense = latest(refund.id, { sheet.problem = it }) { flow { emit(refund.refundOf?.let { store.expense(it) }) } }
    Sheet(
        sheet, "Money back", SheetButton("Close") { sheet.leave() },
        SheetButton("Remove", "Remove this refund? The expense stays.") { sheet.act { if (store.removeRefund(refund)) sheet.leave() else sheet.problem = STALE } },
    ) {
        MeterBox(AmountInput.total(refund.amountPaise), negative = true, said = "Refund of ${Inr.formatPaise(refund.amountPaise)}")
        expense?.let { AmountRow("For: ${it.note ?: it.categoryName ?: "Uncategorised"}", dayLabel(it.date, store.today()), it.amountPaise, Modifier.padding(top = 6.dp)) }
        Text("To correct it, remove the refund and add it again from the expense.", Modifier.padding(vertical = 8.dp))
    }
}
