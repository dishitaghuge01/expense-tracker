package dev.expensetracker.prototype

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.Inr
import dev.expensetracker.prototype.data.ledger.CategoryLimit
import dev.expensetracker.prototype.data.ledger.CategoryTotal
import kotlin.coroutines.cancellation.CancellationException

/** What was spent and, when there is a limit, what is left. The words carry the meaning; the bar only repeats it. */
@Composable
fun CategoryRow(total: CategoryTotal) {
    val limit = total.limitPaise
    val detail = limit?.let {
        val rest = it - total.netPaise
        if (rest < 0) "${Inr.short(-rest)} over your ${Inr.short(it)} limit" else "${Inr.short(rest)} left of ${Inr.short(it)}"
    }
    AmountRow(total.name ?: "Uncategorised", detail, total.netPaise)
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
            // The home page already reports that saved expenses could not be opened.
        }
    }
    Fold("Monthly limits", limits.count { it.limitPaise != null }.let { if (it == 0) "None" else "$it" }, open) { open = !open }
    if (open) {
        Column(Modifier.padding(bottom = 12.dp)) {
            Text(
                "Tap a category to set a limit. You get one alert at 80% and one at 100% each month.",
                color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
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
    val sheet = rememberSheet(close)
    var amount by rememberSaveable { mutableStateOf(entry.limitPaise?.let(AmountInput::text).orEmpty()) }
    var keys by rememberSaveable { mutableStateOf(true) }
    Sheet(
        sheet, "${entry.name} limit",
        SheetButton("Save") {
            val paise = AmountInput.paise(amount)
            if (paise == null) sheet.problem = "Enter the limit first." else sheet.act {
                store.setLimit(entry.categoryId, paise)
                onLimitSet()
                sheet.leave()
            }
        },
        if (entry.limitPaise == null) null else SheetButton("Remove limit") { sheet.act { store.removeLimit(entry.categoryId); sheet.leave() } },
        draft = true,
    ) {
        AmountEditor(amount, keys, { keys = it }) { amount = it; sheet.problem = null }
        Text("For each month, from this one until you change it. Unspent money does not carry over.")
    }
}
