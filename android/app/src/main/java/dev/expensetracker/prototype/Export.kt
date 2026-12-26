package dev.expensetracker.prototype

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.expensetracker.prototype.data.ledger.ExportMonth
import java.time.YearMonth
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ALL = "all"

/** Returns the action that starts an export. The picker and dialogs live outside the scrolling list. */
@Composable
fun rememberExport(showDialogs: Boolean): (shownMonth: YearMonth) -> Unit {
    val context = LocalContext.current
    val store = context.expenses
    val scope = rememberCoroutineScope()
    // The month on screen when the export was started, while the choice is being made.
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    // A month or ALL. Kept while the file picker is open, even if Android closes the app behind it.
    var chosen by rememberSaveable { mutableStateOf(ALL) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }

    val chooseWhere = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { file ->
        if (file != null) scope.launch {
            result = try {
                withContext(Dispatchers.IO + NonCancellable) {
                    // Made only now and kept in memory, so no unprotected copy is ever left inside the app.
                    val bytes = store.exportCsv(chosen.takeIf { it != ALL }?.let(YearMonth::parse)).toByteArray()
                    saveChecked(context, file) { bytes.inputStream() }
                }
                "Spreadsheet saved. It has no password, so delete it when you no longer need it."
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                "The spreadsheet couldn't be saved there. Delete the unfinished file and try another place."
            }
        }
    }

    choosing?.takeIf { showDialogs }?.let { shown ->
        ExportDialog(YearMonth.parse(shown), close = { choosing = null }) { month ->
            choosing = null
            chosen = month?.toString() ?: ALL
            chooseWhere.launch(if (month == null) "All expenses to ${store.today()}.csv" else "Expenses $month.csv")
        }
    }
    result?.takeIf { showDialogs }?.let { message ->
        AlertDialog(
            onDismissRequest = { result = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { result = null }) { Text("OK") } },
        )
    }
    return { choosing = it.toString() }
}

@Composable
private fun ExportDialog(shownMonth: YearMonth, close: () -> Unit, save: (YearMonth?) -> Unit) {
    val store = LocalContext.current.expenses
    var months by remember { mutableStateOf<List<ExportMonth>?>(null) }
    var month by remember { mutableStateOf<YearMonth?>(shownMonth) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            val found = store.exportMonths()
            if (found.none { it.month == shownMonth }) month = null
            months = found
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            problem = problemMessage(failure)
        }
    }

    val found = months
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Export to a spreadsheet") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    problem != null -> Text(problem.orEmpty(), color = MaterialTheme.colorScheme.error)
                    found == null -> Text("Opening your expenses…")
                    found.isEmpty() -> Text("There are no expenses to export yet.")
                    else -> {
                        Text(
                            "This file has no password. Anyone who has it can read your expenses and notes.",
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text("It opens in Excel or Google Sheets, with the date, amount, category and note of each expense.")
                        Column(Modifier.selectableGroup()) {
                            Choice("All months", found.sumOf { it.expenses }, month == null) { month = null }
                            found.forEach { Choice(monthFormat.format(it.month), it.expenses, month == it.month) { month = it.month } }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!found.isNullOrEmpty()) TextButton(onClick = { save(month) }) { Text("Choose where to save") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Close") } },
    )
}

@Composable
private fun Choice(title: String, expenses: Int, selected: Boolean, choose: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose).padding(vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected = selected, onClick = null)
    Text("$title · $expenses expense${if (expenses == 1) "" else "s"}")
}
