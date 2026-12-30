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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.location.Address
import android.location.Geocoder
import androidx.core.content.edit
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import java.time.LocalTime
import java.util.concurrent.TimeUnit

class VitaBridgeWeatherWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val trigger = inputData.getString(TRIGGER)?.let(VitaBridgeWeatherPolicy.Trigger::valueOf)
            ?: VitaBridgeWeatherPolicy.Trigger.SCHEDULED_POLL
        refresh(applicationContext, trigger)
        return Result.success()
    }

    companion object {
        const val ENABLED = "vitabridge_builtin_weather"
        private const val PERIODIC = "VitaBridgeWeatherPeriodic"
        private const val IMMEDIATE = "VitaBridgeWeatherImmediate"
        private const val TRIGGER = "trigger"
        internal const val LATITUDE = "location_latitude"
        internal const val LONGITUDE = "location_longitude"
        internal const val AUTO_LOCATION = "use_updated_location_if_available"
        // The old city-only coordinate key must not suppress district lookup after upgrading.
        private const val LOCATION_NAME_COORDINATES = "vitabridge_weather_location_name_coordinates"
        private const val LOCATION_NAME = "vitabridge_weather_location_name"
        private val mutex = Mutex()

        internal fun savedCoordinates(prefs: SharedPreferences): Pair<Double, Double>? {
            val latitude = prefs.getString(LATITUDE, null)
            val longitude = prefs.getString(LONGITUDE, null)
            // Upstream seeds both preferences with "0"; an explicit save is stored as "0.0".
            if (latitude == "0" && longitude == "0") return null
            val lat = latitude?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
            val lon = longitude?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
            return lat to lon
        }

        internal fun needsLocationForManualRefresh(prefs: SharedPreferences): Boolean =
            prefs.getBoolean(AUTO_LOCATION, false) || savedCoordinates(prefs) == null

        fun install(context: Context) {
            val connected = mutableSetOf<String>()
            LocalBroadcastManager.getInstance(context).registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE) ?: return
                    if (!device.isInitialized) {
                        connected.remove(device.address)
                    } else if (device.deviceCoordinator.supportsWeather(device) && connected.add(device.address)) {
                        enqueue(context, VitaBridgeWeatherPolicy.Trigger.DEVICE_RECONNECTED)
                    }
                }
            }, IntentFilter(GBDevice.ACTION_DEVICE_CHANGED))
            schedule(context)
        }

        private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            if (!prefs.getBoolean(ENABLED, false)) {
                manager.cancelUniqueWork(PERIODIC)
                manager.cancelUniqueWork(IMMEDIATE)
                return
            }
            val request = PeriodicWorkRequest.Builder(
                VitaBridgeWeatherWorker::class.java, VitaBridgeWeatherPolicy.getIntervalMinutes(context).toLong(),
                TimeUnit.MINUTES
            ).setConstraints(constraints()).build()
            manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun enqueue(context: Context, trigger: VitaBridgeWeatherPolicy.Trigger) {
            if (!PreferenceManager.getDefaultSharedPreferences(context).getBoolean(ENABLED, false)) return
            val work = OneTimeWorkRequest.Builder(VitaBridgeWeatherWorker::class.java)
                .setConstraints(constraints())
                .setInputData(Data.Builder().putString(TRIGGER, trigger.name).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(IMMEDIATE, ExistingWorkPolicy.REPLACE, work)
        }

        suspend fun refresh(
            context: Context,
            trigger: VitaBridgeWeatherPolicy.Trigger
        ): Boolean = withContext(Dispatchers.IO) {
            mutex.withLock {
                val prefs = PreferenceManager.getDefaultSharedPreferences(context)
                val manual = trigger == VitaBridgeWeatherPolicy.Trigger.MANUAL_REFRESH
                if (!manual && (!prefs.getBoolean(ENABLED, false) || VitaBridgeWeatherPolicy.isInQuietHours(LocalTime.now()))) {
                    return@withLock false
                }
                val (lastPush, previousLocationName) = VitaBridgeWeatherPolicy.getLastPushSummary(context)
                if (!manual && GBApplication.app().deviceManager.devices.none {
                        it.isInitialized &&
                            !VitaBridgeDeviceArchiveManager.isArchived(context, it.address) &&
                            it.deviceCoordinator.supportsWeather(it)
                    }) return@withLock false

                val autoLocation = prefs.getBoolean(AUTO_LOCATION, false)
                val now = System.currentTimeMillis()
                val savedLocationMs = prefs.getLong(VitaBridgeWeatherPolicy.PREF_LAST_LOC_MS, 0)
                val freshCached = VitaBridgeWeatherPolicy.shouldReuseCachedLocation(trigger, now, savedLocationMs)
                if (autoLocation && !manual && !freshCached) {
                    VitaBridgeLocationHelper.getBestLastKnownLocation(context)
                        ?.takeIf { now - it.time in 0..VitaBridgeWeatherPolicy.LOCATION_CACHE_TTL_MS }
                        ?.let(VitaBridgeLocationHelper::persistCoordinates)
                }

                val (lat, lon) = savedCoordinates(prefs) ?: return@withLock false
                val locationName = resolveLocationName(prefs, "$lat,$lon", manual) {
                    reverseGeocode(context, lat, lon)
                }
                val effectiveTrigger = if (!manual && locationName != null && locationName != previousLocationName) {
                    VitaBridgeWeatherPolicy.Trigger.CITY_CHANGED
                } else trigger
                val decision = VitaBridgeWeatherPolicy.evaluatePush(
                    effectiveTrigger, now, LocalTime.now(), lastPush, VitaBridgeWeatherPolicy.getIntervalMinutes(context)
                )
                if (!decision.shouldPush) return@withLock false
                VitaBridgeWeatherFetcher.fetchAndPushBlocking(context, lat, lon, locationName.orEmpty(), effectiveTrigger)
            }
        }

        internal fun resolveLocationName(
            prefs: SharedPreferences,
            coordinates: String,
            manual: Boolean,
            lookup: () -> Address?,
        ): String? {
            val cached = prefs.getString(LOCATION_NAME, null)
                .takeIf { prefs.getString(LOCATION_NAME_COORDINATES, null) == coordinates }
            if (!manual && cached != null) return cached

            val address = lookup() ?: return cached
            // Android sub-locality may describe a neighborhood. Use city fallback for known names below district level.
            val subLocality = address.subLocality?.trim()?.takeUnless { name ->
                listOf("街道", "社区", "小区", "镇", "乡", "村").any { name.endsWith(it) }
            }
            val localNames = listOfNotNull(subLocality, address.subAdminArea, address.locality)
                .map { it.trim() }.filter { it.isNotEmpty() }
            val name = localNames.firstOrNull { it.endsWith('区') || it.endsWith('县') || it.endsWith('旗') }
                ?: localNames.firstOrNull()
                ?: address.adminArea?.trim()?.takeIf { it.isNotEmpty() }
                ?: return cached
            prefs.edit {
                putString(LOCATION_NAME_COORDINATES, coordinates)
                putString(LOCATION_NAME, name)
            }
            return name
        }

        @Suppress("DEPRECATION")
        private fun reverseGeocode(context: Context, lat: Double, lon: Double): Address? = runCatching {
            Geocoder(context).getFromLocation(lat, lon, 1)?.firstOrNull()
        }.getOrNull()
    }
}
