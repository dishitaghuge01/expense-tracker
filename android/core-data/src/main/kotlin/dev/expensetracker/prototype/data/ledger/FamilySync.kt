package dev.expensetracker.prototype.data.ledger

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Brings this phone and the household up to date with each other. Stopping at any point is safe: the next run continues. */
internal class FamilySync(private val family: FamilyDao, connection: FamilyConnection) {
    private val api = FamilyApi(connection)
    private val running = Mutex()

    /** Throws [FamilyException], or whatever the connection throws when there is no internet. */
    suspend fun sync() = running.withLock {
        val household = api.me().household
        family.belongTo(household)
        if (household == null) return@withLock
        // Each round first reads what changed, because a correction must name the version it corrects.
        repeat(MAX_ROUNDS) {
            receiveAll(household.id)
            val changes = family.nextToSend()
            if (changes.isEmpty()) return@withLock
            val results = api.push(household.id, changes)
            if (results.map { it.mutationId } != changes.map { it.mutationId }) throw FamilyException("UNREADABLE_ANSWER", false)
            family.settle(results)
        }
        receiveAll(household.id)
    }

    private suspend fun receiveAll(household: String) {
        var startedOver = false
        while (true) {
            val page = try {
                api.pull(household, family.household()?.cursor ?: return)
            } catch (failure: FamilyException) {
                // The server was put back to an earlier day, so this copy is ahead of it.
                if (failure.message != "CURSOR_AHEAD" || startedOver) throw failure
                startedOver = true
                family.startOver()
                continue
            }
            family.receive(page)
            if (!page.hasMore) return
        }
    }

    private companion object {
        const val MAX_ROUNDS = 20
    }
}
