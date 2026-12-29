package dev.expensetracker.prototype

import android.app.Application
import android.content.Context
import dev.expensetracker.prototype.data.ledger.ExpenseStore
import dev.expensetracker.prototype.data.ledger.FamilyAccount
import dev.expensetracker.prototype.data.ledger.FamilyAddress

class ExpenseApplication : Application() {
    val lock by lazy { AppLock(this) }
    private val budgetAlerts by lazy { BudgetAlerts(this) }
    /** Null in a build without a family server. */
    val family by lazy {
        if (BuildConfig.FAMILY_URL.isEmpty()) null
        else FamilySyncing(this, FamilyAccount(this, FamilyAddress(BuildConfig.FAMILY_URL, BuildConfig.FAMILY_PUBLIC_KEY)))
    }
    val expenses by lazy { ExpenseStore(this) { budgetAlerts.checkSoon() } }

    override fun onCreate() {
        super.onCreate()
        EveningReminder(this).ensureScheduled()
    }
}

val Context.expenses: ExpenseStore get() = (applicationContext as ExpenseApplication).expenses
val Context.family: FamilySyncing? get() = (applicationContext as ExpenseApplication).family
