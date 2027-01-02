package dev.expensetracker.prototype

import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.Inr
import kotlinx.coroutines.flow.map

/** The look the owner chose: a meter, a city and an auto. The pictures are in design/mockups. */
@Immutable
data class MeterColors(
    val ground: Color, val ink: Color, val ink2: Color, val panel: Color, val key: Color, val box: Color, val wheel: Color, val road: Color, val bad: Color,
    // The city.
    val building: Color, val building2: Color, val window: Color, val post: Color, val lamp: Color, val leaf: Color, val trunk: Color, val mark: Color,
) {
    /** The same in light and dark: yellow is the auto, you, and every main action. */
    val accent = Color(0xFFFFC61A)
    val onAccent = Color(0xFF14181A)
    val digit = Color.White
    val idle = Color(0xFF7B878C)
    val lit = Color(0xFFFFD23F)
    /** You first, then the others. They also differ in lightness, and a name is always next to them. */
    private val people = listOf(lit, Color(0xFFFFA182), Color(0xFF7FE3C4), Color(0xFFC4A6FF), Color.White)
    fun person(number: Int?) = people.getOrElse(number ?: -1) { idle }
}

private val Light = MeterColors(
    ground = Color(0xFFCFE0EA),
    ink = Color(0xFF14181A), ink2 = Color(0xFF43525A), panel = Color(0xFFF5F8FA), key = Color(0xFFE1EAEF),
    box = Color(0xFF14181A), wheel = Color(0xFF262C2F), road = Color(0xFF3B474D), bad = Color(0xFFA3281C),
    building = Color(0xFF48626F), building2 = Color(0xFF587482), window = Color(0xFF6B8694), post = Color(0xFF7F98A5),
    lamp = Color.White, leaf = Color(0xFF6E9C7E), trunk = Color(0xFF5D7468), mark = Color(0xFFF5F8FA),
)
private val Dark = MeterColors(
    ground = Color(0xFF101517),
    ink = Color(0xFFF2F5F6), ink2 = Color(0xFFA7B3B8), panel = Color(0xFF1A2124), key = Color(0xFF283135),
    box = Color.Black, wheel = Color(0xFF22292C), road = Color(0xFF2A3337), bad = Color(0xFFFF9C86),
    building = Color(0xFF2B383E), building2 = Color(0xFF222D32), window = Color(0xFF3E4D54), post = Color(0xFF3E4D54),
    lamp = Color(0xFFFFD869), leaf = Color(0xFF2B4A3A), trunk = Color(0xFF1F3329), mark = Color(0xFFB4BFC3),
)
private val LocalMeter = staticCompositionLocalOf { Light }

object Meter {
    val colors: MeterColors @Composable get() = LocalMeter.current
}

@OptIn(ExperimentalTextApi::class)
private fun anek(width: Float) = FontFamily(
    listOf(400, 500, 600, 700, 800).map {
        Font(R.font.anek_latin, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it), FontVariation.width(width)))
    },
)
internal val Anek = anek(100f)
/** For buttons, where long names have to fit. */
private val AnekSnug = anek(88f)
private val AnekNarrow = anek(75f)
internal val AmountStyle = TextStyle(fontFamily = AnekSnug, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp)

