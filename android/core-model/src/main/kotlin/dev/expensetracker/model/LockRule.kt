package dev.expensetracker.model

/** When the home screen has to be unlocked again. Quick entry is never locked, because it shows no past expenses. */
object LockRule {
    /** Long enough to pick a file or answer a message, short enough for a phone left on a table. */
    const val GRACE_MILLIS = 60_000L

    /**
     * [unlocked] is whether this run of the app has been unlocked, and [awayMillis] how long it was out of sight,
     * or null if it was not. A clock that went backwards locks.
     */
    fun mustUnlock(required: Boolean, unlocked: Boolean, awayMillis: Long?): Boolean =
        required && (!unlocked || (awayMillis != null && awayMillis !in 0 until GRACE_MILLIS))
}
