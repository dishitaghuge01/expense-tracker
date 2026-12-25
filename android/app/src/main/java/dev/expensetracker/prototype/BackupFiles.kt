package dev.expensetracker.prototype

import android.content.Context
import android.net.Uri
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Writes to the file the user picked, then reads it back. Anything but an exact copy counts as not saved. */
@WorkerThread
fun saveChecked(context: Context, to: Uri, contents: () -> InputStream) {
    context.contentResolver.openOutputStream(to, "wt").let { it ?: throw IOException("NOT_WRITABLE") }
        .use { output -> contents().use { it.copyTo(output) } }
    val same = context.contentResolver.openInputStream(to).let { it ?: throw IOException("NOT_READABLE") }
        .buffered().use { saved ->
            contents().buffered().use { made ->
                var matches: Boolean
                do {
                    val byte = made.read()
                    matches = saved.read() == byte
                } while (matches && byte >= 0)
                matches
            }
        }
    if (!same) throw IOException("SAVED_COPY_DIFFERS")
}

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
        saveChecked(context, to) { outgoing.inputStream() }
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
