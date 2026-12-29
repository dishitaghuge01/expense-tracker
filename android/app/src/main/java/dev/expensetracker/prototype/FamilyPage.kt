package dev.expensetracker.prototype

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.Inr
import dev.expensetracker.model.ReportingDates
import dev.expensetracker.prototype.data.ledger.ExpenseEntry
import dev.expensetracker.prototype.data.ledger.Family
import dev.expensetracker.prototype.data.ledger.FamilyEntry
import dev.expensetracker.prototype.data.ledger.FamilyMember
import dev.expensetracker.prototype.data.ledger.FamilyView
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val moment = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH).withZone(ReportingDates.zone)

/** One request at a time from this page, and what came of it. */
private class Requests(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)

    fun start(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try {
                work()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                problem = familyProblem(failure)
            } finally {
                busy = false
            }
        }
    }
}

/** Plain on purpose: the design step comes later. */
@Composable
fun FamilyPage(syncing: FamilySyncing, back: () -> Unit) {
    val today = LocalContext.current.expenses.today()
    val scope = rememberCoroutineScope()
    val requests = remember { Requests(scope) }
    var opening by remember { mutableStateOf<String?>(null) }
    var shown by rememberSaveable { mutableStateOf(YearMonth.from(today).toString()) }
    val month = YearMonth.parse(shown)
    // Null until it is known. Signed out is not the same as being in no family.
    val signedIn: Boolean? = latest(Unit, { opening = it }) { syncing.account.observePerson().map { it != null } }
    val belongs: Boolean? = latest(Unit, { opening = it }) { syncing.observeActive() }
    val view: FamilyView? = latest(month, { opening = it }) { syncing.family.observe(month) }
    var open by remember { mutableStateOf<FamilyEntry?>(null) }
    var removing by remember { mutableStateOf<FamilyMember?>(null) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { syncing.appOpened() }

    ListPage(view?.takeIf { belongs == true }?.name ?: "Family", back) {
        item(key = "state") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                syncing.news?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    TextButton(onClick = syncing::dismissNews) { Text("OK") }
                }
                (requests.problem ?: opening ?: syncing.problem)?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (syncing.running) "Updating…" else syncing.lastSynced?.let { "Updated ${updated(it)}" } ?: "Not updated yet",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = syncing::refresh, enabled = !syncing.running) { Text("Refresh") }
                }
            }
        }
        if (signedIn == false) {
            item(key = "signed-out") { Text("You're signed out. Sign in with Google on the home screen to see your family.") }
        }
        if (signedIn == true && belongs == false) {
            item(key = "start") { StartFamily(syncing, requests) }
        }
        if (belongs == true && view != null) {
            item(key = "month") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { shown = month.minusMonths(1).toString() }) { Text("Earlier") }
                    TextButton(enabled = month < YearMonth.from(today), onClick = { shown = month.plusMonths(1).toString() }) { Text("Later") }
                }
                Text(monthFormat.format(month), style = MaterialTheme.typography.titleMedium)
                Text(Inr.formatPaise(view.netPaise), style = MaterialTheme.typography.headlineLarge)
                Text("Everything the family shared this month.", style = MaterialTheme.typography.bodySmall)
                if (view.waiting > 0) Text("${view.waiting} of your changes ${if (view.waiting == 1) "is" else "are"} waiting to be sent.")
                view.refused.forEach {
                    val what = it.amountPaise?.let { paise -> listOfNotNull(Inr.formatPaise(paise), it.note).joinToString(" · ") } ?: "A change"
                    Text("$what was not shared: ${refusalReason(it.code)}", color = MaterialTheme.colorScheme.error)
                }
            }
            section("Shared expenses")
            if (view.entries.isEmpty()) item(key = "none") { Text("Nothing shared for this month yet.") }
            items(view.entries, key = { it.id.toString() }) { FamilyEntryRow(it, today) { open = it } }
            section("Members")
            items(view.members, key = { "member-${it.id}" }) { member ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (member.me) "${member.name} (you)" else member.name)
                        if (member.owner) Text("Started this family", style = MaterialTheme.typography.bodySmall)
                    }
                    if (view.owner && !member.me) TextButton(onClick = { removing = member }) { Text("Remove") }
                }
            }
            if (view.owner) item(key = "invite") { Invite(syncing, requests, view.members.map { it.id.toString() }) }
            item(key = "leave") {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TextButton(onClick = { leaving = true }) { Text("Leave this family") }
            }
        }
    }

    open?.let { entry ->
        FamilyEntryDialog(entry, today, close = { open = null }) {
            open = null
            requests.start { syncing.family.takeBack(entry) }
        }
    }
    removing?.let { member ->
        Confirm(
            "Remove ${member.name}?", "${member.name}'s shared expenses leave the family's list, and the totals change.", "Remove",
            close = { removing = null },
        ) { requests.start { syncing.act { remove(member) } } }
    }
    if (leaving) {
        Confirm(
            "Leave this family?",
            if (view?.members?.size == 1) {
                "You're the only one left, so this deletes the family. Your own list on this phone stays as it is."
            } else {
                "Your shared expenses are taken back, and the family's totals change. Your own list on this phone stays as it is."
            },
            "Leave", close = { leaving = false },
        ) {
            requests.start {
                syncing.act { leave() }
                // This was the person's own choice, so it is not news.
                syncing.dismissNews()
            }
        }
    }
}

private fun updated(at: Instant) = moment.format(at)

