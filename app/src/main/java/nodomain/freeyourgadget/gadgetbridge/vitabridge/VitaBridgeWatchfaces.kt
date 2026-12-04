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

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.GarminCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.huami.HuamiCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Watchface
import nodomain.freeyourgadget.gadgetbridge.devices.miband.MiBandCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.pebble.PebbleCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.qhybrid.QHybridCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.XiaomiCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiWatchfaceManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Brand-neutral multi-ecosystem Watchface Center model & capability router.
 *
 * - Deep VitaBridge management (snapshot sync, custom cover, notes, switch/delete) is enabled
 *   where protocol adapters exist (Honor/Huawei).
 * - All other watchface-capable wearables (Xiaomi/Redmi, Amazfit/Huami/Zepp OS, Pebble, Garmin,
 *   Fossil Hybrid HR, CMF, Bangle.js, MoYoung, etc.) are first-class citizens routed via
 *   DeviceCoordinator abstractions (AppManagerActivity / WatchfaceDesigner / FwAppInstallerActivity).
 */
object VitaBridgeWatchfaces {
    const val ACTION_UPDATED = "vitabridge.watchfaces.UPDATED"

    enum class WatchfaceFormat(
        val ext: String,
        val brandLabel: String,
        val chipLabel: String,
        val isZipContainer: Boolean,
        val isExclusiveWatchface: Boolean,
        @StringRes private val brandLabelRes: Int? = null,
        @StringRes private val chipLabelRes: Int? = null,
    ) {
        HNT("hnt", "荣耀", "荣耀 .hnt", isZipContainer = true, isExclusiveWatchface = true, R.string.vb_r2_dev_brand_honor, R.string.vb_r2_dev_chip_honor_hnt),
        HWT("hwt", "华为", "华为 .hwt", isZipContainer = true, isExclusiveWatchface = true, R.string.vb_r2_dev_brand_huawei, R.string.vb_r2_dev_chip_huawei_hwt),
        BIN("bin", "小米 / 华米", "小米/华米 .bin", isZipContainer = false, isExclusiveWatchface = false, R.string.vb_r2_dev_brand_xiaomi_huami, R.string.vb_r2_dev_chip_xiaomi_huami_bin),
        ZPK("zpk", "Zepp OS", "Zepp OS .zpk", isZipContainer = true, isExclusiveWatchface = true),
        WFZ("wfz", "Amazfit", "Amazfit .wfz", isZipContainer = true, isExclusiveWatchface = true),
        ZIP("zip", "通用压缩包", "通用 .zip", isZipContainer = true, isExclusiveWatchface = false, R.string.vb_r2_dev_brand_generic_zip, R.string.vb_r2_dev_chip_generic_zip),
        WFB("wfb", "Fossil HR", "Fossil .wfb", isZipContainer = true, isExclusiveWatchface = true),
        PBW("pbw", "Pebble", "Pebble .pbw", isZipContainer = true, isExclusiveWatchface = true),
        PRG("prg", "Garmin", "Garmin .prg", isZipContainer = false, isExclusiveWatchface = false);

        val brandAndExt: String get() = "$brandLabel · .$ext"

        fun brandLabel(context: Context): String = brandLabelRes?.let(context::getString) ?: brandLabel
        fun chipLabel(context: Context): String = chipLabelRes?.let(context::getString) ?: chipLabel
        fun brandAndExt(context: Context): String = "${brandLabel(context)} · .$ext"

        companion object {
            private val byExt = entries.associateBy { it.ext }
            fun fromExtension(ext: String?): WatchfaceFormat? =
                ext?.lowercase(Locale.ROOT)?.let(byExt::get)
        }
    }

