package dev.expensetracker.prototype.data.ledger

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.expensetracker.model.Inr
import dev.expensetracker.model.MonthlyDue
import dev.expensetracker.model.TransactionKind
import dev.expensetracker.model.TransactionStatus
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.flow.Flow

data class ObservationCommit(val inserted: Boolean, val transactionId: UUID?)

@Dao
abstract class LocalLedgerDao(private val database: LocalLedgerDatabase) {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertAccount(account: AccountAliasEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertCategory(category: PersonalCategoryEntity)

    @Query("SELECT * FROM personal_category WHERE archivedAt IS NULL ORDER BY name COLLATE NOCASE, id")
    abstract fun observeActiveCategories(): Flow<List<PersonalCategoryEntity>>

    /** Hidden ones too, because old expenses keep their category. */
    @Query("SELECT * FROM personal_category ORDER BY name COLLATE NOCASE, id")
    abstract fun observeCategories(): Flow<List<PersonalCategoryEntity>>

    @Query("SELECT * FROM personal_category")
    abstract suspend fun allCategories(): List<PersonalCategoryEntity>

    @Query("SELECT * FROM personal_category WHERE id = :id")
    abstract suspend fun category(id: UUID): PersonalCategoryEntity?

    @Query("UPDATE personal_category SET name = :name WHERE id = :id")
    protected abstract suspend fun renameCategoryRow(id: UUID, name: String): Int

    suspend fun renameCategory(id: UUID, name: String): Int {
        requireLabel(name, 80)
        return renameCategoryRow(id, name)
    }

    @Query("UPDATE personal_category SET archivedAt = :at WHERE id = :id AND archivedAt IS NULL")
    abstract suspend fun archiveCategory(id: UUID, at: Instant): Int

    @Query("UPDATE personal_category SET archivedAt = NULL WHERE id = :id")
    abstract suspend fun restoreCategory(id: UUID): Int

    @Query("SELECT COUNT(*) FROM repeating_entry WHERE categoryId = :id")
    protected abstract suspend fun repeatingIn(id: UUID): Int

    @Transaction
    open suspend fun addNamedCategory(category: PersonalCategoryEntity) {
        CategoryName.requireFree(category.name, allCategories())
        insertCategory(category)
    }

    @Transaction
    open suspend fun giveCategoryName(id: UUID, name: String): Int {
        CategoryName.requireFree(name, allCategories().filter { it.id != id })
        return renameCategory(id, name)
    }

    /** Past expenses and limits keep pointing to it. Something must be left to choose, and nothing may repeat into it. */
    @Transaction
    open suspend fun hideCategory(id: UUID, at: Instant): Int {
        require(repeatingIn(id) == 0) { "CATEGORY_REPEATS" }
        require(allCategories().any { it.id != id && it.archivedAt == null }) { "LAST_CATEGORY" }
        return archiveCategory(id, at)
    }

    private suspend fun requireVisible(categoryId: UUID) {
        val category = category(categoryId)
        require(category != null && category.archivedAt == null) { "CATEGORY_UNAVAILABLE" }
    }

    @Upsert
    protected abstract suspend fun upsertBudgetRow(budget: PersonalBudgetEntity)

    @Transaction
    open suspend fun setBudget(budget: PersonalBudgetEntity) {
        requireVisible(budget.categoryId)
        upsertBudgetRow(budget)
    }

    @Query("SELECT * FROM personal_budget WHERE month = :month ORDER BY categoryId")
    abstract fun observeBudgets(month: YearMonth): Flow<List<PersonalBudgetEntity>>

    /** A limit stays in force until a later month sets a different one. */
    @Query("""SELECT * FROM personal_budget AS budget WHERE month = (SELECT MAX(month) FROM personal_budget
        WHERE categoryId = budget.categoryId AND month <= :month) ORDER BY categoryId""")
    abstract fun observeBudgetsInForce(month: YearMonth): Flow<List<PersonalBudgetEntity>>

    /** Every month's limit goes, because an earlier one would otherwise come back into force. */
    @Query("DELETE FROM personal_budget WHERE categoryId = :categoryId")
    abstract suspend fun removeBudget(categoryId: UUID): Int

    @Query("SELECT * FROM local_transaction WHERE id = :id")
    abstract suspend fun transaction(id: UUID): LocalTransactionEntity?

    @Query("SELECT * FROM local_transaction WHERE reportDate BETWEEN :from AND :to ORDER BY reportDate DESC, id")
    abstract fun observeTransactions(from: LocalDate, to: LocalDate): Flow<List<LocalTransactionEntity>>

    /**
     * The same days, plus the expense behind each refund and that expense's other refunds.
     * A refund only counts when its expense is known and all its refunds together fit within it.
     */
    @Query("""SELECT * FROM local_transaction WHERE reportDate BETWEEN :from AND :to
        OR id IN (SELECT refundOfId FROM local_transaction WHERE refundOfId IS NOT NULL AND reportDate BETWEEN :from AND :to)
        OR refundOfId IN (SELECT refundOfId FROM local_transaction WHERE refundOfId IS NOT NULL AND reportDate BETWEEN :from AND :to)""")
    abstract fun observeForTotals(from: LocalDate, to: LocalDate): Flow<List<LocalTransactionEntity>>

    @Query("SELECT * FROM local_transaction WHERE refundOfId = :expenseId ORDER BY reportDate, createdAt")
    abstract fun observeRefunds(expenseId: UUID): Flow<List<LocalTransactionEntity>>

    @Query("SELECT * FROM local_transaction WHERE refundOfId = :expenseId")
    protected abstract suspend fun refunds(expenseId: UUID): List<LocalTransactionEntity>

    /** Most used first. "Mum" and "mum" are one. */
    @Query("""SELECT beneficiaryLabel FROM local_transaction WHERE beneficiaryLabel IS NOT NULL
        GROUP BY beneficiaryLabel COLLATE NOCASE ORDER BY COUNT(*) DESC, beneficiaryLabel COLLATE NOCASE""")
    abstract fun observeForLabels(): Flow<List<String>>

    @Query("SELECT * FROM capture_observation WHERE fingerprint = :fingerprint")
    abstract suspend fun observation(fingerprint: String): CaptureObservationEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertTransactionRow(record: LocalTransactionEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertObservationRow(observation: CaptureObservationEntity)

    @Query("SELECT COUNT(*) FROM personal_category")
    protected abstract suspend fun categoryCount(): Int

    /** First run only: archived or renamed categories count, so user changes are never undone. */
    @Transaction
    open suspend fun seedCategories(categories: List<PersonalCategoryEntity>) {
        if (categoryCount() == 0) categories.forEach { insertCategory(it) }
    }

    /** An expense the user typed. It is confirmed by the act of entering it and has no observation. */
    @Transaction
    open suspend fun recordManual(record: LocalTransactionEntity) {
        require(record.reasonCode == MANUAL_ENTRY && record.status == TransactionStatus.CONFIRMED) { "NOT_A_MANUAL_ENTRY" }
        require(record.kind == TransactionKind.EXPENSE) { "NOT_AN_EXPENSE" }
        require(record.sharedId == null && record.shareVersion == null && record.shareState == "private") {
            "NEW_RECORD_MUST_BE_PRIVATE"
        }
        insertTransactionRow(record)
    }

    /** Money back can arrive in parts, but never adds up to more than was paid or comes before the payment. */
    @Transaction
    open suspend fun recordRefund(expenseId: UUID, amountPaise: Long, date: LocalDate, at: Instant): Boolean {
        val expense = transaction(expenseId) ?: return false
        require(expense.kind == TransactionKind.EXPENSE && expense.status == TransactionStatus.CONFIRMED) { "NOT_AN_EXPENSE" }
        require(expense.reasonCode == MANUAL_ENTRY) { "NOT_A_MANUAL_ENTRY" }
        require(!date.isBefore(expense.reportDate)) { "REFUND_BEFORE_EXPENSE" }
        require(Inr.requireAmount(amountPaise) <= expense.amountPaise - refunds(expenseId).sumOf { it.amountPaise }) {
            "REFUND_TOO_LARGE"
        }
        val refund = ManualEntry.refund(expense, amountPaise, date, at)
        insertTransactionRow(refund)
        database.family().refundAdded(expense, refund)
        return true
    }

    @Query("""UPDATE local_transaction SET amountPaise = :amountPaise, merchantLabel = :label, categoryId = :categoryId,
        beneficiaryLabel = :forWhom, reportDate = :date, localVersion = localVersion + 1, updatedAt = :at
        WHERE id = :id AND localVersion = :expectedVersion AND localVersion < 9223372036854775807
        AND reasonCode = '$MANUAL_ENTRY' AND refundOfId IS NULL""")
    protected abstract suspend fun editManualRow(
        id: UUID, amountPaise: Long, label: String?, categoryId: UUID, forWhom: String?, date: LocalDate,
        expectedVersion: Long, at: Instant,
    ): Int

    @Query("""UPDATE local_transaction SET merchantLabel = :label, categoryId = :categoryId, beneficiaryLabel = :forWhom,
        localVersion = localVersion + 1, updatedAt = :at WHERE refundOfId = :expenseId""")
    protected abstract suspend fun updateRefundDetails(
        expenseId: UUID, label: String?, categoryId: UUID, forWhom: String?, at: Instant,
    )

    /** Returns 0 for a stale version, a refund or a detected payment. The household receives the correction too. */
    @Transaction
    open suspend fun editManual(
        id: UUID, amountPaise: Long, label: String?, categoryId: UUID, forWhom: String?, date: LocalDate,
        expectedVersion: Long, at: Instant,
    ): Int {
        Inr.requireAmount(amountPaise)
        label?.let { requireLabel(it, 80) }
        forWhom?.let { requireLabel(it, 40) }
        val before = transaction(id) ?: return 0
        val refunds = refunds(id)
        require(refunds.sumOf { it.amountPaise } <= amountPaise) { "BELOW_REFUNDS" }
        require(refunds.none { it.reportDate.isBefore(date) }) { "REFUND_BEFORE_EXPENSE" }
        val changed = editManualRow(id, amountPaise, label, categoryId, forWhom, date, expectedVersion, at)
        if (changed == 1) {
            updateRefundDetails(id, label, categoryId, forWhom, at)
            database.family().expenseEdited(before)
        }
        return changed
    }

    @Query("""DELETE FROM local_transaction WHERE id = :id AND localVersion = :expectedVersion
        AND reasonCode = '$MANUAL_ENTRY'""")
    protected abstract suspend fun deleteManualRow(id: UUID, expectedVersion: Long): Int

    @Query("DELETE FROM local_transaction WHERE refundOfId = :expenseId")
    protected abstract suspend fun deleteRefunds(expenseId: UUID)

    /** An expense takes its refunds with it: money back for nothing would lower the total. Both leave the household too. */
    @Transaction
    open suspend fun deleteManual(id: UUID, expectedVersion: Long): Int {
        val row = transaction(id)
        if (row == null || row.localVersion != expectedVersion || row.reasonCode != MANUAL_ENTRY) return 0
        for (shared in (refunds(id) + row).mapNotNull { it.sharedId }) database.family().queueRemoval(shared)
        deleteRefunds(id)
        return deleteManualRow(id, expectedVersion)
    }

    @Query("SELECT * FROM repeating_entry")
    abstract fun observeRepeating(): Flow<List<RepeatingEntryEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertRepeatingRow(entry: RepeatingEntryEntity)

    @Transaction
    open suspend fun insertRepeating(entry: RepeatingEntryEntity) {
        requireVisible(entry.categoryId)
        insertRepeatingRow(entry)
    }

    @Query("""UPDATE repeating_entry SET amountPaise = :amountPaise, label = :label, categoryId = :categoryId,
        dayOfMonth = :day, localVersion = localVersion + 1, updatedAt = :at
        WHERE id = :id AND localVersion = :expectedVersion AND localVersion < 9223372036854775807""")
    protected abstract suspend fun editRepeatingRow(
        id: UUID, amountPaise: Long, label: String?, categoryId: UUID, day: Int, expectedVersion: Long, at: Instant,
    ): Int

    @Transaction
    open suspend fun editRepeating(
        id: UUID, amountPaise: Long, label: String?, categoryId: UUID, day: Int, expectedVersion: Long, at: Instant,
    ): Int {
        Inr.requireAmount(amountPaise)
        label?.let { requireLabel(it, 80) }
        MonthlyDue.requireDay(day)
        requireVisible(categoryId)
        return editRepeatingRow(id, amountPaise, label, categoryId, day, expectedVersion, at)
    }

    /** Expenses already confirmed from it stay in the ledger. */
    @Query("DELETE FROM repeating_entry WHERE id = :id AND localVersion = :expectedVersion")
    abstract suspend fun deleteRepeating(id: UUID, expectedVersion: Long): Int

    @Query("UPDATE repeating_entry SET nextMonth = :next, updatedAt = :at WHERE id = :id AND nextMonth = :month")
    protected abstract suspend fun advanceRepeating(id: UUID, month: YearMonth, next: YearMonth, at: Instant): Int

    /** False when that month was already confirmed or skipped, for example by a second tap. */
    suspend fun skipRepeating(id: UUID, month: YearMonth, at: Instant): Boolean =
        advanceRepeating(id, month, month.plusMonths(1), at) == 1

    /** The expense and the month move together, so a month can never be added twice. */
    @Transaction
    open suspend fun confirmRepeating(id: UUID, month: YearMonth, record: LocalTransactionEntity): Boolean {
        if (!skipRepeating(id, month, record.createdAt)) return false
        recordManual(record)
        return true
    }

    /** For a normalized detected event or approved statement row. Typed entries use [recordManual]. */
    @Transaction
    open suspend fun recordDetected(record: LocalTransactionEntity, observation: CaptureObservationEntity): ObservationCommit {
        require(record.sharedId == null && record.shareVersion == null && record.shareState == "private") {
            "NEW_RECORD_MUST_BE_PRIVATE"
        }
        require(observation.transactionId == record.id && observation.outcome == ObservationOutcome.CAPTURED) {
            "OBSERVATION_RECORD_MISMATCH"
        }
        this.observation(observation.fingerprint)?.let { return ObservationCommit(false, it.transactionId) }
        insertTransactionRow(record)
        insertObservationRow(observation)
        return ObservationCommit(true, record.id)
    }

    /** Duplicate evidence must not overwrite the record's manual category/merchant corrections. */
    @Transaction
    open suspend fun attachDuplicate(observation: CaptureObservationEntity): ObservationCommit {
        require(observation.transactionId != null && observation.outcome == ObservationOutcome.DUPLICATE) {
            "INVALID_DUPLICATE_OBSERVATION"
        }
        this.observation(observation.fingerprint)?.let { return ObservationCommit(false, it.transactionId) }
        insertObservationRow(observation)
        return ObservationCommit(true, observation.transactionId)
    }

    @Transaction
    open suspend fun recordUnsupported(observation: CaptureObservationEntity): Boolean {
        require(observation.transactionId == null && observation.outcome in setOf(ObservationOutcome.UNSUPPORTED, ObservationOutcome.IGNORED)) {
            "INVALID_UNSUPPORTED_OBSERVATION"
        }
        if (this.observation(observation.fingerprint) != null) return false
        insertObservationRow(observation)
        return true
    }

    /** Category correction is not existence confirmation, and never changes an existing cloud share. */
    @Query("""UPDATE local_transaction SET categoryId = :categoryId, localVersion = localVersion + 1, updatedAt = :at
        WHERE id = :id AND localVersion = :expectedVersion AND localVersion < 9223372036854775807""")
    abstract suspend fun changeCategory(id: UUID, categoryId: UUID?, expectedVersion: Long, at: Instant): Int

    @Query("""UPDATE local_transaction SET status = 'excluded', localVersion = localVersion + 1, updatedAt = :at
        WHERE id = :id AND localVersion = :expectedVersion AND localVersion < 9223372036854775807""")
    abstract suspend fun exclude(id: UUID, expectedVersion: Long, at: Instant): Int
}
