package dev.expensetracker.prototype.data.ledger

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import dev.expensetracker.model.TransactionKind
import dev.expensetracker.model.TransactionStatus
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The household copy and the changes waiting to go out. An expense and its place in the queue always change together,
 * so nothing is lost if the app is stopped halfway.
 */
@Dao
abstract class FamilyDao(private val database: LocalLedgerDatabase) {
    @Query("SELECT * FROM family_household")
    abstract suspend fun household(): FamilyHouseholdEntity?

    @Query("SELECT * FROM family_household")
    abstract fun observeHousehold(): Flow<FamilyHouseholdEntity?>

    @Query("SELECT * FROM family_category ORDER BY name COLLATE NOCASE, id")
    abstract suspend fun categories(): List<FamilyCategoryEntity>

    @Query("SELECT * FROM family_category")
    abstract fun observeCategories(): Flow<List<FamilyCategoryEntity>>

    @Query("SELECT * FROM family_transaction ORDER BY reportDate DESC, id")
    abstract fun observeTransactions(): Flow<List<FamilyTransactionEntity>>

    @Query("SELECT * FROM family_member ORDER BY alias COLLATE NOCASE, id")
    abstract fun observeMembers(): Flow<List<FamilyMemberEntity>>

    @Query("SELECT * FROM family_budget ORDER BY month, categoryId")
    abstract fun observeBudgets(): Flow<List<FamilyBudgetEntity>>

    @Query("SELECT * FROM family_outbox ORDER BY position")
    abstract fun observeWaiting(): Flow<List<FamilyOutboxEntity>>

    @Query("SELECT * FROM family_outbox ORDER BY position")
    protected abstract suspend fun waiting(): List<FamilyOutboxEntity>

    @Query("SELECT * FROM family_transaction WHERE id = :id")
    protected abstract suspend fun transaction(id: UUID): FamilyTransactionEntity?

    @Query("SELECT * FROM family_category WHERE id = :id")
    protected abstract suspend fun category(id: UUID): FamilyCategoryEntity?

    @Query("SELECT version FROM family_budget WHERE categoryId = :category AND month = :month")
    protected abstract suspend fun budgetVersion(category: UUID, month: YearMonth): Long?

    @Query("SELECT * FROM local_transaction WHERE refundOfId = :expense ORDER BY reportDate, createdAt")
    protected abstract suspend fun ownRefunds(expense: UUID): List<LocalTransactionEntity>

    @Upsert protected abstract suspend fun put(household: FamilyHouseholdEntity)
    @Upsert protected abstract suspend fun put(member: FamilyMemberEntity)
    @Upsert protected abstract suspend fun put(category: FamilyCategoryEntity)
    @Upsert protected abstract suspend fun put(budget: FamilyBudgetEntity)
    @Upsert protected abstract suspend fun put(transaction: FamilyTransactionEntity)
    @Update protected abstract suspend fun update(change: FamilyOutboxEntity)
    @Insert protected abstract suspend fun add(change: FamilyOutboxEntity)

    @Query("DELETE FROM family_household") protected abstract suspend fun clearHousehold()
    @Query("DELETE FROM family_member") protected abstract suspend fun clearMembers()
    @Query("DELETE FROM family_category") protected abstract suspend fun clearCategories()
    @Query("DELETE FROM family_budget") protected abstract suspend fun clearBudgets()
    @Query("DELETE FROM family_transaction") protected abstract suspend fun clearTransactions()
    @Query("DELETE FROM family_outbox") protected abstract suspend fun clearOutbox()

    @Query("DELETE FROM family_member WHERE id = :id") protected abstract suspend fun removeMember(id: UUID)
    @Query("DELETE FROM family_category WHERE id = :id") protected abstract suspend fun removeCategory(id: UUID)
    @Query("DELETE FROM family_transaction WHERE id = :id") protected abstract suspend fun removeTransaction(id: UUID)
    @Query("DELETE FROM family_budget WHERE categoryId = :category AND month = :month")
    protected abstract suspend fun removeBudget(category: UUID, month: YearMonth)
    @Query("DELETE FROM family_outbox WHERE position = :position") protected abstract suspend fun removeWaiting(position: Long)

