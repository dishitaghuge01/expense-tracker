package dev.expensetracker.prototype

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.Inr
import dev.expensetracker.model.ReportingDates
import dev.expensetracker.prototype.data.ledger.Category
import dev.expensetracker.prototype.data.ledger.CategoryTotal
import dev.expensetracker.prototype.data.ledger.EntryFilter
import dev.expensetracker.prototype.data.ledger.ExpenseEntry
import dev.expensetracker.prototype.data.ledger.FoundEntries
import dev.expensetracker.prototype.data.ledger.WeekView
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

private val weekday = DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH)
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** Follows [source] while shown. The value stays empty until the first result and [report] gets any failure. */
@Composable
internal fun <T> latest(key: Any?, report: (String) -> Unit, waitMillis: Long = 0, source: () -> Flow<T>): T? {
    var value by remember { mutableStateOf<T?>(null) }
    LaunchedEffect(key) {
        try {
            delay(waitMillis)
            source().collect { value = it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            report(problemMessage(failure))
        }
    }
    return value
}

@Composable
internal fun ListPage(title: String, back: () -> Unit, content: LazyListScope.() -> Unit) {
    BackHandler(onBack = back)
    Scaffold(Modifier.fillMaxSize()) { insets ->
        LazyColumn(
            // The keyboard makes the page shorter instead of covering the end of it.
            Modifier.padding(insets).consumeWindowInsets(insets).imePadding().padding(horizontal = 20.dp), contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "title") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // So that the arrow itself lines up with the text below it.
                    IconButton(onClick = back, Modifier.offset(x = (-13).dp)) { Icon(BackIcon, "Back", Modifier.size(24.dp)) }
                    Text(title, Modifier.weight(1f).offset(x = (-9).dp).semantics { heading() }, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
                }
            }
            content()
        }
    }
}

@Composable
fun SearchPage(back: () -> Unit) {
    val store = LocalContext.current.expenses
    val today = store.today()
    var words by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var forWhom by rememberSaveable { mutableStateOf<String?>(null) }
    var month by rememberSaveable { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<ExpenseEntry?>(null) }
    val categories: List<Category> = latest(Unit, { problem = it }) { store.observeCategories() }.orEmpty()
    val people: List<String> = latest(Unit, { problem = it }) { store.observeForLabels() }.orEmpty()
    val filter = EntryFilter(words, category?.let(UUID::fromString), forWhom, month?.let(YearMonth::parse))
    // A short pause, so typing does not search for every letter.
    val found: FoundEntries? = latest(filter, { problem = it }, waitMillis = if (words.isEmpty()) 0 else 200) { store.search(filter) }

    ListPage("Find expenses", back) {
        item(key = "filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Note, category, person or amount", words, keys = KeyboardOptions(imeAction = ImeAction.Search)) { words = it.take(80) }
                val thisMonth = YearMonth.from(today)
                Choices("When", listOf(thisMonth, thisMonth.minusMonths(1)).map { it.toString() to monthFormat.format(it) }, month) { month = it }
                Choices("Category", categories.map { it.id.toString() to it.name }, category) { category = it }
                if (people.isNotEmpty()) Choices("For", people.map { it to it }, forWhom) { forWhom = it }
            }
        }
        item(key = "result") {
            Column(Modifier.padding(top = 8.dp)) {
                HorizontalDivider(thickness = 2.dp, color = Meter.colors.ink)
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val some = found?.takeIf { it.entries.isNotEmpty() }
                    Text(
                        problem ?: some?.let { "${it.entries.size} found" } ?: if (found == null) "Looking…" else "Nothing matches.",
                        Modifier.weight(1f), fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold,
                    )
                    some?.let { Text(Inr.formatPaise(it.netPaise), style = AmountStyle) }
                }
            }
        }
        items(found?.entries.orEmpty(), key = { it.id.toString() }) { entry -> EntryRow(entry, today) { open = entry } }
    }
    open?.let { EntryDialog(it) { open = null } }
}

/** One line that scrolls sideways. Tapping the chosen one again clears it. */
@Composable
private fun Choices(title: String, options: List<Pair<String, String>>, chosen: String?, choose: (String?) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.padding(end = 4.dp), color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
        options.forEach { (key, name) ->
            PickPlate(name, key == chosen, role = Role.Checkbox) { choose(key.takeIf { it != chosen }) }
        }
    }
}

/** Your own spending only. What the family shares is on the home screen. */
@Composable
fun WeekPage(due: Int, back: () -> Unit) {
    val store = LocalContext.current.expenses
    val today = store.today()
    val thisMonday = ReportingDates.weekStart(today)
    var shown by rememberSaveable { mutableStateOf(thisMonday.toString()) }
    val monday = LocalDate.parse(shown)
    var problem by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<ExpenseEntry?>(null) }
    val week: WeekView? = latest(monday, { problem = it }) { store.observeWeek(monday) }
    val limits: List<CategoryTotal> = latest(today, { problem = it }) { store.observeMonth(YearMonth.from(today)) }
        ?.categories.orEmpty().filter { it.limitPaise != null }

    ListPage("Weekly review", back) {
        item(key = "week") {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ shown = monday.minusDays(7).toString() }, Modifier.offset(x = (-14).dp)) {
                        Icon(DownIcon, "The week before", Modifier.size(24.dp).rotate(90f))
                    }
                    Text(
                        "${shortDay.format(monday)} to ${shortDay.format(monday.plusDays(6))}", Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    )
                    IconButton({ shown = monday.plusDays(7).toString() }, Modifier.offset(x = 14.dp), enabled = monday < thisMonday) {
                        Icon(DownIcon, "The week after", Modifier.size(24.dp).rotate(-90f))
                    }
                }
                val total = week?.netPaise ?: 0
                MeterBox(AmountInput.total(total), negative = total < 0, said = if (week == null) "Adding it up" else "You spent ${Inr.formatPaise(total)}")
                WeekStreet(week?.days.orEmpty(), today, Modifier.padding(top = 10.dp))
                problem?.let { Text(it, Modifier.padding(top = 10.dp), color = Meter.colors.bad) }
                week?.let { Text("${Inr.formatPaise(it.weekBeforePaise)} the whole week before", Modifier.padding(top = 10.dp)) }
                if (due > 0) Notice("$due repeating expense${if (due == 1) " is" else "s are"} waiting on the home screen.")
            }
        }
        week?.let { shownWeek ->
            section("Each day")
            items(shownWeek.days.filter { it.date <= today }, key = { "day-${it.date}" }) { day ->
                AmountRow(weekday.format(day.date), if (day.netPaise == 0L) "Nothing added" else null, day.netPaise)
            }
            if (shownWeek.categories.isNotEmpty()) section("Categories")
            items(shownWeek.categories, key = { "category-${it.categoryId}" }) { CategoryRow(it) }
            if (limits.isNotEmpty() && monday == thisMonday) {
                section("Limits for ${monthFormat.format(today)}")
                items(limits, key = { "limit-${it.categoryId}" }) { CategoryRow(it) }
            }
            if (shownWeek.entries.isNotEmpty()) section("Everything this week")
            items(shownWeek.entries, key = { it.id.toString() }) { entry -> EntryRow(entry, today) { open = entry } }
        }
    }
    open?.let { EntryDialog(it) { open = null } }
}

internal fun LazyListScope.section(title: String) = item(key = title) {
    Text(title, Modifier.padding(top = 14.dp).semantics { heading() }, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold)
}
