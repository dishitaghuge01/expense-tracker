package dev.expensetracker.prototype

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import dev.expensetracker.prototype.data.ledger.ExpenseEntry
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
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
    failure.message == "FUTURE_DATE" -> "Pick today or an earlier date."
    else -> "That didn't save. Please try again."
}

/** Amount first, category last: tapping a category is the save button. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpenseForm(existing: ExpenseEntry?, save: suspend (Long, CategoryChoice, String, LocalDate) -> Unit) {
    val context = LocalContext.current
    val store = context.expenses
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val today = remember { store.today() }
    var amount by rememberSaveable { mutableStateOf(existing?.let { AmountInput.text(it.amountPaise) }.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(existing?.note.orEmpty()) }
    var day by rememberSaveable { mutableStateOf((existing?.date ?: today).toString()) }
    var categories by remember { mutableStateOf<List<CategoryChoice>>(emptyList()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val date = LocalDate.parse(day)

    LaunchedEffect(Unit) {
        // When editing, the keyboard would cover the date and Delete buttons.
        if (existing == null) focus.requestFocus()
        try {
            categories = store.categories()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            problem = problemMessage(failure)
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
                save(paise, category, note, date)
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
            problem ?: if (categories.isEmpty()) "Loading categories…" else "Tap a category to save",
            color = if (problem == null) Color.Unspecified else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.semantics { if (problem != null) liveRegion = LiveRegionMode.Polite },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            categories.forEach { category ->
                FilterChip(
                    selected = category.id == existing?.categoryId, enabled = !saving,
                    onClick = { submit(category) }, label = { Text(category.name) },
                )
            }
        }
        OutlinedTextField(
            value = note, onValueChange = { note = it }, modifier = Modifier.fillMaxWidth(),
            label = { Text("Note (optional)") }, singleLine = true,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(today, today.minusDays(1)).forEach { choice ->
                FilterChip(
                    selected = date == choice, onClick = { day = choice.toString() },
                    label = { Text(dayLabel(choice, today)) },
                )
            }
            val isOther = date != today && date != today.minusDays(1)
            FilterChip(
                selected = isOther,
                onClick = {
                    DatePickerDialog(
                        context, { _, year, month, dayOfMonth -> day = LocalDate.of(year, month + 1, dayOfMonth).toString() },
                        date.year, date.monthValue - 1, date.dayOfMonth,
                    ).apply {
                        datePicker.maxDate = today.atStartOfDay(ReportingDates.zone).toInstant().toEpochMilli()
                    }.show()
                },
                label = { Text(if (isOther) dayLabel(date, today) else "Other date") },
            )
        }
    }
}
