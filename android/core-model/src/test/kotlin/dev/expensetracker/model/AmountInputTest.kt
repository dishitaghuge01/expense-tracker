package dev.expensetracker.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmountInputTest {
    @Test fun `partial typing and pasted rupee text are accepted`() {
        for (text in listOf("", "4", "450", "450.", "450.5", "450.50", ".5")) assertEquals(text, AmountInput.accept(text))
        assertEquals("125000.75", AmountInput.accept("₹1,25,000.75"))
    }

    @Test fun `edits that could change the meaning are ignored`() {
        for (text in listOf("-5", "4.505", "1.2.3", "12a", "1e5", "12345678901")) assertNull(text, AmountInput.accept(text))
    }

    @Test fun `complete amounts convert exactly and incomplete ones do not`() {
        assertEquals(45_000L, AmountInput.paise("450"))
        assertEquals(45_000L, AmountInput.paise("450."))
        assertEquals(45_050L, AmountInput.paise("450.5"))
        assertEquals(50L, AmountInput.paise(".5"))
        assertEquals(Inr.MAX_AMOUNT_PAISE, AmountInput.paise("1000000000"))
        for (text in listOf("", ".", "0", "0.00", "1000000000.01")) assertNull(text, AmountInput.paise(text))
    }

    @Test fun `reopened amounts round trip`() {
        for (paise in listOf(1L, 5L, 50L, 100L, 45_050L, 85_000L, Inr.MAX_AMOUNT_PAISE)) {
            assertEquals(paise, AmountInput.paise(AmountInput.text(paise)))
        }
        assertEquals("450.50", AmountInput.text(45_050))
        assertEquals("450", AmountInput.text(45_000))
    }
}
