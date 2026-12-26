package dev.expensetracker.model

/** Rules for the quick-entry amount box. Exact paise only; never rounds what was typed. */
object AmountInput {
    private val partial = Regex("[0-9]{0,10}(?:\\.[0-9]{0,2})?")

    /** The text to show after an edit, or null when the edit should be ignored. Accepts pasted "₹1,250". */
    fun accept(typed: String): String? =
        typed.filterNot { it == ',' || it == '₹' || it.isWhitespace() }.takeIf(partial::matches)

    /** Paise for a complete, in-range amount, otherwise null. */
    fun paise(text: String): Long? = try {
        Inr.parseStatementAmount(text.removeSuffix(".").let { if (it.startsWith('.')) "0$it" else it })
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Text that round-trips through [paise] when an existing entry is reopened. */
    fun text(paise: Long): String {
        val rupees = Inr.requireAmount(paise) / 100
        val fraction = paise % 100
        return if (fraction == 0L) "$rupees" else "$rupees.${fraction.toString().padStart(2, '0')}"
    }
}
