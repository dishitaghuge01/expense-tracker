package dev.expensetracker.prototype.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SignInFileDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "synthetic_sign_in_${UUID.randomUUID()}"
    private val file = File(context.noBackupFilesDir, name)
    private fun keeper() = SignInFile(context, name)

    @After fun cleanUp() {
        keeper().write(null)
        keeper().forgetKey()
    }

    @Test fun itIsKeptEncryptedReplacedAndRemoved() {
        assertNull(keeper().read())
        val first = "made-up sign-in घर " + "x".repeat(3_000)
        keeper().write(first)
        assertEquals(first, keeper().read())
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("made-up"))
        keeper().write("second")
        assertEquals("second", keeper().read())
        keeper().write(null)
        assertNull(keeper().read())
        assertFalse(file.exists())
    }

    @Test fun aDamagedFileOrALostKeyOnlyMeansSigningInAgain() {
        keeper().write("made-up sign-in")
        val good = file.readBytes()
        for (bad in listOf(byteArrayOf(), good.copyOf(9), good.copyOf(good.size - 1), byteArrayOf(2) + good.drop(1), good.also { it[20] = (it[20] + 1).toByte() })) {
            file.writeBytes(bad)
            assertNull(keeper().read())
        }
        keeper().write("made-up sign-in")
        keeper().forgetKey()
        assertNull(keeper().read())
        keeper().write("again")
        assertEquals("again", keeper().read())
        assertTrue(file.exists())
    }
}
