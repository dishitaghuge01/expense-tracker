package dev.expensetracker.prototype

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.ReportingDates
import dev.expensetracker.prototype.data.EncryptedStorageException
import dev.expensetracker.prototype.data.ledger.CategoryChoice
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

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

data class FormStart(val amountPaise: Long, val note: String?, val categoryId: UUID?, val forWhom: String? = null)

/**
 * Amount first, category last: tapping a category is the save button.
 * The caller adds its own [dateField], so one form serves single and repeating expenses.
 * [askFor] is off where the answer could not be kept.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpenseForm(
    start: FormStart? = null, openKeyboard: Boolean = start == null, askFor: Boolean = true, dateField: @Composable () -> Unit = {},
    save: suspend (paise: Long, category: CategoryChoice, note: String, forWhom: String) -> Unit,
) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var amount by rememberSaveable { mutableStateOf(start?.let { AmountInput.text(it.amountPaise) }.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(start?.note.orEmpty()) }
    var forWhom by rememberSaveable { mutableStateOf(start?.forWhom.orEmpty()) }
    var choosingPerson by remember { mutableStateOf(false) }
    var people by remember { mutableStateOf<List<String>>(emptyList()) }
    var categories by remember { mutableStateOf<List<CategoryChoice>>(emptyList()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // In a dialog the keyboard would cover the note, date and buttons.
        if (openKeyboard) focus.requestFocus()
        try {
            store.observeChoices(keep = start?.categoryId).collect { categories = it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            problem = problemMessage(failure)
        }
    }

    LaunchedEffect(Unit) {
        if (!askFor) return@LaunchedEffect
        try {
            store.observeForLabels().collect { people = it.take(4) }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // The categories above already report that saved expenses could not be opened.
        }
    }

    fun submit(category: CategoryChoice) {
        val paise = AmountInput.paise(amount)
        if (paise == null) {
            problem = "Enter the amount first."
            focus.requestFocus()
            return
        }
        if (saving) return
        saving = true
        problem = null
        scope.launch {
            try {
                save(paise, category, note, forWhom)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                problem = problemMessage(failure)
            } finally {
                saving = false
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = amount,
            onValueChange = { typed -> AmountInput.accept(typed)?.let { amount = it; problem = null } },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text("Amount") },
            prefix = { Text("₹") },
            textStyle = MaterialTheme.typography.headlineMedium,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        )
        // The message takes the hint's place, so the category buttons do not move under the finger.
        Text(
            problem ?: if (categories.isEmpty()) "Loading categories…" else "Tap a category to save. The rest is optional.",
            color = if (problem == null) Color.Unspecified else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.semantics { if (problem != null) liveRegion = LiveRegionMode.Polite },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            categories.forEach { category ->
                FilterChip(
                    selected = category.id == start?.categoryId, enabled = !saving,
                    onClick = { submit(category) }, label = { Text(category.name) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = note, onValueChange = { note = it }, modifier = Modifier.weight(1f),
                label = { Text("Note") }, singleLine = true,
            )
            if (askFor) {
                OutlinedTextField(
                    value = forWhom, onValueChange = { forWhom = it.take(40) },
                    modifier = Modifier.weight(1f).onFocusChanged { choosingPerson = it.isFocused },
                    label = { Text("Who for") }, singleLine = true,
                )
            }
        }
        // Only while asked for, so the date stays in sight above the keyboard.
        if (choosingPerson && people.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                people.forEach { person ->
                    val chosen = person.equals(forWhom.trim(), ignoreCase = true)
                    FilterChip(selected = chosen, onClick = { forWhom = if (chosen) "" else person }, label = { Text(person) })
                }
            }
        }
        dateField()
    }
}

/** Today or yesterday in one tap; any earlier date through the calendar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DateChooser(date: LocalDate, pick: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val today = remember { context.expenses.today() }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(today, today.minusDays(1)).forEach { choice ->
            FilterChip(
                selected = date == choice, onClick = { pick(choice) },
                label = { Text(dayLabel(choice, today)) },
            )
        }
        val isOther = date != today && date != today.minusDays(1)
        FilterChip(
            selected = isOther,
            onClick = {
                context.pickDate(date, today, pick)
            },
            label = { Text(if (isOther) dayLabel(date, today) else "Other date") },
        )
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
