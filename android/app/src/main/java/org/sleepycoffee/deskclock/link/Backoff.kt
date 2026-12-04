package org.sleepycoffee.deskclock.link

/** Пауза перед следующей попыткой: 1 → 2 → 4 → 8 → 15 → 30 с и дальше по 30. */
object Backoff {
    private val steps = longArrayOf(1_000, 2_000, 4_000, 8_000, 15_000, 30_000)

    fun delayMs(attempt: Int): Long = steps[attempt.coerceIn(0, steps.lastIndex)]
}
