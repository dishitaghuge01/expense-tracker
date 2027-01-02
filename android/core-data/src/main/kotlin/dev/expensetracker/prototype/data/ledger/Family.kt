package dev.expensetracker.prototype.data.ledger

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** [number] is 0 for you and 1 to 4 for the others, and gives each their colour on this phone. */
data class FamilyMember(val id: UUID, val name: String, val owner: Boolean, val number: Int) {
    val me: Boolean get() = number == 0
}
/** What one person spent on the family in a month. [number] is as in [FamilyMember], or null if they are not known yet. */
data class PersonTotal(val name: String, val number: Int?, val netPaise: Long)
data class FamilyEntry(
    val id: UUID, val payer: String, val number: Int?, val amountPaise: Long, val note: String?, val categoryName: String?,
    val date: LocalDate, val forWhom: String?, val refundOf: UUID?,
    /** Only this phone knows about the latest change so far. */
    val waiting: Boolean,
) {
    val mine: Boolean get() = number == 0
    val effectPaise: Long get() = if (refundOf == null) amountPaise else -amountPaise
}
/** A change the server refused. [amountPaise] is null when it was a removal. */
data class RefusedChange(val amountPaise: Long?, val note: String?, val code: String)
/** Why the family does not have an expense, or with [older] does not have your latest change to it. */
data class Refusal(val code: String, val older: Boolean)
data class FamilyView(
    val name: String, val owner: Boolean, val members: List<FamilyMember>, val month: YearMonth, val netPaise: Long,
    /** Everyone in the family, also with nothing this month. Together they make [netPaise]. */
    val people: List<PersonTotal>,
    /** Every month with something shared in it, newest first. */
    val months: List<YearMonth>,
    val entries: List<FamilyEntry>, val waiting: Int, val refused: List<RefusedChange>,
)
data class FamilyInvite(val code: String, val expiresAt: Instant)

