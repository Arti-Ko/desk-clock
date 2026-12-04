package org.sleepycoffee.deskclock.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** Всё, что часы пишут словами. Чистые функции — проверяются тестами без телефона. */
object Format {
    private val russian = Locale.forLanguageTag("ru")
    private val dateFormat = DateTimeFormatter.ofPattern("EE, d MMMM", russian)
    private const val MINUTE = 60_000L

    fun date(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        dateFormat.format(Instant.ofEpochMilli(epochMs).atZone(zone))

    fun clock(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<String, String> {
        val time = Instant.ofEpochMilli(epochMs).atZone(zone)
        return two(time.hour) to two(time.minute)
    }

    fun minutesOfDay(minutes: Int): String = "${two(minutes / 60)}:${two(minutes % 60)}"

    /** «через 9 ч 43 мин», «через 5 мин», «через 2 ч»; минуты округляются вверх, срок наступил — «сейчас». */
    fun until(ms: Long): String {
        val minutes = (ms.coerceAtLeast(0) + MINUTE - 1) / MINUTE
        if (minutes < 1) return "сейчас"
        return "через " + span(minutes)
    }

    /** Сколько длится: «12 мин», «1 ч 5 мин», «меньше минуты». */
    fun duration(ms: Long): String {
        val minutes = ms.coerceAtLeast(0) / MINUTE
        return if (minutes < 1) "меньше минуты" else span(minutes)
    }

    fun ago(ms: Long): String {
        val minutes = ms.coerceAtLeast(0) / MINUTE
        return if (minutes < 1) "только что" else span(minutes) + " назад"
    }

    /** Позиция трека: «1:23», час и дольше — «1:02:03». */
    fun track(seconds: Double): String {
        val total = seconds.coerceAtLeast(0.0).roundToLong()
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val rest = total % 60
        return if (hours > 0) "$hours:${two(minutes.toInt())}:${two(rest.toInt())}" else "$minutes:${two(rest.toInt())}"
    }

    fun unread(count: Int): String = when {
        count == 0 -> "нет новых"
        else -> "$count ${plural(count, "новое", "новых", "новых")}"
    }

    fun reminders(count: Int): String = if (count == 0) "нет на сегодня" else "$count на сегодня"

    fun plural(count: Int, one: String, few: String, many: String): String {
        val tens = count % 100
        val units = count % 10
        return when {
            tens in 11..14 -> many
            units == 1 -> one
            units in 2..4 -> few
            else -> many
        }
    }

    private fun span(minutes: Long): String {
        val hours = minutes / 60
        val rest = minutes % 60
        return when {
            hours == 0L -> "$rest мин"
            rest == 0L -> "$hours ч"
            else -> "$hours ч $rest мин"
        }
    }

    private fun two(value: Int): String = value.toString().padStart(2, '0')
}
