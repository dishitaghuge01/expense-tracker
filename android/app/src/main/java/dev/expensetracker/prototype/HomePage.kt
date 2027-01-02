package dev.expensetracker.prototype

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.CityExpense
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
private val shortMonth = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
private val dayName = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)

/** The year only where it is not this one. */
private fun monthLabel(month: YearMonth, today: LocalDate) = (if (month.year == today.year) monthName else monthFormat).format(month)

internal fun dayHeading(date: LocalDate, today: LocalDate) =
    if (date >= today.minusDays(1)) dayLabel(date, today) else dayName.format(date)

/** One line of the page. The key lets a tap on the city find its day. */
internal class Line(val key: String, val content: @Composable () -> Unit)

/** What fills the page, once for your own list and once for the family's. [month] is null until it is read. */
internal class HomeContent(
    val month: YearMonth?, val netPaise: Long, val whose: String, val spending: List<CityExpense>, val lines: List<Line>, val months: List<YearMonth>,
    val others: Int = 0,
)

/** The month on the meter, its days as a city, then what needs a decision and every expense. In a [family], the same for what it shares. */
@Composable
fun HomePage(
    month: YearMonth, repeating: List<RepeatingExpense>, backupDue: Boolean, family: FamilySyncing?, sharing: Boolean, familyShown: Boolean,
    showFamily: (Boolean) -> Unit, show: (YearMonth) -> Unit, open: (Page) -> Unit, openQuickAdd: () -> Unit,
) {
    val today = LocalContext.current.expenses.today()
    val scope = rememberCoroutineScope()
    val mine = myMonth(month, repeating, sharing, today)
    // Both are ready all the time, so changing between them has no empty moment.
    val theirs = if (family != null && sharing) familyMonth(family, month, today) else null
    val content = theirs?.takeIf { familyShown } ?: mine
    val myList = rememberLazyListState()
    val theirList = rememberLazyListState()
    val list = if (content === mine) myList else theirList
    val lines = listOfNotNull(
        family?.news?.let { Line("news") { News(it, family::dismissNews) } },
        family?.takeIf { it.signInEnded }?.let { Line("signed-out") { SignInEnded(it::dismissSignInEnded) { open(Page.FAMILY) } } },
    ) + content.lines

    @Composable
    fun Picture(low: Boolean, before: Int) = Column(Modifier.background(Meter.colors.ground)) {
        val total = content.netPaise
        MeterBox(
            AmountInput.total(total), Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp), low = low, negative = total < 0,
            said = content.month?.let { "${monthLabel(it, today)}, ${content.whose} ${Inr.formatPaise(total)}" } ?: "Opening your expenses",
        )
        City(MonthCity.days(content.month ?: month, content.spending, today), today, others = content.others) { day ->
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
        // With large text the tabs get a line of their own.
        val roomy = maxWidth / LocalDensity.current.fontScale >= 340.dp
        val tabs = @Composable { modifier: Modifier ->
            if (theirs != null) Tabs(listOf("Mine", "Family"), if (familyShown) 1 else 0, modifier) { showFamily(it == 1) }
        }
        Column {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                MonthButton(month, today, short = theirs != null, content.months.takeIf { content !== mine }, Modifier.weight(1f), show)
                if (roomy) tabs(Modifier)
                MoreMenu(sharing, backupDue && mine.spending.isNotEmpty(), open)
            }
            if (!roomy) tabs(Modifier.padding(start = 20.dp, bottom = 8.dp))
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
}

/** Your own list, which never leaves the phone by itself. */
@Composable
private fun myMonth(month: YearMonth, repeating: List<RepeatingExpense>, sharing: Boolean, today: LocalDate): HomeContent {
    val store = LocalContext.current.expenses
    // The last month stays until the next one is read, so the wheels roll from one to the other.
    var loaded by remember { mutableStateOf<Pair<YearMonth, MonthView>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ExpenseEntry?>(null) }
    var allCategories by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(month) {
        try {
            store.observeMonth(month).collect { loaded = month to it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            problem = problemMessage(failure)
        }
    }
    editing?.let { EntryDialog(it) { editing = null } }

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
    return HomeContent(
        month = loaded?.first, netPaise = view?.netPaise ?: 0, whose = "you spent", lines = lines, months = emptyList(),
        spending = view?.entries.orEmpty().filter { it.refundOf == null }.map { CityExpense(it.date, it.amountPaise) },
    )
}

@Composable
internal fun Notice(text: String, bad: Boolean = false) = Text(
    text, Modifier.padding(vertical = 10.dp).semantics { if (bad) liveRegion = LiveRegionMode.Polite },
    color = if (bad) Meter.colors.bad else Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
)

/** [beside] is for something small at the end of the line. */
@Composable
internal fun Heading(text: String, beside: @Composable () -> Unit = {}) = Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f).semantics { heading() }, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold)
    beside()
}

/** This month and every other one with an expense in it. [known] is for months that are not from your own list. */
@Composable
private fun MonthButton(month: YearMonth, today: LocalDate, short: Boolean, known: List<YearMonth>?, modifier: Modifier, show: (YearMonth) -> Unit) {
    val store = LocalContext.current.expenses
    var open by remember { mutableStateOf(false) }
    var months by remember { mutableStateOf(listOf(YearMonth.from(today))) }
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        try {
            months = ((known ?: store.exportMonths().map { it.month }) + YearMonth.from(today) + month).distinct().sortedDescending()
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
            // Next to the tabs there is no room for "September 2026".
            val name = if (short && month.year != today.year) shortMonth.format(month) else monthLabel(month, today)
            Text(name, Modifier.semantics { heading() }, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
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
            if (sharing) choice("Family members", Page.FAMILY)
            choice(if (backupDue) "Settings · time for a backup" else "Settings", Page.SETTINGS)
        }
    }
}
