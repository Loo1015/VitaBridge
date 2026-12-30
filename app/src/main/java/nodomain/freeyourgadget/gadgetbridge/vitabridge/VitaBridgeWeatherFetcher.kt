/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.model.WeatherSpec
import nodomain.freeyourgadget.gadgetbridge.model.weather.Weather
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Built-in keyless Open-Meteo weather fetcher for VitaBridge.
 *
 * Converts Open-Meteo current + hourly + daily JSON into Gadgetbridge's standard [WeatherSpec],
 * stores it via [Weather.setWeatherSpec], and pushes it to all connected devices that support weather.
 */
object VitaBridgeWeatherFetcher {

    private val LOG = LoggerFactory.getLogger(VitaBridgeWeatherFetcher::class.java)
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000

    @JvmStatic
    fun buildOpenMeteoUrl(latitude: Double, longitude: Double): String {
        val lat = String.format(Locale.US, "%.4f", latitude)
        val lon = String.format(Locale.US, "%.4f", longitude)
        return "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,wind_direction_10m,surface_pressure" +
            "&hourly=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m,wind_direction_10m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,uv_index_max,precipitation_probability_max" +
            "&timezone=auto&forecast_days=7"
    }

    @JvmStatic
    fun celsiusToKelvin(celsius: Double): Int = (celsius + 273.15).roundToInt()

    /**
     * Maps WMO weather interpretation code (Open-Meteo) to OpenWeatherMap condition code
     * expected by Gadgetbridge's [WeatherSpec] and device weather mappers.
     */
    @JvmStatic
    fun wmoToOwmConditionCode(wmo: Int): Int = when (wmo) {
        0 -> 800 // Clear sky
        1 -> 801 // Mainly clear
        2 -> 802 // Partly cloudy
        3 -> 804 // Overcast
        45, 48 -> 741 // Fog
        51, 53, 55 -> 301 // Drizzle
        56, 57 -> 311 // Freezing drizzle
        61 -> 500 // Slight rain
        63 -> 501 // Moderate rain
        65 -> 502 // Heavy rain
        66, 67 -> 511 // Freezing rain
        71 -> 600 // Slight snow
        73 -> 601 // Moderate snow
        75 -> 602 // Heavy snow
        77 -> 611 // Snow grains
        80, 81, 82 -> 521 // Rain showers
        85, 86 -> 621 // Snow showers
        95 -> 211 // Thunderstorm
        96, 99 -> 202 // Thunderstorm with hail
        else -> 3200 // Unknown
    }

    @JvmStatic
    fun wmoToZhLabel(wmo: Int): String = wmoToLabel(wmo, Locale.SIMPLIFIED_CHINESE)

    @JvmStatic
    fun wmoToLabel(wmo: Int, context: Context): String = context.getString(wmoLabelRes(wmo))

    @JvmStatic
    @JvmOverloads
    fun wmoToLabel(wmo: Int, locale: Locale = Locale.getDefault()): String {
        val isZh = locale.language.equals("zh", ignoreCase = true)
        return when (wmo) {
            0 -> if (isZh) "晴" else "Clear"
            1, 2 -> if (isZh) "多云" else "Cloudy"
            3 -> if (isZh) "阴" else "Overcast"
            45, 48 -> if (isZh) "雾" else "Fog"
            51, 53, 55, 56, 57 -> if (isZh) "毛毛雨" else "Drizzle"
            61 -> if (isZh) "小雨" else "Light rain"
            63 -> if (isZh) "中雨" else "Moderate rain"
            65 -> if (isZh) "大雨" else "Heavy rain"
            66, 67 -> if (isZh) "冻雨" else "Freezing rain"
            71, 73, 75, 77, 85, 86 -> if (isZh) "雪" else "Snow"
            80, 81, 82 -> if (isZh) "阵雨" else "Rain showers"
            95, 96, 99 -> if (isZh) "雷阵雨" else "Thunderstorm"
            else -> if (isZh) "未知" else "Unknown"
        }
    }

