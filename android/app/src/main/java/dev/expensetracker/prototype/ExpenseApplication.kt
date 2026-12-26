package dev.expensetracker.prototype

import android.app.Application
import android.content.Context
import dev.expensetracker.prototype.data.ledger.ExpenseStore

class ExpenseApplication : Application() {
    val lock by lazy { AppLock(this) }
    private val budgetAlerts by lazy { BudgetAlerts(this) }
    val expenses by lazy { ExpenseStore(this) { budgetAlerts.checkSoon() } }

    override fun onCreate() {
        super.onCreate()
        EveningReminder(this).ensureScheduled()
    }
}

val Context.expenses: ExpenseStore get() = (applicationContext as ExpenseApplication).expenses
