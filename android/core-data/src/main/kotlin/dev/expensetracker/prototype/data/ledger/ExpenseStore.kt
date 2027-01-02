package dev.expensetracker.prototype.data.ledger

import android.content.Context
import dev.expensetracker.model.Accounting
import dev.expensetracker.model.AccountingRecord
import dev.expensetracker.model.AmountInput
import dev.expensetracker.model.BudgetThresholds
import dev.expensetracker.model.ExpenseSheet
import dev.expensetracker.model.LedgerKey
import dev.expensetracker.model.LedgerKind
import dev.expensetracker.model.MonthlyDue
import dev.expensetracker.model.ReportingDates
import dev.expensetracker.model.TransactionKind
import dev.expensetracker.model.TransactionStatus
import dev.expensetracker.prototype.data.EncryptedDatabaseHandle
import java.io.File
import java.io.InputStream
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class CategoryChoice(val id: UUID, val name: String)
data class ExpenseEntry(
    val id: UUID, val amountPaise: Long, val note: String?, val categoryId: UUID?, val categoryName: String?,
    val date: LocalDate, val version: Long, val forWhom: String? = null,
    /** The expense this money came back for. Null for an ordinary expense. */
    val refundOf: UUID? = null,
    /** Its ID in the family's list. Null for an expense that is only yours. */
    val sharedId: UUID? = null,
) {
    val shared: Boolean get() = sharedId != null
    /** What it does to the total: a refund lowers it. */
    val effectPaise: Long get() = if (refundOf == null) amountPaise else -amountPaise
}
data class RepeatingExpense(
    val id: UUID, val amountPaise: Long, val note: String?, val categoryId: UUID, val categoryName: String?,
    val dayOfMonth: Int, val nextDue: LocalDate, val version: Long,
)
data class CategoryTotal(val categoryId: UUID?, val name: String?, val netPaise: Long, val limitPaise: Long? = null)
data class Category(val id: UUID, val name: String, val hidden: Boolean)
data class CategoryLimit(val categoryId: UUID, val name: String, val limitPaise: Long?)
data class BudgetAlert(val categoryId: UUID, val name: String, val threshold: Int)
data class ExportMonth(val month: YearMonth, val entries: Int)
data class MonthView(
    val netPaise: Long, val categories: List<CategoryTotal>, val entries: List<ExpenseEntry>, val refundsPaise: Long = 0,
)
data class DayTotal(val date: LocalDate, val netPaise: Long)
/** Monday to Sunday. [days] always has all seven. */
data class WeekView(
    val netPaise: Long, val weekBeforePaise: Long, val days: List<DayTotal>, val categories: List<CategoryTotal>,
    val entries: List<ExpenseEntry>,
)
/** Everything set must match. [words] are looked for in the note, category, person and amount. */
data class EntryFilter(
    val words: String = "", val categoryId: UUID? = null, val forWhom: String? = null, val month: YearMonth? = null,
)
data class FoundEntries(val netPaise: Long, val entries: List<ExpenseEntry>)

