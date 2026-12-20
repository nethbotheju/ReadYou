package me.ash.reader.domain.service

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class AiDigestSchedulerTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun instant(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(utc).apply {
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun `delivery time later today schedules same day`() {
        val now = instant(2026, 12, 20, 6, 30)
        val delay = AiDigestScheduler.initialDelayMillis(8 * 60, now, utc)
        assertEquals(90 * 60 * 1000L, delay)
    }

    @Test
    fun `delivery time already passed schedules next day`() {
        val now = instant(2026, 12, 20, 8, 0)
        val delay = AiDigestScheduler.initialDelayMillis(8 * 60, now, utc)
        assertEquals(24 * 60 * 60 * 1000L, delay)
    }

    @Test
    fun `delivery time at midnight schedules next midnight when already past`() {
        val now = instant(2026, 12, 20, 0, 5)
        val delay = AiDigestScheduler.initialDelayMillis(0, now, utc)
        val expected = instant(2026, 12, 21, 0, 0) - now
        assertEquals(expected, delay)
    }
}