@Composable
private fun StartFamily(syncing: FamilySyncing, requests: Requests) {
    var myName by rememberSaveable { mutableStateOf("") }
    var familyName by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try {
            syncing.family.myName()?.let { if (myName.isEmpty()) myName = it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // Only saves typing. The page already says when there is no connection.
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("You're not in a family yet. Start one, or join with a code from someone who did.")
        Text(
            "The family sees your name and only the expenses you share: amount, date, category, note and who it was for.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            value = myName, onValueChange = { myName = it.take(Family.MAX_NAME) }, modifier = Modifier.fillMaxWidth(),
            singleLine = true, label = { Text("Your name in the family") },
        )
        HorizontalDivider()
        OutlinedTextField(
            value = familyName, onValueChange = { familyName = it.take(Family.MAX_FAMILY_NAME) }, modifier = Modifier.fillMaxWidth(),
            singleLine = true, label = { Text("Family name") },
        )
        Button(
            onClick = { requests.start { syncing.act { create(myName, familyName) } } },
            enabled = !requests.busy && myName.isNotBlank() && familyName.isNotBlank(),
        ) { Text("Start a family") }
        HorizontalDivider()
        OutlinedTextField(
            value = code, onValueChange = { code = it.take(40) }, modifier = Modifier.fillMaxWidth(),
            singleLine = true, label = { Text("Code") },
        )
        Button(
            onClick = { requests.start { syncing.act { join(myName, code) } } },
            enabled = !requests.busy && myName.isNotBlank() && code.isNotBlank(),
        ) { Text("Join a family") }
        if (requests.busy) Text("One moment…")
    }
}

@Composable
private fun Invite(syncing: FamilySyncing, requests: Requests, members: List<String>) {
    val context = LocalContext.current
    var code by rememberSaveable { mutableStateOf<String?>(null) }
    var until by rememberSaveable { mutableStateOf("") }
    var membersThen by rememberSaveable { mutableStateOf(members) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Anyone new means the code is used up. In another family even your own member ID is new.
        val made = code?.takeIf { membersThen.containsAll(members) }
        if (made != null) {
            Text(made, style = MaterialTheme.typography.titleLarge)
            Text("Works once, until $until. It isn't shown again after you leave this page.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                val text = "Join our family in ${context.getString(R.string.app_name)} with this code: $made. It works once, until $until."
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
            }) { Text("Send the code") }
        }
        TextButton(
            onClick = {
                requests.start {
                    val invite = syncing.family.invite()
                    until = moment.format(invite.expiresAt)
                    membersThen = members
                    code = invite.code
                }
            },
            enabled = !requests.busy,
        ) { Text(if (made == null) "Invite someone" else "Make another code") }
    }
}

@Composable
private fun FamilyEntryRow(entry: FamilyEntry, today: LocalDate, open: () -> Unit) {
    val name = entry.note ?: entry.categoryName ?: "Uncategorised"
    AmountRow(
        if (entry.refundOf == null) name else "Refund: $name",
        listOfNotNull(
            if (entry.mine) "You" else entry.payer, entry.categoryName.takeIf { entry.note != null }, entry.forWhom?.let { "for $it" },
            dayLabel(entry.date, today), "not sent yet".takeIf { entry.waiting },
        ).joinToString(" · "),
        entry.effectPaise, Modifier.clickable(onClickLabel = "Open", onClick = open),
    )
}

@Composable
private fun FamilyEntryDialog(entry: FamilyEntry, today: LocalDate, close: () -> Unit, takeBack: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text((if (entry.refundOf == null) "" else "Refund of ") + Inr.formatPaise(entry.amountPaise)) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Paid by ${if (entry.mine) "you" else entry.payer}")
            entry.note?.let { Text(it) }
            entry.categoryName?.let { Text(it) }
            entry.forWhom?.let { Text("For $it") }
            Text(dayLabel(entry.date, today))
            if (entry.mine) {
                Text(
                    if (entry.refundOf == null) "To correct it, change it in your own list." else "It follows its expense.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    },
    confirmButton = { TextButton(onClick = close) { Text("Close") } },
    dismissButton = {
        if (entry.mine && entry.refundOf == null) TextButton(onClick = takeBack) { Text("Stop sharing") }
    },
)

@Composable
private fun Confirm(title: String, text: String, action: String, close: () -> Unit, confirmed: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = { close(); confirmed() }) { Text(action) } },
    dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
)

/** True while this person is signed in and in a family. */
@Composable
fun rememberFamilyActive(): Boolean {
    val syncing = LocalContext.current.family ?: return false
    return latest(Unit, {}) { syncing.observeActive() } == true
}

/** For a new expense. Off every time, and shown only to someone in a family. */
@Composable
fun ShareSwitch(on: Boolean, set: (Boolean) -> Unit) {
    if (!rememberFamilyActive()) return
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Share with family", Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null)
    }
}

/** For an expense that is already in the list. */
@Composable
fun ShareRow(entry: ExpenseEntry, report: (String) -> Unit) {
    val syncing = LocalContext.current.family
    if (syncing == null || !rememberFamilyActive()) return
    val scope = rememberCoroutineScope()
    var shared by remember { mutableStateOf(entry.shared) }
    var under by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Text(
        when {
            !shared -> "Only you can see this."
            under != null -> "Shared with your family under “$under”."
            else -> "Shared with your family. Changes and deleting count there too."
        },
        style = MaterialTheme.typography.bodySmall,
    )
    TextButton(enabled = !busy, onClick = {
        busy = true
        scope.launch {
            try {
                if (shared) syncing.family.takeBack(entry.id) else under = syncing.family.share(entry.id)
                shared = !shared
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                report(problemMessage(failure))
            } finally {
                busy = false
            }
        }
    }) { Text(if (shared) "Stop sharing" else "Share with family") }
}
