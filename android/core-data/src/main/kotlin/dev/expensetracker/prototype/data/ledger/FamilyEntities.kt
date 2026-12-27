package dev.expensetracker.prototype.data.ledger

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.expensetracker.model.Inr
import dev.expensetracker.model.TransactionKind
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/*
 * This phone's copy of the shared household. The server decides what is in it, and it can be thrown away and fetched
 * again at any time. There are no foreign keys: things arrive in the order they last changed, so an expense can come
 * before its category.
 */

/** At most one row: the household this person belongs to, and how far its changes have been read. */
@Entity(tableName = "family_household")
data class FamilyHouseholdEntity(
    @PrimaryKey val id: UUID, val name: String, val role: String, val memberId: UUID, val cursor: Long = 0,
)

@Entity(tableName = "family_member")
data class FamilyMemberEntity(@PrimaryKey val id: UUID, val alias: String, val role: String)

@Entity(tableName = "family_category")
data class FamilyCategoryEntity(
    @PrimaryKey val id: UUID, val name: String, val seedCode: String?, val archived: Boolean, val version: Long,
)

@Entity(tableName = "family_budget", primaryKeys = ["categoryId", "month"])
data class FamilyBudgetEntity(val categoryId: UUID, val month: YearMonth, val limitPaise: Long, val version: Long) {
    init { Inr.requireAmount(limitPaise) }
}

@Entity(tableName = "family_transaction", indices = [Index("reportDate"), Index("refundOfId")])
data class FamilyTransactionEntity(
    @PrimaryKey val id: UUID, val payerMemberId: UUID, val kind: TransactionKind, val amountPaise: Long,
    val reportDate: LocalDate, val label: String?, val categoryId: UUID, val forWhom: String?, val refundOfId: UUID?,
    val version: Long,
) {
    init { Inr.requireAmount(amountPaise) }
}

/**
 * A change waiting to be sent, oldest first. Until [baseVersion] is set it was never sent and may still be replaced.
 * After that it is repeated exactly as it was, because the server may already have applied it.
 */
@Entity(tableName = "family_outbox", indices = [Index(value = ["mutationId"], unique = true), Index("itemKey")])
data class FamilyOutboxEntity(
    @PrimaryKey(autoGenerate = true) val position: Long = 0,
    val mutationId: UUID,
    val entity: String,
    val itemKey: String,
    /** The new contents as JSON. Null takes the item away. */
    val value: String?,
    val baseVersion: Long? = null,
    /** Why the server refused it. It then waits for the user instead of being sent again. */
    val refusal: String? = null,
)
