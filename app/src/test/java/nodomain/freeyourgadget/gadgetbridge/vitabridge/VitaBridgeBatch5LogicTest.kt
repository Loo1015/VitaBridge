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

import android.location.Address
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

class VitaBridgeBatch5LogicTest : nodomain.freeyourgadget.gadgetbridge.test.TestBase() {

    @Test
    fun weatherPolicyRespectsQuietHoursThrottleAndManualOverride() {
        val nowMs = 1_796_000_000_000L
        val oneHourAgo = nowMs - 60 * 60_000L
        val threeHoursAgo = nowMs - 180 * 60_000L

        // Quiet hours 23:00..06:30 blocks scheduled poll
        val nightPoll = VitaBridgeWeatherPolicy.evaluatePush(
            trigger = VitaBridgeWeatherPolicy.Trigger.SCHEDULED_POLL,
            nowMs = nowMs,
            localTime = LocalTime.of(2, 15),
            lastPushMs = threeHoursAgo,
            intervalMinutes = 120,
            quietHoursEnabled = true
        )
        assertFalse(nightPoll.shouldPush)
        assertEquals("quiet_hours", nightPoll.reason)

        // Manual refresh always bypasses quiet hours & throttle
        val nightManual = VitaBridgeWeatherPolicy.evaluatePush(
            trigger = VitaBridgeWeatherPolicy.Trigger.MANUAL_REFRESH,
            nowMs = nowMs,
            localTime = LocalTime.of(2, 15),
            lastPushMs = oneHourAgo
        )
        assertTrue(nightManual.shouldPush)

        // Daytime poll within 2h interval is throttled
        val dayThrottled = VitaBridgeWeatherPolicy.evaluatePush(
            trigger = VitaBridgeWeatherPolicy.Trigger.SCHEDULED_POLL,
            nowMs = nowMs,
            localTime = LocalTime.of(14, 0),
            lastPushMs = oneHourAgo,
            intervalMinutes = 120
        )
        assertFalse(dayThrottled.shouldPush)

        // City change during daytime pushes immediately
        val cityChange = VitaBridgeWeatherPolicy.evaluatePush(
            trigger = VitaBridgeWeatherPolicy.Trigger.CITY_CHANGED,
            nowMs = nowMs,
            localTime = LocalTime.of(14, 0),
            lastPushMs = oneHourAgo
        )
        assertTrue(cityChange.shouldPush)

        // Background location cache reused within 2 hours, bypassed on manual refresh
        assertTrue(VitaBridgeWeatherPolicy.shouldReuseCachedLocation(VitaBridgeWeatherPolicy.Trigger.SCHEDULED_POLL, nowMs, oneHourAgo))
        assertFalse(VitaBridgeWeatherPolicy.shouldReuseCachedLocation(VitaBridgeWeatherPolicy.Trigger.MANUAL_REFRESH, nowMs, oneHourAgo))
    }

    @Test
    fun weatherLocationReplacesOldCityCacheWithDistrict() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val coordinates = "22.54,114.05"
        prefs.edit()
            .putString("vitabridge_weather_city_coordinates", coordinates)
            .putString(VitaBridgeWeatherPolicy.PREF_LAST_PUSH_CITY, "深圳市")
            .apply()

        val name = VitaBridgeWeatherWorker.resolveLocationName(prefs, coordinates, manual = false) {
            Address(Locale.SIMPLIFIED_CHINESE).apply {
                subLocality = "福田区"
                subAdminArea = "深圳市"
                locality = "深圳市"
            }
        }

        assertEquals("福田区", name)
        assertEquals("福田区", VitaBridgeWeatherWorker.resolveLocationName(prefs, coordinates, manual = false) {
            error("A scheduled refresh should reuse the name for these coordinates")
        })
        assertNull(VitaBridgeWeatherWorker.resolveLocationName(prefs, "22.56,114.12", manual = false) { null })
    }

    @Test
    fun weatherLocationPrefersCountyOverNeighborhoodAndFallsBackToCity() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val coordinates = "23.0,114.0"
        val address = Address(Locale.SIMPLIFIED_CHINESE).apply {
            subLocality = "示例社区"
            subAdminArea = "博罗县"
            locality = "惠州市"
        }

        assertEquals("博罗县", VitaBridgeWeatherWorker.resolveLocationName(prefs, coordinates, manual = false) { address })

        address.subAdminArea = " "
        assertEquals("惠州市", VitaBridgeWeatherWorker.resolveLocationName(prefs, coordinates, manual = true) { address })
        assertEquals("惠州市", VitaBridgeWeatherWorker.resolveLocationName(prefs, coordinates, manual = true) { null })
    }

    @Test
    fun openMeteoJsonParsesIntoStandardWeatherSpec() {
        val sampleJson = """
            {
              "current": {
                "temperature_2m": 22.0,
                "apparent_temperature": 21.0,
                "relative_humidity_2m": 55,
                "weather_code": 0,
                "wind_speed_10m": 12.5,
                "wind_direction_10m": 180,
                "surface_pressure": 1013.2
              },
              "daily": {
                "weather_code": [0, 61],
                "temperature_2m_max": [25.0, 20.0],
                "temperature_2m_min": [15.0, 12.0],
                "uv_index_max": [6.5, 3.0],
                "precipitation_probability_max": [10, 80]
              }
            }
        """.trimIndent()

        val spec = VitaBridgeWeatherFetcher.parseOpenMeteoToWeatherSpec(
            jsonText = sampleJson,
            cityName = "福田区",
            latitude = 22.54,
            longitude = 114.05,
            nowSec = 1_796_000_000,
            zone = ZoneId.of("Asia/Shanghai")
        )

        assertEquals("福田区", spec.location)
        assertEquals(295, spec.currentTemp) // 22 + 273.15
        assertEquals(800, spec.currentConditionCode) // WMO 0 -> OWM 800
        assertEquals(55, spec.currentHumidity)
        assertEquals(298, spec.todayMaxTemp)
        assertEquals(288, spec.todayMinTemp)
        assertEquals(1, spec.forecasts.size) // tomorrow only
        assertEquals(500, spec.forecasts[0].conditionCode) // WMO 61 -> OWM 500
    }

    @Test
    fun hntDescriptionXmlParsesTitleVersionAuthorAndScreenCode() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <HwTheme>
              <title>Minimal Paper</title>
              <title-cn>极简纸感</title-cn>
              <author>VitaBridge</author>
              <screen>HNHD05</screen>
              <version>1.2.0</version>
            </HwTheme>
        """.trimIndent()

        assertTrue(VitaBridgeWatchfacePreviewResolver.isWatchfaceCandidate("honor_band10.hnt"))
        val meta = VitaBridgeWatchfacePreviewResolver.parseDescriptionXml(xml)
        assertEquals("极简纸感", meta.title)
        assertEquals("1.2.0", meta.version)
        assertEquals("VitaBridge", meta.author)
        assertEquals("HNHD05", meta.screen)
    }
}