@Composable
fun MeterTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val meter = if (dark) Dark else Light
    val scheme = if (dark) darkColorScheme() else lightColorScheme()
    val plain = Typography()
    fun TextStyle.anek() = copy(fontFamily = Anek)
    CompositionLocalProvider(LocalMeter provides meter) {
        MaterialTheme(
            colorScheme = scheme.copy(
                primary = meter.ink, onPrimary = meter.panel, secondaryContainer = meter.accent, onSecondaryContainer = meter.onAccent,
                surface = meter.panel, onSurface = meter.ink, onSurfaceVariant = meter.ink2, surfaceContainer = meter.key,
                // Dialogs, text boxes and menus.
                surfaceContainerLow = meter.panel, surfaceContainerHigh = meter.panel, surfaceContainerHighest = meter.key,
                background = meter.panel, onBackground = meter.ink, surfaceTint = Color.Transparent,
                outline = meter.ink2, outlineVariant = meter.ink2.copy(alpha = 0.35f), error = meter.bad,
            ),
            typography = Typography(
                headlineLarge = plain.headlineLarge.anek(), headlineMedium = plain.headlineMedium.anek(), headlineSmall = plain.headlineSmall.anek(),
                titleLarge = plain.titleLarge.anek(), titleMedium = plain.titleMedium.anek(), titleSmall = plain.titleSmall.anek(), bodyLarge = plain.bodyLarge.anek(),
                bodyMedium = plain.bodyMedium.anek(), bodySmall = plain.bodySmall.anek(), labelLarge = plain.labelLarge.anek().copy(fontWeight = FontWeight.SemiBold),
                labelMedium = plain.labelMedium.anek(), labelSmall = plain.labelSmall.anek(),
            ),
            // Text outside a Surface would be black in dark mode too.
            content = { CompositionLocalProvider(LocalContentColor provides meter.ink, content = content) },
        )
    }
}

/**
 * An amount on the meter's wheels. Digits that were not typed are dim.
 * [said] replaces the amount for a screen reader. Without it every change is read out, as typing needs.
 */
@Composable
fun MeterBox(amount: String, modifier: Modifier = Modifier, low: Boolean = false, negative: Boolean = false, said: String? = null) {
    val reading = AmountInput.reading(amount)
    val typed = said == null
    val words = said ?: "Amount, ${AmountInput.paise(amount)?.let(Inr::formatPaise) ?: "nothing yet"}"
    val tall = if (low) 52.dp else 64.dp
    val small = if (low) 38.dp else 44.dp
    // Ten digits still fit: the wheels get narrower and the digits smaller.
    val size = minOf(tall * 0.9f, 300.dp / reading.rupees.length)
    Row(
        modifier.fillMaxWidth().background(Meter.colors.box, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp)
            .clearAndSetSemantics { contentDescription = words; if (typed) liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom,
    ) {
        Box(Modifier.width(if (negative) 44.dp else 26.dp).height(tall), Alignment.CenterStart) { Digits(if (negative) "−₹" else "₹", 34.dp, Meter.colors.digit, Anek) }
        val untyped = reading.rupees.length - reading.typedRupees
        reading.rupees.forEachIndexed { at, digit ->
            Wheel(digit, tall, size, if (at < untyped) Meter.colors.idle else Meter.colors.digit, 1f)
        }
        reading.paise.forEachIndexed { at, digit ->
            val accent = Meter.colors.accent
            Wheel(digit, small, small * 0.77f, if (at < reading.typedPaise) accent else accent.copy(alpha = 0.6f), 0.62f)
        }
    }
}

@Composable
private fun RowScope.Wheel(digit: Char, height: Dp, size: Dp, color: Color, weight: Float) {
    val wheel = Meter.colors.wheel
    AnimatedContent(
        digit, Modifier.weight(weight).height(height).clip(RoundedCornerShape(4.dp)).background(wheel).drawWithContent {
            drawContent()
            // The seam between the two halves of a wheel.
            drawRect(Color.Black.copy(alpha = 0.35f), Offset(0f, this.size.height / 2 - 1.dp.toPx() / 2), Size(this.size.width, 1.dp.toPx()))
        },
        transitionSpec = { slideInVertically(tween(140)) { it } togetherWith slideOutVertically(tween(140)) { -it } },
        contentAlignment = Alignment.Center, label = "wheel",
    ) { shown -> Box(Modifier.fillMaxWidth().fillMaxHeight(), Alignment.Center) { Digits(shown.toString(), size, color, AnekNarrow) } }
}

/** Sized in dp, not sp: the meter is a picture of an amount that is also read out, and its wheels cannot grow. */
@Composable
private fun Digits(text: String, size: Dp, color: Color, family: FontFamily) {
    val font = with(LocalDensity.current) { size.toSp() }
    Text(
        text, Modifier.offset(y = size * 0.04f), color, maxLines = 1, softWrap = false, overflow = TextOverflow.Visible,
        style = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = font, lineHeight = font),
    )
}