    /** Changes never sent, or answered with a refusal, can be replaced by a newer one. */
    @Query("DELETE FROM family_outbox WHERE itemKey = :key AND (baseVersion IS NULL OR refusal IS NOT NULL)")
    protected abstract suspend fun dropReplaceable(key: String)

    @Query("UPDATE local_transaction SET sharedId = :sharedId, shareState = 'shared' WHERE id = :id")
    protected abstract suspend fun markShared(id: UUID, sharedId: UUID)

    @Query("""UPDATE local_transaction SET sharedId = NULL, shareVersion = NULL, shareState = 'private'
        WHERE sharedId = :sharedId""")
    protected abstract suspend fun markPrivate(sharedId: UUID)

    /** Expenses the household no longer has: taken back on another phone, or marked in an older backup. */
    @Query("""UPDATE local_transaction SET sharedId = NULL, shareVersion = NULL, shareState = 'private'
        WHERE sharedId IS NOT NULL AND sharedId NOT IN (SELECT id FROM family_transaction)
        AND sharedId NOT IN (SELECT itemKey FROM family_outbox)""")
    protected abstract suspend fun markMissingPrivate()

    @Query("SELECT id FROM local_transaction WHERE sharedId = :sharedId")
    protected abstract suspend fun ownId(sharedId: UUID): UUID?

    // ---- What the user does.

    /** Saves a new expense and shares it, or does neither. */
    @Transaction
    internal open suspend fun recordShared(record: LocalTransactionEntity) {
        database.ledger().recordManual(record)
        shareMatching(record.id)
    }

    /** Uses the family's category like the person's own, or its "Other" when there is none. Returns its name. */
    @Transaction
    open suspend fun shareMatching(expenseId: UUID): String {
        require(household() != null) { "NO_HOUSEHOLD" }
        val offered = categories().filter { !it.archived }
        val match = matching(database.ledger().transaction(expenseId)?.categoryId)
        val category = offered.firstOrNull { it.id.toString() == match } ?: offered.firstOrNull { it.seedCode == "other" }
        requireNotNull(category) { "CATEGORY_UNAVAILABLE" }
        share(expenseId, category.id)
        return category.name
    }

    /** Takes back an expense by its shared ID. One shared from an earlier phone is not in this phone's own list. */
    @Transaction
    open suspend fun takeBackShared(sharedId: UUID) {
        ownId(sharedId)?.let { return takeBack(it) }
        queueRemoval(sharedId)
    }

    /** Shares an expense and its refunds. Later corrections follow by themselves. */
    @Transaction
    open suspend fun share(expenseId: UUID, familyCategory: UUID) {
        val expense = database.ledger().transaction(expenseId)
        require(
            expense != null && expense.kind == TransactionKind.EXPENSE && expense.status == TransactionStatus.CONFIRMED &&
                expense.reasonCode == MANUAL_ENTRY && expense.sharedId == null,
        ) { "CANNOT_SHARE" }
        require(household() != null) { "NO_HOUSEHOLD" }
        require(category(familyCategory)?.archived == false) { "CATEGORY_UNAVAILABLE" }
        // Another ID than on this phone. One that was taken back can never be used again.
        val sharedId = UUID.randomUUID()
        markShared(expenseId, sharedId)
        queue(sharedId, SharedExpense.of(expense, familyCategory.toString(), null))
        for (refund in ownRefunds(expenseId)) shareRefund(refund, sharedId, familyCategory.toString())
    }

    /** Takes a shared expense and its refunds back from the household. They stay in the personal list. */
    @Transaction
    open suspend fun takeBack(expenseId: UUID) {
        val expense = database.ledger().transaction(expenseId) ?: return
        for (row in ownRefunds(expenseId) + expense) row.sharedId?.let {
            queueRemoval(it)
            markPrivate(it)
        }
    }

    // ---- Called by LocalLedgerDao inside its own transaction, so a shared expense and its copy cannot drift apart.

    internal suspend fun refundAdded(expense: LocalTransactionEntity, refund: LocalTransactionEntity) {
        val shared = expense.sharedId ?: return
        shareRefund(refund, shared, current(shared)?.categoryId ?: return)
    }

