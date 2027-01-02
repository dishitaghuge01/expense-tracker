package dev.expensetracker.prototype

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.CityExpense
import dev.expensetracker.model.Inr
import dev.expensetracker.prototype.data.ledger.Family
import dev.expensetracker.prototype.data.ledger.FamilyEntry
import dev.expensetracker.prototype.data.ledger.FamilyView
import dev.expensetracker.prototype.data.ledger.PersonTotal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/** The family's side of the home screen: what was shared this month, who paid, and every shared expense. */
@Composable
internal fun familyMonth(syncing: FamilySyncing, month: YearMonth, today: LocalDate): HomeContent {
    val scope = rememberCoroutineScope()
    val requests = remember { Requests(scope) }
    var opening by remember { mutableStateOf<String?>(null) }
    // The last month stays until the next one is read.
    var view by remember { mutableStateOf<FamilyView?>(null) }
    var open by remember { mutableStateOf<FamilyEntry?>(null) }
    LaunchedEffect(month) {
        try {
            syncing.family.observe(month).collect { view = it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            opening = problemMessage(failure)
        }
    }
    open?.let { entry ->
        FamilyEntrySheet(entry, today, close = { open = null }) { requests.start { syncing.family.takeBack(entry) } }
    }

    val shown = view
    val lines = buildList {
        val wrong = opening ?: requests.problem
        if (wrong != null) add(Line("problem") { Notice(wrong, bad = true) }) else if (shown == null) add(Line("opening") { Notice("Opening your family's expenses…") })
        if (shown != null) {
            add(Line("trouble") { SyncTrouble(syncing, shown.waiting) })
            shown.refused.forEachIndexed { at, it ->
                val what = it.amountPaise?.let { paise -> listOfNotNull(Inr.formatPaise(paise), it.note).joinToString(" · ") } ?: "A change"
                add(Line("refused-$at") { Notice("$what was not shared: ${refusalReason(it.code)}", bad = true) })
            }
            add(Line("people") { People(shown.people) })
            val days = shown.entries.groupBy { it.date }.toSortedMap(reverseOrder())
            if (days.isEmpty()) {
                add(Line("empty") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Notice("Nothing shared for this month yet. Turn on Share when you add an expense.") }
                        Updated(syncing, today)
                    }
                })
            }
            days.entries.forEachIndexed { at, (date, entries) ->
                add(Line("day-$date") { Heading(dayHeading(date, today)) { if (at == 0) Updated(syncing, today) } })
                entries.forEach { entry -> add(Line(entry.id.toString()) { FamilyEntryRow(entry) { open = entry } }) }
            }
            add(Line("shared") { Notice("Only what each of you chose to share.") })
        }
    }
    return HomeContent(
        month = shown?.month, netPaise = shown?.netPaise ?: 0, whose = "the family spent", lines = lines, months = shown?.months.orEmpty(),
        spending = shown?.entries.orEmpty().filter { it.refundOf == null }.map { CityExpense(it.date, it.amountPaise, it.number ?: Family.MAX_PEOPLE) },
        others = shown?.members.orEmpty().count { !it.me },
    )
}

/** Everyone with their colour and what they spent, in up to three columns: as many as the longest amount leaves room for. */
@Composable
private fun People(people: List<PersonTotal>) = Column {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp)) {
        val longest = people.maxOfOrNull { measurer.measure(Inr.short(it.netPaise), AmountStyle).size.width } ?: 0
        // The colour and the spaces next to it take 37 dp.
        val cell = with(LocalDensity.current) { longest.toDp() } + 37.dp
        val columns = (maxWidth / cell).toInt().coerceIn(1, 3)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            people.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { Person(it, Modifier.weight(1f)) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    HorizontalDivider(thickness = 2.dp, color = Meter.colors.ink)
}

@Composable
private fun Person(person: PersonTotal, modifier: Modifier) = Row(
    modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Pane(person.number)
    Column {
        Text(if (person.number == 0) "You" else person.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, lineHeight = 20.sp)
        Text(Inr.short(person.netPaise), maxLines = 1, style = AmountStyle)
    }
}

/** When the list last came from the server. A tap asks again. */
@Composable
private fun Updated(syncing: FamilySyncing, today: LocalDate) {
    val last = syncing.lastSynced
    val text = if (syncing.running) "Updating…" else last?.let { "Updated ${timeLabel(it, today)}" } ?: "Not updated yet"
    Row(
        Modifier.heightIn(min = 48.dp).clickable(!syncing.running, onClickLabel = "Update now", role = Role.Button, onClick = syncing::refresh),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
        // After a failed try the card above has the button for it.
        if (syncing.problem == null) Icon(ReloadIcon, null, Modifier.size(20.dp), Meter.colors.ink2)
    }
}

private fun FamilyEntry.title() = note ?: categoryName ?: "Uncategorised"

@Composable
private fun FamilyEntryRow(entry: FamilyEntry, open: () -> Unit) = AmountRow(
    if (entry.refundOf == null) entry.title() else "Refund: ${entry.title()}",
    listOfNotNull(
        if (entry.mine) "You" else entry.payer, entry.categoryName.takeIf { entry.note != null }, entry.forWhom?.let { "for $it" },
        "not sent yet".takeIf { entry.waiting },
    ).joinToString(" · "),
    entry.effectPaise, Modifier.clickable(onClickLabel = "Open", onClick = open),
) { Pane(entry.number) }

/** One shared expense, in the same box as quick entry. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FamilyEntrySheet(entry: FamilyEntry, today: LocalDate, close: () -> Unit, takeBack: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    fun leave(then: () -> Unit = {}) {
        if (leaving) return
        leaving = true
        scope.launch { state.hide() }.invokeOnCompletion { close(); then() }
    }
    ModalBottomSheet(
        close, sheetState = state, shape = RectangleShape, containerColor = Meter.colors.panel, contentColor = Meter.colors.ink, dragHandle = null,
        scrimColor = Color.Black.copy(alpha = 0.52f),
    ) {
        Box(Modifier.fillMaxWidth().height(6.dp).background(Meter.colors.accent))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp)) {
            val refund = entry.refundOf != null
            MeterBox(
                AmountInput.total(entry.effectPaise), negative = refund,
                said = (if (refund) "Refund of " else "") + Inr.formatPaise(entry.amountPaise),
            )
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Pane(entry.number)
                Column(Modifier.weight(1f)) {
                    Text(if (refund) "Refund: ${entry.title()}" else entry.title())
                    Text(
                        listOfNotNull(entry.categoryName.takeIf { entry.note != null }, entry.forWhom?.let { "for $it" }, dayLabel(entry.date, today), "not sent yet".takeIf { entry.waiting })
                            .joinToString(" · "),
                        color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text("${if (refund) "Back to" else "Paid by"} ${if (entry.mine) "you" else entry.payer}", Modifier.widthIn(max = 160.dp), textAlign = TextAlign.End)
            }
            Text(
                when {
                    !entry.mine -> "Only ${entry.payer} can change it or stop sharing it."
                    refund -> "It follows its expense. To correct it, change it in your own list."
                    else -> "To correct it, change it in your own list. If you stop sharing, it leaves the family's list and stays in yours."
                },
                Modifier.padding(bottom = 14.dp),
            )
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (entry.mine && !refund) LineButton("Stop sharing", Modifier.weight(1f).fillMaxHeight()) { leave(takeBack) }
                MainButton("Close", Modifier.weight(1f)) { leave() }
            }
        }
    }
}
