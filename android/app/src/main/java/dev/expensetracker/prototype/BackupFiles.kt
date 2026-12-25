package dev.expensetracker.prototype

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import dev.expensetracker.prototype.data.BackupException
import dev.expensetracker.prototype.data.BackupFailure
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Moves backups between this app and a file the user picks. Android grants access to that one file only, so no
 * storage permission is needed. Everything kept here, even briefly, is still locked with the user's password.
 */
class BackupFiles(private val context: Context) {
    private val folder = File(context.cacheDir, "backup")
    private val settings = context.getSharedPreferences("backup", Context.MODE_PRIVATE)

    /** Ready to be saved. On disk, so it survives Android closing the app behind the file picker. */
    val outgoing = File(folder, "outgoing")
    /** Copied from the user's file and still locked. */
    val incoming = File(folder, "incoming.db")

    val lastMade: Instant? get() = settings.getLong(LAST, 0).takeIf { it > 0 }?.let(Instant::ofEpochSecond)

    fun prepare() {
        clear()
        if (!folder.mkdirs()) throw IOException("STORAGE_UNAVAILABLE")
    }

    fun clear() {
        folder.deleteRecursively()
    }

    /** Counts as saved only after the whole file has been read back and matches. */
    suspend fun save(to: Uri) = withContext(Dispatchers.IO + NonCancellable) {
        context.contentResolver.openOutputStream(to, "wt").let { it ?: throw IOException("NOT_WRITABLE") }
            .use { output -> outgoing.inputStream().use { it.copyTo(output) } }
        val same = context.contentResolver.openInputStream(to).let { it ?: throw IOException("NOT_READABLE") }
            .buffered().use { saved ->
                outgoing.inputStream().buffered().use { made ->
                    var matches = true
                    do {
                        val byte = made.read()
                        matches = saved.read() == byte
                    } while (matches && byte >= 0)
                    matches
                }
            }
        if (!same) throw BackupException(BackupFailure.DAMAGED)
        settings.edit { putLong(LAST, Instant.now().epochSecond) }
    }

    /** Returns when the backup was made. */
    suspend fun load(from: Uri): Instant = withContext(Dispatchers.IO) {
        prepare()
        context.contentResolver.openInputStream(from).let { it ?: throw IOException("NOT_READABLE") }
            .use { context.expenses.readBackup(it, incoming) }
    }

    private companion object {
        const val LAST = "last_made"
    }
}
