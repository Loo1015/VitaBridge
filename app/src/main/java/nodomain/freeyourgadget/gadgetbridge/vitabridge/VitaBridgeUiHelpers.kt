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
import android.content.Intent
import android.text.InputType
import android.widget.Toast
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import java.util.Date

internal object VitaBridgeUiHelpers {

    fun bindUnifiedHealthConnectStatus(
        fragment: PreferenceFragmentCompat,
        prefs: VitaBridgePrefs,
        scope: LifecycleCoroutineScope
    ) {
        val statusPref = fragment.findPreference<Preference>(VitaBridgePrefs.PREF_GRANT_HC_READ)
        statusPref?.setOnPreferenceClickListener {
            val ctx = fragment.requireContext()
            ctx.startActivity(Intent(ctx, HealthConnectPreferencesActivity::class.java))
            true
        }

        fragment.findPreference<EditTextPreference>(VitaBridgePrefs.PREF_INITIAL_LOOKBACK_DAYS)?.let { lookbackPref ->
            lookbackPref.setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_NUMBER }
            lookbackPref.summary = fragment.getString(
                R.string.vitabridge_sync_lookback_summary,
                prefs.initialLookbackDays.toString()
            )
            lookbackPref.setOnPreferenceChangeListener { pref, newVal ->
                val parsed = (newVal as? String)?.toIntOrNull()?.coerceIn(1, 30) ?: 7
                pref.summary = fragment.getString(R.string.vitabridge_sync_lookback_summary, parsed.toString())
                true
            }
        }

        refreshHealthConnectStatus(fragment, scope)
    }

    fun refreshHealthConnectStatus(
        fragment: PreferenceFragmentCompat,
        scope: LifecycleCoroutineScope
    ) {
        val pref = fragment.findPreference<Preference>(VitaBridgePrefs.PREF_GRANT_HC_READ) ?: return
        scope.launch {
            val summary = withContext(Dispatchers.IO) {
                val ctx = fragment.context ?: return@withContext ""
                buildPermissionSummary(ctx)
            }
            if (fragment.isAdded && summary.isNotEmpty()) {
                pref.summary = summary
            }
        }
    }

    private suspend fun buildPermissionSummary(context: Context): String {
        val client = HealthConnectClientProvider.healthConnectInit(context)
            ?: return context.getString(R.string.vitabridge_hc_unavailable)

        val granted = runCatching {
            client.permissionController.getGrantedPermissions()
        }.getOrDefault(emptySet())

        val totalTypes = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size
        val grantedTypes = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.count {
            HealthPermission.getReadPermission(it) in granted
        }
        val bgSupported = runCatching {
            client.features.getFeatureStatus(
                HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
            ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        }.getOrDefault(false)

        val bgLabel = when {
            !bgSupported -> context.getString(R.string.vitabridge_bg_supported_na)
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted ->
                context.getString(R.string.vitabridge_bg_supported_yes)
            else -> context.getString(R.string.vitabridge_bg_supported_no)
        }
        return context.getString(R.string.vitabridge_grant_hc_read_status, grantedTypes, totalTypes, bgLabel)
    }

    fun formatSingleSinkStatus(
        context: Context,
        prefs: VitaBridgePrefs,
        sinkId: String,
        emptyFallback: String = context.getString(R.string.vitabridge_status_idle)
    ): String {
        val ts = prefs.getLastSyncTimeMillis(sinkId)
        val msg = prefs.getLastSyncStatus(sinkId)
        if (ts <= 0L && msg.isBlank()) {
            return emptyFallback
        }
        val timeText = if (ts > 0L) DateTimeUtils.formatDateTime(Date(ts)) else "-"
        return "[$timeText] $msg"
    }

    fun runManualSingleSinkSync(
        fragment: PreferenceFragmentCompat,
        scope: LifecycleCoroutineScope,
        runWebhook: Boolean,
        runSaf: Boolean,
        onComplete: () -> Unit
    ) {
        scope.launch {
            val ctx = fragment.requireContext()
            val summary = withContext(Dispatchers.IO) {
                VitaBridgeSyncCoordinator(ctx).runSync(
                    runWebhook = runWebhook,
                    runSaf = runSaf
                )
            }
            if (fragment.isAdded) {
                onComplete()
                Toast.makeText(
                    fragment.requireContext(),
                    summary.messages.joinToString("\n"),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}
