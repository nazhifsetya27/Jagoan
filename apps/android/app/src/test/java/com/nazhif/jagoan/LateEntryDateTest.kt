package com.nazhif.jagoan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class LateEntryDateTest {
    private val jakarta = ZoneId.of("Asia/Jakarta")
    private fun at(local: String) = LocalDateTime.parse(local).atZone(jakarta).toInstant().toEpochMilli()
    private fun late(expense: String, now: String) = lateEntryDate(at(expense), at(now), jakarta)

    @Test
    fun sameDay_needsNoDate() {
        assertNull(late("2026-12-23T00:05", "2026-12-23T23:50"))
    }

    @Test
    fun laterDay_keepsExpenseDate() {
        assertEquals("2026-12-23", late("2026-12-23T12:23", "2026-12-26T09:00"))
    }

    @Test
    fun savedJustAfterMidnight_keepsExpenseDate() {
        assertEquals("2026-12-23", late("2026-12-23T23:59", "2026-12-24T00:01"))
    }

    @Test
    fun usesLocalDay_notUtc() {
        // 06:30 in Jakarta is still the previous day in UTC.
        assertNull(late("2026-12-23T06:30", "2026-12-23T08:00"))
    }
}