    enum class ManagementMode {
        /** Deep VitaBridge watchface manager (Honor/Huawei snapshot + switch + delete + cover notes). */
        VITABRIDGE_NATIVE,
        /** Upstream coordinator apps/watchface manager activity (Xiaomi, Pebble, Garmin, Bangle.js, etc.). */
        UPSTREAM_APP_MANAGER,
        /** Upstream watchface designer activity (e.g. Fossil Hybrid HR). */
        DESIGNER,
        /** Direct FwAppInstallerActivity installation (e.g. Huami / Amazfit / Mi Band). */
        INSTALLER_ONLY,
    }

    data class DeviceWatchfaceProfile(
        val mode: ManagementMode,
        val brandLabel: String,
        /** Lowercase extensions preferred/accepted for this device; empty means accept any format. */
        val acceptedExtensions: Set<String>,
        val formatHint: String,
        val managementActivity: Class<out Activity>? = null,
    )

    private val NON_WATCHFACE_DEVICE_KINDS = setOf(
        DeviceCoordinator.DeviceKind.SCALE,
        DeviceCoordinator.DeviceKind.PHONE,
        DeviceCoordinator.DeviceKind.RING,
        DeviceCoordinator.DeviceKind.CHEST_STRAP,
        DeviceCoordinator.DeviceKind.SPEAKER,
        DeviceCoordinator.DeviceKind.HEADPHONES,
        DeviceCoordinator.DeviceKind.EARBUDS,
        DeviceCoordinator.DeviceKind.SMART_GLASSES,
        DeviceCoordinator.DeviceKind.THERMOMETER,
        DeviceCoordinator.DeviceKind.PV_EQUIPMENT,
        DeviceCoordinator.DeviceKind.GLUCOSE_METER,
        DeviceCoordinator.DeviceKind.BLOOD_PRESSURE_METER,
        DeviceCoordinator.DeviceKind.BATTERY_MONITOR,
        DeviceCoordinator.DeviceKind.SCOOTER,
        DeviceCoordinator.DeviceKind.CAMERA,
        DeviceCoordinator.DeviceKind.VACUUM,
        DeviceCoordinator.DeviceKind.GAMEPAD,
        DeviceCoordinator.DeviceKind.GYM_EQUIPMENT,
        DeviceCoordinator.DeviceKind.PULSE_OXIMETER,
    )

    private val WEARABLE_DEVICE_KINDS = setOf(
        DeviceCoordinator.DeviceKind.WATCH,
        DeviceCoordinator.DeviceKind.FITNESS_BAND,
    )

    private fun prefs(context: Context) = context.getSharedPreferences("vitabridge_watchfaces", Context.MODE_PRIVATE)
    fun directory(context: Context) = File(context.filesDir, "watchface-library").apply { mkdirs() }
    fun libraryUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.screenshot_provider", file)

    fun extension(name: String): String? =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            .takeIf { WatchfaceFormat.fromExtension(it) != null }

    fun formatOf(name: String): WatchfaceFormat? = WatchfaceFormat.fromExtension(extension(name))

    /**
     * Returns true ONLY for extensions that unambiguously represent a watchface package
     * (never hijacks generic `.bin` / `.zip` / `.prg` firmware or route files opened externally).
     */
    @JvmStatic
    fun isExclusiveWatchfaceExtension(name: String): Boolean =
        formatOf(name)?.isExclusiveWatchface == true

    fun fileName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    /** Deep Honor/Huawei snapshot-based watchface management capability (backwards-compatible). */
    fun supports(device: GBDevice): Boolean =
        device.deviceCoordinator is HuaweiCoordinator &&
            device.deviceCoordinator.supportsWatchfaceManagement(device)

    /** True if the device supports ANY watchface workflow (deep manager, upstream manager, designer, or installer). */
    @JvmStatic
    fun supportsAnyWatchface(device: GBDevice): Boolean = deviceProfile(device) != null

