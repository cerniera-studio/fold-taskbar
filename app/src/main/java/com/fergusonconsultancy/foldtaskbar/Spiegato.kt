package com.fergusonconsultancy.foldtaskbar

/**
 * Spiegato (31 Dec 2026), unfolded: how long the phone had been folded when it is next opened, for
 * Nodo's knots that wait for that. Nodo decides whether it was long enough; the bar only times it.
 *
 *  - **Folded** is the main screen being off the glass, whatever the cover screen is doing.
 *  - **Opened** is the main screen on and unlocked: opened onto the lock screen, it isn't in use yet.
 *    Folded again without ever unlocking, the phone counts as folded all along.
 *  - The time runs to the opening itself, so minutes spent on the lock screen aren't folded ones.
 *
 * [since] is kept by the caller: Android may stop and restart the bar while the phone is folded.
 */
class Spiegato(var since: Long = 0L) {
    private var openedAt = 0L

    /** Which screen is on the glass now. Returns true when [since] changed and should be kept. */
    fun seen(main: Boolean, now: Long): Boolean {
        if (main) { if (since > 0 && openedAt == 0L) openedAt = now; return false }
        openedAt = 0L
        if (since > 0) return false
        since = now
        return true
    }

    /** Folded, and not yet opened and unlocked. */
    val waiting get() = since > 0

    /** Open and in use: how long it had been folded, once for each opening; null when it hadn't been. */
    fun arrived(now: Long): Long? {
        if (since <= 0) return null
        val folded = ((if (openedAt > 0) openedAt else now) - since).coerceAtLeast(0)
        since = 0; openedAt = 0
        return folded
    }
}
