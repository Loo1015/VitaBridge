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

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryInfoActivity
import nodomain.freeyourgadget.gadgetbridge.activities.HeartRateDialog
import nodomain.freeyourgadget.gadgetbridge.activities.appmanager.AppManagerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.audiorecordings.AudioRecordingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.files.FtpFileBrowserActivity
import nodomain.freeyourgadget.gadgetbridge.activities.heartratezones.HeartRateSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.install.FwAppInstallerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.internet.InternetFirewallActivity
import nodomain.freeyourgadget.gadgetbridge.activities.maps.MapsTrackActivity
import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointPairingActivity
import nodomain.freeyourgadget.gadgetbridge.activities.musicmanager.MusicManagerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.templates.WorkoutTemplateListActivity
import nodomain.freeyourgadget.gadgetbridge.devices.amazfitbip.BipActivitySummary
import nodomain.freeyourgadget.gadgetbridge.devices.cards.DefaultDeviceCardItems
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.GarminCapability
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.GarminPreferences
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.lenovo.watch9.Watch9CalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.devices.lenovo.watchxplus.LenovoWatchCalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.devices.qhybrid.CalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.devices.withingssteelhr.WithingsCalibrationActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.ftp.WifiFtpSession
import nodomain.freeyourgadget.gadgetbridge.service.wifi.WifiSessionNotification
import nodomain.freeyourgadget.gadgetbridge.service.wifi.WifiSessionRegistry
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.internethelper.InternetHelperFtpClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAboutActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePageScaffold
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
import java.io.File
import java.io.IOException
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
                    val dev = resolveDeviceOrMock(
                        preferredType = DeviceType.MIBAND8PRO,
                        address = MOCK_MAC_XIAOMI_BAND,
                        name = "Xiaomi Smart Band 8 Pro",
                        firmware = "2.2.15",
                        model = "M2303B1",
                    )
                    DeviceSettingsActivity.start(this, dev)
                },
                LabEntry(
                    R.string.vb_debug_lab_s2_amazfit,
                    R.string.vb_debug_lab_s2_amazfit_sub,
                    R.drawable.ic_vb_tab_devices,
                ) {
                    val dev = resolveDeviceOrMock(
                        preferredType = DeviceType.AMAZFITBALANCE,
                        address = MOCK_MAC_AMAZFIT,
                        name = "Amazfit Balance",
                        firmware = "3.25.5.1",
                        model = "A2287",
                    )
                    DeviceSettingsActivity.start(this, dev)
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
                    startActivity(
                        Intent(this, MusicManagerActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, resolveFirstPairedOrMockHuawei()),
                    )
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

    private fun addSection(@StringRes titleRes: Int, entries: List<LabEntry>) {
        content.addView(VitaBridgeSurfaces.sectionHeader(this, getString(titleRes)))
        val (card, rows) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.SURFACE)
        entries.forEachIndexed { index, entry ->
            if (index > 0) {
                VitaBridgeSurfaces.addDivider(rows)
            }
            val label = getString(entry.titleRes)
            rows.addView(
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
        content.addView(card)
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

    private fun ensureSampleGpxFile(): File {
        val file = File(cacheDir, "vb_debug_sample_track.gpx")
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

        fun createIntent(context: Context): Intent =
            Intent(context, VitaBridgeDebugUiLabActivity::class.java)
    }
}
