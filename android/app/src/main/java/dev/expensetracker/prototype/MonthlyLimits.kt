package dev.expensetracker.prototype

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.Inr
import dev.expensetracker.prototype.data.ledger.CategoryLimit
import dev.expensetracker.prototype.data.ledger.CategoryTotal
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/** What was spent and, when there is a limit, what is left. The words carry the meaning; the bar only repeats it. */
@Composable
fun CategoryRow(total: CategoryTotal) {
    val limit = total.limitPaise
    val over = limit != null && total.netPaise > limit
    val detail = limit?.let {
        val rest = it - total.netPaise
        if (over) "${Inr.formatPaise(-rest)} over the ${Inr.formatPaise(it)} limit" else "${Inr.formatPaise(rest)} left of ${Inr.formatPaise(it)}"
    }
    Column {
        AmountRow(total.name ?: "Uncategorised", detail, total.netPaise)
        if (limit != null) {
            LinearProgressIndicator(
                progress = { (total.netPaise.toFloat() / limit).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clearAndSetSemantics { },
                color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
fun LimitList(onLimitSet: () -> Unit) {
    val store = LocalContext.current.expenses
    var limits by remember { mutableStateOf<List<CategoryLimit>>(emptyList()) }
    var open by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CategoryLimit?>(null) }
    LaunchedEffect(Unit) {
        try {
            store.observeLimits().collect { limits = it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // The month total above already reports that saved expenses could not be opened.
        }
    }
    TextButton(onClick = { open = !open }) {
        Text(if (open) "Hide monthly limits" else "Monthly limits (${limits.count { it.limitPaise != null }})")
    }
    if (open) {
        Column(Modifier.padding(bottom = 12.dp)) {
            Text(
                "Tap a category to set a limit. You get one alert at 80% and one at 100% each month.",
                style = MaterialTheme.typography.bodySmall,
            )
            limits.forEach { entry ->
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "Set limit") { editing = entry }.padding(vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(entry.name, Modifier.weight(1f))
                    Text(entry.limitPaise?.let(Inr::formatPaise) ?: "No limit")
                }
            }
        }
    }
    editing?.let { LimitDialog(it, onLimitSet) { editing = null } }
}

@Composable
private fun LimitDialog(entry: CategoryLimit, onLimitSet: () -> Unit, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    // Opens with the old limit selected, so typing replaces it.
    var amount by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val text = entry.limitPaise?.let(AmountInput::text).orEmpty()
        mutableStateOf(TextFieldValue(text, TextRange(0, text.length)))
    }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun act(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
                close()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                problem = problemMessage(failure)
            }
        }
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("${entry.name} limit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { typed ->
                        AmountInput.accept(typed.text)?.let {
                            // Pasted symbols are dropped, which moves the end of the text.
                            amount = if (it == typed.text) typed else TextFieldValue(it, TextRange(it.length))
                            problem = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                    label = { Text("Limit for each month") }, prefix = { Text("₹") }, isError = problem != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Text(
                    problem ?: "Applies from this month until you change it. Unspent money does not carry over.",
                    color = if (problem == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val paise = AmountInput.paise(amount.text)
                if (paise == null) problem = "Enter the limit first." else act {
                    store.setLimit(entry.categoryId, paise)
                    onLimitSet()
                }
            }) { Text("Save") }
        },
        dismissButton = {
            if (entry.limitPaise != null) {
                TextButton(onClick = { act { store.removeLimit(entry.categoryId) } }) { Text("Remove limit") }
            }
            TextButton(onClick = close) { Text("Close") }
        },
    )
}
