package dev.expensetracker.prototype.data.ledger

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.expensetracker.prototype.data.DatabaseKeyVault
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What the screens call, with a real encrypted database and a made-up server. */
@RunWith(AndroidJUnit4::class)
class FamilyDeviceTest {
    private val today = LocalDate.of(2026, 12, 26)
    private val month = YearMonth.from(today)
    private val clock = Clock.fixed(Instant.parse("2026-12-26T09:30:00Z"), ZoneOffset.UTC)

    private fun withStores(count: Int, test: suspend (List<ExpenseStore>) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val subjects = List(count) { "synthetic-family-store-${UUID.randomUUID()}" }
        val stores = subjects.map { ExpenseStore(context, clock, it) { } }
        try {
            test(stores)
        } finally {
            stores.forEach { it.close() }
            for (subject in subjects) {
                val file = DatabaseKeyVault(context).databaseFile(subject)
                listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
                listOf(".key", ".key.bak", ".key.new").forEach { File(file.path.removeSuffix(".db") + it).delete() }
            }
        }
    }

    private suspend fun ExpenseStore.id(name: String) = categories().single { it.name == name }.id
    private suspend fun ExpenseStore.only() = observeMonth(month).first().entries.single()
    private suspend fun Family.now() = observe(month).first()
    private fun refusal(action: suspend () -> Unit) = assertThrows(Exception::class.java) { runBlocking { action() } }.message

    @Test fun joiningSharingWhileAddingAndLeaving() = withStores(1) { (store) ->
        val server = MadeUpFamilyServer()
        val family = store.family(server.stranger())
        assertNull(family.sync())
        assertNull(family.now())
        assertFalse(family.observeBelongs().first())
        // Neither saved nor shared: the person decides whether to save it without sharing.
        assertEquals("NO_HOUSEHOLD", refusal { store.add(500, store.id("Groceries"), "", today, share = true) })
        assertTrue(store.observeMonth(month).first().entries.isEmpty())

        assertEquals("INVALID_NAME", refusal { family.join(" ", CODE) })
        assertEquals("INVITE_INVALID", refusal { family.join("Asha", "wrong") })
        family.join(" Asha ", " $CODE ")
        family.sync()
        assertEquals("घर" to listOf("Asha"), family.now()!!.let { view -> view.name to view.members.filter { it.me }.map { it.name } })

        store.add(18_600, store.id("Groceries"), "Milk", today, "Meera", share = true)
        assertTrue(store.only().shared)
        val waiting = family.now()!!
        assertEquals(1 to 18_600L, waiting.waiting to waiting.netPaise)
        assertTrue(family.observeUnsent().first() != null)
        family.sync()
        assertNull(family.observeUnsent().first())
        val shared = family.now()!!.entries.single()
        assertEquals(listOf("Asha", true, false, "Milk", "Groceries", "Meera"), listOf(shared.payer, shared.mine, shared.waiting, shared.note, shared.categoryName, shared.forWhom))

        family.leave()
        assertEquals("घर", family.sync())
        assertNull(family.now())
        assertFalse(store.only().shared)
        assertTrue(server.expenses().isEmpty())
        assertNull(family.sync())
    }

    @Test fun undoRightAfterSharingSendsNothing() = withStores(1) { (store) ->
        val server = MadeUpFamilyServer()
        val family = store.family(server.join("Ravi"))
        family.sync()
        val id = store.add(500, store.id("Groceries"), "", today, share = true)
        assertTrue(store.delete(id, version = 1))
        assertNull(family.observeUnsent().first())
        family.sync()
        assertEquals(0, server.pushes)
    }

    @Test fun aCategoryTheFamilyDoesNotHaveGoesUnderOther() = withStores(1) { (store) ->
        val server = MadeUpFamilyServer()
        val family = store.family(server.join("Ravi"))
        family.sync()
        store.addCategory("Pets")
        store.add(500, store.id("Pets"), "", today)
        assertEquals("CATEGORY_UNAVAILABLE", refusal { family.share(store.only().id) })
        assertFalse(store.only().shared)
        server.note("category", UUID.randomUUID().toString(), server.category("Other", "other"))
        family.sync()
        assertEquals("Other", family.share(store.only().id))
        assertTrue(store.only().shared)
        assertEquals("Pets", store.only().categoryName)
    }

    @Test fun anExpenseSharedFromAnEarlierPhoneCanStillBeTakenBack() = withStores(2) { (old, new) ->
        val server = MadeUpFamilyServer()
        val me = server.join("Ravi")
        val before = old.family(me)
        before.sync()
        old.add(18_600, old.id("Groceries"), "Milk", today, share = true)
        assertTrue(old.addRefund(old.only(), 600, today))
        before.sync()
        assertEquals(2, server.expenses().size)
        // The same person on a new phone, whose own list is empty.
        val family = new.family(me)
        family.sync()
        val milk = family.now()!!.entries.single { it.refundOf == null }
        assertTrue(milk.mine)
        family.takeBack(milk)
        assertTrue(family.now()!!.entries.isEmpty())
        family.sync()
        assertTrue(server.expenses().isEmpty())
        before.sync()
        assertTrue(old.observeMonth(month).first().entries.none { it.shared })
    }

    @Test fun someoneElsesExpenseCannotBeTakenBack() = withStores(2) { (one, two) ->
        val server = MadeUpFamilyServer()
        val ravi = one.family(server.join("Ravi"))
        val asha = two.family(server.join("Asha"))
        ravi.sync()
        one.add(18_600, one.id("Groceries"), "Milk", today, share = true)
        ravi.sync(); asha.sync()
        assertEquals("NOT_YOURS", refusal { asha.takeBack(asha.now()!!.entries.single()) })
        assertNull(asha.observeUnsent().first())
    }

    @Test fun aLostAnswerToJoiningIsClearedUpByTheNextSync() = withStores(1) { (store) ->
        val real = MadeUpFamilyServer().stranger()
        val family = store.family { method, path, body ->
            real.call(method, path, body).also { if (path.endsWith("/join")) throw IOException("synthetic lost answer") }
        }
        assertEquals("synthetic lost answer", refusal { family.join("Asha", CODE) })
        family.sync()
        assertEquals("घर", family.now()?.name)
    }
}
