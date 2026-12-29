package dev.expensetracker.prototype

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.prototype.data.ledger.CategoryChoice
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

class NewExpense(val paise: Long, val category: CategoryChoice, val note: String, val forWhom: String, val date: LocalDate, val shared: Boolean)

/**
 * Amount, then one tap on a category, which saves. Everything else is optional.
 * [room] is the size of the screen. On short ones the meter and the keys give up a little.
 */
@Composable
fun QuickEntry(room: DpSize, openHome: () -> Unit, save: suspend (NewExpense) -> Unit) {
    val low = room.height < 720.dp
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    val keyboard = remember { FocusRequester() }
    var amount by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var forWhom by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf(store.today().toString()) }
    var share by rememberSaveable { mutableStateOf(false) }
    var writing by rememberSaveable { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val categories = latest(Unit, { problem = it }) { store.observeChoices(keep = null) }

    fun type(key: Char) { amount = AmountInput.press(amount, key); problem = null }
    fun submit(category: CategoryChoice) {
        val paise = AmountInput.paise(amount)
        if (paise == null) problem = "Enter the amount first."
        if (paise == null || saving) return
        saving = true
        problem = null
        scope.launch {
            try {
                save(NewExpense(paise, category, note, forWhom, LocalDate.parse(day), share))
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                problem = problemMessage(failure)
            } finally {
                saving = false
            }
        }
    }

    if (writing) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // The keyboard leaves a short screen no height for the meter as well.
            if (!low) MeterBox(amount)
            NoteFields(note, { note = it; problem = null }, forWhom, { forWhom = it }) { writing = false }
        }
        return
    }

    // Keys of a real keyboard work too.
    LaunchedEffect(Unit) { keyboard.requestFocus() }
    val typing = Modifier.focusRequester(keyboard).onKeyEvent { event ->
        val typed = event.utf16CodePoint.toChar()
        when {
            event.type != KeyEventType.KeyDown -> false
            event.key == Key.Backspace -> { amount = amount.dropLast(1); true }
            typed in '0'..'9' || typed == '.' -> { type(typed); true }
            else -> false
        }
    }.focusable()
    // On its side a phone has no height for keys under the categories, so they go next to them.
    val beside = room.height < 600.dp && room.width >= 560.dp
    // Half of a shared screen: too small for everything, so all of it scrolls.
    val tight = room.height < 600.dp && !beside
    val scale = LocalDensity.current.fontScale
    val large = (if (beside) room.width / 2 else room.width) / scale < 320.dp
    val family = rememberFamilyActive()
    val pad = @Composable {
        NumberPad(if (low) 47.dp else 50.dp, ::type, delete = { amount = amount.dropLast(1) }, clear = { amount = "" })
    }
    // The categories take what is left and scroll, so the meter and the keys stay in place.
    val entry = @Composable { modifier: Modifier ->
        Column(modifier) {
            if (!beside) DueLink(openHome)
            MeterBox(amount, low = low)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                val wrong = problem
                if (wrong != null) {
                    // In place of the date and note until the next key, so nothing moves under the finger.
                    Text(
                        wrong, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Assertive },
                        color = Meter.colors.bad, fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    DateButton(LocalDate.parse(day)) { day = it.toString() }
                    NoteButton(note.trim(), forWhom.trim(), Modifier.weight(1f)) { writing = true }
                }
                if (family && !large) ShareToggle(share) { share = it }
            }
            if (family && large) ShareToggle(share) { share = it }
            Categories(categories, if (large) 2 else 3, if (low) 4.dp else 6.dp, if (tight) Modifier.heightIn(max = 180.dp) else Modifier.weight(1f, fill = false), !saving, ::submit)
        }
    }
    if (beside) {
        Row(typing, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            entry(Modifier.weight(1f))
            Box(Modifier.weight(1f)) { pad() }
        }
    } else {
        Column(if (tight) typing.verticalScroll(rememberScrollState()) else typing) {
            entry(if (tight) Modifier else Modifier.weight(1f, fill = false))
            Spacer(Modifier.height(if (low) 8.dp else 10.dp))
            pad()
        }
    }
}

