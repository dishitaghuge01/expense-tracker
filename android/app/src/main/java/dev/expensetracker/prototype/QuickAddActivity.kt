package dev.expensetracker.prototype

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.Inr
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The pop-up behind every shortcut: tile, widget, app icon or a gesture set in the phone's settings. */
class QuickAddActivity : ComponentActivity() {
    private var saved by mutableStateOf<Saved?>(null)
    private var attempt by mutableIntStateOf(0)
    private var openedOn: LocalDate? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        // The status bar always lies on the darkened app behind.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            MeterTheme {
                key(attempt) { QuickAddSheet(saved, onSaved = { saved = it }, openHome = ::openHome, close = ::finishAndRemoveTask) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        family?.watch()
    }

    private fun openHome() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finishAndRemoveTask()
    }

    /** A half-typed amount survives switching apps, but a finished entry or yesterday's form does not. */
    override fun onResume() {
        super.onResume()
        val today = expenses.today()
        if (saved != null || (openedOn != null && openedOn != today)) attempt++
        saved = null
        openedOn = today
    }
}

private data class Saved(val id: UUID, val summary: String)

@Composable
private fun QuickAddSheet(saved: Saved?, onSaved: (Saved) -> Unit, openHome: () -> Unit, close: () -> Unit) {
    val store = LocalContext.current.expenses
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val room = DpSize(maxWidth, maxHeight)
        val low = room.height < 720.dp
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.52f)).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClickLabel = "Close", onClick = close,
            ),
        )
        Surface(Modifier.fillMaxWidth().statusBarsPadding(), color = Meter.colors.panel) {
            Column {
                Box(Modifier.fillMaxWidth().height(6.dp).background(Meter.colors.accent))
                Column(
                    Modifier.navigationBarsPadding().displayCutoutPadding().imePadding()
                        .padding(start = 20.dp, end = 20.dp, top = if (low) 10.dp else 16.dp, bottom = if (low) 8.dp else 12.dp),
                ) {
                    if (saved != null) SavedMessage(saved, close) else QuickEntry(room, openHome) { new ->
                        val id = store.add(new.paise, new.category.id, new.note, new.date, new.forWhom, new.shared)
                        onSaved(Saved(id, "Saved ${Inr.formatPaise(new.paise)} · ${new.category.name}${if (new.shared) " · shared" else ""}"))
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedMessage(saved: Saved, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var undoing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    // Long enough to notice a wrong tap, then out of the way. Longer for someone who told the phone they need it.
    val shown = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(4_000, containsText = true, containsControls = true) ?: 4_000
    LaunchedEffect(undoing) {
        focus.clearFocus()
        if (!undoing) {
            delay(shown)
            close()
        }
    }
    Road(Modifier.clip(RoundedCornerShape(10.dp)))
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            problem ?: saved.summary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        LineButton("Undo", enabled = !undoing) {
            undoing = true
            scope.launch {
                try {
                    store.delete(saved.id, version = 1)
                    close()
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    problem = problemMessage(failure)
                    undoing = false
                }
            }
        }
    }
}
