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
import nodomain.freeyourgadget.gadgetbridge.R
import org.slf4j.LoggerFactory
import java.util.Locale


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
            putLong(VitaBridgeWeatherPolicy.PREF_LAST_LOC_MS, location.time)
        }
        return lat to lng
    }

    @JvmStatic
    @SuppressLint("MissingPermission")
    fun requestFreshLocation(context: Context, callback: Callback) {
        if (!hasLocationPermission(context)) {
            callback.onLocationFailed(context.getString(R.string.vb_r2_hc_loc_no_permission))
            return
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            callback.onLocationFailed(context.getString(R.string.vb_r2_hc_loc_unsupported))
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
                callback.onLocationFailed(context.getString(R.string.vb_r2_hc_loc_disabled))
            }
            return
        }

        val handler = Handler(Looper.getMainLooper())
        val executor = ContextCompat.getMainExecutor(context)
        val deadline = android.os.SystemClock.elapsedRealtime() + LOCATION_TIMEOUT_MS
        var index = 0
        var stopProvider: (() -> Unit)? = null

        fun nextProvider() {
            stopProvider?.invoke()
            stopProvider = null
            val remaining = deadline - android.os.SystemClock.elapsedRealtime()
            if (index == orderedProviders.size || remaining <= 0) {
                val fallback = getBestLastKnownLocation(context)
                if (fallback != null) callback.onLocationAcquired(fallback)
                else callback.onLocationFailed(context.getString(R.string.vb_r2_hc_loc_timeout))
                return
            }

            val budget = remaining / (orderedProviders.size - index)
            val provider = orderedProviders[index++]
            var active = true
            val timeout = Runnable { if (active) nextProvider() }
            val signal = CancellationSignal()
            var listener: LocationListener? = null
            stopProvider = {
                active = false
                handler.removeCallbacks(timeout)
                signal.cancel()
                listener?.let { runCatching { lm.removeUpdates(it) } }
            }
            fun accept(location: Location?) {
                if (!active) return
                if (location == null) nextProvider()
                else {
                    stopProvider?.invoke()
                    stopProvider = null
                    callback.onLocationAcquired(location)
                }
            }

            handler.postDelayed(timeout, budget)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    lm.getCurrentLocation(provider, signal, executor, ::accept)
                } else {
                    val legacyListener = object : LocationListener {
                        override fun onLocationChanged(location: Location) = accept(location)
                    }
                    listener = legacyListener
                    @Suppress("DEPRECATION")
                    lm.requestSingleUpdate(provider, legacyListener, Looper.getMainLooper())
                }
            }.onFailure {
                LOG.debug("Location provider {} failed", provider, it)
                nextProvider()
            }
        }

        handler.post { nextProvider() }
    }

    private fun isProviderUsable(lm: LocationManager, provider: String): Boolean {
        return runCatching {
            lm.allProviders.contains(provider) && lm.isProviderEnabled(provider)
        }.getOrDefault(false)
    }
}