/** Yellow with the black line of an auto's number plate. */
@Composable
fun PlateButton(text: String, action: String, enabled: Boolean, modifier: Modifier = Modifier, height: Dp = 48.dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    val ink = Meter.colors.onAccent
    Box(
        modifier.heightIn(min = height).clip(shape).background(Meter.colors.accent)
            .clickable(enabled, onClickLabel = action, role = Role.Button, onClick = onClick)
            .padding(1.5.dp).border(1.5.dp, ink, RoundedCornerShape(4.5.dp)).padding(horizontal = 6.dp, vertical = 5.dp),
        Alignment.Center,
    ) {
        Text(
            text, color = ink, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = AnekSnug, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 18.sp, hyphens = Hyphens.Auto),
        )
    }
}

/** The one main action of a page, with the black edge of the meter's flag under it. */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val ink = Meter.colors.onAccent
    Box(
        modifier.fillMaxWidth().heightIn(min = 58.dp).clip(RoundedCornerShape(8.dp)).background(ink).padding(bottom = 5.dp)
            .clip(RoundedCornerShape(8.dp)).background(Meter.colors.accent).clickable(enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 53.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Alignment.Center,
    ) { Text(text, color = ink, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center) }
}

/** The picture of a switch. The row around it is what is tapped. */
@Composable
fun SwitchBox(on: Boolean) = Box(
    Modifier.size(50.dp, 30.dp).background(Meter.colors.box, RoundedCornerShape(6.dp)).padding(4.dp),
    if (on) Alignment.CenterEnd else Alignment.CenterStart,
) { Box(Modifier.size(20.dp, 22.dp).background(if (on) Meter.colors.accent else Meter.colors.idle, RoundedCornerShape(4.dp))) }

/** One of the two views of the home screen, next to the month. */
@Composable
fun Tabs(names: List<String>, chosen: Int, modifier: Modifier = Modifier, choose: (Int) -> Unit) = Row(
    modifier.clip(RoundedCornerShape(8.dp)).background(Meter.colors.box).padding(3.dp).selectableGroup(),
) {
    names.forEachIndexed { at, name ->
        val on = at == chosen
        Box(
            Modifier.heightIn(min = 38.dp).clip(RoundedCornerShape(6.dp)).background(if (on) Meter.colors.accent else Color.Transparent)
                .selectable(on, role = Role.Tab) { choose(at) }.padding(horizontal = 12.dp, vertical = 6.dp),
            Alignment.Center,
        ) {
            Text(
                name, color = if (on) Meter.colors.onAccent else Meter.colors.digit, maxLines = 1, softWrap = false,
                style = TextStyle(fontFamily = AnekSnug, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp),
            )
        }
    }
}

/** A window of the city in someone's colour. Their name is always written next to it. */
@Composable
fun Pane(person: Int?) = Box(
    Modifier.size(20.dp, 26.dp).background(Meter.colors.building, RoundedCornerShape(5.dp)).padding(3.dp)
        .background(Meter.colors.person(person), RoundedCornerShape(2.dp)),
)

/** A family's invite code on the wheels of the meter, four letters each. */
@Composable
fun CodeBox(code: String, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().background(Meter.colors.box, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp)
        .clearAndSetSemantics { contentDescription = "Code: " + code.filter { it != '-' }.toList().joinToString(" ") },
    horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    val seam = Color.Black.copy(alpha = 0.35f)
    code.split('-').forEach { part ->
        Box(
            Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(4.dp)).background(Meter.colors.wheel).drawWithContent {
                drawContent()
                drawRect(seam, Offset(0f, size.height / 2), Size(size.width, 1.dp.toPx()))
            },
            Alignment.Center,
        ) { Digits(part, 32.dp, Meter.colors.digit, AnekNarrow) }
    }
}

