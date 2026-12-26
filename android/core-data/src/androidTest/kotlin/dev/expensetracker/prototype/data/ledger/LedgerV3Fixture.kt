package dev.expensetracker.prototype.data.ledger

import androidx.sqlite.db.SupportSQLiteDatabase

/** Frozen actual v3 export: 3.json SHA-256
 * 283be8a415a901bc5c78ed0440c7f985946b2c23f73f4c654aa7416ee3a238eb.
 * Its nine unchanged v2 tables come from the frozen v2 fixture. The triggers are those app 0.1.0 and 0.2.0 leave behind.
 * Never invokes production migrations, entities, schema generation or callbacks.
 */
internal object LedgerV3Fixture {
    fun create(db: SupportSQLiteDatabase) {
        LedgerV2Fixture.create(db)
        db.execSQL("""CREATE TABLE local_settings (id INTEGER NOT NULL, liveSmsOptIn INTEGER NOT NULL DEFAULT 0,
            historyOptIn INTEGER NOT NULL DEFAULT 0, notificationsOptIn INTEGER NOT NULL DEFAULT 0,
            capturePaused INTEGER NOT NULL DEFAULT 0, selectedPacks TEXT NOT NULL, sourceHealth TEXT NOT NULL,
            localLockEnabled INTEGER NOT NULL, historyScan TEXT, lastCheckAt TEXT, PRIMARY KEY(id))""")
        db.execSQL("""CREATE TABLE budget_alerts (scope TEXT NOT NULL, categoryId TEXT NOT NULL, month TEXT NOT NULL,
            threshold INTEGER NOT NULL, emittedAt TEXT NOT NULL, PRIMARY KEY(scope, categoryId, month, threshold))""")
        db.execSQL("UPDATE room_master_table SET identity_hash = '2485712e8f3c0ec14e5452ffb166533e' WHERE id = 42")
        db.execSQL("DROP TRIGGER captured_amount_date_immutable")
        db.execSQL("""CREATE TRIGGER detected_amount_date_immutable BEFORE UPDATE ON local_transaction
            WHEN (NEW.amountPaise != OLD.amountPaise OR NEW.reportDate != OLD.reportDate)
                AND (OLD.reasonCode != 'MANUAL_ENTRY' OR OLD.sharedId IS NOT NULL)
            BEGIN SELECT RAISE(ABORT, 'IMMUTABLE_PAYMENT_FIELDS'); END""")
    }
}
