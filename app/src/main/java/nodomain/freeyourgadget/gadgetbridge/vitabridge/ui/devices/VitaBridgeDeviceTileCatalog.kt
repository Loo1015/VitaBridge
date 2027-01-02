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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryInfoActivity
import nodomain.freeyourgadget.gadgetbridge.activities.CalendarSelectionActivity
import nodomain.freeyourgadget.gadgetbridge.activities.ConfigureAlarms
import nodomain.freeyourgadget.gadgetbridge.activities.ConfigureContacts
import nodomain.freeyourgadget.gadgetbridge.activities.ConfigureReminders
import nodomain.freeyourgadget.gadgetbridge.activities.ConfigureWorldClocks
import nodomain.freeyourgadget.gadgetbridge.activities.HeartRateDialog
import nodomain.freeyourgadget.gadgetbridge.activities.app_specific_notifications.AppSpecificNotificationSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.audiorecordings.AudioRecordingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.activities.files.FtpFileBrowserActivity
import nodomain.freeyourgadget.gadgetbridge.activities.heartratezones.HeartRateSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.loyaltycards.LoyaltyCardsSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.loyaltycards.LoyaltyCardsSettingsConst
import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointPairingActivity
import nodomain.freeyourgadget.gadgetbridge.activities.musicmanager.MusicManagerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.widgets.WidgetScreensListActivity
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.templates.WorkoutTemplateListActivity
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.devices.cards.DefaultDeviceCardItems
import nodomain.freeyourgadget.gadgetbridge.devices.huami.HuamiConst
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnosticsActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDeviceDetailsDialog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeWatchfaceActivity
import org.slf4j.LoggerFactory

/** Stable persisted identifiers for customizable Devices-page tiles. */
enum class DeviceTileId(val key: String) {
    ALARMS("alarms"),
    WATCHFACES("watchfaces"),
    FIND_DEVICE("find_device"),
    BATTERY("battery"),
    REMINDERS("reminders"),
    SYNC_NOW("sync_now"),
    HEART_RATE("heart_rate"),
    WAKE_SCALE("wake_scale"),
    SCALE_POWER("scale_power"),
    APPS("apps"),
    CALIBRATION("calibration"),
    DEVICE_WIDGETS("device_widgets"),
    CALENDAR_SYNC("calendar_sync"),
    WORLD_CLOCKS("world_clocks"),
    CONTACTS("contacts"),
    DISPLAY_SETTINGS("display_settings"),
    HEALTH_SETTINGS("health_settings"),
    WORKOUT_SETTINGS("workout_settings"),
    AUDIO_SETTINGS("audio_settings"),
    WORKOUT_TEMPLATES("workout_templates"),
    DISPLAY_ITEMS("display_items"),
    DEVICE_NOTIFICATIONS("device_notifications"),
    WEATHER_SETTINGS("weather_settings"),
    TOUCH_CONTROLS("touch_controls"),
    MULTIPOINT("multipoint"),
    MUSIC_MANAGER("music_manager"),
    LOYALTY_CARDS("loyalty_cards"),
    AUDIO_RECORDINGS("audio_recordings"),
    HR_ZONES("hr_zones"),
    PER_APP_NOTIFICATIONS("per_app_notifications"),
    DATE_TIME("date_time"),
    FILE_BROWSER("file_browser"),
    DEVICE_SETTINGS("device_settings"),
    DEVICE_DETAILS("device_details"),
    DIAGNOSTICS("diagnostics");

    companion object {
        fun fromKey(raw: String?): DeviceTileId? {
            val key = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.key == key }
        }
    }
}

enum class DeviceTileCategory {
    QUICK_ACTIONS,
    SETTINGS_TOOLS,
    INFO_DIAGNOSTICS,
}

enum class DeviceTileAvailability {
    AVAILABLE,
    /** Capability probe could not confirm support (offline cache, exception, etc.). */
    TEMPORARILY_UNAVAILABLE,
    UNSUPPORTED,
}

enum class DeviceTileProbeResult {
    SUPPORTED,
    UNSUPPORTED,
    UNKNOWN,
}

/** Optional live metadata loaded asynchronously (never on main thread for DB queries). */
data class DeviceTileDynamicData(
    val totalAlarms: Int? = null,
    val enabledAlarms: Int? = null,
    val batterySummary: DeviceBatterySummary? = null,
)

/** Static descriptor + behavior contract for one pluggable device tile. */
data class DeviceTileDefinition(
    val id: DeviceTileId,
    @StringRes val titleRes: Int,
    @StringRes val defaultSubtitleRes: Int,
    @DrawableRes val iconRes: Int,
    val probe: (GBDevice) -> DeviceTileProbeResult,
    val isExecutableNow: (GBDevice, DeviceTileProbeResult) -> Boolean = { _, res ->
        res == DeviceTileProbeResult.SUPPORTED
    },
    val titleProvider: (Context, GBDevice) -> String = { ctx, _ -> ctx.getString(titleRes) },
    val subtitleProvider: (Context, GBDevice, DeviceTileDynamicData) -> String = { ctx, _, _ ->
        ctx.getString(defaultSubtitleRes)
    },
    val expandedSubtitleProvider: (Context, GBDevice, DeviceTileDynamicData) -> String? = { _, _, _ -> null },
    val trailingValueProvider: (Context, GBDevice, DeviceTileDynamicData) -> String? = { _, _, _ -> null },
    val progressProvider: (GBDevice, DeviceTileDynamicData) -> Float? = { _, _ -> null },
    val execute: (Context, GBDevice) -> Boolean,
)

data class DeviceTileStatus(
    val definition: DeviceTileDefinition,
    val availability: DeviceTileAvailability,
    val executableNow: Boolean,
)