    @JvmStatic
    @JvmOverloads
    fun deviceProfile(device: GBDevice, context: Context? = null): DeviceWatchfaceProfile? {
        val coordinator = runCatching { device.deviceCoordinator }.getOrNull() ?: return null
        val kind = runCatching { coordinator.getDeviceKind(device) }.getOrNull()
        if (kind in NON_WATCHFACE_DEVICE_KINDS) return null
        if (VitaBridgeScalePowerManager.isScaleDevice(device)) return null

        val designer = runCatching { coordinator.getWatchfaceDesignerActivity(device) }.getOrNull()
        val appManager = runCatching { coordinator.getAppsManagementActivity(device) }.getOrNull()
        val supportsWf = runCatching { coordinator.supportsWatchfaceManagement(device) }.getOrDefault(false)
        val supportsApps = runCatching { coordinator.supportsAppsManagement(device) }.getOrDefault(false)
        val supportsFlashing = runCatching { coordinator.supportsFlashing(device) }.getOrDefault(false)
        val isWearable = kind in WEARABLE_DEVICE_KINDS

        return when {
            coordinator is HuaweiCoordinator && supportsWf -> {
                val isHonor = device.type.name.startsWith("HONOR")
                DeviceWatchfaceProfile(
                    mode = ManagementMode.VITABRIDGE_NATIVE,
                    brandLabel = if (isHonor) {
                        context?.getString(R.string.vb_r2_dev_brand_honor) ?: "荣耀"
                    } else {
                        context?.getString(R.string.vb_r2_dev_brand_huawei) ?: "华为"
                    },
                    acceptedExtensions = if (isHonor) setOf("hnt") else setOf("hwt"),
                    formatHint = if (isHonor) {
                        context?.getString(R.string.vb_r2_dev_wf_hint_honor) ?: "荣耀 · .hnt"
                    } else {
                        context?.getString(R.string.vb_r2_dev_wf_hint_huawei) ?: "华为 · .hwt"
                    },
                    managementActivity = appManager,
                )
            }
            coordinator is XiaomiCoordinator -> {
                DeviceWatchfaceProfile(
                    mode = if (supportsWf || (supportsApps && appManager != null)) ManagementMode.UPSTREAM_APP_MANAGER else ManagementMode.INSTALLER_ONLY,
                    brandLabel = context?.getString(R.string.vb_r2_dev_brand_xiaomi_redmi) ?: "小米 / Redmi",
                    acceptedExtensions = setOf("bin", "zip"),
                    formatHint = context?.getString(R.string.vb_r2_dev_wf_hint_xiaomi) ?: "小米 / Redmi · .bin",
                    managementActivity = appManager,
                )
            }
            coordinator is HuamiCoordinator || coordinator is MiBandCoordinator -> {
                DeviceWatchfaceProfile(
                    mode = if (supportsApps && appManager != null) ManagementMode.UPSTREAM_APP_MANAGER else ManagementMode.INSTALLER_ONLY,
                    brandLabel = context?.getString(R.string.vb_r2_dev_brand_amazfit_huami) ?: "Amazfit / 华米",
                    acceptedExtensions = setOf("zpk", "wfz", "bin", "zip"),
                    formatHint = "Amazfit / Zepp OS · .zpk / .wfz / .bin",
                    managementActivity = appManager,
                )
            }
            coordinator is PebbleCoordinator -> {
                DeviceWatchfaceProfile(
                    mode = ManagementMode.UPSTREAM_APP_MANAGER,
                    brandLabel = "Pebble",
                    acceptedExtensions = setOf("pbw"),
                    formatHint = "Pebble · .pbw",
                    managementActivity = appManager,
                )
            }
            coordinator is GarminCoordinator -> {
                DeviceWatchfaceProfile(
                    mode = if (supportsApps && appManager != null) ManagementMode.UPSTREAM_APP_MANAGER else ManagementMode.INSTALLER_ONLY,
                    brandLabel = "Garmin",
                    acceptedExtensions = setOf("prg"),
                    formatHint = "Garmin · .prg",
                    managementActivity = appManager,
                )
            }
            coordinator is QHybridCoordinator -> {
                DeviceWatchfaceProfile(
                    mode = ManagementMode.DESIGNER,
                    brandLabel = "Fossil HR",
                    acceptedExtensions = setOf("wfb", "bin"),
                    formatHint = context?.getString(R.string.vb_r2_dev_wf_hint_fossil) ?: "Fossil HR · .wfb / 表盘设计器",
                    managementActivity = designer ?: appManager,
                )
            }
            supportsWf || supportsApps || appManager != null || designer != null || isWearable || supportsFlashing -> {
                val mode = when {
                    designer != null -> ManagementMode.DESIGNER
                    appManager != null -> ManagementMode.UPSTREAM_APP_MANAGER
                    else -> ManagementMode.INSTALLER_ONLY
                }
                val manufacturer = runCatching { coordinator.manufacturer }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: context?.getString(R.string.vb_r2_dev_brand_generic_wearable)
                    ?: "通用穿戴"
                val hint = when (mode) {
                    ManagementMode.DESIGNER ->
                        context?.getString(R.string.vb_r2_dev_wf_hint_generic_designer) ?: "支持表盘设计器与安装"
                    ManagementMode.UPSTREAM_APP_MANAGER ->
                        context?.getString(R.string.vb_r2_dev_wf_hint_generic_manager) ?: "支持表盘管理与文件安装"
                    ManagementMode.INSTALLER_ONLY, ManagementMode.VITABRIDGE_NATIVE ->
                        context?.getString(R.string.vb_r2_dev_wf_hint_generic_installer) ?: "支持表盘与文件安装"
                }
                DeviceWatchfaceProfile(
                    mode = mode,
                    brandLabel = manufacturer,
                    acceptedExtensions = emptySet(),
                    formatHint = hint,
                    managementActivity = designer ?: appManager,
                )
            }
            else -> null
        }
    }

