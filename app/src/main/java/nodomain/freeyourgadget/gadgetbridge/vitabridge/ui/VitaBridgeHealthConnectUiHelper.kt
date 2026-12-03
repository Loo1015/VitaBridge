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
            title = "双向互通总览"
            summary = "Health Connect 是手机系统的健康中枢：支持把手环/体脂秤数据写进去，也支持把其他健康应用数据读回 VitaBridge"
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_ENABLED)?.apply {
            order = 10
            title = "开启 Health Connect 双向互通"
            summary = "开启后即可与系统健康中心互传步数、心率、睡眠、体脂与运动记录"
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_REQUEST_PERMISSIONS)?.apply {
            order = 20
            title = "补充/重新授权读写权限"
            summary = "若部分指标未能读写，点此一键补全 Health Connect 权限"
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_SETTINGS)?.apply {
            order = 30
            title = "管理外部应用权限"
            summary = "在系统界面查看已授权应用与数据来源优先级"
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_DISABLE_NOTICE)?.isVisible = false

        // 2. Direction 1: Device -> Health Connect (Write)
        syncCat?.apply {
            order = 20
            title = "写入到 Health Connect"
            summary = "将手环、手表与体脂秤采集的数据写入 Health Connect，供其他应用共享"
        }

        val deviceSelectPref = fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION)
        if (deviceSelectPref != null && syncCat != null) {
            devicesCat?.removePreference(deviceSelectPref)
            deviceSelectPref.order = 40
            deviceSelectPref.title = "允许写入的设备"
            deviceSelectPref.summary = "勾选哪些已配对的手环或体脂秤需要把数据写入 Health Connect"
            syncCat.addPreference(deviceSelectPref)
        }
        if (devicesCat != null) {
            devicesCat.isVisible = false
        }

        val manualPref = fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_MANUAL_SETTINGS)
        if (manualPref != null && syncCat != null) {
            generalCat?.removePreference(manualPref)
            manualPref.order = 50
            manualPref.title = "按日期补传历史数据"
            manualPref.summary = "选择日期范围，将本机历史记录手动补写到 Health Connect"
            syncCat.addPreference(manualPref)
        }

        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_SYNC_STATUS)?.apply {
            order = 15
            title = "最近写入状态"
        }
        fragment.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_SYNC_ON_EVENT)?.apply {
            order = 20
            title = "设备同步完成后自动写入"
            summary = "每次手环或体脂秤同步结束，自动将新增数据写入 Health Connect"
        }
        fragment.findPreference<Preference>("health_connect_detailed_workout_sync")?.apply {
            order = 30
            title = "写入详细运动轨迹与心率曲线"
            summary = "同步运动时附带完整 GPS 路线与逐分钟心率样本"
        }
        fragment.findPreference<Preference>("health_connect_sync_notice")?.isVisible = false

        if (syncCat != null && fragment.findPreference<Preference>(KEY_SYNC_NOW_WRITE) == null) {
            val syncNowPref = Preference(ctx).apply {
                key = KEY_SYNC_NOW_WRITE
                order = 5
                setIcon(R.drawable.ic_vb_sync)
                title = "立即同步到 Health Connect"
                summary = "将已选设备的最新健康与运动记录同步至 Health Connect"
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
                title = "从 Health Connect 读取"
                summary = "读取其他运动与健康应用写入的数据，汇总到「运动」页并供文件导出或 Webhook 推送"
                isIconSpaceReserved = false
            }
            screen.addPreference(readCat)

            val readStatusPref = Preference(ctx).apply {
                key = KEY_READ_STATUS
                order = 10
                setIcon(R.drawable.ic_vb_hc)
                title = "读取权限与后台读取状态"
                summary = "正在检查已授权的读取类别…"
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
                title = "数据源优先级自检"
                summary = "点此前往系统排序"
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
                title = "外部应用数据"
                summary = "拉取其他运动与健康应用的新增记录，并同步到已开启的导出或推送通道"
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
            ?: return "当前设备暂不支持 Health Connect"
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
            !bgSupported -> "系统无需额外授权"
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted -> "已开启"
            else -> "未开启（点击去开启）"
        }
        return "已授权读取 $count / $total 类健康指标 · 后台读取：$bgText"
    }

    private fun triggerWriteSyncWithConcurrencyGuard(fragment: PreferenceFragmentCompat) {
        val ctx = fragment.context ?: return
        val enabled = GBApplication.getPrefs().getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)
        if (!enabled) {
            GB.toast(ctx, "请先打开上方「开启 Health Connect 双向互通」开关", Toast.LENGTH_SHORT, GB.WARN)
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
            GB.toast(ctx, "已开始将最新设备数据同步到 Health Connect…", Toast.LENGTH_SHORT, GB.INFO)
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
                GB.toast(ctx, "已检查 Health Connect 读取通道（外部运动记录将在「运动」页自动展示）", Toast.LENGTH_SHORT, GB.INFO)
                refreshReadDirectionStatus(fragment)
                return@launch
            }

            GB.toast(ctx, "正在从 Health Connect 拉取最新数据…", Toast.LENGTH_SHORT, GB.INFO)
            val summary = withContext(Dispatchers.IO) {
                VitaBridgeSyncCoordinator(ctx).runSync()
            }
            if (fragment.isAdded) {
                val msg = summary.messages.joinToString("\n").ifBlank { "已完成 Health Connect 数据拉取" }
                GB.toast(ctx, msg, Toast.LENGTH_LONG, GB.INFO)
                refreshReadDirectionStatus(fragment)
            }
        }
    }
}
