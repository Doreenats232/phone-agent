package com.phoneagent.weather

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Free forecasts from Open-Meteo (no account or key needed). */
object Weather {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun describe(code: Int): String = when (code) {
        0 -> "clear sky"
        1 -> "mostly clear"
        2 -> "partly cloudy"
        3 -> "overcast"
        45, 48 -> "fog"
        in 51..57 -> "drizzle"
        in 61..65 -> "rain"
        66, 67 -> "freezing rain"
        in 71..77 -> "snow"
        in 80..82 -> "rain showers"
        85, 86 -> "snow showers"
        95 -> "thunderstorm"
        96, 99 -> "thunderstorm with hail"
        else -> "mixed weather"
    }

    private suspend fun fetch(url: okhttp3.HttpUrl): JSONObject = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Weather service error ${r.code}")
            JSONObject(r.body?.string().orEmpty())
        }
    }

    /** Looks up a place name. Returns latitude, longitude and a display label. */
    suspend fun geocode(name: String): Triple<Double, Double, String>? {
        val u = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("name", name).addQueryParameter("count", "1").build()
        val first = fetch(u).optJSONArray("results")?.optJSONObject(0) ?: return null
        val label = listOf(first.optString("name"), first.optString("country")).filter { it.isNotBlank() }.joinToString(", ")
        return Triple(first.getDouble("latitude"), first.getDouble("longitude"), label)
    }

    private suspend fun raw(lat: Double, lon: Double, days: Int): JSONObject {
        val u = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", lat.toString())
            .addQueryParameter("longitude", lon.toString())
            .addQueryParameter("current", "temperature_2m,apparent_temperature,weather_code,wind_speed_10m")
            .addQueryParameter("daily", "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max")
            .addQueryParameter("forecast_days", days.coerceIn(1, 7).toString())
            .addQueryParameter("timezone", "auto")
            .build()
        return fetch(u)
    }

    suspend fun forecast(lat: Double, lon: Double, label: String, days: Int = 3): String {
        val j = raw(lat, lon, days)
        val cur = j.getJSONObject("current")
        val d = j.getJSONObject("daily")
        val sb = StringBuilder()
        sb.append("Weather for $label. Now: ${cur.getDouble("temperature_2m").toInt()}°C (feels ${cur.getDouble("apparent_temperature").toInt()}°C), ")
            .append(describe(cur.getInt("weather_code"))).append(", wind ${cur.getDouble("wind_speed_10m").toInt()} km/h.\n")
        val dates = d.getJSONArray("time")
        for (i in 0 until dates.length()) {
            sb.append("${dates.getString(i)}: ${describe(d.getJSONArray("weather_code").getInt(i))}, ")
                .append("${d.getJSONArray("temperature_2m_min").getDouble(i).toInt()} to ${d.getJSONArray("temperature_2m_max").getDouble(i).toInt()}°C, ")
                .append("rain chance ${d.getJSONArray("precipitation_probability_max").optInt(i)}%\n")
        }
        return sb.toString().trim()
    }

    /** A short warning for the morning heads-up, or null when the day is unremarkable. */
    suspend fun alert(lat: Double, lon: Double): String? {
        val d = raw(lat, lon, 1).getJSONObject("daily")
        val rain = d.getJSONArray("precipitation_probability_max").optInt(0)
        val max = d.getJSONArray("temperature_2m_max").getDouble(0).toInt()
        val code = d.getJSONArray("weather_code").getInt(0)
        return when {
            code >= 95 -> "Thunderstorms expected today."
            rain >= 50 -> "Rain likely today ($rain%). Take an umbrella."
            max >= 33 -> "Hot day ahead: up to $max°C."
            else -> null
        }
    }
}
