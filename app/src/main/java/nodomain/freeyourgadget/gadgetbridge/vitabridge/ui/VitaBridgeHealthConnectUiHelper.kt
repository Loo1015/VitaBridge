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
import android.widget.Toast
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHcPriorityChecker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthConnectSyncGuard
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthReader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncCoordinator

/**
 * Reorganizes HealthConnectPreferencesActivity in the VitaBridge flavor into a crystal-clear
 * bidirectional flow.
 */
object VitaBridgeHealthConnectUiHelper {
    private const val KEY_SYNC_NOW_WRITE = "vb_hc_sync_now_write"
    private const val KEY_READ_CATEGORY = "vb_hc_read_direction_cat"
    private const val KEY_READ_STATUS = "vb_hc_read_status"
    private const val KEY_PRIORITY_CHECK = "vb_hc_priority_check"
    private const val KEY_READ_PULL_NOW = "vb_hc_read_pull_now"
    private const val ONE_TIME_WORK_NAME = "HealthConnectSyncWorker_OneTime"

    /** Returns -1 if Health Connect is unavailable or permissions could not be read. */
    internal suspend fun readPermissionCount(context: Context): Int = withContext(Dispatchers.IO) {
        try {
            val client = HealthConnectClientProvider.healthConnectInit(context) ?: return@withContext -1
            val granted = client.permissionController.getGrantedPermissions()
            VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.count { HealthPermission.getReadPermission(it) in granted }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            -1
        }
    }

    @JvmStatic
    fun enhance(fragment: PreferenceFragmentCompat) {
        if (!VitaBridgeUiMode.isEnabled()) return
        val ctx = fragment.context ?: return
        val screen = fragment.preferenceScreen ?: return

        val generalCat = fragment.findPreference<PreferenceCategory>("pref_key_healthconnect_general")
        val syncCat = fragment.findPreference<PreferenceCategory>("pref_key_healthconnect_sync")
        val devicesCat = fragment.findPreference<PreferenceCategory>("pref_key_healthconnect_devices")

        // 1. General overview section
        generalCat?.apply {
            order = 10
            title = ctx.getString(R.string.vb_r2_hc_overview_title)
            summary = ctx.getString(R.string.vb_r2_hc_overview_summary)
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_ENABLED)?.apply {
            order = 10
            title = ctx.getString(R.string.vb_r2_hc_enable_title)
            summary = ctx.getString(R.string.vb_r2_hc_enable_summary)
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_REQUEST_PERMISSIONS)?.apply {
            order = 20
            title = ctx.getString(R.string.vb_r2_hc_regrant_title)
            summary = ctx.getString(R.string.vb_r2_hc_regrant_summary)
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_SETTINGS)?.apply {
            order = 30
            title = ctx.getString(R.string.vb_r2_hc_manage_apps_title)
            summary = ctx.getString(R.string.vb_r2_hc_manage_apps_summary)
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_DISABLE_NOTICE)?.isVisible = false

        // 2. Direction 1: Device -> Health Connect (Write)
        syncCat?.apply {
            order = 20
            title = ctx.getString(R.string.vb_r2_hc_write_cat_title)
            summary = ctx.getString(R.string.vb_r2_hc_write_cat_summary)
        }

        val deviceSelectPref = fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION)
        if (deviceSelectPref != null && syncCat != null) {
            devicesCat?.removePreference(deviceSelectPref)
            deviceSelectPref.order = 40
            deviceSelectPref.title = ctx.getString(R.string.vb_r2_hc_write_devices_title)
            deviceSelectPref.summary = ctx.getString(R.string.vb_r2_hc_write_devices_summary)
            syncCat.addPreference(deviceSelectPref)
        }
        if (devicesCat != null) {
            devicesCat.isVisible = false
        }

