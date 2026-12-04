package org.sleepycoffee.deskclock.alarm

import java.time.DayOfWeek
import java.time.ZonedDateTime

enum class AlarmDays(val label: String, val word: String) {
    WEEKDAYS("Будни", "будни"),
    EVERY_DAY("Все дни", "каждый день"),
    WEEKEND("Сб, Вс", "сб, вс");

    fun includes(day: DayOfWeek): Boolean = when (this) {
        WEEKDAYS -> day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY
        EVERY_DAY -> true
        WEEKEND -> day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY
    }
}

data class AlarmSettings(
    val enabled: Boolean = true,
    /** Минуты от полуночи: 450 — это 07:30. */
    val minutes: Int = 450,
    val days: AlarmDays = AlarmDays.WEEKDAYS,
    val sunrise: Boolean = true,
    val soundUri: String? = null,
    val soundTitle: String? = null,
) {
    /** Ближайшее срабатывание строго позже [now]; выключен — null. */
    fun next(now: ZonedDateTime): ZonedDateTime? {
        if (!enabled) return null
        for (offset in 0L..DAYS_AHEAD) {
            val day = now.toLocalDate().plusDays(offset)
            if (!days.includes(day.dayOfWeek)) continue
            val candidate = day.atTime(minutes / 60, minutes % 60).atZone(now.zone)
            if (candidate.isAfter(now)) return candidate
        }
        return null
    }

    fun shifted(byMinutes: Int): AlarmSettings = copy(minutes = Math.floorMod(minutes + byMinutes, MINUTES_PER_DAY))

    companion object {
        const val MINUTES_PER_DAY = 24 * 60
        private const val DAYS_AHEAD = 7L
        /** Рассвет начинается за столько до звонка. */
        const val SUNRISE_MS = 15 * 60 * 1000L

        /** Доля рассвета 0..1 за [SUNRISE_MS] до [trigger]; вне окна — 0. */
        fun sunriseLevel(trigger: Long?, now: Long): Float {
            if (trigger == null) return 0f
            val left = trigger - now
            if (left <= 0 || left > SUNRISE_MS) return 0f
            return (1f - left.toFloat() / SUNRISE_MS).coerceIn(0f, 1f)
        }
    }
}
