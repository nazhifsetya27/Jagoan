package com.nazhif.jagoan

import android.content.Context
import kotlin.math.abs

/** Identifies one posting of a notification; an update of the same one gets a new [postTime]. */
data class NotificationRef(val key: String, val postTime: Long) {
    fun encode() = "$postTime $key"

    companion object {
        fun decode(line: String): NotificationRef? {
            val postTime = line.substringBefore(' ').toLongOrNull() ?: return null
            return NotificationRef(line.substringAfter(' ', ""), postTime)
        }
    }
}

/** Notifications still on screen that nobody handled, oldest first. */
fun <T> missedNotifications(
    active: List<T>,
    seen: Set<NotificationRef>,
    since: Long,
    ref: (T) -> NotificationRef,
): List<T> = active
    .filter { ref(it).postTime > since && ref(it) !in seen }
    .sortedBy { ref(it).postTime }

/**
 * Remembers which Jago notifications were handled, so that after a reconnect only the ones
 * posted while the listener was dead are picked up.
 */
class SeenNotifications(context: Context) {
    private val prefs = context.getSharedPreferences("seen_notifications", Context.MODE_PRIVATE)

    /** Anything posted before this is ignored: the first run must not re-ask old expenses. */
    fun since(now: Long): Long {
        if (!prefs.contains(KEY_SINCE)) prefs.edit().putLong(KEY_SINCE, now).commit()
        return prefs.getLong(KEY_SINCE, now)
    }

    fun all(): Set<NotificationRef> =
        prefs.getString(KEY_SEEN, "").orEmpty().lines().mapNotNull(NotificationRef::decode).toSet()

    fun add(ref: NotificationRef) {
        val kept = (all() + ref).sortedByDescending { it.postTime }.take(MAX)
        // commit, not apply: the process may be killed right after a notification.
        prefs.edit().putString(KEY_SEEN, kept.joinToString("\n") { it.encode() }).commit()
    }

    private companion object {
        const val KEY_SINCE = "since"
        const val KEY_SEEN = "seen"

        /** Android shows at most 50 notifications per app, so this always covers the shade. */
        const val MAX = 100
    }
}

/**
 * Drops the same amount announced twice within [windowMs].
 *
 * Compares the times the notifications were posted, not when they are handled: after a
 * reconnect several are handled at once, and two real payments of the same amount made hours
 * apart must both survive.
 */
class AmountDedup(private val windowMs: Long = 5_000L) {
    private val recent = mutableListOf<Pair<Long, Double>>()

    /** True when [amount] was already seen around [postTime]; otherwise remembers it. */
    fun isDuplicate(amount: Double, postTime: Long): Boolean {
        recent.removeAll { (time, _) -> abs(postTime - time) > windowMs }
        if (recent.any { (_, seenAmount) -> seenAmount == amount }) return true
        recent.add(postTime to amount)
        return false
    }
}