/** One of a few things to choose from. The chosen one looks like a number plate. */
@Composable
fun PickPlate(text: String, on: Boolean, enabled: Boolean = true, role: Role = Role.RadioButton, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp)).background(if (on) Meter.colors.accent else Meter.colors.key)
        .selectable(on, enabled, role, onClick = onClick).padding(1.5.dp)
        .border(1.5.dp, if (on) Meter.colors.onAccent else Color.Transparent, RoundedCornerShape(4.5.dp)).padding(horizontal = 12.dp, vertical = 5.dp),
    Alignment.Center,
) {
    Text(
        text, color = if (on) Meter.colors.onAccent else Meter.colors.ink, textAlign = TextAlign.Center,
        style = TextStyle(fontFamily = AnekSnug, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp),
    )
}

/** Too large for two things next to each other. */
@Composable
fun largeText() = LocalDensity.current.fontScale > 1.3f

/** A text box with its name above it. A [secret] is shown as dots. */
@Composable
fun Field(
    name: String, value: String, modifier: Modifier = Modifier, hint: String = "", keys: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default, secret: Boolean = false, set: (String) -> Unit,
) = Column(modifier.padding(vertical = 8.dp)) {
    Text(name, Modifier.clearAndSetSemantics {}, color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
    TextField(
        value, set, Modifier.fillMaxWidth().semantics { contentDescription = name },
        textStyle = TextStyle(fontFamily = Anek, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
        placeholder = { if (hint.isNotEmpty()) Text(hint) }, singleLine = true, shape = RoundedCornerShape(6.dp), keyboardOptions = keys, keyboardActions = actions,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Meter.colors.key, unfocusedContainerColor = Meter.colors.key,
            focusedIndicatorColor = Meter.colors.ink, unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

/** A black line and a heading: the next part of a page. */
@Composable
fun Part(title: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
    HorizontalDivider(thickness = 2.dp, color = Meter.colors.ink)
    Text(title, Modifier.padding(top = 14.dp).semantics { heading() }, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold)
    content()
}

/** One line of any list: a name, what is worth knowing about it, and an amount. */
@Composable
fun AmountRow(title: String, detail: String?, paise: Long, modifier: Modifier = Modifier, mark: (@Composable () -> Unit)? = null) = Row(
    modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    mark?.invoke()
    Column(Modifier.weight(1f)) {
        Text(title)
        detail?.let { Text(it, color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium) }
    }
    Text(Inr.formatPaise(paise), style = AmountStyle)
}

/** A quiet button with an outline, for everything that is not the main action. */
@Composable
fun LineButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier.heightIn(min = 48.dp).clip(shape).border(2.dp, Meter.colors.ink, shape)
            .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp),
        Alignment.Center,
    ) { Text(text, color = Meter.colors.ink, fontWeight = FontWeight.Bold) }
}

/** Digits, a point and delete. Part of the box, so the categories never move or get covered. */
@Composable
fun NumberPad(height: Dp, press: (Char) -> Unit, delete: () -> Unit, clear: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("123", "456", "789", ".0<").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { key ->
                    if (key == DELETE) {
                        PadKey(height, "Delete", delete, clear) { Icon(BackspaceIcon, null, Modifier.size(28.dp, 24.dp), Meter.colors.ink) }
                    } else {
                        PadKey(height, if (key == '.') "Point" else key.toString(), { press(key) }) { Digits(key.toString(), 26.dp, Meter.colors.ink, AnekSnug) }
                    }
                }
            }
        }
    }
}

