package dev.expensetracker.prototype

import android.app.Application
import android.content.Context
import dev.expensetracker.prototype.data.ledger.ExpenseStore

class ExpenseApplication : Application() {
    val expenses by lazy { ExpenseStore(this) }

    override fun onCreate() {
        super.onCreate()
        EveningReminder(this).ensureScheduled()
    }
}

val Context.expenses: ExpenseStore get() = (applicationContext as ExpenseApplication).expenses
