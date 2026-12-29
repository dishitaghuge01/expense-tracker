package dev.expensetracker.model

import java.time.LocalDate

/** Plain CSV for Excel and Google Sheets. It has no password, so callers must say so before writing it. */
object ExpenseSheet {
    data class Row(
        val date: LocalDate, val amountPaise: Long, val category: String?, val note: String?,
        val forWhom: String? = null, val refund: Boolean = false,
    )

    // A cell starting with one of these is run as a formula, even from a CSV file.
    private const val FORMULA_STARTS = "=+-@\t\r\n＝＋－＠"

    fun csv(rows: List<Row>): String = buildString {
        // Without this mark Excel misreads ₹ and Indian-language notes.
        append('\uFEFF')
        append("Date,Amount (INR),Category,Note,For,Type\r\n")
        for (row in rows) {
            append(row.date).append(',')
            // Refunds are negative, so adding up the column gives what was really spent.
            if (row.refund) append('-')
            append(amount(row.amountPaise)).append(',')
            append(text(row.category ?: "Uncategorised")).append(',')
            append(text(row.note.orEmpty())).append(',')
            append(text(row.forWhom.orEmpty())).append(',')
            append(if (row.refund) "Refund" else "Expense").append("\r\n")
        }
    }

    /** Digits only, so a spreadsheet can add it up. Exact paise, never a rounded decimal. */
    private fun amount(paise: Long): String =
        "${Inr.requireAmount(paise) / 100}.${(paise % 100).toString().padStart(2, '0')}"

    private fun text(value: String): String {
        val safe = if (value.isNotEmpty() && value[0] in FORMULA_STARTS) "'$value" else value
        return if (safe.any { it in ",\"\r\n" }) "\"${safe.replace("\"", "\"\"")}\"" else safe
    }
}
