package dev.expensetracker.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ExpenseSheetTest {
    private val day = LocalDate.of(2026, 12, 5)
    private fun line(note: String?, category: String? = "Groceries", paise: Long = 100) =
        ExpenseSheet.csv(listOf(ExpenseSheet.Row(day, paise, category, note))).split("\r\n")[1]

    @Test fun `file starts with the Excel mark and a heading and ends each line`() {
        assertEquals("\uFEFFDate,Amount (INR),Category,Note\r\n", ExpenseSheet.csv(emptyList()))
        val two = ExpenseSheet.csv(List(2) { ExpenseSheet.Row(day, 4_550, "Housing", null) })
        assertEquals("\uFEFFDate,Amount (INR),Category,Note\r\n" + "2026-12-05,45.50,Housing,\r\n".repeat(2), two)
    }

    @Test fun `amounts are exact plain numbers`() {
        for ((paise, text) in listOf(1L to "0.01", 10L to "0.10", 12_34_567L to "12345.67", Inr.MAX_AMOUNT_PAISE to "1000000000.00")) {
            assertEquals("2026-12-05,$text,Groceries,", line(null, paise = paise))
        }
        assertThrows(IllegalArgumentException::class.java) { line(null, paise = 0) }
    }

    @Test fun `commas quotes and Indian languages survive`() {
        assertEquals("2026-12-05,1.00,Groceries,\"milk, bread\"", line("milk, bread"))
        assertEquals("2026-12-05,1.00,Groceries,\"5\"\" pan\"", line("5\" pan"))
        assertEquals("2026-12-05,1.00,Groceries,दूध ₹ 🥛", line("दूध ₹ 🥛"))
        assertEquals("2026-12-05,1.00,Uncategorised,", line(null, category = null))
    }

    @Test fun `text can never run as a formula`() {
        for (start in listOf("=", "+", "-", "@", "\t", "＝", "＋", "－", "＠")) {
            assertEquals("2026-12-05,1.00,'${start}1,'${start}1", line("${start}1", category = "${start}1"))
        }
        assertEquals("2026-12-05,1.00,Groceries,\"'=HYPERLINK(\"\"x\"\",\"\"y\"\")\"", line("=HYPERLINK(\"x\",\"y\")"))
        assertEquals("2026-12-05,1.00,Groceries,a=b-c", line("a=b-c"))
    }
}
