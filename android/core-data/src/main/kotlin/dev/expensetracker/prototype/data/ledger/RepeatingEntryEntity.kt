package dev.expensetracker.prototype.data.ledger

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.expensetracker.model.Inr
import dev.expensetracker.model.MonthlyDue
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Something paid every month. It only offers an expense; the user confirms or skips each month. */
@Entity(
    tableName = "repeating_entry",
    foreignKeys = [ForeignKey(entity = PersonalCategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"])],
    indices = [Index("categoryId")],
)
data class RepeatingEntryEntity(
    @PrimaryKey val id: UUID,
    val amountPaise: Long,
    val label: String?,
    val categoryId: UUID,
    val dayOfMonth: Int,
    /** The earliest month neither confirmed nor skipped. It only moves forward. */
    val nextMonth: YearMonth,
    val localVersion: Long = 1,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    init {
        Inr.requireAmount(amountPaise)
        label?.let { requireLabel(it, 80) }
        MonthlyDue.requireDay(dayOfMonth)
        require(localVersion > 0) { "INVALID_VERSION" }
    }

    val nextDue: LocalDate get() = MonthlyDue.date(nextMonth, dayOfMonth)
}
