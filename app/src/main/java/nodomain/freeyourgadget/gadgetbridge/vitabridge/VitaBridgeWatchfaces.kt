package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import androidx.core.content.FileProvider
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Watchface
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiWatchfaceManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object VitaBridgeWatchfaces {
    const val ACTION_UPDATED = "vitabridge.watchfaces.UPDATED"
    private fun prefs(context: Context) = context.getSharedPreferences("vitabridge_watchfaces", Context.MODE_PRIVATE)
    fun directory(context: Context) = File(context.filesDir, "watchface-library").apply { mkdirs() }
    fun libraryUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.screenshot_provider", file)
    fun extension(name: String) = name.substringAfterLast('.', "").lowercase().takeIf { it in setOf("hnt", "hwt") }
    fun fileName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()
    fun supports(device: GBDevice) = device.deviceCoordinator is HuaweiCoordinator &&
        device.deviceCoordinator.supportsWatchfaceManagement(device)

    @JvmStatic
    fun compatibility(device: GBDevice, extension: String, screen: String): String? {
        if (!supports(device)) return "该设备不支持表盘管理"
        // 品牌拦截来自表盘中心需求，使用配对型号判定，避免设备别名干扰。
        val honor = device.type.name.startsWith("HONOR")
        if (honor != (extension == "hnt")) return if (honor) "荣耀设备需要 .hnt 表盘" else "华为设备需要 .hwt 表盘"
        val state = HuaweiDeviceStateManager.get(device)
        if (state.height <= 0 || state.width <= 0) return "连接设备后才能确认屏幕规格"
        val resolution = "${state.height}*${state.width}"
        if (!HuaweiWatchfaceManager.Resolution().isValid(screen, resolution)) return "表盘屏幕规格与设备不符"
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

    fun cover(context: Context, address: String, id: String): File {
        val directory = File(context.filesDir, "watchface-covers/${Uri.encode(address)}").apply { mkdirs() }
        return File(directory, "${Uri.encode(id)}.jpg")
    }

    @JvmStatic
    fun rememberUpload(context: Context, address: String, id: String, uri: Uri, title: String, bitmap: Bitmap?) {
        val filename = uri.lastPathSegment ?: return
        if (!filename.matches(Regex("[a-f0-9]{64}\\.(hnt|hwt)"))) return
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
        if (honor == null || screen.isNullOrBlank()) return "表盘包格式无法识别"
        val expected = if (honor) "hnt" else "hwt"
        val extension = extension(fileName(context, uri))
        if (extension != null && extension != expected) return "文件内容与 .$extension 后缀不符"
        return compatibility(device, expected, screen)
    }
}
