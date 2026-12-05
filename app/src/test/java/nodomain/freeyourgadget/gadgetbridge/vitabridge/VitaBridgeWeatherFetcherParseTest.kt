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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Pure JVM tests for Open-Meteo parsing — no Android classes, no network. */
class VitaBridgeWeatherFetcherParseTest {

    private val nowSec = 1_800_000_000

    private fun weatherJson(
        hourlyTimes: List<String>? = null,
        includeDaily: Boolean = false
    ): String {
        val current = """
            "current": {
              "temperature_2m": 21.0,
              "relative_humidity_2m": 55,
              "apparent_temperature": 22.0,
              "weather_code": 2,
              "wind_speed_10m": 12.5,
              "wind_direction_10m": 180,
              "surface_pressure": 1013.2
            }
        """.trimIndent()
        val hourly = hourlyTimes?.let { times ->
            """
            ,"hourly": {
              "time": [${times.joinToString(",") { "\"$it\"" }}],
              "temperature_2m": [${List(times.size) { "20.0" }.joinToString(",")}],
              "relative_humidity_2m": [${List(times.size) { "50" }.joinToString(",")}],
              "weather_code": [${List(times.size) { "0" }.joinToString(",")}],
              "wind_speed_10m": [${List(times.size) { "10.0" }.joinToString(",")}],
              "wind_direction_10m": [${List(times.size) { "90" }.joinToString(",")}]
            }
            """.trimIndent()
        }.orEmpty()
        val daily = if (includeDaily) {
            """
            ,"daily": {
              "weather_code": [0, 61],
              "temperature_2m_max": [25.0, 26.0],
              "temperature_2m_min": [15.0, 16.0],
              "uv_index_max": [5.0, 6.0],
              "precipitation_probability_max": [10, 20]
            }
            """.trimIndent()
        } else ""
        // Fixed timezone keeps epoch conversion deterministic across machines.
        return "{\"timezone\":\"UTC\",$current$hourly$daily}"
    }

    /** ISO local timestamp [hours] hours after `nowSec`, in UTC. */
    private fun futureIso(hours: Int): String = LocalDateTime.ofEpochSecond(
        nowSec.toLong() + hours * 3600L, 0, ZoneOffset.UTC
    ).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)

    private fun parse(json: String) = VitaBridgeWeatherFetcher.parseOpenMeteoToWeatherSpec(
        jsonText = json,
        cityName = "TestCity",
        latitude = 1.0,
        longitude = 2.0,
        nowSec = nowSec,
        zone = ZoneOffset.UTC
    )

    @Test
    fun malformedHourlyTimestamp_isSkipped() {
        val spec = parse(weatherJson(hourlyTimes = listOf("not-a-date")))
        assertTrue(spec.hourly.isEmpty())
        assertFalse(spec.hourly.any { it.timestamp == 0 })
    }

    @Test
    fun validFutureHourlyTimestamp_isKept() {
        val validIso = futureIso(2)
        val expected = VitaBridgeWeatherFetcher.parseIsoLocalEpochSec(validIso, ZoneOffset.UTC, nowSec)
        assertNotNull(expected)
        val spec = parse(weatherJson(hourlyTimes = listOf("garbage", validIso)))
        assertEquals(1, spec.hourly.size)
        assertEquals(expected, spec.hourly[0].timestamp)
        assertEquals(VitaBridgeWeatherFetcher.celsiusToKelvin(20.0), spec.hourly[0].temp)
        assertEquals(50, spec.hourly[0].humidity)
    }

    @Test
    fun pastHourlyTimestamp_isSkipped() {
        val pastIso = "2020-01-01T12:00:00"
        val spec = parse(weatherJson(hourlyTimes = listOf(pastIso)))
        assertTrue(spec.hourly.isEmpty())
    }

    @Test
    fun missingDailyArrays_producesNoForecastsWithoutCrash() {
        val spec = parse(weatherJson())
        assertTrue(spec.forecasts.isEmpty())
    }

    @Test
    fun currentWeatherFields_areMapped() {
        val spec = parse(weatherJson())
        assertEquals(VitaBridgeWeatherFetcher.celsiusToKelvin(21.0), spec.currentTemp)
        assertEquals(VitaBridgeWeatherFetcher.celsiusToKelvin(22.0), spec.feelsLikeTemp)
        assertEquals(55, spec.currentHumidity)
        assertEquals(VitaBridgeWeatherFetcher.wmoToOwmConditionCode(2), spec.currentConditionCode)
        assertEquals(12.5f, spec.windSpeed)
        assertEquals(180, spec.windDirection)
        assertEquals(1013.2f, spec.pressure)
        assertEquals("TestCity", spec.location)
    }

    @Test
    fun dailyForecasts_startFromTomorrow() {
        val spec = parse(weatherJson(includeDaily = true))
        assertEquals(VitaBridgeWeatherFetcher.celsiusToKelvin(25.0), spec.todayMaxTemp)
        assertEquals(VitaBridgeWeatherFetcher.celsiusToKelvin(15.0), spec.todayMinTemp)
        assertEquals(1, spec.forecasts.size)
        assertEquals(VitaBridgeWeatherFetcher.celsiusToKelvin(26.0), spec.forecasts[0].maxTemp)
        assertEquals(
            VitaBridgeWeatherFetcher.wmoToOwmConditionCode(61),
            spec.forecasts[0].conditionCode
        )
    }

    @Test
    fun hourlyForecasts_areCappedAt24() {
        val times = (1..30).map { futureIso(it) }
        val spec = parse(weatherJson(hourlyTimes = times))
        assertEquals(24, spec.hourly.size)
        assertTrue(spec.hourly.all { it.timestamp != 0 })
    }

    @Test
    fun isoHelper_rejectsMalformedAndAbsurdEpochs() {
        val zone = ZoneId.of("UTC")
        assertNull(VitaBridgeWeatherFetcher.parseIsoLocalEpochSec("", zone, nowSec))
        assertNull(VitaBridgeWeatherFetcher.parseIsoLocalEpochSec("2027-13-99T99:00:00", zone, nowSec))
        assertNull(
            VitaBridgeWeatherFetcher.parseIsoLocalEpochSec(
                "1700-01-01T00:00:00",
                zone,
                nowSec
            )
        )
        val valid = VitaBridgeWeatherFetcher.parseIsoLocalEpochSec(
            "2027-01-01T00:00:00",
            zone,
            nowSec
        )
        assertNotNull(valid)
    }
}
