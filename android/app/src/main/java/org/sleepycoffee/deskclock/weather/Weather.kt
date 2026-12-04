package org.sleepycoffee.deskclock.weather

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.sleepycoffee.deskclock.data.Prefs
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class Weather(val temperature: Int, val feelsLike: Int, val code: Int, val windMs: Double) {
    val summary: String get() = "${Wmo.temperature(temperature)} ${Wmo.text(code)}"
}

/** Коды погоды WMO, которые отдаёт Open-Meteo, — по-русски. */
object Wmo {
    fun text(code: Int): String = when (code) {
        0 -> "ясно"
        1 -> "почти ясно"
        2 -> "облачно"
        3 -> "пасмурно"
        45, 48 -> "туман"
        51, 53, 55, 56, 57 -> "морось"
        61, 63, 66 -> "дождь"
        65, 67 -> "ливень"
        71, 73, 75, 77 -> "снег"
        80, 81, 82 -> "ливень"
        85, 86 -> "снегопад"
        95, 96, 99 -> "гроза"
        else -> "—"
    }

    fun temperature(value: Int): String = when {
        value > 0 -> "+$value°"
        value < 0 -> "−${-value}°"
        else -> "0°"
    }
}

object OpenMeteo {
    fun url(latitude: Double, longitude: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=$latitude&longitude=$longitude" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
            "&wind_speed_unit=ms&timezone=auto"

    fun parse(body: String): Weather? = runCatching {
        val current = (Json.parseToJsonElement(body) as JsonObject)["current"] as JsonObject
        fun number(key: String): Double? = (current[key] as? JsonPrimitive)?.doubleOrNull
        Weather(
            temperature = number("temperature_2m")?.roundToInt() ?: return null,
            feelsLike = number("apparent_temperature")?.roundToInt() ?: 0,
            code = current["weather_code"]?.jsonPrimitive?.intOrNull ?: -1,
            windMs = number("wind_speed_10m") ?: 0.0,
        )
    }.getOrNull()
}

/** Погоду телефон берёт сам — она нужна и тогда, когда Мак выключен. Ключ API не нужен. */
class WeatherRepo(private val prefs: Prefs, private val scope: CoroutineScope) {
    private val _weather = MutableStateFlow<Weather?>(null)
    val weather: StateFlow<Weather?> = _weather.asStateFlow()
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()

    fun start() {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                val fresh = fetch()
                if (fresh != null) _weather.value = fresh
                delay(if (fresh != null) REFRESH_MS else RETRY_MS)
            }
        }
    }

    private fun fetch(): Weather? = runCatching {
        val request = Request.Builder().url(OpenMeteo.url(prefs.latitude, prefs.longitude)).build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.string()?.let(OpenMeteo::parse) else null
        }
    }.onFailure { Log.w("DeskClock", "погода не пришла", it) }.getOrNull()

    private companion object {
        const val REFRESH_MS = 20 * 60 * 1000L
        const val RETRY_MS = 2 * 60 * 1000L
    }
}