    @JvmStatic
    @JvmOverloads
    fun compatibility(device: GBDevice, extension: String, screen: String, context: Context? = null): String? {
        val ext = extension.lowercase(Locale.ROOT)
        val profile = deviceProfile(device, context)
            ?: return context?.getString(R.string.vb_r2_dev_wf_compat_unsupported_device) ?: "该设备不支持表盘管理"

        if (profile.mode == ManagementMode.VITABRIDGE_NATIVE) {
            // 品牌拦截来自表盘中心需求，使用配对型号判定，避免设备别名干扰。
            val honor = device.type.name.startsWith("HONOR")
            if (honor != (ext == "hnt")) {
                return if (honor) {
                    context?.getString(R.string.vb_r2_dev_wf_compat_need_hnt) ?: "荣耀设备需要 .hnt 表盘"
                } else {
                    context?.getString(R.string.vb_r2_dev_wf_compat_need_hwt) ?: "华为设备需要 .hwt 表盘"
                }
            }
            val state = HuaweiDeviceStateManager.get(device)
            if (state.height <= 0 || state.width <= 0) {
                return context?.getString(R.string.vb_r2_dev_wf_compat_need_connect_screen) ?: "连接设备后才能确认屏幕规格"
            }
            val resolution = "${state.height}*${state.width}"
            if (!HuaweiWatchfaceManager.Resolution().isValid(screen, resolution)) {
                return context?.getString(R.string.vb_r2_dev_wf_compat_screen_mismatch) ?: "表盘屏幕规格与设备不符"
            }
            return null
        }

        if (profile.acceptedExtensions.isNotEmpty() && ext !in profile.acceptedExtensions) {
            val expected = profile.acceptedExtensions.joinToString(" / ") { ".$it" }
            return context?.getString(R.string.vb_r2_dev_wf_compat_brand_expected, profile.brandLabel, expected)
                ?: "${profile.brandLabel} 设备需要 $expected 表盘"
        }
        return null
    }

    data class Face(val id: String, val name: String, val version: String, val current: Boolean, val factory: Boolean)
    data class Snapshot(val timestamp: Long, val faces: List<Face>)
    data class Note(val name: String = "", val text: String = "")

