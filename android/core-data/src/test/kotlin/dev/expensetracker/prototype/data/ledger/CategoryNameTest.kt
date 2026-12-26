package dev.expensetracker.prototype.data.ledger

import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CategoryNameTest {
    private fun refusal(action: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { action() }.message

    @Test fun `names are tidied and any script or emoji works`() {
        assertEquals("Pet food", CategoryName.clean("  Pet \t  food "))
        assertEquals("Caf\u00e9", CategoryName.clean("Cafe\u0301"))
        for (name in listOf("किराना", "🐶", "👨‍👩‍👧", "x".repeat(30))) assertEquals(name, CategoryName.clean(name))
    }

    @Test fun `empty invisible long and sensitive names are refused`() {
        for (name in listOf("", "   ", "\u200b", "\u200d\u2060")) assertEquals("CATEGORY_NAME_MISSING", refusal { CategoryName.clean(name) })
        assertEquals("CATEGORY_NAME_TOO_LONG", refusal { CategoryName.clean("x".repeat(31)) })
        for (name in listOf("9876543210", "someone@bank")) assertEquals("SENSITIVE_LABEL", refusal { CategoryName.clean(name) })
        assertEquals("INVALID_LABEL", refusal { CategoryName.clean("a\u0000b") })
    }

    @Test fun `a name is used once whatever its case and says when the other one is hidden`() {
        val used = listOf(
            PersonalCategoryEntity(UUID(0, 1), null, "Café"),
            PersonalCategoryEntity(UUID(0, 2), null, "Pets", archivedAt = Instant.EPOCH),
        )
        assertEquals("CATEGORY_NAME_USED", refusal { CategoryName.requireFree("CAFÉ", used) })
        assertEquals("CATEGORY_NAME_HIDDEN", refusal { CategoryName.requireFree("pets", used) })
        CategoryName.requireFree("Cafés", used)
    }
}
