package dev.expensetracker.prototype.data.ledger

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.expensetracker.prototype.data.DatabaseKeyVault
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two made-up phones and a made-up server. */
@RunWith(AndroidJUnit4::class)
class FamilySyncDeviceTest {
    private val now = Instant.parse("2026-12-26T09:30:00Z")
    private val today = LocalDate.of(2026, 12, 26)

    private inner class Phone(val database: LocalLedgerDatabase, server: MadeUpFamilyServer, alias: String) {
        val food = PersonalCategoryEntity(UUID.randomUUID(), "groceries", "My food")
        val travel = PersonalCategoryEntity(UUID.randomUUID(), "transport", "Trips")
        val ledger = database.ledger()
        val family = database.family()
        val engine = FamilySync(family, server.join(alias))
        suspend fun sync() = engine.sync()
        suspend fun buy(paise: Long, note: String = ""): UUID =
            ManualEntry.create(paise, food.id, note, today, now).also { ledger.recordManual(it) }.id
        suspend fun row(id: UUID) = ledger.transaction(id)!!
        suspend fun edit(id: UUID, paise: Long, note: String? = null, category: UUID = food.id) =
            assertEquals(1, ledger.editManual(id, paise, note, category, null, today, row(id).localVersion, now))
        suspend fun refundOf(id: UUID) = ledger.observeRefunds(id).first().single()
        /** What this phone shows of the household: note, signed amount. */
        suspend fun sees() = family.observeTransactions().first()
            .map { it.label to if (it.refundOfId == null) it.amountPaise else -it.amountPaise }.toSet()
        suspend fun waiting() = family.observeWaiting().first()
    }

    private fun withFamily(test: suspend (MadeUpFamilyServer, ravi: Phone, asha: Phone) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = MadeUpFamilyServer()
        val subjects = List(2) { "synthetic-family-test-${UUID.randomUUID()}" }
        val handles = subjects.map { LocalLedgerDatabase.open(context, it) }
        try {
            val (ravi, asha) = handles.mapIndexed { i, handle -> Phone(handle.database, server, listOf("Ravi", "Asha")[i]) }
            for (phone in listOf(ravi, asha)) {
                phone.ledger.insertCategory(phone.food)
                phone.ledger.insertCategory(phone.travel)
                phone.sync()
            }
            test(server, ravi, asha)
        } finally {
            handles.forEach { it.close() }
            for (subject in subjects) {
                val file = DatabaseKeyVault(context).databaseFile(subject)
                listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
                listOf(".key", ".key.bak", ".key.new").forEach { File(file.path.removeSuffix(".db") + it).delete() }
            }
        }
    }

    @Test fun onlyWhatIsSharedReachesTheOtherPhoneAndCorrectionsFollow() = withFamily { server, ravi, asha ->
        assertEquals(listOf("Asha", "Ravi"), asha.family.observeMembers().first().map { it.alias })
        val private = ravi.buy(9_900, "Private")
        val milk = ravi.buy(18_600, "Milk")
        ravi.family.share(milk, UUID.fromString(server.groceries))
        assertEquals("Milk", FamilyApi.json.decodeFromString(SharedExpense.serializer(), ravi.waiting().single().value!!).label)
        ravi.sync(); asha.sync()
        assertEquals(setOf("Milk" to 18_600L), asha.sees())
        assertTrue(ravi.waiting().isEmpty())
        val sent = server.expenses().entries.single()
        assertTrue(sent.key != milk.toString())
        // A new amount, note and category all arrive, and the category becomes the household's matching one.
        ravi.edit(milk, 20_000, "Milk and curd", ravi.travel.id)
        ravi.sync(); asha.sync()
        assertEquals(setOf("Milk and curd" to 20_000L), asha.sees())
        assertEquals(server.transport, asha.family.observeTransactions().first().single().categoryId.toString())
        // Deleting it on Ravi's phone deletes it everywhere. The private one was never sent.
        assertEquals(1, ravi.ledger.deleteManual(milk, ravi.row(milk).localVersion))
        ravi.sync(); asha.sync()
        assertTrue(asha.sees().isEmpty() && ravi.sees().isEmpty())
        assertEquals("private", ravi.row(private).shareState)
        assertTrue(asha.ledger.observeTransactions(today, today).first().isEmpty())
    }

