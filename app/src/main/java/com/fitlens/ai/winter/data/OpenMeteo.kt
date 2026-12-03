package com.fitlens.ai.winter.data

import com.fitlens.ai.winter.domain.Conditions
import com.fitlens.ai.winter.domain.Weather
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

internal object OpenMeteo {
    private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    fun read(coordinates: String): Weather {
        val parts = coordinates.split(',')
        require(parts.size == 2)
        val latitude = parts[0].trim().toDouble()
        val longitude = parts[1].trim().toDouble()
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", latitude.toString()).addQueryParameter("longitude", longitude.toString())
            .addQueryParameter("current", "temperature_2m,apparent_temperature,is_day,precipitation,snowfall,weather_code,wind_speed_10m")
            .addQueryParameter("timezone", "GMT").build()
        return http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful)
            val row = JSONObject(requireNotNull(response.body).string()).getJSONObject("current")
            val time = LocalDateTime.parse(row.getString("time")).toInstant(ZoneOffset.UTC)
            parseCurrent(row, time)
        }
    }

    internal fun parseCurrent(row: JSONObject, time: Instant): Weather {
        val code = row.getInt("weather_code")
        val wind = row.getDouble("wind_speed_10m")
        val ice = code in setOf(56, 57, 66, 67)
        val conditions = if (wind >= 40 || ice || code in setOf(45, 48, 65, 75, 82, 86, 95, 96, 99)) {
            Conditions.UNSUITABLE
        } else {
            Conditions.SUITABLE
        }
        // A forecast alone cannot confirm snowpack, terrain or ski access.
        return Weather(time, conditions, row.getDouble("temperature_2m"), row.getDouble("apparent_temperature"),
            row.getDouble("precipitation"), wind, row.getDouble("snowfall"), true.takeIf { ice }, row.getInt("is_day") == 1)
    }
}
