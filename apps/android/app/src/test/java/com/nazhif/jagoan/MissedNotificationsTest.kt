package com.nazhif.jagoan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedNotificationsTest {
    private fun ref(key: String, time: Long) = NotificationRef(key, time)
    private fun missed(active: List<NotificationRef>, seen: Set<NotificationRef>, since: Long = 0) =
        missedNotifications(active, seen, since) { it }

    @Test
    fun picksOnlyUnhandled_oldestFirst() {
        val active = listOf(ref("c", 300), ref("a", 100), ref("b", 200))
        assertEquals(listOf(ref("b", 200), ref("c", 300)), missed(active, setOf(ref("a", 100))))
    }

    @Test
    fun firstRun_ignoresWhatWasAlreadyThere() {
        assertEquals(listOf(ref("new", 501)), missed(listOf(ref("old", 500), ref("new", 501)), emptySet(), since = 500))
    }

    @Test
    fun samekeyPostedAgain_isANewNotification() {
        assertEquals(listOf(ref("a", 200)), missed(listOf(ref("a", 200)), setOf(ref("a", 100))))
    }

    @Test
    fun ref_survivesEncoding() {
        val original = ref("0|com.jago.digitalBanking|1683796226|tag with space|10368", 1798639948773)
        assertEquals(original, NotificationRef.decode(original.encode()))
        assertNull(NotificationRef.decode(""))
    }

    @Test
    fun dedup_dropsSameAmountWithinWindow() {
        val dedup = AmountDedup()
        assertFalse(dedup.isDuplicate(20_000.0, 1_000))
        assertTrue(dedup.isDuplicate(20_000.0, 3_000))
        assertFalse(dedup.isDuplicate(75_000.0, 3_000))
    }

    @Test
    fun dedup_keepsSameAmountPaidHoursApart() {
        // Both are handled in the same instant after a reconnect.
        val dedup = AmountDedup()
        assertFalse(dedup.isDuplicate(20_000.0, 0))
        assertFalse(dedup.isDuplicate(20_000.0, 2 * 60 * 60 * 1000L))
    }
}
