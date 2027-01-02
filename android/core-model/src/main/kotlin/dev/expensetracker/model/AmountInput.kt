package dev.expensetracker.model

/** [typedRupees] and [typedPaise] count the digits that were typed; the others are only there to fill the meter. */
data class MeterReading(val rupees: String, val typedRupees: Int, val paise: String, val typedPaise: Int)

/** Rules for the quick-entry amount box. Exact paise only; never rounds what was typed. */
object AmountInput {
    private val partial = Regex("[0-9]{0,10}(?:\\.[0-9]{0,2})?")

    /** The text to show after an edit, or null when the edit should be ignored. Accepts pasted "₹1,250". */
    fun accept(typed: String): String? =
        typed.filterNot { it == ',' || it == '₹' || it.isWhitespace() }.takeIf(partial::matches)

    /** One key of the number pad. A key that would break the amount changes nothing. */
    fun press(text: String, key: Char): String = accept((if (text == "0" && key != '.') "" else text) + key) ?: text

    /** A month's total for the meter, always with paise. The meter shows a minus by itself. */
    fun total(paise: Long): String = Inr.formatPaise(paise).filter { it.isDigit() || it == '.' }

    /** What the meter shows for a half-typed amount: at least five rupee digits, and always two for paise. */
    fun reading(text: String): MeterReading {
        val rupees = text.substringBefore('.')
        val paise = text.substringAfter('.', "")
        return MeterReading(rupees.padStart(5, '0'), rupees.length, paise.padEnd(2, '0'), paise.length)
    }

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
