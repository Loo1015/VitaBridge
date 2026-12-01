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
import androidx.preference.PreferenceManager
import java.time.LocalTime

/**
 * Battery-friendly location reuse & weather push throttling policy for VitaBridge.
 *
 * - Default refresh interval: 2 hours (configurable 1h / 2h / 4h).
 * - Default quiet hours: 23:00–06:30 local time (suppresses background auto-push, manual refresh always allowed).
 * - Location cache reuse window: 2 hours in background so GPS is not woken unnecessarily.
 */
object VitaBridgeWeatherPolicy {

    const val PREF_WEATHER_INTERVAL_MIN = "vitabridge_weather_interval_min"
    const val PREF_WEATHER_QUIET_ENABLED = "vitabridge_weather_quiet_enabled"
    const val PREF_LAST_PUSH_MS = "vitabridge_weather_last_push_ms"
    const val PREF_LAST_PUSH_CITY = "vitabridge_weather_last_push_city"
    const val PREF_LAST_LOC_MS = "vitabridge_weather_last_loc_ms"

    const val DEFAULT_INTERVAL_MIN = 120
    const val LOCATION_CACHE_TTL_MS = 2L * 60L * 60L * 1000L

    enum class Trigger {
        MANUAL_REFRESH,
        DEVICE_RECONNECTED,
        CITY_CHANGED,
        SCHEDULED_POLL
    }

    data class PushDecision(
        val shouldPush: Boolean,
        val reason: String
    )

    @JvmStatic
    fun isInQuietHours(
        now: LocalTime,
        quietStart: LocalTime = LocalTime.of(23, 0),
        quietEnd: LocalTime = LocalTime.of(6, 30)
    ): Boolean {
        return if (quietStart.isAfter(quietEnd)) {
            !now.isBefore(quietStart) || now.isBefore(quietEnd)
        } else {
            !now.isBefore(quietStart) && now.isBefore(quietEnd)
        }
    }

    @JvmStatic
    fun shouldReuseCachedLocation(
        trigger: Trigger,
        nowMs: Long,
        lastLocationMs: Long,
        ttlMs: Long = LOCATION_CACHE_TTL_MS
    ): Boolean {
        if (trigger == Trigger.MANUAL_REFRESH) return false
        if (lastLocationMs <= 0L) return false
        return (nowMs - lastLocationMs) in 0L..ttlMs
    }

    @JvmStatic
    fun evaluatePush(
        trigger: Trigger,
        nowMs: Long,
        localTime: LocalTime,
        lastPushMs: Long,
        intervalMinutes: Int = DEFAULT_INTERVAL_MIN,
        quietHoursEnabled: Boolean = true
    ): PushDecision {
        if (trigger == Trigger.MANUAL_REFRESH) {
            return PushDecision(true, "manual_refresh")
        }
        if (quietHoursEnabled && isInQuietHours(localTime)) {
            return PushDecision(false, "quiet_hours")
        }
        if (trigger == Trigger.CITY_CHANGED) {
            return PushDecision(true, "city_changed")
        }
        val intervalMs = intervalMinutes.coerceIn(30, 480) * 60_000L
        if (lastPushMs <= 0L || (nowMs - lastPushMs) >= intervalMs) {
            return PushDecision(true, "interval_elapsed")
        }
        if (trigger == Trigger.DEVICE_RECONNECTED) {
            return PushDecision(true, "device_reconnected")
        }
        return PushDecision(false, "throttled")
    }

    @JvmStatic
    fun recordPushSuccess(context: Context, city: String, nowMs: Long = System.currentTimeMillis()) {
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext).edit()
            .putLong(PREF_LAST_PUSH_MS, nowMs)
            .putString(PREF_LAST_PUSH_CITY, city)
            .apply()
    }

    @JvmStatic
    fun getLastPushSummary(context: Context): Pair<Long, String?> {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        return prefs.getLong(PREF_LAST_PUSH_MS, 0L) to prefs.getString(PREF_LAST_PUSH_CITY, null)
    }

    @JvmStatic
    fun getIntervalMinutes(context: Context): Int {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        return prefs.getInt(PREF_WEATHER_INTERVAL_MIN, DEFAULT_INTERVAL_MIN).coerceIn(30, 480)
    }
}
