package dev.expensetracker.prototype

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
    result?.takeIf { showDialogs }?.let { message -> MessageSheet(message) { result = null } }
    return { choosing = it.toString() }
}

@OptIn(ExperimentalLayoutApi::class)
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
    val sheet = rememberSheet(close)
    Sheet(
        sheet, "Export to a spreadsheet",
        if (found.isNullOrEmpty()) SheetButton("Close") { sheet.leave() } else SheetButton("Choose where to save") { save(month) },
    ) {
        when {
            problem != null -> Text(problem.orEmpty(), color = Meter.colors.bad)
            found == null -> Text("Opening your expenses…")
            found.isEmpty() -> Text("There are no expenses to export yet.")
            else -> {
                Text("This file has no password. Anyone who has it can read your expenses and notes.", color = Meter.colors.bad, fontWeight = FontWeight.SemiBold)
                Text("It opens in Excel or Google Sheets, with the date, amount, category and note of each expense.", Modifier.padding(vertical = 10.dp))
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    @Composable
                    fun choice(title: String, entries: Int, which: YearMonth?) =
                        PickPlate("$title · $entries ${if (entries == 1) "entry" else "entries"}", month == which) { month = which }
                    choice("All months", found.sumOf { it.entries }, null)
                    found.forEach { choice(monthFormat.format(it.month), it.entries, it.month) }
                }
            }
        }
    }
}
