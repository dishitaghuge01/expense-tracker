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
        assertEquals("\uFEFFDate,Amount (INR),Category,Note,For,Type\r\n", ExpenseSheet.csv(emptyList()))
        val two = ExpenseSheet.csv(List(2) { ExpenseSheet.Row(day, 4_550, "Housing", null) })
        assertEquals("\uFEFFDate,Amount (INR),Category,Note,For,Type\r\n" + "2026-12-05,45.50,Housing,,,Expense\r\n".repeat(2), two)
    }

    @Test fun `amounts are exact plain numbers`() {
        for ((paise, text) in listOf(1L to "0.01", 10L to "0.10", 12_34_567L to "12345.67", Inr.MAX_AMOUNT_PAISE to "1000000000.00")) {
            assertEquals("2026-12-05,$text,Groceries,,,Expense", line(null, paise = paise))
        }
        assertThrows(IllegalArgumentException::class.java) { line(null, paise = 0) }
    }

    @Test fun `commas quotes and Indian languages survive`() {
        assertEquals("2026-12-05,1.00,Groceries,\"milk, bread\",,Expense", line("milk, bread"))
        assertEquals("2026-12-05,1.00,Groceries,\"5\"\" pan\",,Expense", line("5\" pan"))
        assertEquals("2026-12-05,1.00,Groceries,दूध ₹ 🥛,,Expense", line("दूध ₹ 🥛"))
        assertEquals("2026-12-05,1.00,Uncategorised,,,Expense", line(null, category = null))
    }

    @Test fun `text can never run as a formula`() {
        for (start in listOf("=", "+", "-", "@", "\t", "＝", "＋", "－", "＠")) {
            assertEquals("2026-12-05,1.00,'${start}1,'${start}1,,Expense", line("${start}1", category = "${start}1"))
        }
        assertEquals("2026-12-05,1.00,Groceries,\"'=HYPERLINK(\"\"x\"\",\"\"y\"\")\",,Expense", line("=HYPERLINK(\"x\",\"y\")"))
        assertEquals("2026-12-05,1.00,Groceries,a=b-c,,Expense", line("a=b-c"))
    }

    @Test fun `refunds are negative and people are kept`() {
        val sheet = ExpenseSheet.csv(
            listOf(
                ExpenseSheet.Row(day, 10_000, "Shopping", "Shoes", "Mum"),
                ExpenseSheet.Row(day, 2_550, "Shopping", "Shoes", "=Mum", refund = true),
            ),
        ).split("\r\n")
        assertEquals("2026-12-05,100.00,Shopping,Shoes,Mum,Expense", sheet[1])
        assertEquals("2026-12-05,-25.50,Shopping,Shoes,'=Mum,Refund", sheet[2])
    }
}
