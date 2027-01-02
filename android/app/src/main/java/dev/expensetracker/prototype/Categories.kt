package dev.expensetracker.prototype

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.expensetracker.prototype.data.ledger.Category
import kotlin.coroutines.cancellation.CancellationException

private fun categoryProblem(failure: Exception): String = when (failure.message) {
    "CATEGORY_NAME_MISSING" -> "Enter a name first."
    "CATEGORY_NAME_TOO_LONG" -> "Keep the name to 30 characters."
    "CATEGORY_NAME_USED" -> "You already have a category with this name."
    "CATEGORY_NAME_HIDDEN" -> "A hidden category has this name. Bring that one back, or rename it first."
    "CATEGORY_REPEATS" -> "A repeating expense uses this category. Move it to another category first."
    "LAST_CATEGORY" -> "Keep at least one category."
    "SENSITIVE_LABEL" -> "Leave account numbers, phone numbers and UPI IDs out of the name."
    "INVALID_LABEL" -> "Keep the name to one line of ordinary text."
    else -> problemMessage(failure)
}

@Composable
fun CategoryList() {
    val store = LocalContext.current.expenses
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var open by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Category?>(null) }
    LaunchedEffect(Unit) {
        try {
            store.observeCategories().collect { categories = it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // The home page already reports that saved expenses could not be opened.
        }
    }
    val (hidden, shown) = categories.partition { it.hidden }
    Fold("Categories", "${shown.size}", open) { open = !open }
    if (open) {
        Column(Modifier.padding(bottom = 12.dp)) {
            Text("Tap a category to rename or hide it.", color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
            shown.forEach { CategoryLine(it) { editing = it } }
            if (hidden.isNotEmpty()) {
                Text("Hidden", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                hidden.forEach { CategoryLine(it) { editing = it } }
            }
            LineButton("Add a category") { adding = true }
        }
    }
    if (adding) CategoryDialog(null) { adding = false }
    editing?.let { CategoryDialog(it) { editing = null } }
}

@Composable
private fun CategoryLine(category: Category, edit: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = "Edit", onClick = edit).padding(vertical = 14.dp),
) { Text(category.name) }

@Composable
private fun CategoryDialog(category: Category?, close: () -> Unit) {
    val store = LocalContext.current.expenses
    val sheet = rememberSheet(close)
    var name by rememberSaveable { mutableStateOf(category?.name.orEmpty()) }
    fun act(action: suspend () -> Unit) = sheet.act(::categoryProblem) { action(); sheet.leave() }
    Sheet(
        sheet, if (category == null) "New category" else "Edit category",
        SheetButton("Save") { act { if (category == null) store.addCategory(name) else store.renameCategory(category.id, name) } },
        category?.let {
            SheetButton(if (it.hidden) "Bring back" else "Hide") { act { if (it.hidden) store.bringBackCategory(it.id) else store.hideCategory(it.id) } }
        },
        draft = true,
    ) {
        val here = remember { FocusRequester() }
        // There is nothing else to do here. When editing, the other button may be what is wanted.
        LaunchedEffect(Unit) { if (category == null) here.requestFocus() }
        Field("Name", name, Modifier.focusRequester(here), keys = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)) { name = it; sheet.problem = null }
        Text(
            when {
                category == null -> "You can use it as soon as you save it."
                category.hidden -> "Hidden. Past expenses keep it. Bringing it back also brings back its monthly limit."
                else -> "A new name also shows on past expenses. Hiding stops offering the category and stops its " +
                    "monthly limit. Past expenses keep it."
            },
            color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
        )
    }
}
