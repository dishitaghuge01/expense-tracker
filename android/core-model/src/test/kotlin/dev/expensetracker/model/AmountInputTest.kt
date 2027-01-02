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

    @Test fun `the number pad builds the same amounts as typing`() {
        fun keys(keys: String) = keys.fold("", AmountInput::press)
        assertEquals("140", keys("140"))
        assertEquals("140.50", keys("140.50"))
        assertEquals("a third decimal and a second point do nothing", "4.50", keys("4.5.07"))
        assertEquals("a leading zero goes away", "5", keys("005"))
        assertEquals("0.5", keys("0.5"))
        assertEquals(50L, AmountInput.paise(keys(".5")))
        assertEquals("1234567890", keys("12345678901"))
    }

    @Test fun `a total fills the meter with its paise`() {
        assertEquals(MeterReading("28575", 5, "50", 2), AmountInput.reading(AmountInput.total(2_857_550)))
        assertEquals(MeterReading("00000", 1, "00", 2), AmountInput.reading(AmountInput.total(0)))
        assertEquals("45.05", AmountInput.total(-4_505))
        assertEquals("123456789012.00", AmountInput.total(12_345_678_901_200))
    }

    @Test fun `the meter shows what would be saved`() {
        assertEquals(MeterReading("00000", 0, "00", 0), AmountInput.reading(""))
        assertEquals(MeterReading("00140", 3, "00", 0), AmountInput.reading("140"))
        assertEquals(MeterReading("00140", 3, "50", 1), AmountInput.reading("140.5"))
        assertEquals(MeterReading("00000", 0, "05", 2), AmountInput.reading(".05"))
        assertEquals(MeterReading("1234567", 7, "00", 0), AmountInput.reading("1234567."))
        for (text in listOf("140", "140.5", "7.05", "99999.99", "1234567")) {
            val shown = AmountInput.reading(text)
            assertEquals(AmountInput.paise(text), AmountInput.paise("${shown.rupees}.${shown.paise}"))
        }
    }

    @Test fun `reopened amounts round trip`() {
        for (paise in listOf(1L, 5L, 50L, 100L, 45_050L, 85_000L, Inr.MAX_AMOUNT_PAISE)) {
            assertEquals(paise, AmountInput.paise(AmountInput.text(paise)))
        }
        assertEquals("450.50", AmountInput.text(45_050))
        assertEquals("450", AmountInput.text(45_000))
    }
}
