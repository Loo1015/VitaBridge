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

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import org.slf4j.LoggerFactory
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reliable modern Android location helper replacing deprecated `getBestProvider` + `requestSingleUpdate`:
 * - Probes FUSED (API 31+), NETWORK, GPS, and PASSIVE providers cleanly so indoor updates actually succeed.
 * - Uses API 30+ `LocationManager.getCurrentLocation` with a bounded timeout and last-known fallback.
 * - Persists fresh coordinates back into SharedPreferences so the UI stays in sync.
 */
object VitaBridgeLocationHelper {
    private val LOG = LoggerFactory.getLogger(VitaBridgeLocationHelper::class.java)
    private const val LOCATION_TIMEOUT_MS = 8_000L

    interface Callback {
        fun onLocationAcquired(location: Location)
        fun onLocationFailed(reason: String)
    }

    @JvmStatic
    fun hasLocationPermission(context: Context): Boolean {
        val coarse = ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val fine = ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    @JvmStatic
    @SuppressLint("MissingPermission")
    fun getBestLastKnownLocation(context: Context): Location? {
        if (!hasLocationPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }.distinct()

        var best: Location? = null
        for (provider in candidates) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        }
        return best
    }

    @JvmStatic
    fun persistCoordinates(location: Location): Pair<String, String> {
        val lat = String.format(Locale.US, "%.6f", location.latitude).trimEnd('0').trimEnd('.')
        val lng = String.format(Locale.US, "%.6f", location.longitude).trimEnd('0').trimEnd('.')
        GBApplication.getPrefs().preferences.edit {
            putString("location_latitude", lat)
            putString("location_longitude", lng)
        }
        return lat to lng
    }

    @JvmStatic
    @SuppressLint("MissingPermission")
    fun requestFreshLocation(context: Context, callback: Callback) {
        if (!hasLocationPermission(context)) {
            callback.onLocationFailed("未授予位置权限，请在系统权限中允许访问位置")
            return
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            callback.onLocationFailed("当前设备不支持定位服务")
            return
        }

        val orderedProviders = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isProviderUsable(lm, LocationManager.FUSED_PROVIDER)) {
                add(LocationManager.FUSED_PROVIDER)
            }
            if (isProviderUsable(lm, LocationManager.NETWORK_PROVIDER)) {
                add(LocationManager.NETWORK_PROVIDER)
            }
            if (isProviderUsable(lm, LocationManager.GPS_PROVIDER)) {
                add(LocationManager.GPS_PROVIDER)
            }
        }

        if (orderedProviders.isEmpty()) {
            val fallback = getBestLastKnownLocation(context)
            if (fallback != null) {
                callback.onLocationAcquired(fallback)
            } else {
                callback.onLocationFailed("系统定位开关未开启，请在系统下拉栏打开定位服务")
            }
            return
        }

        val finished = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())
        val signals = mutableListOf<CancellationSignal>()
        val activeListeners = mutableListOf<LocationListener>()

        fun deliverSuccess(loc: Location) {
            if (!finished.compareAndSet(false, true)) return
            signals.forEach { runCatching { it.cancel() } }
            activeListeners.forEach { runCatching { lm.removeUpdates(it) } }
            mainHandler.removeCallbacksAndMessages(null)
            mainHandler.post { callback.onLocationAcquired(loc) }
        }

        mainHandler.postDelayed({
            if (!finished.compareAndSet(false, true)) return@postDelayed
            signals.forEach { runCatching { it.cancel() } }
            activeListeners.forEach { runCatching { lm.removeUpdates(it) } }
            val fallback = getBestLastKnownLocation(context)
            if (fallback != null) {
                LOG.info("Fresh location timed out; using best last-known location")
                callback.onLocationAcquired(fallback)
            } else {
                callback.onLocationFailed("定位超时（室内 GPS 信号较弱），请确认系统已开启定位与网络定位")
            }
        }, LOCATION_TIMEOUT_MS)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val executor = ContextCompat.getMainExecutor(context)
            for (provider in orderedProviders) {
                val sig = CancellationSignal()
                signals.add(sig)
                runCatching {
                    lm.getCurrentLocation(provider, sig, executor) { loc ->
                        if (loc != null) {
                            deliverSuccess(loc)
                        }
                    }
                }.onFailure { LOG.debug("getCurrentLocation failed for {}: {}", provider, it.message) }
            }
        } else {
            @Suppress("DEPRECATION")
            for (provider in orderedProviders) {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        deliverSuccess(location)
                    }
                }
                activeListeners.add(listener)
                runCatching {
                    lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                }.onFailure { LOG.debug("requestSingleUpdate failed for {}: {}", provider, it.message) }
            }
        }
    }

    private fun isProviderUsable(lm: LocationManager, provider: String): Boolean {
        return runCatching {
            lm.allProviders.contains(provider) && lm.isProviderEnabled(provider)
        }.getOrDefault(false)
    }
}