/** The app's entry point to the shared household. [ExpenseStore] makes it, because both use one database. */
class Family internal constructor(
    private val connection: FamilyConnection, private val database: suspend () -> LocalLedgerDatabase,
) {
    private val api = FamilyApi(connection)
    private var engine: FamilySync? = null

    /** The name the family sees, or null if it was never chosen. */
    suspend fun myName(): String? = api.me().alias

    // Each of these changes only the server. Syncing afterwards brings the phone up to date, also after a lost reply.

    suspend fun create(myName: String, familyName: String) {
        api.setAlias(clean(myName, MAX_NAME))
        api.create(clean(familyName, MAX_FAMILY_NAME))
    }

    suspend fun join(myName: String, code: String) {
        api.setAlias(clean(myName, MAX_NAME))
        api.join(code.trim())
    }

    suspend fun invite(): FamilyInvite = api.invite(household())

    suspend fun remove(member: FamilyMember) = api.remove(household(), member.id.toString())

    /** Takes this person's shared expenses back from the family. Their own list on this phone stays. */
    suspend fun leave() = api.leave(household())

    private suspend fun household() = (database().family().household() ?: throw FamilyException("NOT_FOUND", false)).id.toString()

    /** Returns the name of a family this person no longer belongs to, if that is what came out. */
    suspend fun sync(): String? {
        val family = database().family()
        val before = family.household()
        (engine ?: FamilySync(family, connection).also { engine = it }).sync()
        val after = family.household()
        return before?.name?.takeIf { after?.id != before.id }
    }

    fun observeBelongs(): Flow<Boolean> = flow { emitAll(database().family().observeHousehold().map { it != null }) }

    /** Changes whenever there is something new to send. Null when there is nothing. */
    fun observeUnsent(): Flow<Long?> = flow {
        emitAll(database().family().observeWaiting().map { all -> all.filter { it.refusal == null }.maxOfOrNull { it.position } })
    }

    /** What the server refused, by the expense's ID in the family's list. */
    fun observeRefusals(): Flow<Map<UUID, Refusal>> = flow {
        val dao = database().family()
        emitAll(combine(dao.observeTransactions(), dao.observeWaiting(), ::refusals))
    }

    /** Shares an expense with its refunds. Returns the family's category it went under. */
    suspend fun share(expense: UUID): String = database().family().shareMatching(expense)

    suspend fun takeBack(expense: UUID) = database().family().takeBack(expense)

    /** For the family's list, which also holds what was shared from an earlier phone. */
    suspend fun takeBack(entry: FamilyEntry) {
        require(entry.mine && entry.refundOf == null) { "NOT_YOURS" }
        database().family().takeBackShared(entry.id)
    }

    /** Null when this person is in no family. */
    fun observe(month: YearMonth): Flow<FamilyView?> = flow {
        val dao = database().family()
        val everyone = combine(dao.observeHousehold(), dao.observeMembers(), dao.observeCategories(), ::Triple)
        emitAll(
            combine(everyone, dao.observeTransactions(), dao.observeWaiting()) { (home, members, categories), sent, waiting ->
                home?.let { view(it, members, categories, sent, waiting, month) }
            },
        )
    }

    companion object {
        const val MAX_NAME = 40
        const val MAX_FAMILY_NAME = 60
        const val MAX_PEOPLE = 5

        internal fun clean(name: String, longest: Int): String {
            val clean = ManualEntry.cleanLabel(name)
            require(clean != null && clean.length <= longest) { "INVALID_NAME" }
            return clean
        }

        internal fun refusals(sent: List<FamilyTransactionEntity>, outbox: List<FamilyOutboxEntity>): Map<UUID, Refusal> {
            val known = sent.map { it.id }.toSet()
            return outbox.filter { it.entity == "transaction" && it.refusal != null }.associate { change ->
                UUID.fromString(change.itemKey).let { it to Refusal(change.refusal!!, older = it in known) }
            }
        }

        /** What the family has, with this person's own waiting changes on top. A refused change does not count. */
        internal fun view(
            home: FamilyHouseholdEntity, members: List<FamilyMemberEntity>, categories: List<FamilyCategoryEntity>,
            sent: List<FamilyTransactionEntity>, outbox: List<FamilyOutboxEntity>, month: YearMonth,
        ): FamilyView {
            val names = members.associate { it.id to it.alias }
            // By ID, so that a new name or another order of the list does not change someone's colour.
            val numbers = members.map { it.id }.filter { it != home.memberId }.sortedBy { it.toString() }
                .withIndex().associate { (at, id) -> id to at + 1 } + (home.memberId to 0)
            val categoryNames = categories.associate { it.id to it.name }
            val entries = sent.associateTo(linkedMapOf()) {
                it.id to FamilyEntry(
                    it.id, names[it.payerMemberId] ?: "Someone", numbers[it.payerMemberId], it.amountPaise, it.label,
                    categoryNames[it.categoryId], it.reportDate, it.forWhom, it.refundOfId, waiting = false,
                )
            }
            val (refused, waiting) = outbox.filter { it.entity == "transaction" }.partition { it.refusal != null }
            for (change in waiting) {
                val id = UUID.fromString(change.itemKey)
                val value = change.shared()
                if (value == null) {
                    entries.values.removeAll { it.id == id || it.refundOf == id }
                } else {
                    entries[id] = FamilyEntry(
                        id, names[home.memberId] ?: "You", 0, value.amountPaise, value.label,
                        categoryNames[UUID.fromString(value.categoryId)], LocalDate.parse(value.reportDate), value.forWhom,
                        value.refundOfId?.let(UUID::fromString), waiting = true,
                    )
                }
            }
            val shown = entries.values.filter { YearMonth.from(it.date) == month }
                .sortedWith(compareByDescending<FamilyEntry> { it.date }.thenBy { it.id })
            val everyone = members.map { FamilyMember(it.id, it.alias, it.role == "owner", numbers.getValue(it.id)) }
                .sortedWith(compareByDescending<FamilyMember> { it.me }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            val totals = shown.groupBy { it.number }.mapValues { (_, entries) -> entries.sumOf { it.effectPaise } }
            return FamilyView(
                name = home.name, owner = home.role == "owner", members = everyone,
                people = everyone.map { PersonTotal(it.name, it.number, totals[it.number] ?: 0) } +
                    totals.filterKeys { number -> everyone.none { it.number == number } }
                        .map { (number, paise) -> PersonTotal(if (number == 0) "You" else "Someone", number, paise) },
                months = entries.values.map { YearMonth.from(it.date) }.distinct().sortedDescending(),
                month = month, netPaise = shown.sumOf { it.effectPaise }, entries = shown, waiting = waiting.size,
                refused = refused.map { change -> change.shared().let { RefusedChange(it?.amountPaise, it?.label, change.refusal!!) } },
            )
        }

        private fun FamilyOutboxEntity.shared() = value?.let { FamilyApi.json.decodeFromString(SharedExpense.serializer(), it) }
    }
}