/** The app's one entry point to saved expenses. Keeps Room and encryption types out of the screens. */
class ExpenseStore internal constructor(
    context: Context, private val clock: Clock, private val subject: String, private val afterChange: () -> Unit,
) {
    /** [afterChange] runs after anything that can raise spending. */
    constructor(context: Context, afterChange: () -> Unit) : this(context, Clock.systemUTC(), LOCAL_SUBJECT, afterChange)

    private val application = context.applicationContext
    private val opening = Mutex()
    // Held for the life of the process; the tile, widget and home screen all share it.
    private var handle: EncryptedDatabaseHandle<LocalLedgerDatabase>? = null

    private suspend fun ledger(): LocalLedgerDao = database().ledger()

    private suspend fun database(): LocalLedgerDatabase = opening.withLock {
        handle ?: withContext(Dispatchers.IO) {
            LocalLedgerDatabase.open(application, subject).also { opened ->
                try {
                    opened.database.ledger().seedCategories(
                        BASE_CATEGORIES.map { (code, name) -> PersonalCategoryEntity(UUID.randomUUID(), code, name) },
                    )
                } catch (failure: Exception) {
                    opened.close()
                    throw failure
                }
            }
        }.also { handle = it }
    }.database

    fun today(): LocalDate = ReportingDates.today(clock)

    /**
     * Most used in the last 90 days first, so the usual choice stays under the thumb.
     * The order is fixed while a form is open. [keep] stays on offer even if hidden, so an old expense can be corrected.
     */
    fun observeChoices(keep: UUID? = null): Flow<List<CategoryChoice>> = flow {
        val dao = ledger()
        val today = today()
        val uses = dao.observeTransactions(today.minusDays(90), today).first()
            .filter { it.refundOfId == null }.groupingBy { it.categoryId }.eachCount()
        emitAll(
            dao.observeCategories().map { all ->
                all.filter { it.archivedAt == null || it.id == keep }
                    .sortedWith(compareByDescending<PersonalCategoryEntity> { uses[it.id] ?: 0 }.thenBy { usualPlace(it.seedCode) })
                    .map { CategoryChoice(it.id, it.name) }
            },
        )
    }

    suspend fun categories(): List<CategoryChoice> = observeChoices().first()

    /** Everything the user can manage, by name. */
    fun observeCategories(): Flow<List<Category>> = flow {
        emitAll(ledger().observeCategories().map { all -> all.map { Category(it.id, it.name, hidden = it.archivedAt != null) } })
    }

    suspend fun addCategory(name: String) =
        ledger().addNamedCategory(PersonalCategoryEntity(UUID.randomUUID(), seedCode = null, name = CategoryName.clean(name)))

    /** Past expenses show the new name as well. */
    suspend fun renameCategory(id: UUID, name: String) {
        ledger().giveCategoryName(id, CategoryName.clean(name))
    }

    /** It is no longer offered and its limit stops, but its expenses stay. */
    suspend fun hideCategory(id: UUID) {
        ledger().hideCategory(id, clock.instant())
    }

    suspend fun bringBackCategory(id: UUID) {
        ledger().restoreCategory(id)
    }

    /** The household, reached through [connection]. Make one and keep it. */
    fun family(connection: FamilyConnection) = Family(connection, ::database)

    /** Returns the new entry's ID; its version is 1 until edited. With [share] it is saved and shared, or neither. */
    suspend fun add(
        amountPaise: Long, categoryId: UUID, note: String, date: LocalDate, forWhom: String = "", share: Boolean = false,
    ): UUID {
        requireNotFuture(date)
        val record = ManualEntry.create(amountPaise, categoryId, note, date, clock.instant(), forWhom)
        if (share) database().family().recordShared(record) else ledger().recordManual(record)
        afterChange()
        return record.id
    }

    /** False when the entry changed or disappeared since it was shown. */
    suspend fun edit(
        entry: ExpenseEntry, amountPaise: Long, categoryId: UUID, note: String, date: LocalDate,
        forWhom: String = entry.forWhom.orEmpty(),
    ): Boolean {
        requireNotFuture(date)
        val changed = ledger().editManual(
            entry.id, amountPaise, ManualEntry.cleanLabel(note), categoryId, ManualEntry.cleanLabel(forWhom), date,
            entry.version, clock.instant(),
        ) == 1
        if (changed) afterChange()
        return changed
    }

    /** Deleting an expense also deletes its refunds. */
    suspend fun delete(id: UUID, version: Long): Boolean = ledger().deleteManual(id, version) == 1

    /** Money that came back for [expense]. It lowers the month it arrived in, not the month of the expense. */
    suspend fun addRefund(expense: ExpenseEntry, amountPaise: Long, date: LocalDate): Boolean {
        requireNotFuture(date)
        return ledger().recordRefund(expense.id, amountPaise, date, clock.instant())
    }

    /** Spending goes back up, so a limit may now be reached. */
    suspend fun removeRefund(refund: ExpenseEntry): Boolean {
        require(refund.refundOf != null) { "NOT_A_REFUND" }
        return delete(refund.id, refund.version).also { if (it) afterChange() }
    }

    /** Oldest first. */
    fun observeRefunds(expense: UUID): Flow<List<ExpenseEntry>> = flow {
        val names = ledger().allCategories().associate { it.id to it.name }
        emitAll(ledger().observeRefunds(expense).map { all -> all.map { entry(it, names) } })
    }

    suspend fun expense(id: UUID): ExpenseEntry? = ledger().transaction(id)?.let { row ->
        entry(row, ledger().allCategories().associate { it.id to it.name })
    }

    /** Everyone an expense was marked for, most used first. */
    fun observeForLabels(): Flow<List<String>> = flow { emitAll(ledger().observeForLabels()) }

    /** Newest first, with what the found entries add up to. */
    fun search(filter: EntryFilter): Flow<FoundEntries> = flow {
        val dao = ledger()
        val from = filter.month?.atDay(1) ?: FIRST_DAY
        emitAll(
            combine(dao.observeTransactions(from, filter.month?.atEndOfMonth() ?: today()), dao.observeCategories()) { rows, all ->
                val found = entries(rows, all.associate { it.id to it.name }).filter { matches(it, filter) }
                FoundEntries(found.sumOf { it.effectPaise }, found)
            },
        )
    }

    /** The week that [day] falls in. */
    fun observeWeek(day: LocalDate): Flow<WeekView> = flow {
        val dao = ledger()
        val monday = ReportingDates.weekStart(day)
        emitAll(
            combine(dao.observeForTotals(monday.minusDays(7), monday.plusDays(6)), dao.observeCategories()) { rows, all ->
                weekView(monday, rows, all.associate { it.id to it.name })
            },
        )
    }

    fun observeMonth(month: YearMonth): Flow<MonthView> = flow {
        val dao = ledger()
        emitAll(
            combine(
                dao.observeForTotals(month.atDay(1), month.atEndOfMonth()), dao.observeCategories(),
                dao.observeBudgetsInForce(month),
            ) { records, categories, budgets ->
                val hidden = categories.filter { it.archivedAt != null }.map { it.id }.toSet()
                monthView(
                    month, records, categories.associate { it.id to it.name },
                    budgets.filter { it.categoryId !in hidden }.associate { it.categoryId to it.limitPaise },
                )
            },
        )
    }

    /** Every category with its limit for the current month, if it has one. */
    fun observeLimits(): Flow<List<CategoryLimit>> = flow {
        val dao = ledger()
        emitAll(
            combine(dao.observeActiveCategories(), dao.observeBudgetsInForce(YearMonth.from(today()))) { categories, budgets ->
                val limits = budgets.associate { it.categoryId to it.limitPaise }
                categories.map { CategoryLimit(it.id, it.name, limits[it.id]) }
            },
        )
    }

    /** Applies from this month on. Spending already past it is on the screen, so it does not alert as well. */
    suspend fun setLimit(categoryId: UUID, limitPaise: Long) {
        ledger().setBudget(PersonalBudgetEntity(categoryId, YearMonth.from(today()), limitPaise, clock.instant()))
        takeBudgetAlerts(categoryId)
    }

    suspend fun removeLimit(categoryId: UUID) {
        ledger().removeBudget(categoryId)
    }

    /** Alerts not yet given this month, now recorded as given. Only the highest one per category. */
    suspend fun takeBudgetAlerts(only: UUID? = null): List<BudgetAlert> {
        val database = database()
        val month = YearMonth.from(today())
        val view = observeMonth(month).first()
        return database.ledger().observeBudgetsInForce(month).first().mapNotNull { budget ->
            if (only != null && budget.categoryId != only) return@mapNotNull null
            val name = database.ledger().category(budget.categoryId)?.takeIf { it.archivedAt == null }?.name
                ?: return@mapNotNull null
            val spent = view.categories.first { it.categoryId == budget.categoryId }.netPaise
            BudgetThresholds.reached(budget.limitPaise, spent).filter {
                database.preferences().tryRecordBudgetAlert(
                    BudgetAlertEntity(ledgerKey, budget.categoryId, month, it, clock.instant()),
                )
            }.maxOrNull()?.let { BudgetAlert(budget.categoryId, name, it) }
        }
    }

    suspend fun contents(): LedgerContents = database().let { withContext(Dispatchers.IO) { LedgerBackup.contents(it) } }

    /** Writes everything into [destination], locked with [password]. */
    suspend fun makeBackup(password: String, destination: File) = database().let {
        withContext(Dispatchers.IO) { LedgerBackup.make(application, it, password, clock.instant(), destination) }
    }

    /** Checks a backup and copies its still-locked contents to [copy]. Returns when it was made. */
    suspend fun readBackup(input: InputStream, copy: File): Instant =
        withContext(Dispatchers.IO) { LedgerBackup.read(input, copy) }

    suspend fun backupContents(copy: File, password: String): LedgerContents =
        withContext(Dispatchers.IO) { LedgerBackup.contents(application, copy, password) }

    /** Replaces everything on this phone, or changes nothing if it fails. */
    suspend fun restoreBackup(copy: File, password: String) = database().let {
        withContext(Dispatchers.IO) { LedgerBackup.restore(application, copy, password, it) }
    }

    /** Months that have expenses, newest first. */
    suspend fun exportMonths(): List<ExportMonth> = exportable(null)
        .groupingBy { YearMonth.from(it.reportDate) }.eachCount()
        .map { (month, count) -> ExportMonth(month, count) }.sortedByDescending { it.month }

    /** One month, or everything when [month] is null, oldest first. The result is not protected in any way. */
    suspend fun exportCsv(month: YearMonth?): String {
        val names = ledger().allCategories().associate { it.id to it.name }
        return ExpenseSheet.csv(
            exportable(month).sortedWith(compareBy({ it.reportDate }, { it.createdAt }))
                .map {
                    ExpenseSheet.Row(
                        it.reportDate, it.amountPaise, names[it.categoryId], it.merchantLabel, it.beneficiaryLabel,
                        refund = it.kind == TransactionKind.REFUND,
                    )
                },
        )
    }

    /** The same entries the home screen lists. */
    private suspend fun exportable(month: YearMonth?): List<LocalTransactionEntity> =
        ledger().observeTransactions(month?.atDay(1) ?: FIRST_DAY, month?.atEndOfMonth() ?: today()).first()
            .filter { it.status == TransactionStatus.CONFIRMED && it.reasonCode == MANUAL_ENTRY }

    internal suspend fun close() = opening.withLock {
        handle?.close()
        handle = null
    }

    /** Soonest first. An entry is waiting for the user once [RepeatingExpense.nextDue] has arrived. */
    fun observeRepeating(): Flow<List<RepeatingExpense>> = flow {
        val dao = ledger()
        emitAll(
            combine(dao.observeRepeating(), dao.observeCategories()) { entries, categories ->
                val names = categories.associate { it.id to it.name }
                entries.map {
                    RepeatingExpense(
                        it.id, it.amountPaise, it.label, it.categoryId, names[it.categoryId], it.dayOfMonth, it.nextDue,
                        it.localVersion,
                    )
                }.sortedWith(compareBy({ it.nextDue }, { it.note ?: it.categoryName }))
            },
        )
    }

    suspend fun addRepeating(amountPaise: Long, categoryId: UUID, note: String, dayOfMonth: Int) {
        val now = clock.instant()
        MonthlyDue.requireDay(dayOfMonth)
        ledger().insertRepeating(
            RepeatingEntryEntity(
                id = UUID.randomUUID(), amountPaise = amountPaise, label = ManualEntry.cleanLabel(note),
                categoryId = categoryId, dayOfMonth = dayOfMonth, nextMonth = MonthlyDue.firstMonth(today(), dayOfMonth),
                createdAt = now, updatedAt = now,
            ),
        )
    }

    /** False when it changed or disappeared since it was shown. */
    suspend fun editRepeating(
        entry: RepeatingExpense, amountPaise: Long, categoryId: UUID, note: String, dayOfMonth: Int,
    ): Boolean = ledger().editRepeating(
        entry.id, amountPaise, ManualEntry.cleanLabel(note), categoryId, dayOfMonth, entry.version, clock.instant(),
    ) == 1

    suspend fun deleteRepeating(entry: RepeatingExpense): Boolean = ledger().deleteRepeating(entry.id, entry.version) == 1

    /** Adds this month's expense. The amount, category, note and date may differ from the usual ones. */
    suspend fun confirmRepeating(
        entry: RepeatingExpense, amountPaise: Long, categoryId: UUID, note: String, date: LocalDate, forWhom: String = "",
    ): Boolean {
        requireNotFuture(entry.nextDue)
        requireNotFuture(date)
        val record = ManualEntry.create(amountPaise, categoryId, note, date, clock.instant(), forWhom)
        return ledger().confirmRepeating(entry.id, YearMonth.from(entry.nextDue), record).also { if (it) afterChange() }
    }

    suspend fun skipRepeating(entry: RepeatingExpense): Boolean {
        requireNotFuture(entry.nextDue)
        return ledger().skipRepeating(entry.id, YearMonth.from(entry.nextDue), clock.instant())
    }

    private fun requireNotFuture(date: LocalDate) = require(!date.isAfter(today())) { "FUTURE_DATE" }

    companion object {
        const val MIN_BACKUP_PASSWORD = LedgerBackup.MIN_PASSWORD

        /** Until Google sign-in exists there is one local ledger; sign-in must adopt it, not start empty. */
        private const val LOCAL_SUBJECT = "local-device-owner"
        private val FIRST_DAY = LocalDate.of(1, 1, 1)
        private val ledgerKey = LedgerKey(LedgerKind.PERSONAL, UUID(0, 0))

        internal val BASE_CATEGORIES = listOf(
            "groceries" to "Groceries", "eating_out" to "Eating out", "transport" to "Transport",
            "shopping" to "Shopping", "utilities" to "Utilities", "housing" to "Housing",
            "healthcare" to "Healthcare", "education" to "Education", "family_support" to "Family support",
            "other" to "Other",
        )

        /** The user's own categories come after the built-in ones, but before "Other". */
        private fun usualPlace(seedCode: String?): Int {
            val place = BASE_CATEGORIES.indexOfFirst { it.first == seedCode }
            return when {
                seedCode == BASE_CATEGORIES.last().first -> BASE_CATEGORIES.size
                place < 0 -> BASE_CATEGORIES.lastIndex
                else -> place
            }
        }

        internal fun monthView(
            month: YearMonth, records: List<LocalTransactionEntity>, names: Map<UUID, String>,
            limits: Map<UUID, Long> = emptyMap(),
        ): MonthView {
            val summary = Accounting.summarize(ledgerKey, month, records.map(::accounting))
            return MonthView(
                netPaise = summary.totals.netPaise,
                categories = (
                    summary.categories.map { (id, totals) -> CategoryTotal(id, names[id], totals.netPaise, limits[id]) } +
                        // A limit with nothing spent yet still shows what is left.
                        limits.filterKeys { it in names && it !in summary.categories }
                            .map { (id, limit) -> CategoryTotal(id, names[id], 0, limit) }
                    ).sortedByDescending { it.netPaise },
                entries = entries(records.filter { YearMonth.from(it.reportDate) == month }, names),
                refundsPaise = summary.totals.refundsPaise,
            )
        }

        internal fun weekView(monday: LocalDate, records: List<LocalTransactionEntity>, names: Map<UUID, String>): WeekView {
            val projected = records.map(::accounting)
            fun spending(from: LocalDate, to: LocalDate) = Accounting.summarize(ledgerKey, from..to, projected)
            val sunday = monday.plusDays(6)
            val week = spending(monday, sunday)
            return WeekView(
                netPaise = week.totals.netPaise,
                weekBeforePaise = spending(monday.minusDays(7), monday.minusDays(1)).totals.netPaise,
                days = (0L..6L).map { monday.plusDays(it) }.map { DayTotal(it, spending(it, it).totals.netPaise) },
                categories = week.categories.map { (id, totals) -> CategoryTotal(id, names[id], totals.netPaise) }
                    .sortedByDescending { it.netPaise },
                entries = entries(records.filter { it.reportDate in monday..sunday }, names),
            )
        }

        internal fun matches(entry: ExpenseEntry, filter: EntryFilter): Boolean {
            if (filter.categoryId != null && entry.categoryId != filter.categoryId) return false
            if (filter.forWhom != null && !filter.forWhom.equals(entry.forWhom, ignoreCase = true)) return false
            val amount = AmountInput.text(entry.amountPaise)
            val texts = listOfNotNull(entry.note, entry.categoryName, entry.forWhom, "refund".takeIf { entry.refundOf != null })
            return ManualEntry.cleanLabel(filter.words).orEmpty().split(' ').filter { it.isNotEmpty() }.all { word ->
                texts.any { it.contains(word, ignoreCase = true) } || amount.startsWith(word.replace(",", "").removePrefix("₹"))
            }
        }

        /** Newest first. */
        private fun entries(records: List<LocalTransactionEntity>, names: Map<UUID, String>): List<ExpenseEntry> =
            records.filter { it.status == TransactionStatus.CONFIRMED && it.reasonCode == MANUAL_ENTRY }
                .sortedWith(compareByDescending<LocalTransactionEntity> { it.reportDate }.thenByDescending { it.createdAt })
                .map { entry(it, names) }

        private fun entry(row: LocalTransactionEntity, names: Map<UUID, String>) = ExpenseEntry(
            row.id, row.amountPaise, row.merchantLabel, row.categoryId, names[row.categoryId], row.reportDate,
            row.localVersion, row.beneficiaryLabel, row.refundOfId, row.sharedId,
        )

        private fun accounting(row: LocalTransactionEntity) = AccountingRecord(
            id = row.id, ledger = ledgerKey, payerId = ledgerKey.id, kind = row.kind, amountPaise = row.amountPaise,
            reportDate = row.reportDate, categoryId = row.categoryId, status = row.status, refundOfId = row.refundOfId,
        )
    }
}