@Composable
private fun NoteButton(note: String, forWhom: String, modifier: Modifier, open: () -> Unit) {
    val written = listOfNotNull(note.ifEmpty { null }, forWhom.ifEmpty { null }?.let { "for $it" }).joinToString(" · ")
    Box(
        modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Write a note", role = Role.Button, onClick = open).padding(horizontal = 11.dp),
        Alignment.CenterStart,
    ) { Text(written.ifEmpty { "Add a note" }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** The most used come first. [modifier] says how much room they may take; the rest scrolls. */
@Composable
private fun Categories(all: List<CategoryChoice>?, columns: Int, gap: Dp, modifier: Modifier, enabled: Boolean, choose: (CategoryChoice) -> Unit) {
    if (all == null) {
        Text("Loading categories…", Modifier.padding(vertical = 12.dp))
        return
    }
    val rows = all.chunked(columns)
    val scroll = rememberScrollState()
    val panel = Meter.colors.panel
    Column(
        // Part of the fifth row stays visible, as a sign that there is more.
        modifier.then(if (rows.size > 4) Modifier.heightIn(max = 240.dp) else Modifier)
            .drawWithContent {
                drawContent()
                val fade = 20.dp.toPx()
                if (scroll.canScrollForward) {
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, panel), size.height - fade, size.height), Offset(0f, size.height - fade))
                }
            }.verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        rows.forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { PlateButton(it.name, "Save", enabled, Modifier.weight(1f).fillMaxHeight()) { choose(it) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun DateButton(date: LocalDate, pick: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val today = remember { context.expenses.today() }
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Change the date", role = Role.Button) { open = true }.padding(end = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(dayLabel(date, today), fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.width(4.dp))
            Icon(DownIcon, null, Modifier.size(20.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            listOf(today, today.minusDays(1)).forEach { choice ->
                DropdownMenuItem({ Text(dayLabel(choice, today)) }, onClick = { open = false; pick(choice) })
            }
            DropdownMenuItem({ Text("Other date") }, onClick = { open = false; context.pickDate(date, today, pick) })
        }
    }
}

/** Off for every new expense, and shown only to someone in a family. */
@Composable
private fun ShareToggle(on: Boolean, set: (Boolean) -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = set),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Share", Modifier.semantics { contentDescription = "Share with family" }, fontWeight = FontWeight.SemiBold)
        Box(
            Modifier.size(50.dp, 30.dp).background(Meter.colors.box, RoundedCornerShape(6.dp)).padding(4.dp),
            if (on) Alignment.CenterEnd else Alignment.CenterStart,
        ) { Box(Modifier.size(20.dp, 22.dp).background(if (on) Meter.colors.accent else Meter.colors.idle, RoundedCornerShape(4.dp))) }
    }
}

/** The only part that needs the phone's keyboard, so it takes the place of the categories and keys while it is open. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoteFields(note: String, setNote: (String) -> Unit, forWhom: String, setForWhom: (String) -> Unit, done: () -> Unit) {
    val store = LocalContext.current.expenses
    val first = remember { FocusRequester() }
    // The categories already report that saved expenses could not be opened.
    val people = latest(Unit, {}) { store.observeForLabels() }.orEmpty().take(4)
    LaunchedEffect(Unit) { first.requestFocus() }
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            note, setNote, Modifier.fillMaxWidth().focusRequester(first), label = { Text("Note") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        OutlinedTextField(
            forWhom, { setForWhom(it.take(40)) }, Modifier.fillMaxWidth(), label = { Text("Who for") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { done() },
        )
        if (people.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                people.forEach { person ->
                    val chosen = person.equals(forWhom.trim(), ignoreCase = true)
                    FilterChip(chosen, onClick = { setForWhom(if (chosen) "" else person) }, label = { Text(person) })
                }
            }
        }
        PlateButton("Done", "Back to the amount", true, Modifier.fillMaxWidth(), onClick = done)
    }
}
