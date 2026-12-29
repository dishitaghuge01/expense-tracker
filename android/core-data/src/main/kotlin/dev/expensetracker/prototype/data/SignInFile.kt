package dev.expensetracker.prototype.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Where the sign-in is kept between uses. */
internal interface SignInKeeper {
    /** Null when there is none, or when it cannot be read any more: signing in again is always possible. */
    fun read(): String?
    /** Null removes it. Throws [IOException] if it could not be saved. */
    fun write(value: String?)
}

/** One file, encrypted with a key that never leaves this phone, and left out of Android's own backups. */
internal class SignInFile(context: Context, name: String = "family_sign_in") : SignInKeeper {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, name))
    private val alias = "expense-tracker.$name.v1"

    override fun read(): String? = try {
        val bytes = file.readFully()
        val key = store().getKey(alias, null) as? SecretKey
        if (key == null || bytes.size <= 1 + IV_BYTES || bytes[0] != VERSION) null else {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 1, IV_BYTES))
            String(cipher.doFinal(bytes, 1 + IV_BYTES, bytes.size - 1 - IV_BYTES), Charsets.UTF_8)
        }
    } catch (_: IOException) {
        null
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        null
    }

    override fun write(value: String?) {
        if (value == null) return file.delete()
        val sealed = try {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, store().getKey(alias, null) as? SecretKey ?: newKey())
            byteArrayOf(VERSION) + cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        } catch (_: GeneralSecurityException) {
            throw IOException("SIGN_IN_KEY")
        } catch (_: ProviderException) {
            throw IOException("SIGN_IN_KEY")
        }
        val output = file.startWrite()
        try {
            output.write(sealed)
            file.finishWrite(output)
        } catch (failure: IOException) {
            file.failWrite(output)
            throw failure
        }
    }

    internal fun forgetKey() = store().deleteEntry(alias)

    private fun store(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build(),
        )
    }.generateKey()

    private companion object {
        const val CIPHER = "AES/GCM/NoPadding"
        const val VERSION: Byte = 1
        const val IV_BYTES = 12
    }
}
