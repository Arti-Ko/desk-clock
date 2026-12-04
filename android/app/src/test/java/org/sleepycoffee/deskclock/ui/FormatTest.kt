package org.sleepycoffee.deskclock.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class FormatTest {
    private val minute = 60_000L

    @Test
    fun `until rounds minutes up and drops zeros`() {
        assertEquals("через 9 ч 43 мин", Format.until(9 * 60 * minute + 43 * minute))
        assertEquals("через 5 мин", Format.until(4 * minute + 1))
        assertEquals("через 2 ч", Format.until(120 * minute))
        assertEquals("сейчас", Format.until(0))
        assertEquals("сейчас", Format.until(-5 * minute))
    }

    @Test
    fun `durations and ago`() {
        assertEquals("меньше минуты", Format.duration(30_000))
        assertEquals("1 ч 5 мин", Format.duration(65 * minute))
        assertEquals("только что", Format.ago(10_000))
        assertEquals("12 мин назад", Format.ago(12 * minute))
    }

    @Test
    fun `track positions`() {
        assertEquals("0:00", Format.track(0.0))
        assertEquals("5:33", Format.track(332.8))
        assertEquals("49:26", Format.track(2966.141))
        assertEquals("1:02:03", Format.track(3723.0))
    }

    @Test
    fun `russian plurals for unread`() {
        assertEquals("нет новых", Format.unread(0))
        assertEquals("1 новое", Format.unread(1))
        assertEquals("3 новых", Format.unread(3))
        assertEquals("11 новых", Format.unread(11))
        assertEquals("21 новое", Format.unread(21))
        assertEquals("нет на сегодня", Format.reminders(0))
        assertEquals("2 на сегодня", Format.reminders(2))
    }

    @Test
    fun `date and clock in russian`() {
        val zone = ZoneId.of("Europe/Moscow")
        val time = ZonedDateTime.of(2026, 10, 21, 7, 5, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("ср, 21 октября", Format.date(time, zone))
        assertEquals("07" to "05", Format.clock(time, zone))
        assertEquals("07:30", Format.minutesOfDay(450))
    }
}
