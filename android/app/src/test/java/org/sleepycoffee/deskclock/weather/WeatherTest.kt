package org.sleepycoffee.deskclock.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherTest {
    @Test
    fun `open-meteo answer becomes a short line`() {
        val body = """{"latitude":42.88,"current":{"time":"2026-10-21T17:00","temperature_2m":9.4,
            "apparent_temperature":6.2,"weather_code":61,"wind_speed_10m":7.1}}"""
        val weather = OpenMeteo.parse(body)
        assertEquals(9, weather?.temperature)
        assertEquals(6, weather?.feelsLike)
        assertEquals("+9° дождь", weather?.summary)
    }

    @Test
    fun `broken answers are ignored`() {
        assertNull(OpenMeteo.parse("{}"))
        assertNull(OpenMeteo.parse("""{"current":{"weather_code":1}}"""))
        assertNull(OpenMeteo.parse("<html>"))
    }

    @Test
    fun `temperature signs and codes`() {
        assertEquals("−2°", Wmo.temperature(-2))
        assertEquals("0°", Wmo.temperature(0))
        assertEquals("ясно", Wmo.text(0))
        assertEquals("гроза", Wmo.text(95))
        assertEquals("—", Wmo.text(42))
    }
}
