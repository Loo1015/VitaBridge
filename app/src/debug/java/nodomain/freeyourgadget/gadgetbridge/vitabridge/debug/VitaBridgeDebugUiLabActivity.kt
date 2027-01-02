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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.debug

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryInfoActivity
import nodomain.freeyourgadget.gadgetbridge.activities.CalendarSelectionActivity
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.activities.FindPhoneActivity
import nodomain.freeyourgadget.gadgetbridge.activities.HeartRateDialog
import nodomain.freeyourgadget.gadgetbridge.activities.NotificationsAppIconUploadActivity
import nodomain.freeyourgadget.gadgetbridge.activities.PermissionsRationaleActivity
import nodomain.freeyourgadget.gadgetbridge.activities.app_specific_notifications.AppSpecificNotificationSettingsDetailActivity
import nodomain.freeyourgadget.gadgetbridge.adapter.AppSpecificNotificationSettingsAppListAdapter
import nodomain.freeyourgadget.gadgetbridge.activities.appmanager.AppManagerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.audiorecordings.AudioRecordingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.debug.DebugActivityV2
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsUtils
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.activities.files.FileManagerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.files.FtpFileBrowserActivity
import nodomain.freeyourgadget.gadgetbridge.activities.files.TextFileViewerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.fit.FitViewerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.heartratezones.HeartRateSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.install.FileInstallerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.install.FwAppInstallerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.install.GpxRouteInstallerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.internet.InternetFirewallActivity
import nodomain.freeyourgadget.gadgetbridge.activities.maps.MapsTrackActivity
import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointPairingActivity
import nodomain.freeyourgadget.gadgetbridge.activities.musicmanager.MusicManagerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppFilterEntriesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppReplacementsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.quicksettings.QuickSettingsTilesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.vendorimport.VendorDataImportActivity
import nodomain.freeyourgadget.gadgetbridge.activities.widgets.WidgetScreensListActivity
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.templates.WorkoutTemplateListActivity
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo
import nodomain.freeyourgadget.gadgetbridge.devices.amazfitbip.BipActivitySummary
import nodomain.freeyourgadget.gadgetbridge.devices.cards.DefaultDeviceCardItems
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.GarminCapability
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.GarminPreferences
import nodomain.freeyourgadget.gadgetbridge.devices.generic_scale.GenericWeightScaleMeasurementActivity
import nodomain.freeyourgadget.gadgetbridge.devices.huami.HuamiConst
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.lenovo.watch9.Watch9CalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.devices.lenovo.watchxplus.LenovoWatchCalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.devices.miband.MiBandConst
import nodomain.freeyourgadget.gadgetbridge.devices.qhybrid.CalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.devices.withingssteelhr.WithingsCalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceMusic
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceMusicPlaylist
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiSystem
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.services.ZeppOsConfigService
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiPreferences
import nodomain.freeyourgadget.gadgetbridge.service.ftp.WifiFtpSession
import nodomain.freeyourgadget.gadgetbridge.service.wifi.WifiSessionNotification
import nodomain.freeyourgadget.gadgetbridge.service.wifi.WifiSessionRegistry
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.internethelper.InternetHelperFtpClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHttp
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnostics
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnosticsActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAboutActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeBottomSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeCalendarSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeEnergyDetailActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeMetricDetailActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeMotion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePageScaffold
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampRules
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeWeightDetailActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTileManageSheet
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.Date

/**
 * Debug-only central UI acceptance lab exposing 1-tap launch entries for Batch 1A, 1B, 1C,
 * 2A, and 2B screens across multiple device ecosystems without requiring paired hardware.
 */
class VitaBridgeDebugUiLabActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private lateinit var statusNotice: TextView

    private var activeMockFtpSession: MockWifiFtpSession? = null
    private var temporaryWithingsMock: GBDevice? = null

    private data class LabEntry(
        @StringRes val titleRes: Int,
        @StringRes val subtitleRes: Int,
        @DrawableRes val iconRes: Int,
        @ColorRes val iconColorRes: Int = R.color.vb_teal_ink,
        @ColorRes val bgColorRes: Int = R.color.vb_teal_tint,
        val action: () -> Unit,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val themeBtn = VitaBridgeButtons.rowCapsule(
            this,
            getString(R.string.vb_dev_sandbox_appearance_btn),
            tone = VitaBridgeButtons.Tone.TONAL,
            horizontalPaddingDp = 12,
            onClick = {
                startActivity(
                    VitaBridgeSettingsGroupActivity.createIntent(
                        this,
                        VitaBridgeSettingsGroupActivity.MODE_APPEARANCE,
                    ),
                )
            },
        )

        val scaffold = VitaBridgePageScaffold.attach(
            activity = this,
            title = getString(R.string.vb_debug_lab_title),
            subtitle = getString(R.string.vb_debug_lab_subtitle),
            trailing = themeBtn,
        )
        content = scaffold.content

        statusNotice = VitaBridgeSurfaces.noticeBox(this, "", topMarginDp = 4)
        content.addView(statusNotice)
        refreshStatusNotice()
        VitaBridgeDebugPreviewData.attachMemoryHooks()
        lifecycleScope.launch(Dispatchers.IO) {
            VitaBridgeDebugPreviewData.ensureEnabledForLab(applicationContext)
        }

        val demoOn = VitaBridgeDebugPreviewData.isEnabled(this)
        addSection(
            R.string.vb_debug_lab_sec_r2,
            listOf(
                LabEntry(
                    R.string.vb_debug_lab_r2_tiles_sandbox,
                    R.string.vb_debug_lab_r2_tiles_sandbox_sub,
                    R.drawable.ic_vb_edit,
                ) {
                    startActivity(
                        VitaBridgeDevicesSandboxActivity.createIntent(
                            this,
                            VitaBridgeDevicesSandboxActivity.PRESET_TILES,
                        ),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_r2_brand_tiles,
                    R.string.vb_debug_lab_r2_brand_tiles_sub,
                    R.drawable.ic_vb_tab_devices,
                ) {
                    showMultiBrandTileManagerSheet()
                },
                LabEntry(
                    R.string.vb_debug_lab_r2_display_items,
                    R.string.vb_debug_lab_r2_display_items_sub,
                    R.drawable.ic_device_display,
                ) {
                    DeviceSettingsActivity.startScreen(
                        this,
                        resolveXiaomiMockSeeded(),
                        DeviceSpecificSettingsScreen.DISPLAY.key,
                        HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE,
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_r2_widget_screens,
                    R.string.vb_debug_lab_r2_widget_screens_sub,
                    R.drawable.ic_dashboard,
                ) {
                    startActivity(
                        Intent(this, WidgetScreensListActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveXiaomiMockSeeded()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_r2_motion,
                    R.string.vb_debug_lab_r2_motion_sub,
                    R.drawable.ic_vb_sliders,
                ) {
                    showInteractionPlaygroundSheet()
                },
            ),
            collapsible = false,
        )

        addSection(
            R.string.vb_debug_lab_sec_core,
            listOf(
                LabEntry(
                    R.string.vb_debug_lab_s0_demo_toggle,
                    if (demoOn) R.string.vb_debug_lab_s0_demo_on else R.string.vb_debug_lab_s0_demo_off,
                    R.drawable.ic_vb_db,
                    iconColorRes = if (demoOn) R.color.vb_leaf_ink else R.color.vb_ink2,
                    bgColorRes = if (demoOn) R.color.vb_leaf_tint else R.color.vb_sunk,
                ) {
                    lifecycleScope.launch {
                        val nowEnabled = withContext(Dispatchers.IO) {
                            VitaBridgeDebugPreviewData.toggle(applicationContext)
                        }
                        Toast.makeText(
                            this@VitaBridgeDebugUiLabActivity,
                            if (nowEnabled) R.string.vb_debug_lab_s0_demo_toast_on else R.string.vb_debug_lab_s0_demo_toast_off,
                            Toast.LENGTH_SHORT,
                        ).show()
                        recreate()
                    }
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_devices_sandbox,
                    R.string.vb_debug_lab_s0_devices_sandbox_sub,
                    R.drawable.ic_vb_tab_devices,
                ) {
                    startActivity(
                        VitaBridgeDevicesSandboxActivity.createIntent(
                            this,
                            VitaBridgeDevicesSandboxActivity.PRESET_ALL,
                        ),
                    )
                },
                LabEntry(
                    R.string.vb_dev_sandbox_upstream_debug,
                    R.string.vb_dev_sandbox_upstream_debug_sub,
                    R.drawable.ic_vb_code,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(Intent(this, DebugActivityV2::class.java))
                },
            ),
            collapsible = false,
        )

        addSection(
            R.string.vb_debug_lab_sec_0,
            listOf(
                LabEntry(
                    R.string.vb_debug_lab_s0_today,
                    R.string.vb_debug_lab_s0_today_sub,
                    R.drawable.ic_vb_tab_today,
                ) {
                    openMainTab(getString(R.string.vb_tab_today))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_calendar,
                    R.string.vb_debug_lab_s0_calendar_sub,
                    R.drawable.ic_vb_cal,
                ) {
                    VitaBridgeCalendarSheet.show(
                        this,
                        lifecycleScope,
                        LocalDate.now(),
                        VitaBridgeCalendarSheet.Mode.DAY,
                    ) { picked ->
                        Toast.makeText(
                            this,
                            getString(R.string.vb_debug_lab_s0_cal_picked, picked.toString()),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_devices_sandbox,
                    R.string.vb_debug_lab_s0_devices_sandbox_sub,
                    R.drawable.ic_vb_tab_devices,
                ) {
                    startActivity(
                        VitaBridgeDevicesSandboxActivity.createIntent(
                            this,
                            VitaBridgeDevicesSandboxActivity.PRESET_ALL,
                        ),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_devices,
                    R.string.vb_debug_lab_s0_devices_sub,
                    R.drawable.ic_vb_tab_devices,
                ) {
                    openMainTab(getString(R.string.vb_tab_devices))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_battery,
                    R.string.vb_debug_lab_s0_battery_sub,
                    R.drawable.ic_vb_battery,
                ) {
                    val dev = resolveFirstPairedOrMockHuawei()
                    startActivity(
                        Intent(this, BatteryInfoActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev)
                            .putExtra(GBDevice.BATTERY_INDEX, 0),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_battery_earbuds,
                    R.string.vb_debug_lab_s0_battery_earbuds_sub,
                    R.drawable.ic_vb_earbuds,
                    iconColorRes = R.color.vb_dev_blue_ink,
                    bgColorRes = R.color.vb_dev_blue_header,
                ) {
                    val dev = resolveEarbudsMock()
                    startActivity(
                        Intent(this, BatteryInfoActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev)
                            .putExtra(GBDevice.BATTERY_INDEX, 0),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_hr,
                    R.string.vb_debug_lab_s0_hr_sub,
                    R.drawable.ic_vb_heart,
                ) {
                    startActivity(VitaBridgeMetricDetailActivity.createIntent(this, TodayCardId.HR))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_sleep,
                    R.string.vb_debug_lab_s0_sleep_sub,
                    R.drawable.ic_vb_moon,
                ) {
                    startActivity(VitaBridgeMetricDetailActivity.createIntent(this, TodayCardId.SLEEP))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_hrv,
                    R.string.vb_debug_lab_s0_hrv_sub,
                    R.drawable.ic_vb_heart,
                ) {
                    startActivity(VitaBridgeMetricDetailActivity.createIntent(this, TodayCardId.HRV))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_steps,
                    R.string.vb_debug_lab_s0_steps_sub,
                    R.drawable.ic_vb_run,
                ) {
                    startActivity(VitaBridgeMetricDetailActivity.createIntent(this, TodayCardId.STEPS))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_distance,
                    R.string.vb_debug_lab_s0_distance_sub,
                    R.drawable.ic_vb_chart,
                ) {
                    startActivity(VitaBridgeMetricDetailActivity.createIntent(this, TodayCardId.DISTANCE))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_active_time,
                    R.string.vb_debug_lab_s0_active_time_sub,
                    R.drawable.ic_vb_bolt,
                ) {
                    startActivity(VitaBridgeMetricDetailActivity.createIntent(this, TodayCardId.ACTIVE_TIME))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_stress,
                    R.string.vb_debug_lab_s0_stress_sub,
                    R.drawable.ic_vb_heart,
                ) {
                    startActivity(VitaBridgeMetricDetailActivity.createIntent(this, TodayCardId.STRESS))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_spo2,
                    R.string.vb_debug_lab_s0_spo2_sub,
                    R.drawable.ic_vb_heart,
                ) {
                    startActivity(VitaBridgeMetricDetailActivity.createIntent(this, TodayCardId.SPO2))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_goals,
                    R.string.vb_debug_lab_s0_goals_sub,
                    R.drawable.ic_vb_check,
                ) {
                    startActivity(VitaBridgeMetricDetailActivity.createIntent(this, TodayCardId.GOALS))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_energy,
                    R.string.vb_debug_lab_s0_energy_sub,
                    R.drawable.ic_vb_bolt,
                ) {
                    startActivity(VitaBridgeEnergyDetailActivity.createIntent(this))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_weight,
                    R.string.vb_debug_lab_s0_weight_sub,
                    R.drawable.ic_vb_scale,
                ) {
                    startActivity(VitaBridgeWeightDetailActivity.createIntent(this))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_scale_settings,
                    R.string.vb_debug_lab_s0_scale_settings_sub,
                    R.drawable.ic_vb_scale,
                ) {
                    DeviceSettingsActivity.start(this, resolveAnyScaleOrMock())
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_diagnostics,
                    R.string.vb_debug_lab_s0_diagnostics_sub,
                    R.drawable.ic_vb_info,
                ) {
                    startActivity(Intent(this, VitaBridgeDiagnosticsActivity::class.java))
                },
                LabEntry(
                    R.string.vb_debug_lab_s0_diag_popup,
                    R.string.vb_debug_lab_s0_diag_popup_sub,
                    R.drawable.ic_vb_bell,
                ) {
                    triggerSimulatedDiagnosticsAutoSealPrompt()
                },
            ),
            collapsible = true,
        )

        addSection(
            R.string.vb_debug_lab_sec_1,
            listOf(
                LabEntry(
                    R.string.vb_debug_lab_s1_sandbox,
                    R.string.vb_debug_lab_s1_sandbox_sub,
                    R.drawable.ic_vb_tab_devices,
                ) {
                    startActivity(
                        VitaBridgeDevicesSandboxActivity.createIntent(
                            this,
                            VitaBridgeDevicesSandboxActivity.PRESET_TILES,
                        ),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s1_about,
                    R.string.vb_debug_lab_s1_about_sub,
                    R.drawable.ic_vb_info,
                ) {
                    startActivity(Intent(this, VitaBridgeAboutActivity::class.java))
                },
                LabEntry(
                    R.string.vb_debug_lab_s1_search,
                    R.string.vb_debug_lab_s1_search_sub,
                    R.drawable.ic_vb_search,
                ) {
                    startActivity(Intent(this, VitaBridgeSettingsSearchActivity::class.java))
                },
            ),
            collapsible = true,
        )

        addSection(
            R.string.vb_debug_lab_sec_2,
            listOf(
                LabEntry(
                    R.string.vb_debug_lab_s2_paired,
                    R.string.vb_debug_lab_s2_paired_sub,
                    R.drawable.ic_vb_sliders,
                ) {
                    val paired = GBApplication.app().deviceManager.devices.firstOrNull()
                    if (paired == null) {
                        Toast.makeText(this, R.string.vb_debug_lab_no_paired_device, Toast.LENGTH_SHORT).show()
                    } else {
                        DeviceSettingsActivity.start(this, paired)
                    }
                },
                LabEntry(
                    R.string.vb_debug_lab_s2_huawei,
                    R.string.vb_debug_lab_s2_huawei_sub,
                    R.drawable.ic_vb_watchface,
                ) {
                    DeviceSettingsActivity.start(this, resolveHuaweiMockSeeded())
                },
                LabEntry(
                    R.string.vb_debug_lab_s2_xiaomi,
                    R.string.vb_debug_lab_s2_xiaomi_sub,
                    R.drawable.ic_vb_palette,
                ) {
                    DeviceSettingsActivity.start(this, resolveXiaomiMockSeeded())
                },
                LabEntry(
                    R.string.vb_debug_lab_s2_amazfit,
                    R.string.vb_debug_lab_s2_amazfit_sub,
                    R.drawable.ic_vb_tab_devices,
                ) {
                    DeviceSettingsActivity.start(this, resolveAmazfitMockSeeded())
                },
                LabEntry(
                    R.string.vb_debug_lab_s2_scale,
                    R.string.vb_debug_lab_s2_scale_sub,
                    R.drawable.ic_vb_scale,
                ) {
                    val dev = resolveDeviceOrMock(
                        preferredType = DeviceType.MISMARTSCALE,
                        address = MOCK_MAC_SCALE,
                        name = "MI SCALE2",
                        firmware = "1.0.2",
                        model = "XMTZC04HM",
                    )
                    DeviceSettingsActivity.start(this, dev)
                },
            ),
            collapsible = true,
        )

        addSection(
            R.string.vb_debug_lab_sec_3,
            listOf(
                LabEntry(
                    R.string.vb_debug_lab_s3_battery_single,
                    R.string.vb_debug_lab_s3_battery_single_sub,
                    R.drawable.ic_vb_battery,
                ) {
                    val dev = resolveFirstPairedOrMockHuawei()
                    startActivity(
                        Intent(this, BatteryInfoActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev)
                            .putExtra(GBDevice.BATTERY_INDEX, 0),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s3_battery_multi,
                    R.string.vb_debug_lab_s3_battery_multi_sub,
                    R.drawable.ic_vb_earbuds,
                    iconColorRes = R.color.vb_dev_blue_ink,
                    bgColorRes = R.color.vb_dev_blue_header,
                ) {
                    val dev = resolveEarbudsMock()
                    startActivity(
                        Intent(this, BatteryInfoActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev)
                            .putExtra(GBDevice.BATTERY_INDEX, 0),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s3_hr_dialog,
                    R.string.vb_debug_lab_s3_hr_dialog_sub,
                    R.drawable.ic_vb_heart,
                ) {
                    HeartRateDialog(resolveFirstPairedOrMockHuawei(), this).show()
                },
                LabEntry(
                    R.string.vb_debug_lab_s3_find_dialog,
                    R.string.vb_debug_lab_s3_find_dialog_sub,
                    R.drawable.ic_vb_find,
                ) {
                    DefaultDeviceCardItems.showFindDeviceDialog(this, resolveFirstPairedOrMockHuawei())
                },
                LabEntry(
                    R.string.vb_debug_lab_s3_maps,
                    R.string.vb_debug_lab_s3_maps_sub,
                    R.drawable.ic_vb_run,
                ) {
                    val gpxFile = ensureSampleGpxFile()
                    val now = System.currentTimeMillis()
                    val summary = BipActivitySummary().apply {
                        name = "Debug Morning Run"
                        startTime = Date(now - 3_600_000L)
                        endTime = Date(now - 1_800_000L)
                        activityKind = ActivityKind.RUNNING.code
                        gpxTrack = gpxFile.absolutePath
                        deviceId = 0L
                        userId = 0L
                    }
                    startActivity(
                        Intent(this, MapsTrackActivity::class.java)
                            .putExtra("summary", summary)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveFirstPairedOrMockHuawei()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s3_installer,
                    R.string.vb_debug_lab_s3_installer_sub,
                    R.drawable.ic_vb_file,
                ) {
                    val dummyFile = ensureSampleWatchfaceFile()
                    val dummyUri = FileProvider.getUriForFile(
                        this,
                        "$packageName.screenshot_provider",
                        dummyFile,
                    )
                    startActivity(
                        Intent(this, FwAppInstallerActivity::class.java)
                            .setData(dummyUri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveHuaweiMockSeeded()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s3_app_manager,
                    R.string.vb_debug_lab_s3_app_manager_sub,
                    R.drawable.ic_vb_watchface,
                ) {
                    val dev = resolveDeviceOrMock(
                        preferredType = DeviceType.PEBBLE,
                        address = MOCK_MAC_PEBBLE,
                        name = "Pebble Time Steel",
                        firmware = "4.3",
                        model = "snowy_dvt",
                    )
                    startActivity(
                        Intent(this, AppManagerActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev),
                    )
                },
            ),
            collapsible = true,
        )

        addSection(
            R.string.vb_debug_lab_sec_4,
            listOf(
                LabEntry(
                    R.string.vb_debug_lab_s4_hr_zones,
                    R.string.vb_debug_lab_s4_hr_zones_sub,
                    R.drawable.ic_vb_heart,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(
                        Intent(this, HeartRateSettingsActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveHuaweiMockSeeded()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_workout_tpl,
                    R.string.vb_debug_lab_s4_workout_tpl_sub,
                    R.drawable.ic_vb_bike,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(
                        Intent(this, WorkoutTemplateListActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveGarminMockSeeded()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_music,
                    R.string.vb_debug_lab_s4_music_sub,
                    R.drawable.ic_vb_headphones,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val dev = resolveAmazfitMockSeeded()
                    startActivity(
                        Intent(this, MusicManagerActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev),
                    )
                    emitSampleMusicPreviewBroadcast()
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_firewall,
                    R.string.vb_debug_lab_s4_firewall_sub,
                    R.drawable.ic_vb_cloud,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(Intent(this, InternetFirewallActivity::class.java))
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_multipoint,
                    R.string.vb_debug_lab_s4_multipoint_sub,
                    R.drawable.ic_vb_earbuds,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(
                        Intent(this, MultipointPairingActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveEarbudsMock()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_audio_rec,
                    R.string.vb_debug_lab_s4_audio_rec_sub,
                    R.drawable.ic_vb_file,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(
                        Intent(this, AudioRecordingsActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveFirstPairedOrMockHuawei()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_ftp,
                    R.string.vb_debug_lab_s4_ftp_sub,
                    R.drawable.ic_vb_db,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    launchMockFtpBrowser()
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_watch9_cal,
                    R.string.vb_debug_lab_s4_watch9_cal_sub,
                    R.drawable.ic_vb_sliders,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val dev = resolveDeviceOrMock(
                        preferredType = DeviceType.WATCH9,
                        address = MOCK_MAC_WATCH9,
                        name = "Lenovo Watch 9",
                        firmware = "1.0.8",
                        model = "LW9",
                    )
                    startActivity(
                        Intent(this, Watch9CalibrationActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_lenovo_cal,
                    R.string.vb_debug_lab_s4_lenovo_cal_sub,
                    R.drawable.ic_vb_sliders,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val dev = resolveDeviceOrMock(
                        preferredType = DeviceType.WATCHXPLUS,
                        address = MOCK_MAC_WATCHXPLUS,
                        name = "Lenovo Watch X Plus",
                        firmware = "1.1.0",
                        model = "LWXP",
                    )
                    startActivity(
                        Intent(this, LenovoWatchCalibrationActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_qhybrid_cal,
                    R.string.vb_debug_lab_s4_qhybrid_cal_sub,
                    R.drawable.ic_vb_sliders,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val dev = resolveDeviceOrMock(
                        preferredType = DeviceType.FOSSILQHYBRID,
                        address = MOCK_MAC_QHYBRID,
                        name = "Fossil Q Hybrid",
                        firmware = "DN2.0.1",
                        model = "FTW1122",
                    )
                    startActivity(
                        Intent(this, CalibrationActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s4_withings_cal,
                    R.string.vb_debug_lab_s4_withings_cal_sub,
                    R.drawable.ic_vb_sliders,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    launchWithingsCalibration()
                },
            ),
            collapsible = true,
        )

        addSection(
            R.string.vb_debug_lab_sec_5,
            listOf(
                LabEntry(
                    R.string.vb_debug_lab_s5_file_manager,
                    R.string.vb_debug_lab_s5_file_manager_sub,
                    R.drawable.ic_vb_file,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val sampleDir = ensureSampleTextFile().parentFile ?: cacheDir
                    ensureSampleFitFile()
                    startActivity(
                        Intent(this, FileManagerActivity::class.java)
                            .putExtra(FileManagerActivity.EXTRA_PATH, sampleDir.absolutePath),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_text_viewer,
                    R.string.vb_debug_lab_s5_text_viewer_sub,
                    R.drawable.ic_vb_file,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val sampleTxt = ensureSampleTextFile()
                    startActivity(
                        Intent(this, TextFileViewerActivity::class.java)
                            .putExtra(TextFileViewerActivity.EXTRA_PATH, sampleTxt.absolutePath)
                            .putExtra(TextFileViewerActivity.EXTRA_TITLE, "v0.2.5 Debug Sample"),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_fit_viewer,
                    R.string.vb_debug_lab_s5_fit_viewer_sub,
                    R.drawable.ic_vb_run,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val sampleFit = ensureSampleFitFile()
                    startActivity(
                        Intent(this, FitViewerActivity::class.java)
                            .putExtra(FitViewerActivity.EXTRA_PATH, sampleFit.absolutePath),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_find_phone,
                    R.string.vb_debug_lab_s5_find_phone_sub,
                    R.drawable.ic_vb_find,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(
                        Intent(this, FindPhoneActivity::class.java)
                            .putExtra(FindPhoneActivity.EXTRA_RING, false),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_generic_scale,
                    R.string.vb_debug_lab_s5_generic_scale_sub,
                    R.drawable.ic_vb_scale,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val dev = resolveDeviceOrMock(
                        preferredType = DeviceType.GENERIC_WEIGHT_SCALE,
                        address = MOCK_MAC_SCALE,
                        name = "Generic Scale",
                        firmware = "1.0.0",
                        model = "GWS-1",
                    )
                    startActivity(
                        Intent(this, GenericWeightScaleMeasurementActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, dev),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_notif_filters,
                    R.string.vb_debug_lab_s5_notif_filters_sub,
                    R.drawable.ic_vb_bell,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(
                        Intent(this, NotificationAppFilterEntriesActivity::class.java)
                            .putExtra(NotificationAppFilterEntriesActivity.EXTRA_PACKAGE_NAME, packageName)
                            .putExtra(NotificationAppFilterEntriesActivity.EXTRA_TITLE, "VitaBridge Dev"),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_notif_replacements,
                    R.string.vb_debug_lab_s5_notif_replacements_sub,
                    R.drawable.ic_vb_bell,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(
                        Intent(this, NotificationAppReplacementsActivity::class.java)
                            .putExtra(NotificationAppReplacementsActivity.EXTRA_PACKAGE_NAME, packageName)
                            .putExtra(NotificationAppReplacementsActivity.EXTRA_TITLE, "VitaBridge Dev"),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_app_notif_detail,
                    R.string.vb_debug_lab_s5_app_notif_detail_sub,
                    R.drawable.ic_vb_bell,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val wenaMock = resolveDeviceOrMock(
                        preferredType = DeviceType.SONY_WENA_3,
                        address = MOCK_MAC_WENA3,
                        name = "Sony Wena 3",
                        firmware = "2.0.0",
                        model = "WNW-21A",
                    )
                    startActivity(
                        Intent(this, AppSpecificNotificationSettingsDetailActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, wenaMock)
                            .putExtra(AppSpecificNotificationSettingsAppListAdapter.STRING_EXTRA_PACKAGE_NAME, packageName)
                            .putExtra(AppSpecificNotificationSettingsAppListAdapter.STRING_EXTRA_PACKAGE_TITLE, "VitaBridge Dev"),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_widget_screens,
                    R.string.vb_debug_lab_s5_widget_screens_sub,
                    R.drawable.ic_vb_sliders,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(
                        Intent(this, WidgetScreensListActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveXiaomiMockSeeded()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_file_installer,
                    R.string.vb_debug_lab_s5_file_installer_sub,
                    R.drawable.ic_vb_file,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val sampleUri = FileProvider.getUriForFile(
                        this,
                        "$packageName.screenshot_provider",
                        ensureSampleTextFile(),
                    )
                    startActivity(
                        Intent(this, FileInstallerActivity::class.java)
                            .setAction(Intent.ACTION_VIEW)
                            .setData(sampleUri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_gpx_installer,
                    R.string.vb_debug_lab_s5_gpx_installer_sub,
                    R.drawable.ic_vb_run,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    val gpxUri = FileProvider.getUriForFile(
                        this,
                        "$packageName.screenshot_provider",
                        ensureSampleGpxFile(),
                    )
                    startActivity(
                        Intent(this, GpxRouteInstallerActivity::class.java)
                            .setAction(Intent.ACTION_VIEW)
                            .setData(gpxUri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveGarminMockSeeded()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_calendar_sel,
                    R.string.vb_debug_lab_s5_calendar_sel_sub,
                    R.drawable.ic_vb_sliders,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
                        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.READ_CALENDAR), 4201)
                        Toast.makeText(this, "Grant calendar permission, then tap again", Toast.LENGTH_SHORT).show()
                        return@LabEntry
                    }
                    startActivity(
                        Intent(this, CalendarSelectionActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveXiaomiMockSeeded()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_app_icon_upload,
                    R.string.vb_debug_lab_s5_app_icon_upload_sub,
                    R.drawable.ic_vb_palette,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(
                        Intent(this, NotificationsAppIconUploadActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveHuaweiMockSeeded()),
                    )
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_vendor_import,
                    R.string.vb_debug_lab_s5_vendor_import_sub,
                    R.drawable.ic_vb_db,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(Intent(this, VendorDataImportActivity::class.java))
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_qs_tiles,
                    R.string.vb_debug_lab_s5_qs_tiles_sub,
                    R.drawable.ic_vb_tab_devices,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(Intent(this, QuickSettingsTilesActivity::class.java))
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_perm_rationale,
                    R.string.vb_debug_lab_s5_perm_rationale_sub,
                    R.drawable.ic_vb_info,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    startActivity(Intent(this, PermissionsRationaleActivity::class.java))
                },
                LabEntry(
                    R.string.vb_debug_lab_s5_notice_dialog,
                    R.string.vb_debug_lab_s5_notice_dialog_sub,
                    R.drawable.ic_vb_info,
                    iconColorRes = R.color.vb_ink2,
                    bgColorRes = R.color.vb_sunk,
                ) {
                    VitaBridgeDialogs.showNotice(
                        context = this,
                        title = "VitaBridge v0.2.5",
                        message = "Unified Direction A modal dialog preview.\nPrimary button uses high-contrast neutral fill; zero legacy AlertDialog chrome.",
                    )
                },
            ),
            collapsible = true,
        )

        addSection(
            R.string.vb_debug_lab_sec_6,
            listOf(
                LabEntry(
                    R.string.vb_debug_lab_s6_bat_latch,
                    R.string.vb_debug_lab_s6_bat_latch_sub,
                    R.drawable.ic_vb_battery,
                ) {
                    runBatteryLatchInteractiveTest()
                },
                LabEntry(
                    R.string.vb_debug_lab_s6_diag_panel,
                    R.string.vb_debug_lab_s6_diag_panel_sub,
                    R.drawable.ic_vb_check,
                ) {
                    showCoreReliabilityAndPerfSnapshot()
                },
                LabEntry(
                    R.string.vb_debug_lab_s6_open_today,
                    R.string.vb_debug_lab_s6_open_today_sub,
                    R.drawable.ic_vb_tab_today,
                ) {
                    openMainTab(getString(R.string.vb_tab_today))
                },
                LabEntry(
                    R.string.vb_debug_lab_s6_open_devices,
                    R.string.vb_debug_lab_s6_open_devices_sub,
                    R.drawable.ic_vb_tab_devices,
                ) {
                    openMainTab(getString(R.string.vb_tab_devices))
                },
                LabEntry(
                    R.string.vb_debug_lab_s6_open_settings,
                    R.string.vb_debug_lab_s6_open_settings_sub,
                    R.drawable.ic_vb_tab_settings,
                ) {
                    openMainTab(getString(R.string.vb_tab_settings))
                },
            ),
            collapsible = true,
        )
    }

    override fun onResume() {
        super.onResume()
        cleanupTemporaryFixtures()
        refreshStatusNotice()
    }

    override fun onDestroy() {
        cleanupTemporaryFixtures()
        super.onDestroy()
    }

    private fun refreshStatusNotice() {
        val pairedCount = runCatching { GBApplication.app().deviceManager.devices.size }.getOrDefault(0)
        statusNotice.text = if (pairedCount > 0) {
            getString(R.string.vb_debug_lab_status_paired, pairedCount)
        } else {
            getString(R.string.vb_debug_lab_status_mock_only)
        }
    }

    private fun addSection(
        @StringRes titleRes: Int,
        entries: List<LabEntry>,
        collapsible: Boolean = false,
    ) {
        if (!collapsible) {
            content.addView(VitaBridgeSurfaces.sectionHeader(this, getString(titleRes)))
            val (card, rows) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.SURFACE)
            appendLabEntries(rows, entries)
            content.addView(card)
            return
        }
        val (card, rows) = VitaBridgeSurfaces.cardContainer(
            this,
            VitaBridgeSurfaces.Level.SURFACE,
            topMarginDp = 12,
        )
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = false
        }
        val arrow = VitaBridgeRows.chevron(this, marginStartDp = 6).apply { rotation = 90f }
        val header = VitaBridgeRows.row(
            context = this,
            title = getString(titleRes),
            subtitle = getString(R.string.vb_debug_lab_collapsed_count, entries.size),
            trailing = arrow,
            showChevron = false,
        ) {
            VitaBridgeMotion.toggleExpand(body, !body.isVisible, arrow)
        }
        rows.addView(header.root)
        body.addView(VitaBridgeSurfaces.divider(this))
        appendLabEntries(body, entries)
        rows.addView(body)
        content.addView(card)
    }

    private fun appendLabEntries(container: LinearLayout, entries: List<LabEntry>) {
        entries.forEachIndexed { index, entry ->
            if (index > 0) {
                VitaBridgeSurfaces.addDivider(container)
            }
            val label = getString(entry.titleRes)
            container.addView(
                VitaBridgeRows.row(
                    context = this,
                    title = label,
                    subtitle = getString(entry.subtitleRes),
                    badge = VitaBridgeRows.IconBadge(
                        iconRes = entry.iconRes,
                        iconColorRes = entry.iconColorRes,
                        bgColorRes = entry.bgColorRes,
                    ),
                    showChevron = true,
                    onClick = { safeLaunch(label, entry.action) },
                ).root,
            )
        }
    }

    private fun showMultiBrandTileManagerSheet() {
        val sheet = VitaBridgeBottomSheet.create(
            context = this,
            title = getString(R.string.vb_debug_lab_r2_brand_sheet_title),
            subtitle = getString(R.string.vb_debug_lab_r2_brand_sheet_sub),
            scrollable = true,
        )
        val (card, rows) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.NESTED)
        data class BrandChoice(
            val name: String,
            val desc: String,
            @DrawableRes val iconRes: Int,
            val provider: () -> GBDevice,
        )
        val brands = listOf(
            BrandChoice("Xiaomi Smart Band 8 Pro", "Band · Display Items, Widgets, Health, Calendar", R.drawable.ic_vb_tab_devices) {
                resolveXiaomiMockSeeded()
            },
            BrandChoice("HONOR Band 10", "Band · Watchfaces, HR Zones, Calendar, Health", R.drawable.ic_vb_watchface) {
                resolveHuaweiMockSeeded()
            },
            BrandChoice("soundcore Sport X20", "Earbuds · Touch Controls, Multipoint, Audio", R.drawable.ic_vb_earbuds) {
                resolveSoundcoreMock()
            },
            BrandChoice("Amazfit Balance", "Watch · Display Items, Music, Loyalty, Health", R.drawable.ic_vb_tab_devices) {
                resolveAmazfitMockSeeded()
            },
            BrandChoice("Garmin fenix 7", "Watch · Templates, Calendar, Date & Time", R.drawable.ic_vb_run) {
                resolveGarminMockSeeded()
            },
        )
        brands.forEachIndexed { index, (name, desc, iconRes, provider) ->
            if (index > 0) rows.addView(VitaBridgeSurfaces.divider(this))
            rows.addView(
                VitaBridgeRows.row(
                    context = this,
                    title = name,
                    subtitle = desc,
                    badge = VitaBridgeRows.IconBadge(
                        iconRes = iconRes,
                        iconColorRes = R.color.vb_teal_ink,
                        bgColorRes = R.color.vb_teal_tint,
                    ),
                    showChevron = true,
                    onClick = {
                        sheet.dialog.dismiss()
                        VitaBridgeDeviceTileManageSheet.show(this, provider())
                    },
                ).root,
            )
        }
        sheet.body.addView(card)
        sheet.show()
    }

    private fun showInteractionPlaygroundSheet() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val sheet = VitaBridgeBottomSheet.create(
            context = this,
            title = getString(R.string.vb_debug_lab_r2_motion_sheet_title),
            subtitle = getString(R.string.vb_debug_lab_r2_motion_sheet_sub),
            scrollable = true,
        )
        val (btnCard, btnRows) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.NESTED)
        val btnWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        listOf(
            "Primary" to VitaBridgeButtons.Tone.PRIMARY,
            "Secondary" to VitaBridgeButtons.Tone.SECONDARY,
            "Tonal" to VitaBridgeButtons.Tone.TONAL,
            "Danger" to VitaBridgeButtons.Tone.DANGER_TONAL,
        ).forEachIndexed { idx, (label, tone) ->
            btnWrap.addView(
                VitaBridgeButtons.rowCapsule(
                    this,
                    label,
                    tone = tone,
                    horizontalPaddingDp = 12,
                    onClick = { Toast.makeText(this, label, Toast.LENGTH_SHORT).show() },
                ).apply {
                    if (idx > 0) {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { marginStart = dp(6) }
                    }
                },
            )
        }
        btnRows.addView(btnWrap)
        sheet.body.addView(btnCard)

        fun addDisclosure(titleRes: Int, subRes: Int, bodyText: String) {
            val (card, rows) = VitaBridgeSurfaces.cardContainer(
                this,
                VitaBridgeSurfaces.Level.NESTED,
                topMarginDp = 12,
            )
            val body = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isVisible = false
            }
            val arrow = VitaBridgeRows.chevron(this, marginStartDp = 6).apply { rotation = 90f }
            rows.addView(
                VitaBridgeRows.row(
                    context = this,
                    title = getString(titleRes),
                    subtitle = getString(subRes),
                    trailing = arrow,
                    showChevron = false,
                ) {
                    VitaBridgeMotion.toggleExpand(body, !body.isVisible, arrow)
                }.root,
            )
            body.addView(VitaBridgeSurfaces.divider(this))
            body.addView(
                TextView(this).apply {
                    text = bodyText
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeDebugUiLabActivity, R.color.vb_ink2))
                    setPadding(dp(16), dp(12), dp(16), dp(14))
                },
            )
            rows.addView(body)
            sheet.body.addView(card)
        }

        addDisclosure(
            R.string.vb_debug_lab_r2_motion_disclosure_1,
            R.string.vb_debug_lab_r2_motion_disclosure_1_sub,
            "All rows use quiet pressed tint transitions instead of large RippleDrawable splashes. Expand/collapse animates height and alpha smoothly with FastOutSlowInInterpolator.",
        )
        addDisclosure(
            R.string.vb_debug_lab_r2_motion_disclosure_2,
            R.string.vb_debug_lab_r2_motion_disclosure_2_sub,
            "clipChildren remains strictly enabled on scrolling containers and bottom sheets so rows never bleed into rounded card headers or system bars.",
        )
        sheet.show()
    }

    private fun safeLaunch(label: String, action: () -> Unit) {
        runCatching(action).onFailure { error ->
            val reason = error.localizedMessage ?: error.javaClass.simpleName
            Toast.makeText(
                this,
                getString(R.string.vb_debug_lab_launch_failed, label, reason),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun resolveAnyScaleOrMock(): GBDevice {
        val real = runCatching {
            GBApplication.app().deviceManager.devices.firstOrNull {
                it.type.name.contains("SCALE", ignoreCase = true)
            }
        }.getOrNull()
        return real ?: buildMockDevice(
            address = MOCK_MAC_SCALE,
            name = "MI SCALE2",
            alias = "MI SCALE2 (Mock)",
            type = DeviceType.MICOMPOSITIONSCALE,
            firmware = "1.0.2",
            model = "XMTZC04HM",
        )
    }

    private fun triggerSimulatedDiagnosticsAutoSealPrompt() {
        val dev = resolveFirstPairedOrMockHuawei()
        val nowWall = System.currentTimeMillis()
        val startElapsed = SystemClock.elapsedRealtime()
        VitaBridgeDiagnostics.begin(
            context = this,
            pairing = false,
            address = dev.address,
            model = dev.model ?: dev.name,
            firmware = dev.firmwareVersion,
            nowWallMs = nowWall - VitaBridgeDiagnostics.WINDOW_MS,
            nowElapsedMs = startElapsed,
        )
        VitaBridgeDiagnostics.record(
            VitaBridgeDiagnostics.Stage.CONNECTION,
            VitaBridgeDiagnostics.Outcome.STARTED,
            dev.address,
        )
        VitaBridgeDiagnostics.record(
            VitaBridgeDiagnostics.Stage.SYNC,
            VitaBridgeDiagnostics.Outcome.FAILED,
            dev.address,
        )
        VitaBridgeDiagnostics.snapshot(
            context = this,
            nowWallMs = nowWall,
            nowElapsedMs = startElapsed + VitaBridgeDiagnostics.WINDOW_MS,
        )
    }

    private fun resolveFirstPairedOrMockHuawei(): GBDevice =
        runCatching { GBApplication.app().deviceManager.devices.firstOrNull() }.getOrNull()
            ?: resolveHuaweiMockSeeded()

    private fun resolveDeviceOrMock(
        preferredType: DeviceType,
        address: String,
        name: String,
        firmware: String,
        model: String,
    ): GBDevice {
        val real = runCatching {
            GBApplication.app().deviceManager.devices.firstOrNull { it.type == preferredType }
        }.getOrNull()
        return real ?: buildMockDevice(
            address = address,
            name = name,
            alias = "$name (Mock)",
            type = preferredType,
            firmware = firmware,
            model = model,
        )
    }

    private fun resolveHuaweiMockSeeded(): GBDevice {
        seedMockHuaweiCapabilities()
        return buildMockDevice(
            address = MOCK_MAC_HUAWEI,
            name = "HONOR Band 10",
            alias = "HONOR Band 10 (Mock)",
            type = DeviceType.HONORBAND10,
            firmware = "19.0.0.96",
            model = "Venice-B39S",
            batteryLevel = 78,
            batteryVoltage = 4.02f,
        )
    }

    private fun resolveXiaomiMockSeeded(): GBDevice {
        val real = runCatching {
            GBApplication.app().deviceManager.devices.firstOrNull { it.type == DeviceType.MIBAND8PRO }
        }.getOrNull()
        if (real != null) return real
        seedMockXiaomiCapabilities()
        return buildMockDevice(
            address = MOCK_MAC_XIAOMI_BAND,
            name = "Xiaomi Smart Band 8 Pro",
            alias = "Xiaomi Smart Band 8 Pro (Mock)",
            type = DeviceType.MIBAND8PRO,
            firmware = "2.2.15",
            model = "M2303B1",
        )
    }

    private fun resolveAmazfitMockSeeded(): GBDevice {
        val real = runCatching {
            GBApplication.app().deviceManager.devices.firstOrNull { it.type == DeviceType.AMAZFITBALANCE }
        }.getOrNull()
        if (real != null) return real
        seedMockAmazfitCapabilities()
        return buildMockDevice(
            address = MOCK_MAC_AMAZFIT,
            name = "Amazfit Balance",
            alias = "Amazfit Balance (Mock)",
            type = DeviceType.AMAZFITBALANCE,
            firmware = "3.25.5.1",
            model = "A2287",
        )
    }

    private fun resolveGarminMockSeeded(): GBDevice {
        seedMockGarminWorkoutCapabilities()
        return resolveDeviceOrMock(
            preferredType = DeviceType.GARMIN_FENIX_7,
            address = MOCK_MAC_GARMIN,
            name = "fenix 7",
            firmware = "17.28",
            model = "fenix 7",
        )
    }

    private fun resolveSoundcoreMock(): GBDevice = buildMockDevice(
        address = MOCK_MAC_SOUNDCORE,
        name = "soundcore Sport X20",
        alias = "soundcore Sport X20 (Mock)",
        type = DeviceType.SOUNDCORE_SPORT_X20,
        firmware = "4.12",
        model = "A3968",
        batteryLevel = 84,
        batteryVoltage = 4.10f,
        extraLevels = intArrayOf(92, 95),
        extraVoltages = floatArrayOf(4.14f, 4.16f),
    )

    private fun resolveEarbudsMock(): GBDevice {
        val real = runCatching {
            GBApplication.app().deviceManager.devices.firstOrNull {
                it.deviceCoordinator.getBatteryCount(it) >= 2
            }
        }.getOrNull()
        if (real != null) return real
        return buildMockDevice(
            address = MOCK_MAC_EARBUDS,
            name = "Galaxy Buds Pro",
            alias = "Galaxy Buds Pro (Mock)",
            type = DeviceType.GALAXY_BUDS_PRO,
            firmware = "R190XXU0AWA5",
            model = "SM-R190",
            batteryLevel = 82,
            batteryVoltage = 4.10f,
            extraLevels = intArrayOf(90, 96),
            extraVoltages = floatArrayOf(4.15f, 4.18f),
        )
    }

    private fun buildMockDevice(
        address: String,
        name: String,
        alias: String,
        type: DeviceType,
        firmware: String,
        model: String,
        batteryLevel: Int = 78,
        batteryVoltage: Float = 3.98f,
        extraLevels: IntArray = intArrayOf(),
        extraVoltages: FloatArray = FloatArray(0),
    ): GBDevice = GBDevice(address, name, alias, null, type).apply {
        // Set INITIALIZED before battery fields so GBDevice.unsetDynamicState() never clears them.
        state = GBDevice.State.INITIALIZED
        firmwareVersion = firmware
        this.model = model
        setBatteryLevel(batteryLevel, 0)
        setBatteryVoltage(batteryVoltage, 0)
        setBatteryState(BatteryState.BATTERY_NORMAL, 0)
        extraLevels.forEachIndexed { idx, level ->
            val slot = idx + 1
            if (slot <= 2) {
                setBatteryLevel(level, slot)
                setBatteryState(BatteryState.BATTERY_NORMAL, slot)
            }
        }
        extraVoltages.forEachIndexed { idx, voltage ->
            val slot = idx + 1
            if (slot <= 2) {
                setBatteryVoltage(voltage, slot)
            }
        }
    }

    private fun seedMockHuaweiCapabilities() {
        runCatching {
            val prefsName = HuaweiState.getCapabilitiesSharedPreferencesName(MOCK_MAC_HUAWEI)
            if (!getSharedPreferences(prefsName, Context.MODE_PRIVATE).contains("expandCapabilities")) {
                val state = HuaweiDeviceStateManager.get(MOCK_MAC_HUAWEI)
                state.addCommandsForService(0x01, byteArrayOf(0x04, 0x09, 0x0a, 0x1a, 0x1b, 0x1d, 0x29, 0x37))
                state.addCommandsForService(0x02, byteArrayOf(0x01, 0x04, 0x06, 0x08))
                state.addCommandsForService(0x03, byteArrayOf(0x01))
                state.addCommandsForService(0x07, byteArrayOf(0x06, 0x07, 0x13, 0x16, 0x17, 0x1c, 0x1d, 0x21, 0x22, 0x24, 0x25))
                state.addCommandsForService(0x08, byteArrayOf(0x01, 0x02, 0x03))
                state.addCommandsForService(0x0b, byteArrayOf(0x03))
                state.addCommandsForService(0x0f, byteArrayOf(0x01, 0x05, 0x06, 0x08))
                state.addCommandsForService(0x18, byteArrayOf(0x02, 0x06))
                state.addCommandsForService(0x20, byteArrayOf(0x01, 0x02, 0x09))
                state.addCommandsForService(0x25, byteArrayOf(0x02))
                state.addCommandsForService(0x26, byteArrayOf(0x02))
                state.addCommandsForService(0x27, byteArrayOf(0x01))
                state.addCommandsForService(0x2a, byteArrayOf(0x06))
                state.addCommandsForService(0x2d, byteArrayOf(0x01))
                state.addCommandsForService(0x34, byteArrayOf(0x01))

                val expand = ByteArray(36)
                val bits = intArrayOf(
                    0x1d, // temperature
                    30, // country code / features
                    0x36, // track / 4-posture HR zones
                    73, // reply actions
                    79, // find device
                    82, // canned replies
                    94, // repeated notify
                    107, // sleep apnea
                    120, // remove single notification
                    154, // three circle reminders
                    171, // calendar sync
                    235, // HRV
                    256, // notification pictures
                    271, // contacts sync
                    276, // wheelchair mode
                )
                for (bit in bits) {
                    val byteIdx = bit / 8
                    val bitMask = 1 shl (bit % 8)
                    expand[byteIdx] = (expand[byteIdx].toInt() or bitMask).toByte()
                }
                state.saveExpandCapabilities(expand)
                state.saveMaxContactsCount(20)
            }
        }
    }

    private fun seedMockXiaomiCapabilities() {
        runCatching {
            val prefs = GBApplication.getDeviceSpecificSharedPrefs(MOCK_MAC_XIAOMI_BAND)
            if (prefs.getBoolean(DEBUG_SEED_V2_KEY, false)) return
            val partsBuilder = XiaomiSystem.WidgetParts.newBuilder()
            fun part(type: Int, id: Int, title: String, function: Int = 0): XiaomiSystem.WidgetPart =
                XiaomiSystem.WidgetPart.newBuilder()
                    .setType(type)
                    .setId(id)
                    .setFunction(function)
                    .setTitle(title)
                    .build()
                    .also { partsBuilder.addWidgetPart(it) }

            // SMALL (type 1)
            val smHr = part(1, 1, "Heart rate")
            val smSpo2 = part(1, 2, "SpO2")
            part(1, 3, "Stress")
            part(1, 4, "Alarm")
            part(1, 5, "Music")
            part(1, 6, "Workout", function = 16)
            // WIDE (type 2)
            val wWeather = part(2, 7, "Weather")
            part(2, 8, "Calendar")
            part(2, 9, "Sleep")
            // LARGE (type 4)
            val lgActivity = part(4, 10, "Activity")
            part(4, 11, "Weather")
            val lgSleep = part(4, 12, "Sleep")
            part(4, 13, "Heart rate")
            part(4, 14, "Workout", function = 16)
            // PORTRAIT_LARGE (type 5)
            part(5, 15, "Weather")
            part(5, 16, "Activity")
            val pCalendar = part(5, 17, "Calendar")

            val screensBuilder = XiaomiSystem.WidgetScreens.newBuilder()
                .setIsFullList(1)
                .setWidgetsCapabilities(
                    XiaomiSystem.WidgetsCapabilities.newBuilder()
                        .setMinWidgets(1)
                        .setMaxWidgets(5)
                        .setSupportedLayoutStyles(31744),
                )
                .addWidgetScreen(
                    XiaomiSystem.WidgetScreen.newBuilder()
                        .setId(1)
                        .setLayout(4096) // TOP_1_BOT_2X2
                        .addWidgetPart(wWeather)
                        .addWidgetPart(lgActivity),
                )
                .addWidgetScreen(
                    XiaomiSystem.WidgetScreen.newBuilder()
                        .setId(2)
                        .setLayout(1024) // TOP_2_BOT_2X2
                        .addWidgetPart(smHr)
                        .addWidgetPart(smSpo2)
                        .addWidgetPart(lgSleep),
                )
                .addWidgetScreen(
                    XiaomiSystem.WidgetScreen.newBuilder()
                        .setId(3)
                        .setLayout(16384) // TWO_BY_THREE_SINGLE
                        .addWidgetPart(pCalendar),
                )

            prefs.edit {
                putBoolean(DEBUG_SEED_V1_KEY, true)
                putBoolean(DEBUG_SEED_V2_KEY, true)
                putInt(XiaomiPreferences.PREF_ALARM_SLOTS, 10)
                putBoolean(XiaomiPreferences.FEAT_WEAR_MODE, true)
                putBoolean(XiaomiPreferences.FEAT_DISPLAY_ITEMS, true)
                putBoolean(XiaomiPreferences.FEAT_WIDGETS, true)
                putBoolean(XiaomiPreferences.FEAT_PASSWORD, true)
                putBoolean(XiaomiPreferences.FEAT_STRESS, true)
                putBoolean(XiaomiPreferences.FEAT_SPO2, true)
                putBoolean(XiaomiPreferences.FEAT_SPO2_MODE_CHOICE, true)
                putBoolean(XiaomiPreferences.FEAT_SPO2_ALL_DAY, true)
                putBoolean(XiaomiPreferences.FEAT_SLEEP_RESPIRATORY_RATE, true)
                putBoolean(XiaomiPreferences.FEAT_IRREGULAR_RHYTHM_ALERT, true)
                putBoolean(XiaomiPreferences.FEAT_INACTIVITY, true)
                putBoolean(XiaomiPreferences.FEAT_SLEEP_MODE_SCHEDULE, true)
                putBoolean(XiaomiPreferences.FEAT_GOAL_NOTIFICATION, true)
                putBoolean(XiaomiPreferences.FEAT_GOAL_SECONDARY, true)
                putBoolean(XiaomiPreferences.FEAT_VITALITY_SCORE, true)
                putBoolean(XiaomiPreferences.FEAT_SCREEN_ON_ON_NOTIFICATIONS, true)
                putBoolean(XiaomiPreferences.FEAT_CAMERA_REMOTE, true)
                putBoolean(XiaomiPreferences.FEAT_DEVICE_ACTIONS, true)
                putInt(XiaomiPreferences.PREF_CANNED_MESSAGES_MAX, 4)
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE),
                    "1,2,3,4,5,6,7,8,9,10,11",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValueLabelsKey(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE),
                    getString(R.string.vb_debug_lab_xiaomi_display_items_labels),
                )
                putString(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE, "1,2,3,4,6,7,11")
                putString(
                    XiaomiPreferences.PREF_WIDGET_PARTS,
                    GB.hexdump(partsBuilder.build().toByteArray()),
                )
                putString(
                    XiaomiPreferences.PREF_WIDGET_SCREENS,
                    GB.hexdump(screensBuilder.build().toByteArray()),
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(DeviceSettingsPreferenceConst.PREF_TRANSLITERATION_LANGUAGES),
                    "ru,el,he",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValueLabelsKey(DeviceSettingsPreferenceConst.PREF_TRANSLITERATION_LANGUAGES),
                    "Russian,Greek,Hebrew",
                )
            }
        }
    }

    private fun seedMockAmazfitCapabilities() {
        runCatching {
            val prefs = GBApplication.getDeviceSpecificSharedPrefs(MOCK_MAC_AMAZFIT)
            if (prefs.getBoolean(DEBUG_SEED_V1_KEY, false)) return
            val knownConfigs = listOf(
                // Display
                ZeppOsConfigService.ConfigArg.ALWAYS_ON_DISPLAY_MODE,
                ZeppOsConfigService.ConfigArg.ALWAYS_ON_DISPLAY_SCHEDULED_START,
                ZeppOsConfigService.ConfigArg.ALWAYS_ON_DISPLAY_SCHEDULED_END,
                ZeppOsConfigService.ConfigArg.ALWAYS_ON_DISPLAY_FOLLOW_WATCHFACE,
                ZeppOsConfigService.ConfigArg.LIFT_WRIST_MODE,
                ZeppOsConfigService.ConfigArg.LIFT_WRIST_SCHEDULED_START,
                ZeppOsConfigService.ConfigArg.LIFT_WRIST_SCHEDULED_END,
                ZeppOsConfigService.ConfigArg.LIFT_WRIST_RESPONSE_SENSITIVITY,
                ZeppOsConfigService.ConfigArg.SCREEN_AUTO_BRIGHTNESS,
                ZeppOsConfigService.ConfigArg.SCREEN_BRIGHTNESS,
                ZeppOsConfigService.ConfigArg.SCREEN_TIMEOUT,
                ZeppOsConfigService.ConfigArg.NIGHT_MODE_MODE,
                ZeppOsConfigService.ConfigArg.NIGHT_MODE_SCHEDULED_START,
                ZeppOsConfigService.ConfigArg.NIGHT_MODE_SCHEDULED_END,
                ZeppOsConfigService.ConfigArg.SLEEP_MODE_SLEEP_SCREEN,
                ZeppOsConfigService.ConfigArg.SLEEP_MODE_SMART_ENABLE,
                ZeppOsConfigService.ConfigArg.PASSWORD_ENABLED,
                ZeppOsConfigService.ConfigArg.PASSWORD_TEXT,
                // Health / Workout / Notifications
                ZeppOsConfigService.ConfigArg.HEART_RATE_ALL_DAY_MONITORING,
                ZeppOsConfigService.ConfigArg.HEART_RATE_ACTIVITY_MONITORING,
                ZeppOsConfigService.ConfigArg.SLEEP_HIGH_ACCURACY_MONITORING,
                ZeppOsConfigService.ConfigArg.SLEEP_BREATHING_QUALITY_MONITORING,
                ZeppOsConfigService.ConfigArg.STRESS_MONITORING,
                ZeppOsConfigService.ConfigArg.STRESS_RELAXATION_REMINDER,
                ZeppOsConfigService.ConfigArg.SPO2_ALL_DAY_MONITORING,
                ZeppOsConfigService.ConfigArg.INACTIVITY_WARNINGS_ENABLED,
                ZeppOsConfigService.ConfigArg.INACTIVITY_WARNINGS_SCHEDULED_START,
                ZeppOsConfigService.ConfigArg.INACTIVITY_WARNINGS_SCHEDULED_END,
                ZeppOsConfigService.ConfigArg.FITNESS_GOAL_NOTIFICATION,
                ZeppOsConfigService.ConfigArg.WORKOUT_KEEP_SCREEN_ON,
                ZeppOsConfigService.ConfigArg.WORKOUT_DETECTION_ALERT,
                ZeppOsConfigService.ConfigArg.DND_MODE,
                ZeppOsConfigService.ConfigArg.DND_SCHEDULED_START,
                ZeppOsConfigService.ConfigArg.DND_SCHEDULED_END,
                ZeppOsConfigService.ConfigArg.SCREEN_ON_ON_NOTIFICATIONS,
                ZeppOsConfigService.ConfigArg.DISPLAY_CALLER,
                ZeppOsConfigService.ConfigArg.VOLUME,
                ZeppOsConfigService.ConfigArg.VIBRATE_FOR_ALERT,
                ZeppOsConfigService.ConfigArg.CROWN_VIBRATION,
                ZeppOsConfigService.ConfigArg.COVER_TO_MUTE,
                ZeppOsConfigService.ConfigArg.CAMERA_REMOTE,
            )
            prefs.edit {
                putBoolean(DEBUG_SEED_V1_KEY, true)
                for (config in knownConfigs) {
                    putBoolean(DeviceSettingsUtils.getPrefKnownConfig(config.name), true)
                }
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE),
                    "activity,hr,calendar,alarm,findphone,flashlight",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(HuamiConst.PREF_SHORTCUTS_SORTABLE),
                    "activity,hr,alarm,flashlight",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(HuamiConst.PREF_CONTROL_CENTER_SORTABLE),
                    "dnd,brightness,findphone,flashlight",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(DeviceSettingsPreferenceConst.PREF_ALWAYS_ON_DISPLAY_MODE),
                    "off,always,automatic,scheduled",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(DeviceSettingsPreferenceConst.PREF_ACTIVATE_DISPLAY_ON_LIFT),
                    "off,on,scheduled",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(DeviceSettingsPreferenceConst.PREF_DISPLAY_ON_LIFT_SENSITIVITY),
                    "normal,sensitive",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(DeviceSettingsPreferenceConst.PREF_SCREEN_TIMEOUT),
                    "5,8,10,15,20,30",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(MiBandConst.PREF_NIGHT_MODE),
                    "off,scheduled",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(DeviceSettingsPreferenceConst.PREF_HEARTRATE_MEASUREMENT_INTERVAL),
                    "0,60,300,600,1800",
                )
                putString(
                    DeviceSettingsUtils.getPrefPossibleValuesKey(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB),
                    "off,automatic,always,scheduled",
                )
            }
        }
    }

    private fun seedMockGarminWorkoutCapabilities() {
        runCatching {
            val prefs = GBApplication.getDeviceSpecificSharedPrefs(MOCK_MAC_GARMIN)
            prefs.edit {
                putStringSet(
                    GarminPreferences.PREF_GARMIN_CAPABILITIES,
                    setOf(
                        GarminCapability.WORKOUT_DOWNLOAD.name,
                        GarminCapability.SPORT_RUNNING.name,
                        GarminCapability.SPORT_CYCLING.name,
                        GarminCapability.SPORT_SWIMMING.name,
                        GarminCapability.SPORT_STRENGTH.name,
                    ),
                )
            }
        }
    }

    private fun emitSampleMusicPreviewBroadcast() {
        val handler = Handler(Looper.getMainLooper())
        handler.postDelayed({
            val lbm = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(applicationContext)
            lbm.sendBroadcast(
                Intent(MusicManagerActivity.ACTION_MUSIC_DATA)
                    .putExtra("type", 1)
                    .putExtra("deviceInfo", "已用 1.4 GB / 2.2 GB（验收预览数据）")
                    .putExtra("maxMusicCount", 200)
                    .putExtra("maxPlaylistCount", 5)
                    .putExtra("deleteSupported", true),
            )
            val songs = arrayListOf(
                GBDeviceMusic(1, "Midnight Cadence", "K. Sato · 03:42", "midnight.mp3"),
                GBDeviceMusic(2, "Glass Horizon", "Lumen · 04:11", "glass_horizon.mp3"),
                GBDeviceMusic(3, "晨间科技简报 #142", "声动播客 · 28:10", "brief_142.mp3"),
                GBDeviceMusic(4, "硬件与健康算法漫谈", "开源电台 · 36:05", "radio_hw.mp3"),
            )
            val pls = arrayListOf(
                GBDeviceMusicPlaylist(1, "晨跑节拍", arrayListOf(1, 2)),
                GBDeviceMusicPlaylist(2, "通勤播客", arrayListOf(3, 4)),
            )
            lbm.sendBroadcast(
                Intent(MusicManagerActivity.ACTION_MUSIC_DATA)
                    .putExtra("type", 2)
                    .putExtra("musicList", songs)
                    .putExtra("musicPlaylist", pls),
            )
            lbm.sendBroadcast(
                Intent(MusicManagerActivity.ACTION_MUSIC_DATA)
                    .putExtra("type", 10),
            )
        }, 250L)
    }

    private fun ensureSampleTextFile(): File {
        val dir = File(cacheDir, "raw").apply { mkdirs() }
        val file = File(dir, "vb_debug_sample_notes.txt")
        if (!file.exists()) {
            file.writeText(
                "VitaBridge v0.2.5 Debug Lab sample file.\n" +
                    "Verify Direction A typography, card padding, share action, and AMOLED contrast.\n",
            )
        }
        return file
    }

    private fun ensureSampleFitFile(): File {
        val dir = File(cacheDir, "raw").apply { mkdirs() }
        val file = File(dir, "vb_debug_sample.fit")
        if (!file.exists() || file.length() == 0L) {
            assets.open("vb_debug_sample.fit").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return file
    }

    private fun runBatteryLatchInteractiveTest() {
        val dev = buildMockDevice(
            address = MOCK_MAC_HUAWEI,
            name = "Battery Latch Test Band",
            alias = "Battery Latch Test Band",
            type = DeviceType.HONORBAND10,
            firmware = "1.0.0",
            model = "HNHD05",
        )
        val latchPrefs = getSharedPreferences("vitabridge_battery_alert_latch", Context.MODE_PRIVATE)
        val lowKey = "low:${MOCK_MAC_HUAWEI}:0"
        latchPrefs.edit { remove(lowKey) }
        val before = latchPrefs.getBoolean(lowKey, false)
        // Simulate 15% -> 14% -> 13% low-battery drops
        val event15 = GBDeviceEventBatteryInfo().apply {
            level = 15
            state = BatteryState.BATTERY_LOW
            batteryIndex = 0
        }
        event15.evaluate(this, dev)
        val after15 = latchPrefs.getBoolean(lowKey, false)
        val event14 = GBDeviceEventBatteryInfo().apply {
            level = 14
            state = BatteryState.BATTERY_LOW
            batteryIndex = 0
        }
        event14.evaluate(this, dev)
        val after14 = latchPrefs.getBoolean(lowKey, false)
        // Simulate charging to rearm latch
        val eventCharge = GBDeviceEventBatteryInfo().apply {
            level = 25
            state = BatteryState.BATTERY_CHARGING
            batteryIndex = 0
        }
        eventCharge.evaluate(this, dev)
        val afterCharge = latchPrefs.getBoolean(lowKey, false)
        // Clean up synthetic test key
        latchPrefs.edit { remove(lowKey) }

        VitaBridgeDialogs.showNotice(
            context = this,
            title = "1% Battery Latch Check",
            message = buildString {
                append("Device: ${dev.address}\n")
                append("Initial latched: $before\n")
                append("After 15% LOW: $after15 (posts once & latches)\n")
                append("After 14% LOW: $after14 (stays latched, no re-alert)\n")
                append("After 25% CHARGING: $afterCharge (rearmed cleanly)\n")
                append("Ongoing notification: setSilent(true) enabled")
            },
        )
    }

    private fun showCoreReliabilityAndPerfSnapshot() {
        val prefs = VitaBridgePrefs(applicationContext)
        val secrets = VitaBridgeSecretStore(applicationContext)
        val session = runCatching { secrets.cloudV1Session() }.getOrNull()
        val shared = VitaBridgeHttp.sharedClient
        val derived = VitaBridgeHttp.derive(connectTimeoutMs = 5_000L, readTimeoutMs = 5_000L)
        val poolShared = shared.connectionPool === derived.connectionPool
        val outerSwipeDisabled = !ControlCenterv2.shouldEnableOuterSwipeRefresh(true, true)
        val lamp = VitaBridgeStatusLampRules.resolveOutletsSummary(
            webhookEnabled = prefs.webhookEnabled,
            webhookConfigured = prefs.webhookUrl.isNotBlank(),
            safEnabled = prefs.safEnabled,
            safConfigured = prefs.safTreeUri.isNotBlank(),
            actionNeededCount = 0,
            cloudEnabled = prefs.cloudEnabled,
            cloudConfigured = session != null,
        )
        val scalePolicies = runCatching {
            GBApplication.app().deviceManager.devices
                .filter { VitaBridgeScalePowerManager.isScaleDevice(it) }
                .map { VitaBridgeScalePowerManager.loadPolicy(applicationContext, it.address) }
        }.getOrDefault(emptyList())
        val nextBoundary = VitaBridgeScalePowerManager.computeNextWindowBoundaryMillis(scalePolicies)

        VitaBridgeDialogs.showNotice(
            context = this,
            title = "v0.2.5 Core Snapshot",
            message = buildString {
                append("HTTP Pool shared (c1): $poolShared\n")
                append("Outer SwipeRefresh disabled in VB mode (b2/d1): $outerSwipeDisabled\n")
                append("Cloud enabled: ${prefs.cloudEnabled} · Session: ${if (session != null) "signed in" else "signed out"}\n")
                append("Outlets lamp (d1): ${lamp.state} / ${lamp.label}\n")
                append("Scale next window boundary (b2): ${nextBoundary ?: "none configured"}\n")
                append("Paired devices: ${runCatching { GBApplication.app().deviceManager.devices.size }.getOrDefault(0)}")
            },
        )
    }

    private fun openMainTab(tabLabel: String) {
        Toast.makeText(this, tabLabel, Toast.LENGTH_SHORT).show()
        startActivity(
            Intent(this, ControlCenterv2::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    private fun ensureSampleGpxFile(): File {
        val dir = File(cacheDir, "gpx").apply { mkdirs() }
        val file = File(dir, "vb_debug_sample_track.gpx")
        if (!file.exists()) {
            file.writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <gpx version="1.1" creator="VitaBridge Debug Lab" xmlns="http://www.topografix.com/GPX/1/1">
                  <trk>
                    <name>Debug Morning Run</name>
                    <trkseg>
                      <trkpt lat="39.9042" lon="116.4074"><ele>43.0</ele><time>2026-12-24T07:00:00Z</time></trkpt>
                      <trkpt lat="39.9056" lon="116.4091"><ele>44.2</ele><time>2026-12-24T07:03:00Z</time></trkpt>
                      <trkpt lat="39.9073" lon="116.4102"><ele>45.0</ele><time>2026-12-24T07:06:00Z</time></trkpt>
                      <trkpt lat="39.9089" lon="116.4088"><ele>44.5</ele><time>2026-12-24T07:09:00Z</time></trkpt>
                      <trkpt lat="39.9102" lon="116.4069"><ele>43.4</ele><time>2026-12-24T07:12:00Z</time></trkpt>
                    </trkseg>
                  </trk>
                </gpx>
                """.trimIndent(),
            )
        }
        return file
    }

    private fun ensureSampleWatchfaceFile(): File {
        val dir = File(filesDir, "watchface-library").apply { mkdirs() }
        val file = File(dir, "vb_debug_watchface_preview.hwt")
        if (!file.exists()) {
            file.writeBytes(ByteArray(16) { index -> index.toByte() })
        }
        return file
    }

    private fun launchMockFtpBrowser() {
        cleanupMockFtpSession()
        val dev = buildMockDevice(
            address = MOCK_MAC_FTP,
            name = "Debug FTP Watch",
            alias = "Debug FTP Watch (Mock)",
            type = DeviceType.AMAZFITBALANCE,
            firmware = "3.25.5.1",
            model = "A2287",
        )
        val session = MockWifiFtpSession(applicationContext, dev)
        activeMockFtpSession = session
        WifiSessionRegistry.register(dev.address, session)
        startActivity(
            Intent(this, FtpFileBrowserActivity::class.java)
                .putExtra(GBDevice.EXTRA_DEVICE, dev),
        )
    }

    private fun launchWithingsCalibration() {
        cleanupTemporaryWithingsMock()
        val selected = GBApplication.app().deviceManager.selectedDevices
        val hasRealWithings = selected.any {
            it.type == DeviceType.WITHINGS_STEEL_HR ||
                it.type == DeviceType.WITHINGS_SCANWATCH ||
                it.type == DeviceType.WITHINGS_SCANWATCH_2 ||
                it.type == DeviceType.WITHINGS_SCANWATCH_LIGHT
        }
        if (!hasRealWithings) {
            val mock = buildMockDevice(
                address = MOCK_MAC_WITHINGS,
                name = "ScanWatch",
                alias = "ScanWatch (Mock)",
                type = DeviceType.WITHINGS_SCANWATCH,
                firmware = "2741",
                model = "HWA09",
            )
            temporaryWithingsMock = mock
            selected.add(mock)
        }
        startActivity(Intent(this, WithingsCalibrationActivity::class.java))
    }

    private fun cleanupTemporaryFixtures() {
        cleanupMockFtpSession()
        cleanupTemporaryWithingsMock()
    }

    private fun cleanupMockFtpSession() {
        val session = activeMockFtpSession ?: return
        activeMockFtpSession = null
        WifiSessionRegistry.unregister(MOCK_MAC_FTP, session)
        runCatching { session.dispose() }
        runCatching { WifiSessionNotification.cancel(applicationContext, MOCK_MAC_FTP) }
    }

    private fun cleanupTemporaryWithingsMock() {
        val mock = temporaryWithingsMock ?: return
        temporaryWithingsMock = null
        runCatching { GBApplication.app().deviceManager.selectedDevices.remove(mock) }
    }

    private class MockWifiFtpSession(
        context: Context,
        device: GBDevice,
    ) : WifiFtpSession(context, device) {
        override val rootDir: String = "/"

        init {
            // Mark CONNECTED so WifiSessionScreen skips the Wi-Fi explainer and prerequisite check,
            // then cancel the ongoing notification immediately so no stray notification remains.
            setState(State.CONNECTED)
            runCatching { WifiSessionNotification.cancel(context, device.address) }
        }

        override fun open(): InternetHelperFtpClient {
            throw IOException(context.getString(R.string.vb_debug_lab_ftp_preview_hint))
        }

        override fun shutdown() {
            // No live hotspot or FTP socket to tear down.
        }
    }

    companion object {
        private const val DEBUG_SEED_V1_KEY = "vb_debug_seed_v1"
        private const val DEBUG_SEED_V2_KEY = "vb_debug_seed_v2"
        private const val MOCK_MAC_HUAWEI = "00:DB:00:00:00:10"
        private const val MOCK_MAC_XIAOMI_BAND = "00:DB:00:00:00:11"
        private const val MOCK_MAC_AMAZFIT = "00:DB:00:00:00:12"
        private const val MOCK_MAC_SCALE = "00:DB:00:00:00:13"
        private const val MOCK_MAC_EARBUDS = "00:DB:00:00:00:14"
        private const val MOCK_MAC_PEBBLE = "00:DB:00:00:00:15"
        private const val MOCK_MAC_GARMIN = "00:DB:00:00:00:16"
        private const val MOCK_MAC_FTP = "00:DB:00:00:00:17"
        private const val MOCK_MAC_WATCH9 = "00:DB:00:00:00:18"
        private const val MOCK_MAC_WATCHXPLUS = "00:DB:00:00:00:19"
        private const val MOCK_MAC_QHYBRID = "00:DB:00:00:00:1A"
        private const val MOCK_MAC_WITHINGS = "00:DB:00:00:00:1B"
        private const val MOCK_MAC_WENA3 = "00:DB:00:00:00:1C"
        private const val MOCK_MAC_SOUNDCORE = "00:DB:00:00:00:1D"

        fun createIntent(context: Context): Intent =
            Intent(context, VitaBridgeDebugUiLabActivity::class.java)
    }
}
