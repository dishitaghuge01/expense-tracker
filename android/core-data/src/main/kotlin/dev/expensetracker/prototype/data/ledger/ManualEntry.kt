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

    fun create(amountPaise: Long, categoryId: UUID, typedLabel: String, date: LocalDate, now: Instant) =
        LocalTransactionEntity(
            id = UUID.randomUUID(), accountId = null, amountPaise = amountPaise, kind = TransactionKind.EXPENSE,
            // The user picks a day, not a time, so no event instant is invented.
            reportDate = date, occurredAt = null, observedAt = now, dateSource = "manual",
            merchantLabel = cleanLabel(typedLabel), categoryId = categoryId, confidence = "manual",
            reasonCode = MANUAL_ENTRY, status = TransactionStatus.CONFIRMED, createdAt = now, updatedAt = now,
        )
}
