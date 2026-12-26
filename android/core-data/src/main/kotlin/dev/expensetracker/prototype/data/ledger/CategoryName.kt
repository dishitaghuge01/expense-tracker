package dev.expensetracker.prototype.data.ledger

import java.text.Normalizer
import java.util.Locale

/** What the user may call a category. Names are unique including hidden ones, so bringing one back always works. */
internal object CategoryName {
    const val MAX_LENGTH = 30

    fun clean(typed: String): String {
        val name = Normalizer.normalize(typed, Normalizer.Form.NFC).trim().replace(Regex("\\s+"), " ")
        require(name.codePoints().anyMatch { Character.getType(it) != Character.FORMAT.toInt() }) { "CATEGORY_NAME_MISSING" }
        require(name.codePointCount(0, name.length) <= MAX_LENGTH) { "CATEGORY_NAME_TOO_LONG" }
        requireLabel(name, MAX_LENGTH)
        return name
    }

    fun requireFree(name: String, others: List<PersonalCategoryEntity>) {
        val same = others.filter { key(it.name) == key(name) }
        require(same.none { it.archivedAt == null }) { "CATEGORY_NAME_USED" }
        require(same.isEmpty()) { "CATEGORY_NAME_HIDDEN" }
    }

    /** SQLite only ignores the case of A to Z, so accented names are compared here. */
    private fun key(name: String) = name.lowercase(Locale.ROOT)
}
