package dev.expensetracker.prototype

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.CityDay
import dev.expensetracker.model.MonthCity
import java.time.LocalDate

private val EDGE = 12.dp
private val GROUND = 158.dp
private val ROAD = 46.dp
private val MARKED = listOf(1, 8, 15, 22, 29)

/**
 * The month as a street: one building a day, one lit window an expense in the colour of who paid, and the auto at [today].
 * [others] is how many more people are in the family, for the auto.
 * Windows are too small to tap, so a tap [pick]s the day. The list below offers the same without the picture.
 */
@Composable
fun City(days: List<CityDay>, today: LocalDate, modifier: Modifier = Modifier, others: Int = 0, pick: (LocalDate) -> Unit) {
    val colors = Meter.colors
    val measurer = rememberTextMeasurer()
    val now by rememberUpdatedState(days)
    val choose by rememberUpdatedState(pick)
    BoxWithConstraints(
        modifier.fillMaxWidth().height(GROUND + ROAD)
            .clearAndSetSemantics { contentDescription = "Day by day. ${MonthCity.describe(days)}"; role = Role.Image }
            .pointerInput(Unit) {
                detectTapGestures { at ->
                    val step = (size.width - 2 * EDGE.toPx()) / now.size
                    now.getOrNull(((at.x - EDGE.toPx()) / step).toInt().coerceIn(now.indices))?.let { choose(it.date) }
                }
            },
    ) {
        val step = (maxWidth - EDGE * 2) / days.size
        fun middle(day: Int) = EDGE + step * (day - 0.5f)
        val at = days.firstOrNull { it.date == today }?.let { (middle(it.date.dayOfMonth) - 26.dp).coerceIn(4.dp, maxWidth - 56.dp) }
        Canvas(Modifier.fillMaxSize()) {
            days.forEachIndexed { index, day ->
                val left = (EDGE + step * index).toPx()
                if (day.expenses > 0) building(day, left, step.toPx(), colors) else between(day.open, left + step.toPx() / 2, colors)
            }
            drawRect(colors.road, Offset(0f, GROUND.toPx()), Size(size.width, ROAD.toPx()))
            val style = TextStyle(colors.mark, 14.dp.toSp(), FontWeight.SemiBold, fontFamily = Anek)
            MARKED.filter { it <= days.size && (at == null || (middle(it) - at - 26.dp).value !in -36f..36f) }.forEach { day ->
                val text = measurer.measure(day.toString(), style)
                drawText(text, topLeft = Offset(middle(day).toPx() - text.size.width / 2f, (GROUND + 18.dp).toPx() - text.size.height / 2f))
            }
        }
        if (at != null) Image(familyAuto(others), null, Modifier.offset(at, GROUND + 3.dp).size(52.dp, 38.6.dp))
    }
}

private fun DrawScope.building(day: CityDay, left: Float, step: Float, colors: MeterColors) {
    val ground = GROUND.toPx()
    val top = ground - MonthCity.height(day).dp.toPx()
    // Two windows a row, in the proportions of the picture the owner approved.
    val part = step / 11.9f
    drawRect(if (day.date.dayOfMonth % 2 == 1) colors.building else colors.building2, Offset(left + 0.6f * part, top), Size(step - 1.2f * part, ground - top))
    val row = MonthCity.WINDOW_ROW.dp.toPx()
    var window = 0
    while (true) {
        val y = top + 4.dp.toPx() + window / 2 * row
        if (y >= ground - 7.dp.toPx()) return
        drawRect(
            day.people.getOrNull(window)?.let(colors::person) ?: colors.window,
            Offset(left + (if (window % 2 == 0) 2.2f else 6.5f) * part, y), Size(3.3f * part, 4.8.dp.toPx()),
        )
        window++
    }
}

/** Nothing spent: a tree. Still to come: a street lamp. */
private fun DrawScope.between(open: Boolean, middle: Float, colors: MeterColors) {
    val ground = GROUND.toPx()
    if (open) {
        val top = ground - 26.dp.toPx()
        val line = 1.8.dp.toPx()
        drawLine(colors.post, Offset(middle, ground), Offset(middle, top), line)
        drawLine(colors.post, Offset(middle - line / 2, top), Offset(middle + 5.dp.toPx(), top), line)
        drawCircle(colors.lamp, 2.6.dp.toPx(), Offset(middle + 5.dp.toPx(), ground - 24.dp.toPx()))
    } else {
        drawRect(colors.trunk, Offset(middle - 1.dp.toPx(), ground - 12.dp.toPx()), Size(2.dp.toPx(), 12.dp.toPx()))
        drawCircle(colors.leaf, 5.5.dp.toPx(), Offset(middle, ground - 17.dp.toPx()))
    }
}
