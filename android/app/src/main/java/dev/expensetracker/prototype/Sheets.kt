package dev.expensetracker.prototype

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.expensetracker.model.AmountInput
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** A pop-up from the bottom of the screen. While [busy] it stays open, so nothing stops halfway. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
class SheetControl internal constructor(private val scope: CoroutineScope, internal val close: () -> Unit) {
    internal lateinit var state: SheetState
    var busy by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    private var leaving = false

    /** Slides away first, then [then] runs. */
    fun leave(then: () -> Unit = {}) {
        if (leaving) return
        leaving = true
        busy = false
        scope.launch { state.hide() }.invokeOnCompletion { close(); then() }
    }

    /** Runs one [action] at a time and reports what went wrong above the buttons. */
    fun act(explain: (Exception) -> String = ::problemMessage, action: suspend () -> Unit) {
        if (busy || leaving) return
        busy = true
        problem = null
        scope.launch {
            try {
                action()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                problem = explain(failure)
            } finally {
                busy = false
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberSheet(close: () -> Unit): SheetControl {
    val scope = rememberCoroutineScope()
    val latestClose by rememberUpdatedState(close)
    val sheet = remember { SheetControl(scope) { latestClose() } }
    sheet.state = rememberModalBottomSheetState(skipPartiallyExpanded = true) { it != SheetValue.Hidden || !sheet.busy }
    return sheet
}

/** With [ask] it takes a second tap, because there is no undo. */
class SheetButton(val text: String, val ask: String? = null, val onClick: () -> Unit)

/**
 * Title, [content] and up to two buttons, which stay in sight while the content scrolls.
 * A [draft] holds something typed, so a swipe does not throw it away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(
    sheet: SheetControl, title: String?, main: SheetButton, other: SheetButton? = null, draft: Boolean = false, content: @Composable ColumnScope.() -> Unit,
) {
    var asking by remember { mutableStateOf(false) }
    ModalBottomSheet(
        sheet.close, sheetState = sheet.state, shape = RectangleShape, containerColor = Meter.colors.panel, contentColor = Meter.colors.ink,
        dragHandle = null, scrimColor = Color.Black.copy(alpha = 0.52f), sheetGesturesEnabled = !draft,
    ) {
        Box(Modifier.fillMaxWidth().height(6.dp).background(Meter.colors.accent))
        // On a short screen the keyboard would leave no room between the title and the buttons, so there everything scrolls.
        val tall = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } >= 600.dp
        val buttons = @Composable {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 16.dp)) {
                sheet.problem?.let {
                    Text(
                        it, Modifier.padding(bottom = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        color = Meter.colors.bad, fontWeight = FontWeight.SemiBold,
                    )
                }
                val question = other?.ask
                if (asking && other != null && question != null) {
                    Text(question, Modifier.padding(bottom = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
                    ButtonPair(SheetButton("Keep it") { asking = false }, other) { asking = false }
                } else {
                    ButtonPair(other, main, !sheet.busy) { if (other?.ask != null) asking = true else other?.onClick?.invoke() }
                }
            }
        }
        Column(if (tall) Modifier else Modifier.verticalScroll(rememberScrollState())) {
            if (title != null) {
                Row(Modifier.padding(start = 20.dp, end = 7.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).semantics { heading() }, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { if (!sheet.busy) sheet.leave() }) { Icon(CloseIcon, "Close", Modifier.size(24.dp)) }
                }
            }
            val scroll = rememberScrollState()
            // The box being typed in sits at the very end then.
            val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            Column(
                (if (tall) Modifier.weight(1f, fill = false).then(if (typing) Modifier else Modifier.moreBelow(scroll)).verticalScroll(scroll) else Modifier)
                    .padding(start = 20.dp, end = 20.dp, top = if (title == null) 16.dp else 4.dp, bottom = 8.dp),
                content = content,
            )
            buttons()
        }
    }
}

/** The quiet button, then the main one. With large text one above the other. */
@Composable
private fun ButtonPair(quiet: SheetButton?, main: SheetButton, enabled: Boolean = true, onQuiet: () -> Unit) {
    if (quiet != null && largeText()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MainButton(main.text, enabled = enabled, onClick = main.onClick)
            LineButton(quiet.text, Modifier.fillMaxWidth(), enabled, onQuiet)
        }
    } else {
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (quiet != null) LineButton(quiet.text, Modifier.weight(1f).fillMaxHeight(), enabled, onQuiet)
            MainButton(main.text, Modifier.weight(1f), enabled, main.onClick)
        }
    }
}

/** Fades out the end of what scrolls, as a sign that there is more. */
@Composable
fun Modifier.moreBelow(scroll: ScrollState): Modifier {
    val panel = Meter.colors.panel
    return drawWithContent {
        drawContent()
        val fade = 20.dp.toPx()
        if (scroll.canScrollForward) {
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, panel), size.height - fade, size.height), Offset(0f, size.height - fade))
        }
    }
}

/** Says something and waits for OK. */
@Composable
fun MessageSheet(text: String, close: () -> Unit) {
    val sheet = rememberSheet(close)
    Sheet(sheet, null, SheetButton("OK") { sheet.leave() }) { Text(text, Modifier.padding(bottom = 4.dp)) }
}

/** An amount that is already there, on the meter. A tap opens the keys under it. */
@Composable
fun AmountEditor(amount: String, open: Boolean, setOpen: (Boolean) -> Unit, set: (String) -> Unit) {
    val focus = LocalFocusManager.current
    // Until the first key, typing replaces the whole amount instead of adding to it.
    var untouched by rememberSaveable(open) { mutableStateOf(amount.isNotEmpty()) }
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = if (open) "Hide the keys" else "Change the amount", role = Role.Button) {
            focus.clearFocus()
            setOpen(!open)
        },
    ) { MeterBox(amount) }
    Text(
        when {
            !open -> "Tap the amount to change it."
            untouched -> "Type a new amount."
            else -> ""
        },
        Modifier.padding(top = 4.dp, bottom = 8.dp), color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
    )
    if (open) {
        val press = { key: Char -> set(AmountInput.press(if (untouched) "" else amount, key)); untouched = false }
        val delete = { set(amount.dropLast(1)); untouched = false }
        Box(Modifier.padding(bottom = 12.dp).numberKeys(press, delete)) {
            NumberPad(47.dp, press, delete, clear = { set(""); untouched = false })
        }
    }
}

/** Keys of a real keyboard work too. */
@Composable
fun Modifier.numberKeys(press: (Char) -> Unit, delete: () -> Unit): Modifier {
    val here = remember { FocusRequester() }
    LaunchedEffect(Unit) { here.requestFocus() }
    return focusRequester(here).onKeyEvent { event ->
        val typed = event.utf16CodePoint.toChar()
        when {
            event.type != KeyEventType.KeyDown -> false
            event.key == Key.Backspace -> { delete(); true }
            typed in '0'..'9' || typed == '.' -> { press(typed); true }
            else -> false
        }
    }.focusable()
}
