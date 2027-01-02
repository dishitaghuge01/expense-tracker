package dev.expensetracker.prototype

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.ReportingDates
import dev.expensetracker.prototype.data.EncryptedStorageException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

fun dayLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> dayFormat.format(date)
}

/** Messages for the bounded error codes raised by the data layer. */
fun problemMessage(failure: Exception): String = when {
    failure is EncryptedStorageException -> "Your saved expenses could not be opened (${failure.reason.name})."
    failure.message == "SENSITIVE_LABEL" -> "Leave account numbers, phone numbers and UPI IDs out of the note."
    failure.message == "INVALID_LABEL" -> "Keep the note to one line of up to 80 characters."
    failure.message == "INVALID_DAY" -> "Enter a day from 1 to 31."
    failure.message == "REFUND_TOO_LARGE" -> "That is more than is left of the expense."
    failure.message == "REFUND_BEFORE_EXPENSE" -> "A refund can't be dated before its expense."
    failure.message == "BELOW_REFUNDS" -> "The expense can't be less than what was refunded."
    failure.message == "CATEGORY_UNAVAILABLE" || failure.message == "NO_HOUSEHOLD" ->
        "The family's list isn't on this phone yet. Open Family and tap Refresh, or save without sharing."
    failure.message == "FUTURE_DATE" -> "Pick today or an earlier date."
    else -> "That didn't save. Please try again."
}

internal const val STALE = "This changed in the meantime. Close and open it again."

data class FormStart(val amountPaise: Long, val note: String?, val categoryId: UUID?, val forWhom: String? = null)

/** One more thing the sheet can do, after asking. False means the entry changed in the meantime. */
class Removal(val text: String, val ask: String, val action: suspend () -> Boolean)

/**
 * Everything about an expense, for changing one that exists or writing down one that repeats.
 * The caller adds its own [day], so one form serves both. [askFor] is off where the answer could not be kept.
 * [save] returns false if the entry changed in the meantime.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpenseSheet(
    title: String, start: FormStart?, close: () -> Unit, action: String = "Save", askFor: Boolean = true, remove: Removal? = null,
    day: @Composable () -> Unit, more: @Composable ColumnScope.(report: (String) -> Unit) -> Unit = {},
    save: suspend (paise: Long, category: UUID, note: String, forWhom: String) -> Boolean,
) {
    val store = LocalContext.current.expenses
    val sheet = rememberSheet(close)
    var amount by rememberSaveable { mutableStateOf(start?.let { AmountInput.text(it.amountPaise) }.orEmpty()) }
    var keys by rememberSaveable { mutableStateOf(start == null) }
    var note by rememberSaveable { mutableStateOf(start?.note.orEmpty()) }
    var forWhom by rememberSaveable { mutableStateOf(start?.forWhom.orEmpty()) }
    var chosen by rememberSaveable { mutableStateOf(start?.categoryId?.toString()) }
    var choosingPerson by remember { mutableStateOf(false) }
    val categories = latest(Unit, { sheet.problem = it }) { store.observeChoices(keep = start?.categoryId) }
    // The categories already report that saved expenses could not be opened.
    val people = latest(Unit, {}) { store.observeForLabels() }.orEmpty().take(4)

    fun finish(action: suspend () -> Boolean) = sheet.act { if (action()) sheet.leave() else sheet.problem = STALE }
    fun submit() {
        val paise = AmountInput.paise(amount)
        // Hidden in the meantime, for example on the page behind this.
        val category = categories?.firstOrNull { it.id.toString() == chosen }?.id
        when {
            paise == null -> { sheet.problem = "Enter the amount first."; keys = true }
            category == null -> sheet.problem = "Choose a category first."
            else -> finish { save(paise, category, note, forWhom) }
        }
    }

    Sheet(
        sheet, title, SheetButton(action, onClick = ::submit),
        remove?.let { SheetButton(it.text, it.ask) { finish(it.action) } }, draft = true,
    ) {
        AmountEditor(amount, keys, { keys = it }) { amount = it; sheet.problem = null }
        day()
        Text("Category", Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() }, color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
        if (categories == null) Text("Loading categories…")
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            categories.orEmpty().forEach { PickPlate(it.name, it.id.toString() == chosen) { chosen = it.id.toString(); sheet.problem = null } }
        }
        val noteField = @Composable { modifier: Modifier ->
            Field("Note", note, keys = KeyboardOptions(KeyboardCapitalization.Sentences), modifier = modifier.onFocusChanged { if (it.hasFocus) keys = false }) {
                note = it
                sheet.problem = null
            }
        }
        val personField = @Composable { modifier: Modifier ->
            Field(
                "Who for", forWhom, keys = KeyboardOptions(KeyboardCapitalization.Words),
                modifier = modifier.onFocusChanged { choosingPerson = it.hasFocus; if (it.hasFocus) keys = false },
            ) { forWhom = it.take(40); sheet.problem = null }
        }
        Spacer(Modifier.height(if (choosingPerson) 12.dp else 4.dp))
        // Above the box, where the keyboard does not cover them.
        if (choosingPerson) PeopleChoice(people, forWhom) { forWhom = it }
        if (!askFor || largeText()) {
            noteField(Modifier)
            if (askFor) personField(Modifier)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                noteField(Modifier.weight(1f))
                personField(Modifier.weight(1f))
            }
        }
        more { sheet.problem = it }
    }
}

/** Names used before. Tapping the chosen one again clears it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeopleChoice(people: List<String>, forWhom: String, set: (String) -> Unit) {
    if (people.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        people.forEach { person ->
            val chosen = person.equals(forWhom.trim(), ignoreCase = true)
            PickPlate(person, chosen, role = Role.Checkbox) { set(if (chosen) "" else person) }
        }
    }
}

/** Today or yesterday in one tap; any earlier date through the calendar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DateChooser(date: LocalDate, pick: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val today = remember { context.expenses.today() }
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(today, today.minusDays(1)).forEach { choice -> PickPlate(dayLabel(choice, today), date == choice) { pick(choice) } }
        val isOther = date != today && date != today.minusDays(1)
        PickPlate(if (isOther) dayLabel(date, today) else "Other date", isOther) { context.pickDate(date, today, pick) }
    }
}

/** Android's own calendar, up to [today]. */
fun Context.pickDate(date: LocalDate, today: LocalDate, pick: (LocalDate) -> Unit) =
    DatePickerDialog(
        this, { _, year, month, dayOfMonth -> pick(LocalDate.of(year, month + 1, dayOfMonth)) },
        date.year, date.monthValue - 1, date.dayOfMonth,
    ).apply {
        datePicker.maxDate = today.atStartOfDay(ReportingDates.zone).toInstant().toEpochMilli()
    }.show()
