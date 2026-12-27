package dev.expensetracker.prototype.data.ledger

import androidx.sqlite.db.SupportSQLiteDatabase

/** Frozen actual v4 export: 4.json SHA-256
 * 3952de8bb4573914986f3ebd7994d9a3112eba42757658d97d68dba0f640594b.
 * Everything else comes from the frozen v3 fixture. Never invokes production migrations, entities or callbacks.
 */
internal object LedgerV4Fixture {
    fun create(db: SupportSQLiteDatabase) {
        LedgerV3Fixture.create(db)
        db.execSQL("""CREATE TABLE IF NOT EXISTS repeating_entry (id TEXT NOT NULL, amountPaise INTEGER NOT NULL, label
            TEXT, categoryId TEXT NOT NULL, dayOfMonth INTEGER NOT NULL, nextMonth TEXT NOT NULL, localVersion
            INTEGER NOT NULL, createdAt TEXT NOT NULL, updatedAt TEXT NOT NULL, PRIMARY KEY(id), FOREIGN
            KEY(categoryId) REFERENCES personal_category(id) ON UPDATE NO ACTION ON DELETE NO ACTION )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_repeating_entry_categoryId ON repeating_entry (categoryId)")
        db.execSQL("UPDATE room_master_table SET identity_hash = 'd789eeb6820dd2f63f1907c9c2306e45' WHERE id = 42")
    }
}
