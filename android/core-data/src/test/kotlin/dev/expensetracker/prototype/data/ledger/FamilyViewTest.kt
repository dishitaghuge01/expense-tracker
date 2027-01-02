package dev.expensetracker.prototype.data.ledger

import dev.expensetracker.model.TransactionKind
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyViewTest {
    private val december = YearMonth.of(2026, 12)
    private val ravi = FamilyMemberEntity(UUID.randomUUID(), "Ravi", "owner")
    private val asha = FamilyMemberEntity(UUID.randomUUID(), "Asha", "member")
    private val food = FamilyCategoryEntity(UUID.randomUUID(), "Groceries", "groceries", false, 1)
    private val home = FamilyHouseholdEntity(UUID.randomUUID(), "घर", "member", asha.id)

    private fun sent(payer: FamilyMemberEntity, paise: Long, day: Int = 5, refundOf: UUID? = null, month: Int = 12) = FamilyTransactionEntity(
        UUID.randomUUID(), payer.id, if (refundOf == null) TransactionKind.EXPENSE else TransactionKind.REFUND, paise,
        LocalDate.of(2026, month, day), "note $paise", food.id, null, refundOf, 1,
    )

    private fun change(id: UUID, paise: Long?, refusal: String? = null) = FamilyOutboxEntity(
        mutationId = UUID.randomUUID(), entity = "transaction", itemKey = id.toString(), refusal = refusal,
        value = paise?.let {
            FamilyApi.json.encodeToString(SharedExpense.serializer(), SharedExpense("expense", it, "2026-12-09", "Milk", food.id.toString()))
        },
    )

    private fun view(sent: List<FamilyTransactionEntity>, outbox: List<FamilyOutboxEntity> = emptyList(), month: YearMonth = december) =
        Family.view(home, listOf(ravi, asha), listOf(food), sent, outbox, month)

    @Test fun `everyone's expenses count once and a refund counts in its own month`() {
        val shoes = sent(ravi, 100_000, month = 11)
        val all = listOf(shoes, sent(ravi, 30_000, refundOf = shoes.id), sent(asha, 50_000, day = 6))
        val december = view(all)
        assertEquals(20_000, december.netPaise)
        assertEquals(listOf("Asha", "Ravi"), december.entries.map { it.payer })
        assertEquals(listOf(true, false), december.entries.map { it.mine })
        assertEquals(100_000, view(all, month = YearMonth.of(2026, 11)).netPaise)
        assertEquals(listOf("Asha" to true, "Ravi" to false), december.members.map { it.name to it.me })
        assertFalse(december.owner)
    }

    @Test fun `each person's total is their own and together they make the family's`() {
        val meera = FamilyMemberEntity(UUID.randomUUID(), "Meera", "member")
        val shoes = sent(ravi, 100_000)
        val all = listOf(shoes, sent(ravi, 30_000, refundOf = shoes.id), sent(asha, 50_000, day = 6), sent(asha, 9_000, month = 11))
        val seen = Family.view(home, listOf(ravi, meera, asha), listOf(food), all, listOf(change(UUID.randomUUID(), 200)), december)
        assertEquals(listOf("Asha" to 50_200L, "Meera" to 0L, "Ravi" to 70_000L), seen.people.map { it.name to it.netPaise })
        assertEquals(seen.netPaise, seen.people.sumOf { it.netPaise })
        assertEquals(listOf(december, YearMonth.of(2026, 11)), seen.months)
    }

    @Test fun `you are always number 0 and everyone else keeps one number`() {
        val meera = FamilyMemberEntity(UUID.randomUUID(), "Meera", "member")
        fun numbers(members: List<FamilyMemberEntity>) =
            Family.view(home, members, listOf(food), listOf(sent(ravi, 500)), emptyList(), december).let { seen ->
                assertEquals(seen.members.single { it.name.startsWith("Ravi") }.number, seen.entries.single().number)
                seen.members.associate { it.id to it.number }
            }
        val before = numbers(listOf(ravi, asha, meera))
        assertEquals(0, before[asha.id])
        assertEquals(setOf(0, 1, 2), before.values.toSet())
        assertEquals(before, numbers(listOf(meera, ravi.copy(alias = "Ravindra"), asha)))
    }

    @Test fun `my unsent changes show at once and say so`() {
        val corrected = sent(asha, 50_000)
        val gone = sent(asha, 7_000)
        val its = sent(asha, 1_000, refundOf = gone.id)
        val new = UUID.randomUUID()
        val seen = view(listOf(corrected, gone, its), listOf(change(corrected.id, 60_000), change(gone.id, null), change(new, 200)))
        assertEquals(60_200, seen.netPaise)
        assertEquals(3, seen.waiting)
        assertTrue(seen.entries.all { it.waiting && it.mine && it.payer == "Asha" && it.categoryName == "Groceries" })
        // The later of two changes to the same thing.
        assertEquals(900, view(emptyList(), listOf(change(new, 200), change(new, 900))).netPaise)
    }

    @Test fun `a refused change leaves the family's version and is listed`() {
        val milk = sent(asha, 50_000)
        val seen = view(listOf(milk), listOf(change(milk.id, 60_000, "INVALID_LABEL"), change(UUID.randomUUID(), null, "FORBIDDEN")))
        assertEquals(50_000, seen.netPaise)
        assertEquals(0, seen.waiting)
        assertEquals(listOf(RefusedChange(60_000, "Milk", "INVALID_LABEL"), RefusedChange(null, null, "FORBIDDEN")), seen.refused)
    }

    @Test fun `a refusal says whether the family has an older version`() {
        val milk = sent(asha, 50_000)
        val new = UUID.randomUUID()
        val outbox = listOf(change(milk.id, 60_000, "INVALID_LABEL"), change(new, 700, "FORBIDDEN"), change(UUID.randomUUID(), 800))
        assertEquals(
            mapOf(milk.id to Refusal("INVALID_LABEL", older = true), new to Refusal("FORBIDDEN", older = false)),
            Family.refusals(listOf(milk, sent(ravi, 100)), outbox),
        )
    }

    @Test fun `someone whose name has not arrived is still counted`() {
        val seen = Family.view(home, emptyList(), emptyList(), listOf(sent(ravi, 500)), emptyList(), december)
        assertEquals("Someone" to 500L, seen.entries.single().payer to seen.netPaise)
        assertEquals(listOf(PersonTotal("Someone", null, 500)), seen.people)
    }

    @Test fun `names are tidied and must fit`() {
        assertEquals("Asha", Family.clean("  Asha ", 40))
        for (bad in listOf("", "   ", "a".repeat(41))) {
            assertEquals("INVALID_NAME", assertThrows(IllegalArgumentException::class.java) { Family.clean(bad, 40) }.message)
        }
    }
}
