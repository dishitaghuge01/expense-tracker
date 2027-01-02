package dev.expensetracker.prototype

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.expensetracker.model.ReportingDates
import dev.expensetracker.prototype.data.ledger.ExpenseEntry
import dev.expensetracker.prototype.data.ledger.Family
import dev.expensetracker.prototype.data.ledger.FamilyMember
import dev.expensetracker.prototype.data.ledger.FamilyView
import dev.expensetracker.prototype.data.ledger.Refusal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val moment = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH).withZone(ReportingDates.zone)
private val clock = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH).withZone(ReportingDates.zone)

/** Only the time if it was today. */
internal fun timeLabel(at: Instant, today: LocalDate): String = (if (at.atZone(ReportingDates.zone).toLocalDate() == today) clock else moment).format(at)

/** One request at a time from this page, and what came of it. */
internal class Requests(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)

    /** Says what is missing instead of a button that does nothing. */
    fun startIf(ready: Boolean, missing: String, work: suspend () -> Unit) = if (ready) start(work) else problem = missing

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

/** Who is in the family, or how to start and join one. What they spent is on the home screen. */
@Composable
fun FamilyPage(syncing: FamilySyncing, back: () -> Unit, signIn: @Composable () -> Unit) {
    val today = LocalContext.current.expenses.today()
    val scope = rememberCoroutineScope()
    val requests = remember { Requests(scope) }
    var opening by remember { mutableStateOf<String?>(null) }
    // Null until it is known. Signed out is not the same as being in no family.
    val signedIn: Boolean? = latest(Unit, { opening = it }) { syncing.account.observePerson().map { it != null } }
    val belongs: Boolean? = latest(Unit, { opening = it }) { syncing.observeActive() }
    val view: FamilyView? = latest(Unit, { opening = it }) { syncing.family.observe(YearMonth.from(today)) }
    var removing by remember { mutableStateOf<FamilyMember?>(null) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { syncing.appOpened() }

    ListPage(view?.takeIf { belongs == true }?.name ?: "Family", back) {
        item(key = "state") {
            Column {
                syncing.news?.let { News(it, syncing::dismissNews) }
                // The start page says it next to its buttons.
                (requests.problem.takeIf { belongs == true } ?: opening)?.let {
                    Text(it, Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Meter.colors.bad)
                }
                if (signedIn == true) SyncTrouble(syncing, waiting = 0)
            }
        }
        if (signedIn == false) {
            item(key = "signed-out") {
                Text("You're signed out. Sign in to see your family's expenses and share yours.", Modifier.padding(top = 8.dp))
                signIn()
            }
        }
        if (signedIn == true && belongs == false) {
            item(key = "start") { StartFamily(syncing, requests) }
        }
        if (belongs == true && view != null) {
            items(view.members, key = { "member-${it.id}" }) { member ->
                MemberRow(member, if (view.owner && !member.me) ({ removing = member }) else null)
            }
            item(key = "where") { Small("What you all share is under Family on the home screen.") }
            if (view.owner) {
                item(key = "invite") { Invite(syncing, requests, view.members.map { it.id.toString() }, today) }
            }
            item(key = "leave") {
                Part("Leave this family") {
                    val stuck = view.owner && view.members.size > 1
                    Text(
                        when {
                            stuck -> "You started this family, so you can only leave after everyone else has."
                            view.members.size == 1 -> "You're the only one in it, so leaving deletes the family."
                            else -> "What you shared is taken back. Your own list on this phone stays as it is."
                        },
                        Modifier.padding(vertical = 8.dp),
                    )
                    if (!stuck) LineButton("Leave", enabled = !requests.busy) { leaving = true }
                }
            }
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

@Composable
private fun Small(text: String) = Text(
    text, Modifier.padding(vertical = 8.dp), color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium,
)

@Composable
private fun MemberRow(member: FamilyMember, remove: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Pane(member.number)
    Column(Modifier.weight(1f)) {
        Text(if (member.me) "${member.name} (you)" else member.name)
        if (member.owner) Text("Started this family", color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium)
    }
    remove?.let { LineButton("Remove", Modifier.semantics { contentDescription = "Remove ${member.name}" }, onClick = it) }
}

/** Something that happened to the family, until it is dismissed. */
@Composable
internal fun News(text: String, dismiss: () -> Unit) = NoticeCard(text, null, "OK", onClick = dismiss)

/** Otherwise the family's side would be gone without a word. */
@Composable
internal fun SignInEnded(dismiss: () -> Unit, signIn: () -> Unit) =
    NoticeCard("You've been signed out of family sharing", "Nothing is shared until you sign in again.", "Sign in", other = "Not now" to dismiss, onClick = signIn)

/** Says why the last try failed, and how many of your changes still have to go. Nothing while all is well. */
@Composable
internal fun SyncTrouble(syncing: FamilySyncing, waiting: Int) {
    val problem = syncing.problem ?: return
    val changes = if (waiting == 1) "1 change" else "$waiting changes"
    val detail = when {
        waiting == 0 -> if (syncing.offline) "It tries again by itself once you're online." else null
        syncing.offline -> "$changes will go once you're online"
        else -> "$changes not sent yet"
    }
    NoticeCard(if (syncing.offline) "No connection" else problem, detail, if (syncing.running) "Trying…" else "Try again", !syncing.running, onClick = syncing::refresh)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoticeCard(
    title: String, detail: String?, action: String, enabled: Boolean = true, other: Pair<String, () -> Unit>? = null, onClick: () -> Unit,
) = Column(Modifier.fillMaxWidth()) {
    // With large text the buttons move below the words.
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).widthIn(min = 130.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(title)
            detail?.let { Text(it, color = Meter.colors.ink2, style = MaterialTheme.typography.bodyMedium) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            other?.let { (name, act) -> LineButton(name, onClick = act) }
            LineButton(action, enabled = enabled, onClick = onClick)
        }
    }
    HorizontalDivider(thickness = 2.dp, color = Meter.colors.ink)
}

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
    val names = KeyboardOptions(KeyboardCapitalization.Words)
    Column {
        Text("Share the spending you choose with the people you live with. Everything else stays on this phone.", Modifier.padding(vertical = 4.dp))
        Field("Your name in the family", myName, keys = names) { myName = it.take(Family.MAX_NAME) }
        Part("Start a family") {
            Field("Family name", familyName, hint = "For example, Our home", keys = names) { familyName = it.take(Family.MAX_FAMILY_NAME) }
            MainButton("Start a family", enabled = !requests.busy) {
                requests.startIf(myName.isNotBlank() && familyName.isNotBlank(), "Enter your name and a name for the family first.") {
                    syncing.act { create(myName, familyName) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Part("Join with a code") {
            Field("Code", code, hint = "From someone in the family", keys = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false)) { code = it.take(40) }
            LineButton("Join", Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled = !requests.busy) {
                requests.startIf(myName.isNotBlank() && code.isNotBlank(), "Enter your name and the code first.") { syncing.act { join(myName, code) } }
            }
        }
        // Next to the buttons too: the top of the page may be out of sight behind the keyboard.
        (requests.problem ?: "One moment…".takeIf { requests.busy })?.let {
            Text(it, Modifier.padding(top = 12.dp), color = if (requests.busy) Meter.colors.ink2 else Meter.colors.bad)
        }
        Spacer(Modifier.height(4.dp))
        Small("The family sees your name and only the expenses you share: amount, date, category, note and who it was for.")
    }
}

@Composable
private fun Invite(syncing: FamilySyncing, requests: Requests, members: List<String>, today: LocalDate) = Part("Invite someone") {
    val context = LocalContext.current
    var code by rememberSaveable { mutableStateOf<String?>(null) }
    var endsAt by rememberSaveable { mutableLongStateOf(0) }
    var membersThen by rememberSaveable { mutableStateOf(members) }
    if (members.size >= Family.MAX_PEOPLE) {
        Text("A family can have five people, and this one is full.", Modifier.padding(vertical = 8.dp))
        return@Part
    }
    // Anyone new means the code is used up. In another family even your own member ID is new.
    val made = code?.takeIf { membersThen.containsAll(members) }
    val until = Instant.ofEpochMilli(endsAt)
    val make = {
        requests.start {
            val invite = syncing.family.invite()
            endsAt = invite.expiresAt.toEpochMilli()
            membersThen = members
            code = invite.code
        }
    }
    if (made == null) {
        Text("They install this app, sign in and enter a code you send them.", Modifier.padding(vertical = 8.dp))
        LineButton(if (requests.busy) "One moment…" else "Make a code", Modifier.fillMaxWidth().heightIn(min = 54.dp), !requests.busy) { make() }
    } else {
        CodeBox(made, Modifier.padding(top = 8.dp))
        val day = until.atZone(ReportingDates.zone).toLocalDate()
        val end = if (day == today.plusDays(1)) "tomorrow at ${clock.format(until)}" else if (day == today) "today at ${clock.format(until)}" else moment.format(until)
        Small("Works once, until $end. It isn't shown again after you leave this page.")
        MainButton("Send the code") {
            val text = "Join our family in ${context.getString(R.string.app_name)} with this code: $made. It works once, until ${moment.format(until)}."
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        }
        TextButton(onClick = { make() }, enabled = !requests.busy) { Text("Make another code") }
    }
}

@Composable
private fun Confirm(title: String, text: String, action: String, close: () -> Unit, confirmed: () -> Unit) {
    val sheet = rememberSheet(close)
    Sheet(sheet, title, SheetButton(action) { sheet.leave(confirmed) }, SheetButton("Cancel") { sheet.leave() }) { Text(text) }
}

/** What the server refused, for every list that shows your own expenses. */
val LocalRefusals = compositionLocalOf<Map<UUID, Refusal>> { emptyMap() }

/** True while this person is signed in and in a family. */
@Composable
fun rememberFamilyActive(): Boolean {
    val syncing = LocalContext.current.family ?: return false
    return latest(Unit, {}) { syncing.observeActive() } == true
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
    // Right after a tap the answer is not known yet.
    val refusal = LocalRefusals.current[entry.sharedId]?.takeIf { shared && entry.shared }
    SwitchRow(
        "Share with family",
        when {
            refusal != null -> (if (refusal.older) "Your family still has it as it was: " else "Your family doesn't have it: ") + refusalReason(refusal.code)
            !shared -> "Only you can see this."
            under != null -> "Shared with your family under “$under”."
            else -> "Shared with your family. Changes and deleting count there too."
        },
        shared, enabled = !busy,
    ) {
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
    }
}