        val manualPref = fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_MANUAL_SETTINGS)
        if (manualPref != null && syncCat != null) {
            generalCat?.removePreference(manualPref)
            manualPref.order = 50
            manualPref.title = ctx.getString(R.string.vb_r2_hc_backfill_title)
            manualPref.summary = ctx.getString(R.string.vb_r2_hc_backfill_summary)
            syncCat.addPreference(manualPref)
        }

        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_SYNC_STATUS)?.apply {
            order = 15
            title = ctx.getString(R.string.vb_r2_hc_write_status_title)
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_SYNC_ON_EVENT)?.apply {
            order = 20
            title = ctx.getString(R.string.vb_r2_hc_auto_write_title)
            summary = ctx.getString(R.string.vb_r2_hc_auto_write_summary)
        }
        fragment.findPreference<Preference>("health_connect_detailed_workout_sync")?.apply {
            order = 30
            title = ctx.getString(R.string.vb_r2_hc_detailed_workout_title)
            summary = ctx.getString(R.string.vb_r2_hc_detailed_workout_summary)
        }
        fragment.findPreference<Preference>("health_connect_sync_notice")?.isVisible = false

        if (syncCat != null && fragment.findPreference<Preference>(KEY_SYNC_NOW_WRITE) == null) {
            val syncNowPref = Preference(ctx).apply {
                key = KEY_SYNC_NOW_WRITE
                order = 5
                setIcon(R.drawable.ic_vb_sync)
                title = ctx.getString(R.string.vb_r2_hc_sync_now_write_title)
                summary = ctx.getString(R.string.vb_r2_hc_sync_now_write_summary)
                setOnPreferenceClickListener {
                    triggerWriteSyncWithConcurrencyGuard(fragment)
                    true
                }
            }
            syncCat.addPreference(syncNowPref)
        }

        // 3. Direction 2: Health Connect -> VitaBridge (Read)
        if (fragment.findPreference<PreferenceCategory>(KEY_READ_CATEGORY) == null) {
            val readCat = PreferenceCategory(ctx).apply {
                key = KEY_READ_CATEGORY
                order = 30
                title = ctx.getString(R.string.vb_r2_hc_read_cat_title)
                summary = ctx.getString(R.string.vb_r2_hc_read_cat_summary)
                isIconSpaceReserved = false
            }
            screen.addPreference(readCat)

            val readStatusPref = Preference(ctx).apply {
                key = KEY_READ_STATUS
                order = 10
                setIcon(R.drawable.ic_vb_hc)
                title = ctx.getString(R.string.vb_r2_hc_read_status_title)
                summary = ctx.getString(R.string.vb_r2_hc_read_status_checking)
                setOnPreferenceClickListener {
                    fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_SETTINGS)?.performClick()
                    true
                }
            }
            readCat.addPreference(readStatusPref)

            val priorityPref = Preference(ctx).apply {
                key = KEY_PRIORITY_CHECK
                order = 15
                setIcon(R.drawable.ic_vb_hc)
                title = ctx.getString(R.string.vb_r2_hc_priority_check_title)
                summary = ctx.getString(R.string.vb_r2_hc_priority_check_summary)
                setOnPreferenceClickListener {
                    VitaBridgeHcPriorityChecker.openHealthConnectSettings(ctx)
                    true
                }
            }
            readCat.addPreference(priorityPref)

            val pullNowPref = Preference(ctx).apply {
                key = KEY_READ_PULL_NOW
                order = 20
                setIcon(R.drawable.ic_vb_cloud)
                title = ctx.getString(R.string.vb_r2_hc_pull_external_title)
                summary = ctx.getString(R.string.vb_r2_hc_pull_external_summary)
                setOnPreferenceClickListener {
                    triggerReadPullWithConcurrencyGuard(fragment)
                    true
                }
            }
            readCat.addPreference(pullNowPref)
        }

        refreshReadDirectionStatus(fragment)
    }

    @JvmStatic
    fun refreshReadDirectionStatus(fragment: PreferenceFragmentCompat) {
        if (!VitaBridgeUiMode.isEnabled()) return
        val statusPref = fragment.findPreference<Preference>(KEY_READ_STATUS) ?: return
        fragment.lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                val ctx = fragment.context ?: return@withContext ""
                buildReadStatusText(ctx)
            }
            if (fragment.isAdded && text.isNotEmpty()) {
                statusPref.summary = text
            }
        }
    }

    private suspend fun buildReadStatusText(context: Context): String {
        val client = HealthConnectClientProvider.healthConnectInit(context)
            ?: return context.getString(R.string.vb_r2_hc_unavailable)
        val granted = runCatching { client.permissionController.getGrantedPermissions() }
            .getOrDefault(emptySet())
        val total = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size
        val count = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.count {
            HealthPermission.getReadPermission(it) in granted
        }
        val bgSupported = runCatching {
            client.features.getFeatureStatus(
                HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
            ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        }.getOrDefault(false)
        val bgText = when {
            !bgSupported -> context.getString(R.string.vb_r2_hc_bg_not_required)
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted ->
                context.getString(R.string.vb_r2_hc_bg_enabled)
            else -> context.getString(R.string.vb_r2_hc_bg_disabled_tap)
        }
        return context.getString(R.string.vb_r2_hc_read_status_format, count, total, bgText)
    }

    private fun triggerWriteSyncWithConcurrencyGuard(fragment: PreferenceFragmentCompat) {
        val ctx = fragment.context ?: return
        val enabled = GBApplication.getPrefs().getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)
        if (!enabled) {
            GB.toast(ctx, ctx.getString(R.string.vb_r2_hc_toast_enable_first), Toast.LENGTH_SHORT, GB.WARN)
            return
        }

        fragment.lifecycleScope.launch {
            val busyReason = withContext(Dispatchers.IO) {
                VitaBridgeHealthConnectSyncGuard.checkBusyReason(ctx)
            }
            if (!fragment.isAdded) return@launch
            if (busyReason != null) {
                GB.toast(ctx, busyReason, Toast.LENGTH_LONG, GB.ERROR)
                return@launch
            }

            val request = OneTimeWorkRequest.Builder(HealthConnectSyncWorker::class.java)
                .setInputData(Data.Builder().putBoolean("initial_sync", false).build())
                .addTag(HealthConnectPreferencesActivity.HealthConnectPreferencesFragment.HEALTH_CONNECT_SYNC_WORKER_TAG)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                ONE_TIME_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
            GB.toast(ctx, ctx.getString(R.string.vb_r2_hc_toast_write_started), Toast.LENGTH_SHORT, GB.INFO)
        }
    }

    private fun triggerReadPullWithConcurrencyGuard(fragment: PreferenceFragmentCompat) {
        val ctx = fragment.context ?: return
        fragment.lifecycleScope.launch {
            val busyReason = withContext(Dispatchers.IO) {
                VitaBridgeHealthConnectSyncGuard.checkBusyReason(ctx)
            }
            if (!fragment.isAdded) return@launch
            if (busyReason != null) {
                GB.toast(ctx, busyReason, Toast.LENGTH_LONG, GB.ERROR)
                return@launch
            }

            val vbPrefs = VitaBridgePrefs(ctx)
            if (!vbPrefs.hasAnyActiveSink()) {
                GB.toast(ctx, ctx.getString(R.string.vb_r2_hc_toast_read_checked), Toast.LENGTH_SHORT, GB.INFO)
                refreshReadDirectionStatus(fragment)
                return@launch
            }

            GB.toast(ctx, ctx.getString(R.string.vb_r2_hc_toast_pulling), Toast.LENGTH_SHORT, GB.INFO)
            val summary = withContext(Dispatchers.IO) {
                VitaBridgeSyncCoordinator(ctx).runSync()
            }
            if (fragment.isAdded) {
                val msg = summary.messages.joinToString("\n").ifBlank { ctx.getString(R.string.vb_r2_hc_toast_pull_done) }
                GB.toast(ctx, msg, Toast.LENGTH_LONG, GB.INFO)
                refreshReadDirectionStatus(fragment)
            }
        }
    }
}