    @JvmStatic
    fun publish(context: Context, address: String, faces: List<Watchface.InstalledWatchfaceInfo>, names: Map<String, String>) {
        val rows = JSONArray()
        faces.forEach { face ->
            rows.put(JSONObject().put("id", face.fileName).put("name", names[face.fileName].orEmpty())
                .put("version", face.version).put("current", face.isCurrent).put("factory", face.isFactory))
        }
        prefs(context).edit {
            putString("snapshot:$address", JSONObject().put("time", System.currentTimeMillis()).put("faces", rows).toString())
        }
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(context)
            .sendBroadcast(android.content.Intent(ACTION_UPDATED).putExtra("address", address))
    }

    fun snapshot(context: Context, address: String): Snapshot? {
        val data = prefs(context).getString("snapshot:$address", null) ?: return null
        val json = JSONObject(data)
        val rows = json.getJSONArray("faces")
        return Snapshot(json.getLong("time"), List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            Face(row.getString("id"), row.getString("name"), row.getString("version"),
                row.getBoolean("current"), row.getBoolean("factory"))
        })
    }

    fun note(context: Context, address: String, id: String): Note {
        val store = prefs(context)
        return Note(store.getString("name:$address:$id", "").orEmpty(), store.getString("note:$address:$id", "").orEmpty())
    }

    fun saveNote(context: Context, address: String, id: String, note: Note) = prefs(context).edit {
        putString("name:$address:$id", note.name)
        putString("note:$address:$id", note.text)
    }

    fun libraryTitle(context: Context, fileName: String): String? =
        prefs(context).getString("libtitle:$fileName", null)?.takeIf { it.isNotBlank() }

    fun saveLibraryTitle(context: Context, fileName: String, title: String) {
        if (title.isBlank()) return
        prefs(context).edit { putString("libtitle:$fileName", title.trim()) }
    }

    fun removeLibraryMeta(context: Context, fileName: String) {
        prefs(context).edit { remove("libtitle:$fileName") }
    }

    fun cover(context: Context, address: String, id: String): File {
        val directory = File(context.filesDir, "watchface-covers/${Uri.encode(address)}").apply { mkdirs() }
        return File(directory, "${Uri.encode(id)}.jpg")
    }

    @JvmStatic
    fun rememberUpload(context: Context, address: String, id: String, uri: Uri, title: String, bitmap: Bitmap?) {
        val filename = uri.lastPathSegment ?: return
        val allowedExts = WatchfaceFormat.entries.joinToString("|") { it.ext }
        if (!filename.matches(Regex("[a-f0-9]{64}\\.($allowedExts)"))) return
        val file = File(directory(context), filename)
        if (uri != libraryUri(context, file)) return
        val faceId = id.substringBefore('_')
        prefs(context).edit {
            putString("package:$address:$faceId", file.name)
            putString("title:$address:$faceId", title)
        }
        if (bitmap != null) {
            VitaBridgeWatchfacePreviewResolver.persistThumbCache(
                context, defaultCoverKey(address, faceId), VitaBridgeWatchfacePreviewResolver.PreviewResult(bitmap)
            )
        }
    }

    fun defaultCoverKey(address: String, id: String) = "installed-${address.replace(":", "")}-$id"

    fun packageName(context: Context, address: String, id: String) = prefs(context).getString("package:$address:$id", null)
    fun importedTitle(context: Context, address: String, id: String) = prefs(context).getString("title:$address:$id", null)

    @JvmStatic
    fun packageCompatibility(context: Context, device: GBDevice, uri: Uri, honor: Boolean?, screen: String?): String? {
        if (honor == null || screen.isNullOrBlank()) {
            return context.getString(R.string.vb_r2_dev_wf_compat_unrecognized)
        }
        val expected = if (honor) "hnt" else "hwt"
        val extension = extension(fileName(context, uri))
        if (extension != null && extension != expected) {
            return context.getString(R.string.vb_r2_dev_wf_compat_ext_mismatch, extension)
        }
        return compatibility(device, expected, screen, context)
    }
}