class DeviceTileSnapshot internal constructor(
    val statuses: List<DeviceTileStatus>,
) {
    private val byId: Map<DeviceTileId, DeviceTileStatus> = statuses.associateBy { it.definition.id }

    fun status(id: DeviceTileId): DeviceTileStatus? = byId[id]

    fun isAvailable(id: DeviceTileId): Boolean =
        byId[id]?.availability == DeviceTileAvailability.AVAILABLE

    fun isExecutableNow(id: DeviceTileId): Boolean = byId[id]?.executableNow == true

    fun defaultSelection(
        category: DeviceSurfaceCategory = DeviceSurfaceCategory.WEARABLE,
        hasInlineSections: Boolean = false,
    ): List<DeviceTileId> {
        val preferredOrder = when (category) {
            DeviceSurfaceCategory.SCALE -> SCALE_DEFAULT_ORDER
            DeviceSurfaceCategory.AUDIO -> if (hasInlineSections) AUDIO_COMPACT_DEFAULT_ORDER else AUDIO_DEFAULT_ORDER
            DeviceSurfaceCategory.WEARABLE -> WEARABLE_DEFAULT_ORDER
        }
        val cap = when {
            category == DeviceSurfaceCategory.SCALE -> 2
            category == DeviceSurfaceCategory.AUDIO && hasInlineSections -> 2
            else -> VitaBridgeDeviceTileCatalog.DEFAULT_WEARABLE_TILES
        }
        val picks = ArrayList<DeviceTileId>(cap)
        for (id in preferredOrder) {
            if (isAvailable(id) && id !in picks) {
                picks.add(id)
                if (picks.size >= cap) break
            }
        }
        if (picks.size < cap && category == DeviceSurfaceCategory.WEARABLE) {
            for (id in WEARABLE_FALLBACK_ORDER) {
                if (isAvailable(id) && id !in picks) {
                    picks.add(id)
                    if (picks.size >= cap) break
                }
            }
        }
        if (picks.isEmpty() && isAvailable(DeviceTileId.DEVICE_DETAILS)) {
            picks.add(DeviceTileId.DEVICE_DETAILS)
        }
        return picks.take(VitaBridgeDeviceTileCatalog.MAX_TILES)
    }

    /**
     * Resolves persisted or default selection in display order.
     *
     * - `savedKeys == null` -> category-aware default selection.
     * - explicit empty list -> zero tiles.
     * - saved valid keys are preserved even when temporarily unavailable.
     * - non-empty list with only unknown/blank keys -> fall back to defaults.
     */
    fun resolveSelection(
        savedKeys: List<String>?,
        category: DeviceSurfaceCategory = DeviceSurfaceCategory.WEARABLE,
        hasInlineSections: Boolean = false,
    ): List<DeviceTileStatus> {
        if (savedKeys == null) {
            return defaultSelection(category, hasInlineSections).mapNotNull { byId[it] }
        }
        val normalized = normalize(savedKeys)
        if (normalized.isEmpty()) {
            return if (savedKeys.isNotEmpty()) {
                defaultSelection(category, hasInlineSections).mapNotNull { byId[it] }
            } else {
                emptyList()
            }
        }
        return normalized.mapNotNull { byId[it] }
    }

    private fun normalize(raw: List<String?>): List<DeviceTileId> {
        val out = ArrayList<DeviceTileId>(VitaBridgeDeviceTileCatalog.MAX_TILES)
        for (entry in raw) {
            val id = DeviceTileId.fromKey(entry) ?: continue
            if (!out.contains(id)) {
                out.add(id)
                if (out.size >= VitaBridgeDeviceTileCatalog.MAX_TILES) break
            }
        }
        return out
    }

    private companion object {
        val WEARABLE_DEFAULT_ORDER = listOf(
            DeviceTileId.ALARMS,
            DeviceTileId.WATCHFACES,
            DeviceTileId.FIND_DEVICE,
            DeviceTileId.DEVICE_SETTINGS,
        )
        val WEARABLE_FALLBACK_ORDER = listOf(
            DeviceTileId.SYNC_NOW,
            DeviceTileId.HEART_RATE,
            DeviceTileId.REMINDERS,
            DeviceTileId.BATTERY,
            DeviceTileId.DEVICE_DETAILS,
        )
        val AUDIO_COMPACT_DEFAULT_ORDER = listOf(
            DeviceTileId.FIND_DEVICE,
            DeviceTileId.DEVICE_SETTINGS,
            DeviceTileId.DEVICE_DETAILS,
        )
        val AUDIO_DEFAULT_ORDER = listOf(
            DeviceTileId.FIND_DEVICE,
            DeviceTileId.DEVICE_SETTINGS,
            DeviceTileId.BATTERY,
            DeviceTileId.DEVICE_DETAILS,
        )
        val SCALE_DEFAULT_ORDER = listOf(
            DeviceTileId.SCALE_POWER,
            DeviceTileId.DEVICE_SETTINGS,
            DeviceTileId.DEVICE_DETAILS,
        )
    }
}

/**
 * Decoupled, brand-neutral registry of Devices-page shortcut tiles.
 *
 * Adding a new tile only requires adding a [DeviceTileId] and registering one
 * [DeviceTileDefinition] entry below — the stitched grid renderer never needs to change.
 */
object VitaBridgeDeviceTileCatalog {
    private val LOG = LoggerFactory.getLogger(VitaBridgeDeviceTileCatalog::class.java)
    const val MAX_TILES = VitaBridgeStitchedGeometry.MAX_TILE_SLOTS
    const val DEFAULT_WEARABLE_TILES = 4

