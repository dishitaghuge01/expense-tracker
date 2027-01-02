package dev.expensetracker.prototype

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.Inr
import dev.expensetracker.model.MonthCity
import dev.expensetracker.prototype.data.ledger.ExpenseEntry
import dev.expensetracker.prototype.data.ledger.MonthView
import dev.expensetracker.prototype.data.ledger.RepeatingExpense
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

private val monthName = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
private val dayName = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)

/** The year only where it is not this one. */
private fun monthLabel(month: YearMonth, today: LocalDate) = (if (month.year == today.year) monthName else monthFormat).format(month)

private fun dayHeading(date: LocalDate, today: LocalDate) =
    if (date >= today.minusDays(1)) dayLabel(date, today) else dayName.format(date)

/** One line of the page. The key lets a tap on the city find its day. */
private class Line(val key: String, val content: @Composable () -> Unit)

/** The month on the meter, its days as a city, then what needs a decision and every expense. */
@Composable
fun HomePage(month: YearMonth, repeating: List<RepeatingExpense>, backupDue: Boolean, show: (YearMonth) -> Unit, open: (Page) -> Unit, openQuickAdd: () -> Unit) {
    val store = LocalContext.current.expenses
    val today = store.today()
    val scope = rememberCoroutineScope()
    val sharing = rememberFamilyActive()
    // The last month stays until the next one is read, so the wheels roll from one to the other.
    var loaded by remember { mutableStateOf<Pair<YearMonth, MonthView>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ExpenseEntry?>(null) }
    var allCategories by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()

    LaunchedEffect(month) {
        try {
            store.observeMonth(month).collect { loaded = month to it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            problem = problemMessage(failure)
        }
    }

    val view = loaded?.second
    val lines = buildList {
        val wrong = problem
        if (wrong != null) add(Line("problem") { Notice(wrong, bad = true) }) else if (view == null) add(Line("opening") { Notice("Opening your expenses…") })
        repeating.filter { it.isDue(today) }.forEach { add(Line("due-${it.id}") { DueCard(it) }) }
        if (view != null) {
            if (view.refundsPaise > 0) {
                add(Line("refunds") { Notice("${Inr.short(view.netPaise + view.refundsPaise)} spent, ${Inr.short(view.refundsPaise)} refunded") })
            }
            val (limited, rest) = view.categories.partition { it.limitPaise != null }
            limited.forEach { add(Line("total-${it.categoryId}") { CategoryRow(it) }) }
            if (rest.isNotEmpty()) {
                add(Line("categories") { Fold(if (limited.isEmpty()) "By category" else "Other categories", null, allCategories) { allCategories = !allCategories } })
                if (allCategories) rest.forEach { add(Line("total-${it.categoryId}") { CategoryRow(it) }) }
            }
            if (view.entries.isEmpty()) add(Line("empty") { Notice("Nothing added for this month yet.") })
            view.entries.groupBy { it.date }.toSortedMap(reverseOrder()).forEach { (date, entries) ->
                add(Line("day-$date") { Heading(dayHeading(date, today)) })
                entries.forEach { entry -> add(Line(entry.id.toString()) { EntryRow(entry, today, showDate = false) { editing = entry } }) }
            }
            add(Line("private") { Notice("Only what you have added. " + if (sharing) "Your family sees only what you share." else "Private to this phone.") })
        }
    }

    @Composable
    fun Picture(low: Boolean, before: Int) = Column(Modifier.background(Meter.colors.ground)) {
        val total = view?.netPaise ?: 0
        MeterBox(
            AmountInput.total(total), Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp), low = low, negative = total < 0,
            said = loaded?.let { "${monthLabel(it.first, today)}, ${Inr.formatPaise(total)} spent" } ?: "Opening your expenses",
        )
        val spending = view?.entries.orEmpty().filter { it.refundOf == null }.map { it.date to it.amountPaise }
        City(MonthCity.days(loaded?.first ?: month, spending, today), today) { day ->
            val at = lines.indexOfFirst { it.key == "day-$day" }
            if (at >= 0) scope.launch { list.animateScrollToItem(before + at) }
        }
    }

    @Composable
    fun Rest(modifier: Modifier, first: (@Composable () -> Unit)?) = Column(modifier.background(Meter.colors.panel)) {
        LazyColumn(Modifier.weight(1f), list) {
            first?.let { item(key = "city") { it() } }
            item(key = "start") { Spacer(Modifier.height(8.dp)) }
            items(lines, key = { it.key }) { Box(Modifier.padding(horizontal = 20.dp)) { it.content() } }
            item(key = "end") { Spacer(Modifier.height(12.dp)) }
        }
        Box(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 14.dp)) {
            MainButton("Add expense", onClick = openQuickAdd)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Meter.colors.ground).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        // A phone on its side has no height for the city above the list.
        val beside = maxHeight < 480.dp && maxWidth >= 560.dp
        Column {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                MonthButton(month, today, Modifier.weight(1f), show)
                MoreMenu(sharing, backupDue && view?.entries.orEmpty().isNotEmpty(), open)
            }
            if (beside) {
                Row(Modifier.weight(1f)) {
                    Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Picture(low = true, before = 1) }
                    Rest(Modifier.weight(1f), null)
                }
            } else {
                Rest(Modifier.weight(1f)) { Picture(low = false, before = 2) }
            }
        }
    }
    editing?.let { EntryDialog(it) { editing = null } }
}

@Composable
private fun Notice(text: String, bad: Boolean = false) = Text(
    text, Modifier.padding(vertical = 10.dp).semantics { if (bad) liveRegion = LiveRegionMode.Polite },
    color = if (bad) Meter.colors.bad else Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
)

@Composable
private fun Heading(text: String) = Text(
    text, Modifier.padding(top = 14.dp).semantics { heading() }, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold,
)

/** This month and every other one with an expense in it. */
@Composable
private fun MonthButton(month: YearMonth, today: LocalDate, modifier: Modifier, show: (YearMonth) -> Unit) {
    val store = LocalContext.current.expenses
    var open by remember { mutableStateOf(false) }
    var months by remember { mutableStateOf(listOf(YearMonth.from(today))) }
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        try {
            months = (store.exportMonths().map { it.month } + YearMonth.from(today) + month).distinct().sortedDescending()
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // The page already reports that saved expenses could not be opened.
        }
    }
    Box(modifier) {
        Row(
            Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Choose a month", role = Role.Button) { open = true },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(monthLabel(month, today), Modifier.semantics { heading() }, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(4.dp))
            Icon(DownIcon, null, Modifier.size(20.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            months.forEach { DropdownMenuItem({ Text(monthLabel(it, today)) }, onClick = { open = false; show(it) }) }
        }
    }
}

@Composable
private fun MoreMenu(sharing: Boolean, backupDue: Boolean, show: (Page) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(MoreIcon, "More", Modifier.size(24.dp)) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            @Composable
            fun choice(name: String, page: Page) = DropdownMenuItem({ Text(name) }, onClick = { open = false; show(page) })
            choice("Find expenses", Page.SEARCH)
            choice("Weekly review", Page.WEEK)
            if (sharing) choice("Family", Page.FAMILY)
            choice(if (backupDue) "Settings · time for a backup" else "Settings", Page.SETTINGS)
        }
    }
}