    @Test fun workDoneWithoutInternetIsSentInAnOrderTheServerAccepts() = withFamily { server, ravi, asha ->
        val shoes = ravi.buy(300_000, "Shoes")
        ravi.family.share(shoes, UUID.fromString(server.groceries))
        ravi.ledger.recordRefund(shoes, 50_000, today, now)
        ravi.edit(shoes, 310_000, "Shoes")
        // Shared and taken back before anything was sent: nobody ever hears of it.
        val secret = ravi.buy(100, "Surprise")
        ravi.family.share(secret, UUID.fromString(server.groceries))
        ravi.family.takeBack(secret)
        ravi.sync(); asha.sync()
        assertEquals(setOf("Shoes" to 310_000L, "Shoes" to -50_000L), asha.sees())
        assertTrue(ravi.waiting().isEmpty())
        // Correcting the expense also changes its refund on the server. Removing the refund still works.
        ravi.edit(shoes, 320_000, "Shoes")
        val refund = ravi.refundOf(shoes)
        assertEquals(1, ravi.ledger.deleteManual(refund.id, refund.localVersion))
        ravi.sync(); asha.sync()
        assertEquals(setOf("Shoes" to 320_000L), asha.sees())
        assertTrue(ravi.waiting().isEmpty())
    }

    @Test fun aLostReplyNeverCountsTwiceAndALaterCorrectionStillArrives() = withFamily { server, ravi, asha ->
        val milk = ravi.buy(1_000, "Milk")
        ravi.family.share(milk, UUID.fromString(server.groceries))
        server.loseNextPushReply = true
        assertThrows(IOException::class.java) { runBlocking { ravi.sync() } }
        ravi.edit(milk, 1_200, "Milk")
        assertEquals(2, ravi.waiting().size)
        ravi.sync(); asha.sync()
        assertEquals(setOf("Milk" to 1_200L), asha.sees())
        // The same loss while taking it back.
        ravi.family.takeBack(milk)
        assertNull(ravi.row(milk).sharedId)
        server.loseNextPushReply = true
        assertThrows(IOException::class.java) { runBlocking { ravi.sync() } }
        ravi.sync(); asha.sync()
        assertTrue(asha.sees().isEmpty() && ravi.waiting().isEmpty())
        // It can be shared again later, as something new.
        ravi.family.share(milk, UUID.fromString(server.groceries))
        ravi.sync(); asha.sync()
        assertEquals(setOf("Milk" to 1_200L), asha.sees())
    }

    @Test fun aRefusedChangeWaitsWithoutBlockingOthersAndCanBeCorrected() = withFamily { server, ravi, asha ->
        val bad = ravi.buy(1_000, "refuse me")
        val good = ravi.buy(2_000, "Bread")
        for (id in listOf(bad, good)) ravi.family.share(id, UUID.fromString(server.groceries))
        ravi.ledger.recordRefund(bad, 400, today, now)
        ravi.sync(); asha.sync()
        assertEquals(setOf("Bread" to 2_000L), asha.sees())
        assertEquals(listOf("INVALID_LABEL", "INVALID_REFUND_LINK"), ravi.waiting().map { it.refusal })
        val before = server.pushes
        ravi.sync()
        assertEquals("Not sent again unchanged", before, server.pushes)
        ravi.edit(bad, 1_000, "Tea")
        ravi.sync(); asha.sync()
        assertEquals(setOf("Bread" to 2_000L, "Tea" to 1_000L, "Tea" to -400L), asha.sees())
        assertTrue(ravi.waiting().isEmpty())
    }

    @Test fun aCorrectionMadeOnAnotherPhoneDoesNotBlockThisOne() = withFamily { server, ravi, asha ->
        val milk = ravi.buy(1_000, "Milk")
        ravi.family.share(milk, UUID.fromString(server.groceries))
        ravi.sync()
        ravi.edit(milk, 1_700, "Milk")
        // Ravi's phone has just read version 1 and names it, but the server is already at version 2.
        val (id, value) = server.expenses().entries.single()
        server.beforeNextPush = { server.note("transaction", id, JsonObject(value + ("version" to JsonPrimitive(2)))) }
        ravi.sync(); asha.sync()
        assertEquals(setOf("Milk" to 1_700L), asha.sees())
        assertEquals("3", server.expenses().getValue(id).getValue("version").jsonPrimitive.content)
        assertTrue(ravi.waiting().isEmpty())
    }