    /** [before] is the expense as it was. */
    internal suspend fun expenseEdited(before: LocalTransactionEntity) {
        val sharedId = before.sharedId ?: return
        // Unknown until the first sync after restoring a backup.
        val shared = current(sharedId) ?: return
        val now = database.ledger().transaction(before.id)!!
        val category = if (now.categoryId == before.categoryId) null else matching(now.categoryId)
        queue(sharedId, SharedExpense.of(now, category ?: shared.categoryId, null))
        // A refund still waiting has to go after its expense, which just moved to the end of the queue.
        val waiting = waiting().map { it.itemKey }.toSet()
        for (refund in ownRefunds(now.id)) refund.sharedId?.takeIf { it.toString() in waiting }?.let {
            queue(it, SharedExpense.of(refund, category ?: shared.categoryId, sharedId.toString()))
        }
    }

    internal suspend fun queueRemoval(sharedId: UUID) {
        dropReplaceable(sharedId.toString())
        // An expense that never left the phone needs no message.
        if (transaction(sharedId) != null || waiting().any { it.itemKey == sharedId.toString() }) {
            add(FamilyOutboxEntity(mutationId = UUID.randomUUID(), entity = "transaction", itemKey = sharedId.toString(), value = null))
        }
    }

    private suspend fun shareRefund(refund: LocalTransactionEntity, expense: UUID, category: String) {
        val sharedId = UUID.randomUUID()
        markShared(refund.id, sharedId)
        queue(sharedId, SharedExpense.of(refund, category, expense.toString()))
    }

    private suspend fun queue(sharedId: UUID, value: SharedExpense) {
        dropReplaceable(sharedId.toString())
        add(
            FamilyOutboxEntity(
                mutationId = UUID.randomUUID(), entity = "transaction", itemKey = sharedId.toString(),
                value = FamilyApi.json.encodeToString(SharedExpense.serializer(), value),
            ),
        )
    }

    /** What the household has, or will have once everything waiting is sent. */
    private suspend fun current(sharedId: UUID): SharedExpense? =
        waiting().lastOrNull { it.itemKey == sharedId.toString() && it.value != null }
            ?.let { FamilyApi.json.decodeFromString(SharedExpense.serializer(), it.value!!) }
            ?: transaction(sharedId)?.let {
                SharedExpense(
                    it.kind.name.lowercase(Locale.ROOT), it.amountPaise, it.reportDate.toString(), it.label,
                    it.categoryId.toString(), it.forWhom, it.refundOfId?.toString(),
                )
            }

    /** The household's version of a personal category: the same built-in one, or one with the same name. */
    private suspend fun matching(personal: UUID?): String? {
        val own = personal?.let { database.ledger().category(it) } ?: return null
        val offered = categories().filter { !it.archived }
        return (
            offered.firstOrNull { own.seedCode != null && it.seedCode == own.seedCode }
                ?: offered.firstOrNull { it.name.equals(own.name, ignoreCase = true) }
            )?.id?.toString()
    }

    // ---- What the server says.

    /**
     * Notes where this person belongs. A household they left or were removed from disappears from this phone. So does the
     * copy of someone else who used this phone, or of an earlier stay: each has its own member ID.
     */
    @Transaction
    open suspend fun belongTo(now: FamilyMe.Household?) {
        val before = household()
        val same = before != null && before.id.toString() == now?.id && before.memberId.toString() == now.memberId
        if (before != null && !same) forget()
        if (now == null) return
        val cursor = if (same) before!!.cursor else 0
        put(FamilyHouseholdEntity(UUID.fromString(now.id), now.name, now.role, UUID.fromString(now.memberId), cursor))
    }

    /** Nothing personal is lost: the person's own expenses only stop being shared. */
    private suspend fun forget() {
        forgetCopy()
        clearHousehold()
        clearOutbox()
        markMissingPrivate()
    }

    private suspend fun forgetCopy() {
        clearMembers()
        clearCategories()
        clearBudgets()
        clearTransactions()
    }

    /** Fetches everything again next time. Changes still waiting stay. */
    @Transaction
    open suspend fun startOver() {
        forgetCopy()
        household()?.let { put(it.copy(cursor = 0)) }
    }

    /** A page and the new position are saved together, so an interrupted page is simply read again. */
    @Transaction
    internal open suspend fun receive(page: FamilyPage) {
        val household = household() ?: return
        page.changes.forEach { apply(household, it) }
        put((household() ?: return).copy(cursor = page.nextCursor.toLong()))
        if (!page.hasMore) markMissingPrivate()
    }