private const val DELETE = '<'

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.PadKey(height: Dp, name: String, onClick: () -> Unit, onHold: (() -> Unit)? = null, face: @Composable () -> Unit) {
    val view = LocalView.current
    Box(
        Modifier.weight(1f).height(height).clip(RoundedCornerShape(6.dp)).background(Meter.colors.key)
            .combinedClickable(role = Role.Button, onLongClickLabel = onHold?.let { "Clear" }, onLongClick = onHold) {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
            .semantics { contentDescription = name },
        Alignment.Center,
    ) { Box(Modifier.clearAndSetSemantics {}) { face() } }
}

/** The auto drives in along the road: something was saved. Still if the phone's animations are off. */
@Composable
fun Road(modifier: Modifier = Modifier) {
    val drive = remember { Animatable(0f) }
    LaunchedEffect(Unit) { drive.animateTo(1f, tween(700)) }
    BoxWithConstraints(modifier.fillMaxWidth().height(46.dp).background(Meter.colors.road)) {
        val far = maxWidth - 72.dp
        Image(AutoPicture, null, Modifier.align(Alignment.CenterStart).offset { IntOffset((far * drive.value).roundToPx(), 0) }.size(52.dp, 38.dp))
    }
}

private fun outline(width: Int, height: Int, stroke: Float, path: String) =
    ImageVector.Builder(defaultWidth = width.dp, defaultHeight = height.dp, viewportWidth = width.toFloat(), viewportHeight = height.toFloat())
        .addPath(
            addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = stroke, strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()

val DownIcon = outline(20, 20, 2.2f, "M5 8l5 5l5 -5")
val BackIcon = outline(24, 24, 2.2f, "M19 12H5M12 19L5 12L12 5")
val CloseIcon = outline(24, 24, 2.2f, "M6 6L18 18M18 6L6 18")
val ReloadIcon = outline(20, 20, 2f, "M16.5 10a6.5 6.5 0 1 1 -2 -4.7M15 2v4h-4")
val MoreIcon = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    .addPath(addPathNodes("M10 5a2 2 0 1 0 4 0a2 2 0 1 0 -4 0ZM10 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0ZM10 19a2 2 0 1 0 4 0a2 2 0 1 0 -4 0Z"), fill = SolidColor(Color.Black))
    .build()
private val BackspaceIcon = outline(28, 24, 2f, "M9 4h15v16H9L3 12ZM13 9l6 6m0 -6l-6 6")

internal val AutoPicture = auto(0)
private val WithOne = auto(1)
private val WithTwo = auto(2)
/** The family rides along, as far as there is room. */
internal fun familyAuto(others: Int) = if (others <= 0) AutoPicture else if (others == 1) WithOne else WithTwo

/** Drawn the same in light and dark. */
private fun auto(riders: Int) = ImageVector.Builder(defaultWidth = 62.dp, defaultHeight = 46.dp, viewportWidth = 62f, viewportHeight = 46f).apply {
    fun part(color: Long, path: String) = addPath(addPathNodes(path), fill = SolidColor(Color(color)))
    fun wheel(x: Int) {
        part(0xFF14181A, "M${x - 7} 39a7 7 0 1 0 14 0a7 7 0 1 0 -14 0Z")
        part(0xFFC9D3D7, "M${x - 2.8f} 39a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0Z")
    }
    part(0xFFFFC61A, "M6 24V11C6 5 9 3 15 3h20c5 0 8 2 11 8l6 13Z")
    part(0xFF14181A, "M12 24V12c0 -2 1 -3 3 -3h11v15Z")
    if (riders > 0) part(0xFFFFA182, "M13.7 15a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0ZM12 24c0 -7 9 -7 9 0Z")
    if (riders > 1) part(0xFF7FE3C4, "M20.2 15a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0ZM19 24c0 -7 8 -7 8 0Z")
    part(0xFFDCE9F0, "M30 9h5c3 0 5 1 7 5l4 8H30Z")
    part(0xFF1F6B45, "M3 24h52l4 9c1 3 0 5 -3 5H7c-3 0 -5 -2 -5 -5Z")
    part(0xFFFFF3C4, "M56 27l3 4h-4Z")
    wheel(15)
    wheel(49)
}.build()
