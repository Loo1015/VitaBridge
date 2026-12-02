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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.location.Location
import android.text.InputType
import android.text.format.DateFormat
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeLocationHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherPolicy
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherWorker.Companion.AUTO_LOCATION
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherWorker.Companion.LATITUDE
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherWorker.Companion.LONGITUDE
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Entry
import java.util.Date

/** Shared by the settings tab and its older language/units entry point. */
internal class VitaBridgeWeatherSettings(
    private val context: Context,
    private val page: VitaBridgeSettingsPage,
    private val scope: CoroutineScope,
    private val requestLocationPermission: () -> Unit,
) {
    private enum class LocationAction { UPDATE, REFRESH }

    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private var pendingLocation: LocationAction? = null
    private var refreshing = false
    private var locationView: TextView? = null
    private var lastPushView: TextView? = null

    fun render(card: LinearLayout): Map<Entry, View> {
        val enabled = prefs.getBoolean(VitaBridgeWeatherWorker.ENABLED, false)
        val intervalGroup = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = enabled
        }
        val automatic = page.toggle(
            card, context.settingsTitle(Entry.WEATHER_AUTO), enabled,
            context.getString(R.string.vb_settings_weather_auto_summary)
        ) {
            prefs.edit { putBoolean(VitaBridgeWeatherWorker.ENABLED, it) }
            intervalGroup.isVisible = it
            VitaBridgeWeatherWorker.schedule(context)
        }
        val automaticRow = automatic.parent as View
        page.divider(card)
        val location = page.choiceRow(
            card, context.settingsTitle(Entry.WEATHER_LOCATION), locationSummary(),
            context.getString(R.string.vb_settings_weather_location_hint),
        ) {
            chooseLocation()
        }
        locationView = location
        val locationRow = card.getChildAt(card.childCount - 1)
        card.addView(intervalGroup)
        page.divider(intervalGroup)
        val intervals = listOf(60, 120, 240)
        val interval = page.segmentedRow(
            intervalGroup,
            context.settingsTitle(Entry.WEATHER_INTERVAL),
            intervals.map { context.getString(R.string.vb_settings_weather_hour_option, it / 60) },
            selectedIndex = intervals.indexOf(VitaBridgeWeatherPolicy.getIntervalMinutes(context)).coerceAtLeast(0),
            stacked = true,
        ) {
            prefs.edit { putInt(VitaBridgeWeatherPolicy.PREF_WEATHER_INTERVAL_MIN, intervals[it]) }
            VitaBridgeWeatherWorker.schedule(context)
        }
        page.divider(card)
        val refresh = page.actionRow(
            card, context.settingsTitle(Entry.WEATHER_REFRESH),
            context.getString(R.string.vb_settings_weather_refresh_action), subtitle = lastPushSummary()
        ) { refreshNow() }
        lastPushView = refresh

        return mapOf(
            Entry.WEATHER_AUTO to automaticRow,
            Entry.WEATHER_LOCATION to locationRow,
            Entry.WEATHER_INTERVAL to interval,
            Entry.WEATHER_REFRESH to card.getChildAt(card.childCount - 1),
        )
    }

    fun updateSummaries() {
        locationView?.text = locationSummary()
        lastPushView?.text = lastPushSummary()
    }

    private fun locationSummary(): String {
        if (pendingLocation != null) return context.getString(R.string.vb_ui_s_1d6a3bfa)
        if (prefs.getBoolean(AUTO_LOCATION, false)) return context.getString(R.string.vb_settings_weather_auto_location)
        val (latitude, longitude) = VitaBridgeWeatherWorker.savedCoordinates(prefs)
            ?: return context.getString(R.string.vb_settings_weather_no_location)
        return "$latitude, $longitude"
    }

    private fun lastPushSummary(): String {
        val (timestamp, city) = VitaBridgeWeatherPolicy.getLastPushSummary(context)
        if (timestamp <= 0) return context.getString(R.string.vb_settings_weather_never)
        val date = Date(timestamp)
        val time = "${DateFormat.getDateFormat(context).format(date)} ${DateFormat.getTimeFormat(context).format(date)}"
        return if (city.isNullOrBlank()) time else context.getString(R.string.vb_settings_weather_last, city, time)
    }

    private fun chooseLocation() {
        if (pendingLocation != null) return
        val choices = buildList<Pair<Int, () -> Unit>> {
            add(R.string.vb_settings_weather_auto_location to {
                prefs.edit { putBoolean(AUTO_LOCATION, true) }
                locate(LocationAction.UPDATE)
            })
            add(R.string.vb_settings_weather_get_location to { locate(LocationAction.UPDATE) })
            add(R.string.vb_ui_s_b3421759 to { editCoordinates() })
            if (prefs.getBoolean(AUTO_LOCATION, false)) {
                add(R.string.vb_settings_weather_stop_location to {
                    prefs.edit { putBoolean(AUTO_LOCATION, false) }
                    updateSummaries()
                })
            }
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.settingsTitle(Entry.WEATHER_LOCATION))
            .setItems(choices.map { context.getString(it.first) }.toTypedArray()) { _, index ->
                choices[index].second()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editCoordinates() {
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(page.dp(24), 0, page.dp(24), 0)
        }
        fun field(label: Int, key: String) = EditText(context).apply {
            hint = context.getString(label)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(prefs.getString(key, null))
            fields.addView(this)
        }
        val latitude = field(R.string.vb_ui_s_7e9f7787, LATITUDE)
        val longitude = field(R.string.vb_ui_s_7cfa2fed, LONGITUDE)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.vb_ui_s_b3421759)
            .setView(fields)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.vb_ui_s_fadf24db, null)
            .show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val lat = latitude.text.toString().trim().replace(',', '.').toDoubleOrNull()
            val lon = longitude.text.toString().trim().replace(',', '.').toDoubleOrNull()
            when {
                lat == null || lat !in -90.0..90.0 -> latitude.error = context.getString(R.string.vb_ui_s_1dbc7aa2)
                lon == null || lon !in -180.0..180.0 -> longitude.error = context.getString(R.string.vb_ui_s_c2d5df8c)
                else -> {
                    prefs.edit {
                        putBoolean(AUTO_LOCATION, false)
                        putString(LATITUDE, lat.toString())
                        putString(LONGITUDE, lon.toString())
                        putLong(VitaBridgeWeatherPolicy.PREF_LAST_LOC_MS, System.currentTimeMillis())
                    }
                    updateSummaries()
                    VitaBridgeWeatherWorker.enqueue(context, VitaBridgeWeatherPolicy.Trigger.CITY_CHANGED)
                    dialog.dismiss()
                }
            }
        }
    }

    private fun refreshNow() {
        if (refreshing || pendingLocation != null) return
        if (VitaBridgeWeatherWorker.needsLocationForManualRefresh(prefs)) locate(LocationAction.REFRESH)
        else refreshWeather()
    }

    private fun locate(action: LocationAction) {
        pendingLocation = action
        updateSummaries()
        if (VitaBridgeLocationHelper.hasLocationPermission(context)) fetchLocation(action)
        else requestLocationPermission()
    }

    fun onPermissionResult() {
        val action = pendingLocation ?: return
        if (VitaBridgeLocationHelper.hasLocationPermission(context)) fetchLocation(action)
        else finishLocation(action, context.getString(R.string.vb_ui_s_4c9ddd58))
    }

    private fun fetchLocation(action: LocationAction) {
        VitaBridgeLocationHelper.requestFreshLocation(context.applicationContext, object : VitaBridgeLocationHelper.Callback {
            override fun onLocationAcquired(location: Location) {
                scope.launch {
                    if (action != LocationAction.REFRESH || VitaBridgeWeatherWorker.needsLocationForManualRefresh(prefs)) {
                        VitaBridgeLocationHelper.persistCoordinates(location)
                    }
                    finishLocation(action)
                }
            }

            override fun onLocationFailed(reason: String) {
                scope.launch { finishLocation(action, reason) }
            }
        })
    }

    private fun finishLocation(action: LocationAction, failure: String? = null) {
        pendingLocation = null
        updateSummaries()
        when {
            action == LocationAction.REFRESH -> refreshWeather()
            failure != null -> Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
            else -> VitaBridgeWeatherWorker.enqueue(context, VitaBridgeWeatherPolicy.Trigger.SCHEDULED_POLL)
        }
    }

    private fun refreshWeather() {
        refreshing = true
        scope.launch {
            try {
                val success = VitaBridgeWeatherWorker.refresh(
                    context.applicationContext, VitaBridgeWeatherPolicy.Trigger.MANUAL_REFRESH
                )
                Toast.makeText(
                    context,
                    if (success) R.string.vb_settings_weather_refreshed else R.string.vb_settings_weather_failed,
                    Toast.LENGTH_SHORT,
                ).show()
                updateSummaries()
            } finally {
                refreshing = false
            }
        }
    }
}