    private suspend fun apply(household: FamilyHouseholdEntity, change: FamilyChange) {
        val value = change.value
        if (change.op == "delete") return when (change.entity) {
            "member" -> removeMember(UUID.fromString(change.id))
            "category" -> removeCategory(UUID.fromString(change.id))
            "budget" -> removeBudget(budgetCategory(change.id), budgetMonth(change.id))
            "transaction" -> removeTransaction(UUID.fromString(change.id))
            else -> Unit
        }
        fun text(name: String) = value?.get(name)?.jsonPrimitive?.content
        fun required(name: String) = requireNotNull(text(name)) { "UNREADABLE_CHANGE" }
        fun version() = required("version").toLong()
        when (change.entity) {
            "household" -> put(household.copy(name = required("name")))
            "member" -> put(FamilyMemberEntity(UUID.fromString(change.id), required("alias"), required("role")))
            "category" -> put(
                FamilyCategoryEntity(
                    UUID.fromString(change.id), required("name"), text("seedCode"), required("archived").toBooleanStrict(), version(),
                ),
            )
            "budget" -> put(
                FamilyBudgetEntity(budgetCategory(change.id), budgetMonth(change.id), required("limitPaise").toLong(), version()),
            )
            "transaction" -> {
                val shared = FamilyApi.json.decodeFromJsonElement<SharedExpense>(requireNotNull(value) { "UNREADABLE_CHANGE" })
                put(
                    FamilyTransactionEntity(
                        UUID.fromString(change.id), UUID.fromString(required("payerMemberId")),
                        LedgerConverters().textToKind(shared.kind), shared.amountPaise, LocalDate.parse(shared.reportDate),
                        shared.label, UUID.fromString(shared.categoryId), shared.forWhom,
                        shared.refundOfId?.let(UUID::fromString), version(),
                    ),
                )
            }
            // Something a newer server added. This version of the app has no use for it.
            else -> Unit
        }
    }

    private fun budgetCategory(key: String) = UUID.fromString(key.substringBefore(':'))
    private fun budgetMonth(key: String) = YearMonth.parse(key.substringAfter(':'))

    // ---- Sending.

    /** The next changes, at most one per item because the second depends on the first one's version. */
    @Transaction
    internal open suspend fun nextToSend(): List<FamilyMutation> {
        val seen = mutableSetOf<String>()
        return waiting().filter { it.refusal == null && seen.add(it.itemKey) }.take(MAX_BATCH).map { change ->
            val base = change.baseVersion ?: knownVersion(change).also { update(change.copy(baseVersion = it)) }
            FamilyMutation(
                change.mutationId.toString(), change.entity, if (change.value == null) "delete" else "upsert", change.itemKey,
                base, change.value?.let { FamilyApi.json.decodeFromString(JsonElement.serializer(), it) },
            )
        }
    }

    private suspend fun knownVersion(change: FamilyOutboxEntity): Long = when (change.entity) {
        "transaction" -> transaction(UUID.fromString(change.itemKey))?.version
        "category" -> category(UUID.fromString(change.itemKey))?.version
        else -> budgetVersion(budgetCategory(change.itemKey), budgetMonth(change.itemKey))
    } ?: 0

    @Transaction
    internal open suspend fun settle(results: List<FamilyResult>) {
        val sent = waiting().associateBy { it.mutationId.toString() }
        for (result in results) {
            val change = sent[result.mutationId] ?: continue
            val replaced = sent.values.any { it.itemKey == change.itemKey && it.position > change.position }
            val gone = result.code == "SHARE_WITHDRAWN" || (result.code == "NOT_FOUND" && change.value == null)
            when {
                result.status == "applied" || result.status == "replayed" -> removeWaiting(change.position)
                gone -> {
                    removeWaiting(change.position)
                    if (change.entity == "transaction") markPrivate(UUID.fromString(change.itemKey))
                }
                // A newer change to the same thing is waiting and says it all.
                replaced -> removeWaiting(change.position)
                // This person's own correction wins, on top of the version that is there now.
                result.status == "conflict" -> update(change.copy(mutationId = UUID.randomUUID(), baseVersion = null))
                else -> update(change.copy(refusal = result.code ?: "REFUSED"))
            }
        }
    }

    private companion object {
        const val MAX_BATCH = 50
    }
}
