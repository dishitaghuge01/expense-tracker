package dev.expensetracker.prototype.data.ledger

import dev.expensetracker.model.TransactionKind
import dev.expensetracker.model.TransactionStatus
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** reasonCode of a typed expense. Only these rows may have their amount or date corrected. */
internal const val MANUAL_ENTRY = "MANUAL_ENTRY"

internal object ManualEntry {
    /** Blank means no note. Invalid text still fails [requireLabel] when the row is built. */
    fun cleanLabel(typed: String): String? =
        Normalizer.normalize(typed, Normalizer.Form.NFC).trim().ifEmpty { null }

    fun create(amountPaise: Long, categoryId: UUID, typedLabel: String, date: LocalDate, now: Instant, forWhom: String = "") =
        LocalTransactionEntity(
            id = UUID.randomUUID(), accountId = null, amountPaise = amountPaise, kind = TransactionKind.EXPENSE,
            // The user picks a day, not a time, so no event instant is invented.
            reportDate = date, occurredAt = null, observedAt = now, dateSource = "manual",
            merchantLabel = cleanLabel(typedLabel), categoryId = categoryId, beneficiaryLabel = cleanLabel(forWhom), confidence = "manual",
            reasonCode = MANUAL_ENTRY, status = TransactionStatus.CONFIRMED, createdAt = now, updatedAt = now,
        )

    /** Money back for [expense]. It carries the expense's details, so it can be found and totalled with it. */
    fun refund(expense: LocalTransactionEntity, amountPaise: Long, date: LocalDate, now: Instant) = expense.copy(
        id = UUID.randomUUID(), amountPaise = amountPaise, kind = TransactionKind.REFUND, reportDate = date,
        occurredAt = null, observedAt = now, refundOfId = expense.id, localVersion = 1, sharedId = null, shareVersion = null,
        shareState = "private", createdAt = now, updatedAt = now,
    )
}