    private fun wmoLabelRes(wmo: Int): Int = when (wmo) {
        0 -> R.string.vb_r2_hc_weather_clear
        1, 2 -> R.string.vb_r2_hc_weather_cloudy
        3 -> R.string.vb_r2_hc_weather_overcast
        45, 48 -> R.string.vb_r2_hc_weather_fog
        51, 53, 55, 56, 57 -> R.string.vb_r2_hc_weather_drizzle
        61 -> R.string.vb_r2_hc_weather_light_rain
        63 -> R.string.vb_r2_hc_weather_moderate_rain
        65 -> R.string.vb_r2_hc_weather_heavy_rain
        66, 67 -> R.string.vb_r2_hc_weather_freezing_rain
        71, 73, 75, 77, 85, 86 -> R.string.vb_r2_hc_weather_snow
        80, 81, 82 -> R.string.vb_r2_hc_weather_showers
        95, 96, 99 -> R.string.vb_r2_hc_weather_thunderstorm
        else -> R.string.vb_r2_hc_weather_unknown
    }

    /**
     * Parses a local ISO-8601 timestamp in [zone] into epoch seconds.
     * Returns null for malformed input or absurd epochs (not within ~100 years of [nowSec]).
     * Pure JVM helper — safe to unit test without Android.
     */
    @JvmStatic
    internal fun parseIsoLocalEpochSec(iso: String, zone: ZoneId, nowSec: Int): Int? {
        if (iso.isBlank()) return null
        val epoch = runCatching {
            LocalDateTime.parse(iso, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                .atZone(zone).toEpochSecond()
        }.getOrNull() ?: return null
        // Guard against absurd values: within roughly 100 years before/after now.
        if (epoch < nowSec - 100L * 365 * 24 * 3600 || epoch > nowSec + 100L * 365 * 24 * 3600) {
            return null
        }
        return epoch.toInt()
    }

    @JvmStatic
    @JvmOverloads
    fun parseOpenMeteoToWeatherSpec(
        jsonText: String,
        cityName: String,
        latitude: Double,
        longitude: Double,
        nowSec: Int = (System.currentTimeMillis() / 1000L).toInt(),
        zone: ZoneId = ZoneId.systemDefault(),
        context: Context? = null,
    ): WeatherSpec {
        val root = JSONObject(jsonText)
        val forecastZone = runCatching { ZoneId.of(root.getString("timezone")) }.getOrDefault(zone)
        val current = root.optJSONObject("current")
        val daily = root.optJSONObject("daily")
        val hourly = root.optJSONObject("hourly")

        val spec = WeatherSpec()
        spec.timestamp = nowSec
        spec.location = cityName.ifBlank { String.format(Locale.US, "%.2f,%.2f", latitude, longitude) }
        spec.latitude = latitude.toFloat()
        spec.longitude = longitude.toFloat()
        spec.isCurrentLocation = 1

        if (current != null) {
            val curWmo = current.optInt("weather_code", -1)
            spec.currentTemp = celsiusToKelvin(current.optDouble("temperature_2m", 20.0))
            spec.feelsLikeTemp = celsiusToKelvin(current.optDouble("apparent_temperature", current.optDouble("temperature_2m", 20.0)))
            spec.currentHumidity = current.optInt("relative_humidity_2m", 0)
            spec.currentConditionCode = wmoToOwmConditionCode(curWmo)
            spec.currentCondition = if (context != null) wmoToLabel(curWmo, context) else wmoToLabel(curWmo)
            spec.windSpeed = current.optDouble("wind_speed_10m", 0.0).toFloat()
            spec.windDirection = current.optInt("wind_direction_10m", 0)
            spec.pressure = current.optDouble("surface_pressure", 0.0).toFloat()
        }

        val maxArr = daily?.optJSONArray("temperature_2m_max")
        val minArr = daily?.optJSONArray("temperature_2m_min")
        val dailyCodeArr = daily?.optJSONArray("weather_code")
        // All three arrays are essential for a daily forecast entry.
        if (maxArr != null && minArr != null && dailyCodeArr != null) {
            val count = minOf(maxArr.length(), minArr.length(), dailyCodeArr.length())
            if (count > 0) {
                spec.todayMaxTemp = celsiusToKelvin(maxArr.optDouble(0, 20.0))
                spec.todayMinTemp = celsiusToKelvin(minArr.optDouble(0, 15.0))
                daily.optJSONArray("uv_index_max")?.let { uvArr ->
                    if (uvArr.length() > 0) spec.uvIndex = uvArr.optDouble(0, 0.0).toFloat()
                }
                daily.optJSONArray("precipitation_probability_max")?.let { precipArr ->
                    if (precipArr.length() > 0) spec.precipProbability = precipArr.optInt(0, 0)
                }
                // WeatherSpec.forecasts starts from tomorrow onward (index 1..count-1)
                for (i in 1 until count) {
                    val d = WeatherSpec.Daily()
                    d.maxTemp = celsiusToKelvin(maxArr.optDouble(i, 20.0))
                    d.minTemp = celsiusToKelvin(minArr.optDouble(i, 15.0))
                    d.conditionCode = wmoToOwmConditionCode(dailyCodeArr.optInt(i, -1))
                    spec.forecasts.add(d)
                }
            } else {
                spec.todayMaxTemp = spec.currentTemp
                spec.todayMinTemp = spec.currentTemp
            }
        } else {
            // No daily arrays: fall back to the current temperature rather than leaving 0 K.
            spec.todayMaxTemp = spec.currentTemp
            spec.todayMinTemp = spec.currentTemp
        }

        val timeArr = hourly?.optJSONArray("time")
        val tempArr = hourly?.optJSONArray("temperature_2m")
        val hourlyCodeArr = hourly?.optJSONArray("weather_code")
        // time, temperature and weather code are essential for an hourly entry.
        if (timeArr != null && tempArr != null && hourlyCodeArr != null) {
            val humArr = hourly.optJSONArray("relative_humidity_2m")
            val windArr = hourly.optJSONArray("wind_speed_10m")
            val dirArr = hourly.optJSONArray("wind_direction_10m")
            val count = minOf(timeArr.length(), tempArr.length(), hourlyCodeArr.length())
            var added = 0
            for (i in 0 until count) {
                if (added >= 24) break
                val iso = timeArr.optString(i, "")
                val epochSec = parseIsoLocalEpochSec(iso, forecastZone, nowSec) ?: continue
                if (epochSec < nowSec - 1800) continue
                val h = WeatherSpec.Hourly()
                h.timestamp = epochSec
                h.temp = celsiusToKelvin(tempArr.optDouble(i, 20.0))
                h.conditionCode = wmoToOwmConditionCode(hourlyCodeArr.optInt(i, -1))
                h.humidity = humArr?.optInt(i, 0) ?: 0
                h.windSpeed = windArr?.optDouble(i, 0.0)?.toFloat() ?: 0f
                h.windDirection = dirArr?.optInt(i, 0) ?: 0
                spec.hourly.add(h)
                added++
            }
        }

        return spec
    }

    /**
     * Fetches fresh weather from Open-Meteo if allowed by [VitaBridgeWeatherPolicy] and pushes
     * the resulting [WeatherSpec] to Gadgetbridge's weather repository and connected devices.
     */
    @JvmStatic
    fun fetchAndPushBlocking(
        context: Context,
        latitude: Double,
        longitude: Double,
        cityName: String,
        trigger: VitaBridgeWeatherPolicy.Trigger
    ): Boolean {
        val nowMs = System.currentTimeMillis()
        val (lastPushMs, _) = VitaBridgeWeatherPolicy.getLastPushSummary(context)
        val decision = VitaBridgeWeatherPolicy.evaluatePush(
            trigger = trigger,
            nowMs = nowMs,
            localTime = LocalTime.now(),
            lastPushMs = lastPushMs,
            intervalMinutes = VitaBridgeWeatherPolicy.getIntervalMinutes(context)
        )
        if (!decision.shouldPush) {
            LOG.debug("Skipping weather push: {}", decision.reason)
            return false
        }

        val url = URL(buildOpenMeteoUrl(latitude, longitude))
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                LOG.warn("Open-Meteo HTTP {}", code)
                return false
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val spec = parseOpenMeteoToWeatherSpec(body, cityName, latitude, longitude, context = context)
            @Suppress("DEPRECATION")
            Weather.setWeatherSpec(listOf(spec))
            val targets = GBApplication.app().deviceManager.devices.filter {
                it.isInitialized &&
                    !VitaBridgeDeviceArchiveManager.isArchived(context, it.address) &&
                    it.deviceCoordinator.supportsWeather(it)
            }
            for (device in targets) GBApplication.deviceService(device).onSendWeather()
            if (targets.isNotEmpty()) {
                VitaBridgeWeatherPolicy.recordPushSuccess(context, spec.location.orEmpty(), nowMs)
            }
            true
        } catch (e: Exception) {
            LOG.warn("Failed to fetch/push Open-Meteo weather", e)
            false
        } finally {
            conn.disconnect()
        }
    }
}