    private val AUDIO_SCREEN_CANDIDATES = listOf(
        DeviceSpecificSettingsScreen.AUDIO.key,
        "pref_soundcore_audio",
        DeviceSpecificSettingsScreen.SOUND.key,
    )
    private val NOTIFICATIONS_SCREEN_CANDIDATES = listOf(
        DeviceSpecificSettingsScreen.NOTIFICATIONS.key,
        DeviceSpecificSettingsScreen.CALLS_AND_NOTIFICATIONS.key,
    )
    private val TOUCH_SCREEN_CANDIDATES = listOf(
        DeviceSpecificSettingsScreen.TOUCH_OPTIONS.key,
        "pref_soundcore_touch_options",
    )

    private val DEFINITIONS: List<DeviceTileDefinition> = listOf(
        DeviceTileDefinition(
            id = DeviceTileId.ALARMS,
            titleRes = R.string.vb_devices_alarm,
            defaultSubtitleRes = R.string.vb_devices_tiles_alarms_sub,
            iconRes = R.drawable.ic_vb_bell,
            probe = { device -> probeCapability(device, DeviceTileId.ALARMS) { device.deviceCoordinator.getAlarmSlotCount(device) > 0 } },
            subtitleProvider = { ctx, _, data ->
                val total = data.totalAlarms
                val active = data.enabledAlarms
                when {
                    total != null && total > 0 && active != null && active > 0 ->
                        ctx.getString(R.string.vb_devices_tiles_alarms_count_active, total, active)
                    total != null && total > 0 ->
                        ctx.getString(R.string.vb_devices_tiles_alarms_count_all_off, total)
                    total == 0 ->
                        ctx.getString(R.string.vb_devices_tiles_alarms_empty)
                    else -> ctx.getString(R.string.vb_devices_tiles_alarms_sub)
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, ConfigureAlarms::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.WATCHFACES,
            titleRes = R.string.vb_devices_watchface_center,
            defaultSubtitleRes = R.string.vb_devices_tiles_watchfaces_sub,
            iconRes = R.drawable.ic_vb_watchface,
            probe = { device ->
                probeCapability(device, DeviceTileId.WATCHFACES, treatFalseAsUnknownWhenOffline = false) {
                    VitaBridgeWatchfaces.supportsAnyWatchface(device)
                }
            },
            expandedSubtitleProvider = { ctx, _, _ ->
                ctx.getString(R.string.vb_devices_watchface_center_subtitle)
            },
            execute = { ctx, device ->
                startActivity(ctx, VitaBridgeWatchfaceActivity.intent(ctx, device.address, false))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.FIND_DEVICE,
            titleRes = R.string.vb_devices_find,
            defaultSubtitleRes = R.string.vb_devices_tiles_find_sub,
            iconRes = R.drawable.ic_vb_find,
            probe = { device ->
                probeCapability(device, DeviceTileId.FIND_DEVICE) {
                    device.deviceCoordinator.supportsFindDevice(device)
                }
            },
            isExecutableNow = { device, res -> res == DeviceTileProbeResult.SUPPORTED && device.isInitialized },
            titleProvider = { ctx, device ->
                when (runCatching { device.deviceCoordinator.getDeviceKind(device) }.getOrNull()) {
                    DeviceCoordinator.DeviceKind.FITNESS_BAND -> ctx.getString(R.string.vb_devices_tiles_find_band)
                    DeviceCoordinator.DeviceKind.WATCH -> ctx.getString(R.string.vb_devices_tiles_find_watch)
                    DeviceCoordinator.DeviceKind.EARBUDS,
                    DeviceCoordinator.DeviceKind.HEADPHONES -> ctx.getString(R.string.vb_devices_tiles_find_earbuds)
                    else -> ctx.getString(R.string.vb_devices_find)
                }
            },
            execute = { ctx, device ->
                DefaultDeviceCardItems.showFindDeviceDialog(ctx, device)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.BATTERY,
            titleRes = R.string.vb_devices_tiles_battery,
            defaultSubtitleRes = R.string.vb_devices_tiles_battery_sub,
            iconRes = R.drawable.ic_vb_battery,
            probe = { device ->
                probeCapability(device, DeviceTileId.BATTERY, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.getBatteryCount(device) == 1
                }
            },
            subtitleProvider = { ctx, device, data ->
                val summary = data.batterySummary ?: VitaBridgeDeviceBatteryMapper.summarize(device)
                val pct = summary.primaryPercent
                when {
                    pct != null && summary.isCharging -> ctx.getString(R.string.vb_devices_tiles_battery_charging_sub, pct)
                    pct != null -> ctx.getString(R.string.vb_devices_tiles_battery_level_sub, pct)
                    else -> ctx.getString(R.string.vb_devices_tiles_battery_sub)
                }
            },
            expandedSubtitleProvider = { ctx, _, _ ->
                ctx.getString(R.string.vb_devices_tiles_battery_sub)
            },
            trailingValueProvider = { _, device, data ->
                val summary = data.batterySummary ?: VitaBridgeDeviceBatteryMapper.summarize(device)
                summary.primaryPercent?.let { "$it%" }
            },
            progressProvider = { device, data ->
                val summary = data.batterySummary ?: VitaBridgeDeviceBatteryMapper.summarize(device)
                summary.primaryPercent?.let { (it / 100f).coerceIn(0f, 1f) }
            },
            execute = { ctx, device ->
                startActivity(
                    ctx,
                    Intent(ctx, BatteryInfoActivity::class.java)
                        .putExtra(GBDevice.EXTRA_DEVICE, device)
                        .putExtra(GBDevice.BATTERY_INDEX, 0),
                )
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.REMINDERS,
            titleRes = R.string.vb_devices_tiles_reminders,
            defaultSubtitleRes = R.string.vb_devices_tiles_reminders_sub,
            iconRes = R.drawable.ic_device_set_reminders,
            probe = { device ->
                probeCapability(device, DeviceTileId.REMINDERS) {
                    device.deviceCoordinator.getReminderSlotCount(device) > 0
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, ConfigureReminders::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.SYNC_NOW,
            titleRes = R.string.vb_devices_tiles_sync_now,
            defaultSubtitleRes = R.string.vb_devices_tiles_sync_now_sub,
            iconRes = R.drawable.ic_vb_sync,
            probe = { device ->
                probeCapability(device, DeviceTileId.SYNC_NOW) {
                    device.deviceCoordinator.supportsDataFetching(device)
                }
            },
            isExecutableNow = { device, res -> res == DeviceTileProbeResult.SUPPORTED && device.isInitialized && !device.isBusy },
            execute = { ctx, device ->
                GBApplication.deviceService(device).onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
                GB.toast(ctx, ctx.getString(R.string.vb_devices_syncing_now), Toast.LENGTH_SHORT, GB.INFO)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.HEART_RATE,
            titleRes = R.string.vb_devices_tiles_heart_rate,
            defaultSubtitleRes = R.string.vb_devices_tiles_heart_rate_sub,
            iconRes = R.drawable.ic_vb_heart,
            probe = { device ->
                probeCapability(device, DeviceTileId.HEART_RATE) {
                    device.deviceCoordinator.supportsRealtimeData(device)
                }
            },
            isExecutableNow = { device, res -> res == DeviceTileProbeResult.SUPPORTED && device.isInitialized },
            execute = { ctx, device ->
                GBApplication.deviceService(device).onHeartRateTest()
                HeartRateDialog(device, ctx).show()
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.WAKE_SCALE,
            titleRes = R.string.vb_devices_tiles_wake_scale,
            defaultSubtitleRes = R.string.vb_devices_tiles_wake_scale_sub,
            iconRes = R.drawable.ic_vb_bolt,
            probe = { device ->
                if (runCatching { VitaBridgeScalePowerManager.isScaleDevice(device) }.getOrDefault(false)) {
                    DeviceTileProbeResult.SUPPORTED
                } else {
                    DeviceTileProbeResult.UNSUPPORTED
                }
            },
            execute = { ctx, device ->
                VitaBridgeScalePowerManager.triggerTemporaryWake(ctx, device)
                GB.toast(ctx, ctx.getString(R.string.vb_devices_tiles_wake_scale_requested), Toast.LENGTH_SHORT, GB.INFO)
                LocalBroadcastManager.getInstance(ctx).sendBroadcast(Intent(DeviceManager.ACTION_DEVICES_CHANGED))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.SCALE_POWER,
            titleRes = R.string.vb_devices_tiles_scale_power,
            defaultSubtitleRes = R.string.vb_devices_tiles_scale_power_sub,
            iconRes = R.drawable.ic_vb_bolt,
            probe = { device ->
                if (runCatching { VitaBridgeScalePowerManager.isScaleDevice(device) }.getOrDefault(false)) {
                    DeviceTileProbeResult.SUPPORTED
                } else {
                    DeviceTileProbeResult.UNSUPPORTED
                }
            },
            subtitleProvider = { ctx, device, _ ->
                runCatching {
                    val policy = VitaBridgeScalePowerManager.loadPolicy(ctx, device.address)
                    val awake = VitaBridgeScalePowerManager.isTemporarilyAwake(device.address)
                    VitaBridgeScalePowerManager.formatShortStatus(policy, awake, ctx)
                }.getOrElse { ctx.getString(R.string.vb_devices_tiles_scale_power_sub) }
            },
            execute = { ctx, device ->
                startActivity(
                    ctx,
                    VitaBridgeSettingsGroupActivity.createIntent(
                        ctx,
                        VitaBridgeSettingsGroupActivity.MODE_SCALE_POWER,
                        device.address,
                    ),
                )
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.APPS,
            titleRes = R.string.vb_devices_tiles_apps,
            defaultSubtitleRes = R.string.vb_devices_tiles_apps_sub,
            iconRes = R.drawable.ic_action_manage_apps,
            probe = { device ->
                probeCapability(device, DeviceTileId.APPS) {
                    val coordinator = device.deviceCoordinator
                    coordinator.supportsAppsManagement(device) &&
                        coordinator.getAppsManagementActivity(device) != null &&
                        coordinator.supportsInstalledAppManagement(device)
                }
            },
            execute = { ctx, device ->
                val cls = device.deviceCoordinator.getAppsManagementActivity(device) ?: return@DeviceTileDefinition false
                startActivity(ctx, Intent(ctx, cls).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.CALIBRATION,
            titleRes = R.string.vb_devices_tiles_calibration,
            defaultSubtitleRes = R.string.vb_devices_tiles_calibration_sub,
            iconRes = R.drawable.ic_vb_sliders,
            probe = { device ->
                probeCapability(device, DeviceTileId.CALIBRATION) {
                    device.deviceCoordinator.calibrationActivity != null
                }
            },
            execute = { ctx, device ->
                val cls = device.deviceCoordinator.calibrationActivity ?: return@DeviceTileDefinition false
                startActivity(ctx, Intent(ctx, cls).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.DEVICE_WIDGETS,
            titleRes = R.string.vb_devices_tiles_widgets,
            defaultSubtitleRes = R.string.vb_devices_tiles_widgets_sub,
            iconRes = R.drawable.ic_dashboard,
            probe = { device ->
                probeCapability(device, DeviceTileId.DEVICE_WIDGETS, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.supportsWidgets(device) &&
                        device.deviceCoordinator.getWidgetManager(device) != null
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, WidgetScreensListActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.CALENDAR_SYNC,
            titleRes = R.string.vb_devices_tiles_calendar,
            defaultSubtitleRes = R.string.vb_devices_tiles_calendar_sub,
            iconRes = R.drawable.ic_vb_cal,
            probe = { device ->
                probeCapability(device, DeviceTileId.CALENDAR_SYNC, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.supportsCalendarEvents(device) ||
                        hasDeviceSettingsScreen(device, DeviceSpecificSettingsScreen.CALENDAR)
                }
            },
            execute = { ctx, device ->
                if (hasDeviceSettingsScreen(device, DeviceSpecificSettingsScreen.CALENDAR)) {
                    DeviceSettingsActivity.startScreen(ctx, device, DeviceSpecificSettingsScreen.CALENDAR.key)
                } else {
                    startActivity(ctx, Intent(ctx, CalendarSelectionActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                }
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.WORLD_CLOCKS,
            titleRes = R.string.vb_devices_tiles_world_clocks,
            defaultSubtitleRes = R.string.vb_devices_tiles_world_clocks_sub,
            iconRes = R.drawable.ic_timer,
            probe = { device ->
                probeCapability(device, DeviceTileId.WORLD_CLOCKS, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.worldClocksSlotCount > 0
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, ConfigureWorldClocks::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.CONTACTS,
            titleRes = R.string.vb_devices_tiles_contacts,
            defaultSubtitleRes = R.string.vb_devices_tiles_contacts_sub,
            iconRes = R.drawable.ic_vb_person,
            probe = { device ->
                probeCapability(device, DeviceTileId.CONTACTS, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.getContactsSlotCount(device) > 0
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, ConfigureContacts::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.DISPLAY_SETTINGS,
            titleRes = R.string.vb_devices_tiles_display_settings,
            defaultSubtitleRes = R.string.vb_devices_tiles_display_settings_sub,
            iconRes = R.drawable.ic_device_display,
            probe = { device ->
                probeCapability(device, DeviceTileId.DISPLAY_SETTINGS, treatFalseAsUnknownWhenOffline = false) {
                    hasDeviceSettingsScreen(device, DeviceSpecificSettingsScreen.DISPLAY)
                }
            },
            execute = { ctx, device ->
                DeviceSettingsActivity.startScreen(ctx, device, DeviceSpecificSettingsScreen.DISPLAY.key)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.HEALTH_SETTINGS,
            titleRes = R.string.vb_devices_tiles_health_settings,
            defaultSubtitleRes = R.string.vb_devices_tiles_health_settings_sub,
            iconRes = R.drawable.ic_vb_heart,
            probe = { device ->
                probeCapability(device, DeviceTileId.HEALTH_SETTINGS, treatFalseAsUnknownWhenOffline = false) {
                    resolveHealthSettingsScreenKey(device) != null
                }
            },
            execute = { ctx, device ->
                val target = resolveHealthSettingsScreenKey(device) ?: return@DeviceTileDefinition false
                DeviceSettingsActivity.startScreen(ctx, device, target)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.WORKOUT_SETTINGS,
            titleRes = R.string.vb_devices_tiles_workout_settings,
            defaultSubtitleRes = R.string.vb_devices_tiles_workout_settings_sub,
            iconRes = R.drawable.ic_vb_run,
            probe = { device ->
                probeCapability(device, DeviceTileId.WORKOUT_SETTINGS, treatFalseAsUnknownWhenOffline = false) {
                    hasDeviceSettingsScreen(device, DeviceSpecificSettingsScreen.WORKOUT)
                }
            },
            execute = { ctx, device ->
                DeviceSettingsActivity.startScreen(ctx, device, DeviceSpecificSettingsScreen.WORKOUT.key)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.AUDIO_SETTINGS,
            titleRes = R.string.vb_devices_tiles_audio_settings,
            defaultSubtitleRes = R.string.vb_devices_tiles_audio_settings_sub,
            iconRes = R.drawable.ic_vb_headphones,
            probe = { device ->
                probeCapability(device, DeviceTileId.AUDIO_SETTINGS, treatFalseAsUnknownWhenOffline = false) {
                    resolveDeviceSettingsScreenKey(device, AUDIO_SCREEN_CANDIDATES) != null
                }
            },
            execute = { ctx, device ->
                val target = resolveDeviceSettingsScreenKey(device, AUDIO_SCREEN_CANDIDATES) ?: return@DeviceTileDefinition false
                DeviceSettingsActivity.startScreen(ctx, device, target)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.WORKOUT_TEMPLATES,
            titleRes = R.string.vb_devices_tiles_workout_templates,
            defaultSubtitleRes = R.string.vb_devices_tiles_workout_templates_sub,
            iconRes = R.drawable.ic_vb_chart,
            probe = { device ->
                probeCapability(device, DeviceTileId.WORKOUT_TEMPLATES, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.getWorkoutTemplateSpec(device) != null
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, WorkoutTemplateListActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.DISPLAY_ITEMS,
            titleRes = R.string.vb_devices_tiles_display_items,
            defaultSubtitleRes = R.string.vb_devices_tiles_display_items_sub,
            iconRes = R.drawable.ic_vb_edit,
            probe = { device ->
                probeCapability(device, DeviceTileId.DISPLAY_ITEMS, treatFalseAsUnknownWhenOffline = false) {
                    resolveDevicePreferenceTarget(device, HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE, "display_items") != null
                }
            },
            execute = { ctx, device ->
                val (screenKey, prefKey) = resolveDevicePreferenceTarget(
                    device,
                    HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE,
                    "display_items",
                ) ?: return@DeviceTileDefinition false
                if (screenKey != null) {
                    DeviceSettingsActivity.startScreen(ctx, device, screenKey, prefKey)
                } else {
                    DeviceSettingsActivity.start(ctx, device, prefKey)
                }
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.DEVICE_NOTIFICATIONS,
            titleRes = R.string.vb_devices_tiles_device_notifications,
            defaultSubtitleRes = R.string.vb_devices_tiles_device_notifications_sub,
            iconRes = R.drawable.ic_notifications,
            probe = { device ->
                probeCapability(device, DeviceTileId.DEVICE_NOTIFICATIONS, treatFalseAsUnknownWhenOffline = false) {
                    resolveDeviceSettingsScreenKey(device, NOTIFICATIONS_SCREEN_CANDIDATES) != null
                }
            },
            execute = { ctx, device ->
                val target = resolveDeviceSettingsScreenKey(device, NOTIFICATIONS_SCREEN_CANDIDATES)
                    ?: return@DeviceTileDefinition false
                DeviceSettingsActivity.startScreen(ctx, device, target)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.WEATHER_SETTINGS,
            titleRes = R.string.vb_devices_tiles_weather,
            defaultSubtitleRes = R.string.vb_devices_tiles_weather_sub,
            iconRes = R.drawable.ic_wb_sunny,
            probe = { device ->
                probeCapability(device, DeviceTileId.WEATHER_SETTINGS, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.supportsWeather(device)
                }
            },
            execute = { ctx, _ ->
                startActivity(ctx, VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_WEATHER))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.TOUCH_CONTROLS,
            titleRes = R.string.vb_devices_tiles_touch_controls,
            defaultSubtitleRes = R.string.vb_devices_tiles_touch_controls_sub,
            iconRes = R.drawable.ic_touch,
            probe = { device ->
                probeCapability(device, DeviceTileId.TOUCH_CONTROLS, treatFalseAsUnknownWhenOffline = false) {
                    resolveDeviceSettingsScreenKey(device, TOUCH_SCREEN_CANDIDATES) != null
                }
            },
            execute = { ctx, device ->
                val target = resolveDeviceSettingsScreenKey(device, TOUCH_SCREEN_CANDIDATES)
                    ?: return@DeviceTileDefinition false
                DeviceSettingsActivity.startScreen(ctx, device, target)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.MULTIPOINT,
            titleRes = R.string.vb_devices_tiles_multipoint,
            defaultSubtitleRes = R.string.vb_devices_tiles_multipoint_sub,
            iconRes = R.drawable.ic_mtu,
            probe = { device ->
                probeCapability(device, DeviceTileId.MULTIPOINT, treatFalseAsUnknownWhenOffline = false) {
                    hasDevicePreferenceKey(device, DeviceSettingsPreferenceConst.PREF_MULTIPOINT)
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, MultipointPairingActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.MUSIC_MANAGER,
            titleRes = R.string.vb_devices_tiles_music_manager,
            defaultSubtitleRes = R.string.vb_devices_tiles_music_manager_sub,
            iconRes = R.drawable.ic_music_note,
            probe = { device ->
                probeCapability(device, DeviceTileId.MUSIC_MANAGER, treatFalseAsUnknownWhenOffline = false) {
                    hasDevicePreferenceKey(device, DeviceSettingsPreferenceConst.PREF_MUSIC_MANAGEMENT)
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, MusicManagerActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.LOYALTY_CARDS,
            titleRes = R.string.vb_devices_tiles_loyalty_cards,
            defaultSubtitleRes = R.string.vb_devices_tiles_loyalty_cards_sub,
            iconRes = R.drawable.ic_loyalty,
            probe = { device ->
                probeCapability(device, DeviceTileId.LOYALTY_CARDS, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.supportsLoyaltyCards(device) ||
                        hasDevicePreferenceKey(device, LoyaltyCardsSettingsConst.PREF_KEY_LOYALTY_CARDS)
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, LoyaltyCardsSettingsActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.AUDIO_RECORDINGS,
            titleRes = R.string.vb_devices_tiles_audio_recordings,
            defaultSubtitleRes = R.string.vb_devices_tiles_audio_recordings_sub,
            iconRes = R.drawable.ic_microphone,
            probe = { device ->
                probeCapability(device, DeviceTileId.AUDIO_RECORDINGS, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.supportsAudioRecordings(device) ||
                        hasDevicePreferenceKey(device, "pref_key_audio_recordings")
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, AudioRecordingsActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.HR_ZONES,
            titleRes = R.string.vb_devices_tiles_hr_zones,
            defaultSubtitleRes = R.string.vb_devices_tiles_hr_zones_sub,
            iconRes = R.drawable.ic_vb_heart,
            probe = { device ->
                probeCapability(device, DeviceTileId.HR_ZONES, treatFalseAsUnknownWhenOffline = false) {
                    device.deviceCoordinator.getHeartRateZonesSpec(device) != null ||
                        hasDevicePreferenceKey(device, "pref_perform_heart_rate_settings")
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, HeartRateSettingsActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.PER_APP_NOTIFICATIONS,
            titleRes = R.string.vb_devices_tiles_per_app_notifications,
            defaultSubtitleRes = R.string.vb_devices_tiles_per_app_notifications_sub,
            iconRes = R.drawable.ic_notifications_active,
            probe = { device ->
                probeCapability(device, DeviceTileId.PER_APP_NOTIFICATIONS, treatFalseAsUnknownWhenOffline = false) {
                    hasDevicePreferenceKey(device, DeviceSettingsPreferenceConst.PREFS_PER_APP_NOTIFICATION_SETTINGS)
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, AppSpecificNotificationSettingsActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.DATE_TIME,
            titleRes = R.string.vb_devices_tiles_date_time,
            defaultSubtitleRes = R.string.vb_devices_tiles_date_time_sub,
            iconRes = R.drawable.ic_timer,
            probe = { device ->
                probeCapability(device, DeviceTileId.DATE_TIME, treatFalseAsUnknownWhenOffline = false) {
                    hasDeviceSettingsScreen(device, DeviceSpecificSettingsScreen.DATE_TIME)
                }
            },
            execute = { ctx, device ->
                DeviceSettingsActivity.startScreen(ctx, device, DeviceSpecificSettingsScreen.DATE_TIME.key)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.FILE_BROWSER,
            titleRes = R.string.vb_devices_tiles_file_browser,
            defaultSubtitleRes = R.string.vb_devices_tiles_file_browser_sub,
            iconRes = R.drawable.ic_folder,
            probe = { device ->
                probeCapability(device, DeviceTileId.FILE_BROWSER, treatFalseAsUnknownWhenOffline = false) {
                    hasDevicePreferenceKey(device, DeviceSettingsPreferenceConst.FTP_SERVER_BROWSE)
                }
            },
            execute = { ctx, device ->
                startActivity(ctx, Intent(ctx, FtpFileBrowserActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.DEVICE_SETTINGS,
            titleRes = R.string.vb_devices_hardware_settings,
            defaultSubtitleRes = R.string.vb_devices_hardware_hint,
            iconRes = R.drawable.ic_vb_sliders,
            probe = { device ->
                probeCapability(device, DeviceTileId.DEVICE_SETTINGS, treatFalseAsUnknownWhenOffline = false) {
                    hasDeviceSpecificSettings(device)
                }
            },
            execute = { ctx, device ->
                DeviceSettingsActivity.start(ctx, device)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.DEVICE_DETAILS,
            titleRes = R.string.vb_devices_drawer_details,
            defaultSubtitleRes = R.string.vb_devices_tiles_details_sub,
            iconRes = R.drawable.ic_vb_info,
            probe = { DeviceTileProbeResult.SUPPORTED },
            isExecutableNow = { _, _ -> true },
            execute = { ctx, device ->
                VitaBridgeDeviceDetailsDialog.show(ctx, device)
                true
            },
        ),
        DeviceTileDefinition(
            id = DeviceTileId.DIAGNOSTICS,
            titleRes = R.string.vb_diagnostics_title,
            defaultSubtitleRes = R.string.vb_devices_tiles_diagnostics_sub,
            iconRes = R.drawable.ic_vb_help,
            probe = { DeviceTileProbeResult.SUPPORTED },
            isExecutableNow = { _, _ -> true },
            execute = { ctx, device ->
                VitaBridgeDiagnosticsActivity.open(
                    ctx,
                    false,
                    device.address,
                    device.model ?: ctx.getString(device.deviceCoordinator.deviceNameResource),
                    device.firmwareVersion,
                )
                true
            },
        ),
    )

    fun allDefinitions(): List<DeviceTileDefinition> = DEFINITIONS

    fun definitionFor(id: DeviceTileId): DeviceTileDefinition = DEFINITIONS.first { it.id == id }

    fun categoryFor(id: DeviceTileId): DeviceTileCategory = when (id) {
        DeviceTileId.ALARMS,
        DeviceTileId.WATCHFACES,
        DeviceTileId.FIND_DEVICE,
        DeviceTileId.SYNC_NOW,
        DeviceTileId.HEART_RATE,
        DeviceTileId.WAKE_SCALE,
        DeviceTileId.REMINDERS,
        DeviceTileId.DEVICE_WIDGETS,
        DeviceTileId.CALENDAR_SYNC,
        DeviceTileId.WORLD_CLOCKS,
        DeviceTileId.CONTACTS,
        DeviceTileId.DISPLAY_ITEMS,
        DeviceTileId.DEVICE_NOTIFICATIONS,
        DeviceTileId.WEATHER_SETTINGS,
        DeviceTileId.TOUCH_CONTROLS,
        DeviceTileId.MULTIPOINT,
        DeviceTileId.MUSIC_MANAGER,
        DeviceTileId.LOYALTY_CARDS,
        DeviceTileId.AUDIO_RECORDINGS -> DeviceTileCategory.QUICK_ACTIONS

        DeviceTileId.DEVICE_SETTINGS,
        DeviceTileId.DISPLAY_SETTINGS,
        DeviceTileId.HEALTH_SETTINGS,
        DeviceTileId.WORKOUT_SETTINGS,
        DeviceTileId.AUDIO_SETTINGS,
        DeviceTileId.WORKOUT_TEMPLATES,
        DeviceTileId.HR_ZONES,
        DeviceTileId.PER_APP_NOTIFICATIONS,
        DeviceTileId.DATE_TIME,
        DeviceTileId.FILE_BROWSER,
        DeviceTileId.SCALE_POWER,
        DeviceTileId.CALIBRATION,
        DeviceTileId.APPS,
        DeviceTileId.BATTERY -> DeviceTileCategory.SETTINGS_TOOLS

        DeviceTileId.DEVICE_DETAILS,
        DeviceTileId.DIAGNOSTICS -> DeviceTileCategory.INFO_DIAGNOSTICS
    }

    /**
     * Returns available tiles not currently pinned on the device card for the drawer's
     * deduplicated "Other available tools" card (ordered Quick Actions -> Settings & Tools).
     */
    fun unpinnedDrawerTiles(
        snapshot: DeviceTileSnapshot,
        pinnedIds: Set<DeviceTileId>,
        isScale: Boolean = false,
    ): List<DeviceTileStatus> {
        val excludedForScale = if (isScale) setOf(DeviceTileId.WAKE_SCALE, DeviceTileId.SCALE_POWER) else emptySet()
        return snapshot.statuses
            .filter { status ->
                val id = status.definition.id
                status.availability == DeviceTileAvailability.AVAILABLE &&
                    id !in pinnedIds &&
                    id !in excludedForScale &&
                    categoryFor(id) != DeviceTileCategory.INFO_DIAGNOSTICS
            }
            .sortedBy { status ->
                when (categoryFor(status.definition.id)) {
                    DeviceTileCategory.QUICK_ACTIONS -> 0
                    DeviceTileCategory.SETTINGS_TOOLS -> 1
                    DeviceTileCategory.INFO_DIAGNOSTICS -> 2
                }
            }
    }

    fun snapshot(device: GBDevice): DeviceTileSnapshot = snapshot(device) { dev, id ->
        definitionFor(id).probe(dev)
    }

    internal fun snapshot(
        device: GBDevice,
        probe: (GBDevice, DeviceTileId) -> DeviceTileProbeResult,
    ): DeviceTileSnapshot {
        val statuses = DEFINITIONS.map { def ->
            val result = try {
                probe(device, def.id)
            } catch (e: Exception) {
                LOG.warn("Tile probe threw for {} on {}: {}", def.id.key, device.type, e.javaClass.simpleName)
                DeviceTileProbeResult.UNKNOWN
            }
            val availability = when (result) {
                DeviceTileProbeResult.SUPPORTED -> DeviceTileAvailability.AVAILABLE
                DeviceTileProbeResult.UNSUPPORTED -> DeviceTileAvailability.UNSUPPORTED
                DeviceTileProbeResult.UNKNOWN -> DeviceTileAvailability.TEMPORARILY_UNAVAILABLE
            }
            val executableNow = runCatching { def.isExecutableNow(device, result) }.getOrDefault(false)
            DeviceTileStatus(def, availability, executableNow)
        }
        return DeviceTileSnapshot(statuses)
    }

    /** Projects one resolved domain tile status into the pure view model consumed by the grid. */
    fun toUiModel(
        context: Context,
        device: GBDevice,
        status: DeviceTileStatus,
        dynamicData: DeviceTileDynamicData = DeviceTileDynamicData(),
    ): StitchedTileUiModel {
        val def = status.definition
        val usable = status.availability == DeviceTileAvailability.AVAILABLE && status.executableNow
        val title = runCatching { def.titleProvider(context, device) }.getOrElse { context.getString(def.titleRes) }
        val subtitle = when (status.availability) {
            DeviceTileAvailability.AVAILABLE ->
                runCatching { def.subtitleProvider(context, device, dynamicData) }
                    .getOrElse { context.getString(def.defaultSubtitleRes) }
            DeviceTileAvailability.TEMPORARILY_UNAVAILABLE ->
                context.getString(R.string.vb_devices_tiles_unavailable_short)
            DeviceTileAvailability.UNSUPPORTED ->
                context.getString(R.string.vb_devices_tiles_unsupported_short)
        }
        val expandedSub = if (status.availability == DeviceTileAvailability.AVAILABLE) {
            runCatching { def.expandedSubtitleProvider(context, device, dynamicData) }.getOrNull()
        } else {
            null
        }
        val trailingVal = if (status.availability == DeviceTileAvailability.AVAILABLE) {
            runCatching { def.trailingValueProvider(context, device, dynamicData) }.getOrNull()
        } else {
            null
        }
        val progress = if (status.availability == DeviceTileAvailability.AVAILABLE) {
            runCatching { def.progressProvider(device, dynamicData) }.getOrNull()
        } else {
            null
        }
        return StitchedTileUiModel(
            key = def.id.key,
            title = title,
            subtitle = subtitle,
            expandedSubtitle = expandedSub,
            iconRes = def.iconRes,
            usable = usable,
            showChevron = true,
            trailingValue = trailingVal,
            progressFraction = progress,
        )
    }

    /** Executes a tile action against the live device instance, re-checking availability first. */
    fun execute(context: Context, address: String, key: String): Boolean {
        val id = DeviceTileId.fromKey(key) ?: run {
            warnUnavailable(context)
            return false
        }
        return execute(context, address, id)
    }

    fun execute(context: Context, address: String, id: DeviceTileId): Boolean {
        val device = runCatching { GBApplication.app().deviceManager.getDeviceByAddress(address) }.getOrNull()
        if (device == null) {
            warnUnavailable(context)
            return false
        }
        val status = snapshot(device).status(id)
        if (status == null ||
            status.availability != DeviceTileAvailability.AVAILABLE ||
            !status.executableNow
        ) {
            warnUnavailable(context)
            return false
        }
        if (id == DeviceTileId.SYNC_NOW ||
            id == DeviceTileId.FIND_DEVICE ||
            id == DeviceTileId.HEART_RATE ||
            id == DeviceTileId.WAKE_SCALE
        ) {
            if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDevicesFragment.debugActionHandler
                    ?.invoke(context, device, "tile:${id.key}") == true
            ) {
                return true
            }
        }
        return runCatching { status.definition.execute(context, device) }.getOrElse { ex ->
            LOG.warn("Tile execute failed for {} on {}: {}", id.key, device.type, ex.javaClass.simpleName)
            warnUnavailable(context)
            false
        }
    }

    private fun probeCapability(
        device: GBDevice,
        id: DeviceTileId,
        treatFalseAsUnknownWhenOffline: Boolean = true,
        check: () -> Boolean,
    ): DeviceTileProbeResult = try {
        when {
            check() -> DeviceTileProbeResult.SUPPORTED
            treatFalseAsUnknownWhenOffline && !device.isInitialized -> DeviceTileProbeResult.UNKNOWN
            else -> DeviceTileProbeResult.UNSUPPORTED
        }
    } catch (e: Exception) {
        LOG.warn("Tile capability probe failed for {} on {}: {}", id.key, device.type, e.javaClass.simpleName)
        DeviceTileProbeResult.UNKNOWN
    }

    private fun startActivity(context: Context, intent: Intent) {
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    private fun warnUnavailable(context: Context) {
        GB.toast(context, context.getString(R.string.vb_device_tile_unavailable), Toast.LENGTH_SHORT, GB.INFO)
    }
}