    @Test fun beingRemovedClearsTheHouseholdButKeepsOwnExpenses() = withFamily { server, ravi, asha ->
        val milk = ravi.buy(1_000, "Milk")
        ravi.family.share(milk, UUID.fromString(server.groceries))
        ravi.sync(); asha.sync()
        ravi.edit(milk, 1_100, "Milk")
        server.remove("Ravi")
        ravi.sync(); asha.sync()
        assertNull(ravi.family.household())
        assertTrue(ravi.sees().isEmpty() && ravi.waiting().isEmpty() && ravi.family.categories().isEmpty())
        assertEquals(listOf<Any?>(1_100L, null, "private"), ravi.row(milk).let { listOf(it.amountPaise, it.sharedId, it.shareState) })
        assertTrue(asha.sees().isEmpty())
        assertEquals(listOf("Asha"), asha.family.observeMembers().first().map { it.alias })
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { ravi.family.share(milk, UUID.fromString(server.groceries)) }
        }
    }

    @Test fun anotherPersonOnTheSamePhoneNeverSendsWhatTheFirstOneLeft() = withFamily { server, ravi, asha ->
        val milk = ravi.buy(18_600, "Milk")
        ravi.family.share(milk, UUID.fromString(server.groceries))
        ravi.sync()
        val waiting = ravi.buy(4_500, "Bread")
        ravi.family.share(waiting, UUID.fromString(server.groceries))
        // Meera is in the same household and signs in on Ravi's phone.
        FamilySync(ravi.family, server.join("Meera")).sync()
        assertTrue(ravi.waiting().isEmpty())
        assertEquals(listOf("Milk"), server.expenses().values.map { it["label"]?.jsonPrimitive?.content })
        assertEquals(setOf("Milk" to 18_600L), ravi.sees())
        // What was typed on this phone stays, no longer tied to anyone's sharing.
        assertEquals(listOf("private", "private"), listOf(milk, waiting).map { ravi.row(it).shareState })
        asha.sync()
        assertEquals(setOf("Milk" to 18_600L), asha.sees())
    }

    @Test fun aCopyAheadOfTheServerIsFetchedAgainFromTheStart() = withFamily { server, ravi, asha ->
        val kept = ravi.buy(1_000, "Kept")
        ravi.family.share(kept, UUID.fromString(server.groceries))
        ravi.sync()
        val earlier = server.position()
        val lost = ravi.buy(2_000, "Lost")
        ravi.family.share(lost, UUID.fromString(server.groceries))
        ravi.sync(); asha.sync()
        server.forgetEverythingAfter(earlier)
        asha.sync(); ravi.sync()
        assertEquals(setOf("Kept" to 1_000L), asha.sees())
        // Ravi's phone no longer claims that the lost one is shared.
        assertEquals(listOf("shared", "private"), listOf(ravi.row(kept).shareState, ravi.row(lost).shareState))
    }

    @Test fun backupsLeaveOtherPeoplesExpensesOutAndRestoringKeepsWhatWaits() = withFamily { server, ravi, asha ->
        val milk = ravi.buy(1_000, "Milk")
        ravi.family.share(milk, UUID.fromString(server.groceries))
        ravi.sync(); asha.sync()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backup = File(context.cacheDir, "synthetic-family.backup")
        val copy = File(context.cacheDir, "synthetic-family.db")
        try {
            LedgerBackup.make(context, asha.database, "synthetic password", now, backup)
            backup.inputStream().use { LedgerBackup.read(it, copy) }
            LocalLedgerDatabase.openCopy(context, copy, "synthetic password".toByteArray()).use {
                assertNull(it.database.family().household())
                assertTrue(it.database.family().observeTransactions().first().isEmpty())
            }
            // Ravi's older backup knows the expense as shared. After restoring, a correction still reaches Asha.
            LedgerBackup.remove(copy)
            LedgerBackup.make(context, ravi.database, "synthetic password", now, backup)
            ravi.edit(milk, 1_500, "Milk")
            backup.inputStream().use { LedgerBackup.read(it, copy) }
            LedgerBackup.restore(context, copy, "synthetic password", ravi.database)
            assertEquals(1_000L, ravi.row(milk).amountPaise)
            ravi.edit(milk, 1_250, "Milk")
            ravi.sync(); asha.sync()
            assertEquals(setOf("Milk" to 1_250L), asha.sees())
        } finally {
            backup.delete()
            LedgerBackup.remove(copy)
        }
    }

    @Test fun everythingTheServerSendsIsStoredAndUnknownThingsAreSkipped() = withFamily { server, _, asha ->
        server.note("budget", "${server.groceries}:2026-12", buildJsonObject { put("limitPaise", 800_000); put("version", 1) })
        server.note("wishlist", UUID.randomUUID().toString(), buildJsonObject { put("item", "Synthetic") })
        server.note("category", server.transport, JsonObject(server.category("Travel", "transport") + ("version" to JsonPrimitive(2))))
        server.note("household", server.home, buildJsonObject { put("name", "New name") })
        asha.sync()
        assertEquals(800_000L, asha.family.observeBudgets().first().single().limitPaise)
        assertEquals(listOf("Groceries", "Travel"), asha.family.categories().map { it.name })
        server.note("budget", "${server.groceries}:2026-12", null)
        asha.sync()
        assertTrue(asha.family.observeBudgets().first().isEmpty())
        assertEquals(server.position(), asha.family.household()!!.cursor)
    }
}
