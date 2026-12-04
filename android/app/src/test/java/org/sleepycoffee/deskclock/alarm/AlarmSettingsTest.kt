package org.sleepycoffee.deskclock.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class AlarmSettingsTest {
    private val moscow = ZoneId.of("Europe/Moscow")
    /** Среда, 21 октября 2026, 17:00. */
    private val wednesdayEvening = ZonedDateTime.of(2026, 10, 21, 17, 0, 0, 0, moscow)

    @Test
    fun `weekday alarm rings tomorrow morning`() {
        val next = AlarmSettings().next(wednesdayEvening)
        assertEquals(ZonedDateTime.of(2026, 10, 22, 7, 30, 0, 0, moscow), next)
    }

    @Test
    fun `friday evening skips the weekend`() {
        val friday = ZonedDateTime.of(2026, 10, 23, 22, 0, 0, 0, moscow)
        assertEquals(26, AlarmSettings().next(friday)?.dayOfMonth)
        assertEquals(24, AlarmSettings(days = AlarmDays.WEEKEND).next(friday)?.dayOfMonth)
        assertEquals(24, AlarmSettings(days = AlarmDays.EVERY_DAY).next(friday)?.dayOfMonth)
    }

    @Test
    fun `alarm later today rings today, exact minute counts as passed`() {
        val morning = ZonedDateTime.of(2026, 10, 21, 6, 0, 0, 0, moscow)
        assertEquals(21, AlarmSettings().next(morning)?.dayOfMonth)
        val exact = ZonedDateTime.of(2026, 10, 21, 7, 30, 0, 0, moscow)
        assertEquals(22, AlarmSettings().next(exact)?.dayOfMonth)
    }

    @Test
    fun `disabled alarm never rings`() {
        assertNull(AlarmSettings(enabled = false).next(wednesdayEvening))
    }

    @Test
    fun `shifting wraps around midnight`() {
        assertEquals(1435, AlarmSettings(minutes = 5).shifted(-10).minutes)
        assertEquals(0, AlarmSettings(minutes = 1430).shifted(10).minutes)
        assertEquals(455, AlarmSettings().shifted(5).minutes)
    }

    @Test
    fun `sunrise grows during the last fifteen minutes`() {
        val trigger = 1_000_000_000L
        assertEquals(0f, AlarmSettings.sunriseLevel(trigger, trigger - 20 * 60_000), 0.001f)
        assertEquals(0.5f, AlarmSettings.sunriseLevel(trigger, trigger - 450_000), 0.001f)
        assertEquals(0f, AlarmSettings.sunriseLevel(trigger, trigger + 1), 0.001f)
        assertEquals(0f, AlarmSettings.sunriseLevel(null, trigger), 0.001f)
    }
}
