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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import nodomain.freeyourgadget.gadgetbridge.devices.huami.zeppos.ZeppOsFwHelper
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.XiaomiFWHelper
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiFwHelper
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipFile

/**
 * Device-agnostic local watchface preview resolver for VitaBridge.
 *
 * Reuses existing Gadgetbridge firmware/watchface helpers across ecosystems:
 * - Huawei / Honor (.hwt, .zip) via [HuaweiFwHelper.getPreviewBitmap]
 * - Xiaomi / Redmi (.bin) via [XiaomiFWHelper.getWatchfacePreview]
 * - Huami / Amazfit Zepp OS (.zpk, .zip) via [ZeppOsFwHelper.getPreview]
 * - Generic ZIP-packaged watchfaces containing preview/icon PNG/JPG/WebP images
 * - Graceful fallback label for formats that do not embed a local preview image
 */
object VitaBridgeWatchfacePreviewResolver {

    const val UNSUPPORTED_PREVIEW_LABEL = "该格式暂不支持本地预览"

    private val WATCHFACE_EXTENSIONS = setOf(
        "hwt", // Huawei / Honor watchface
        "zpk", // Amazfit / Zepp OS package
        "wfb", // Fossil Hybrid HR watchface
        "wfz", // Amazfit legacy watchface
        "bin", // Xiaomi / Redmi / Huami binary watchface
        "prg", // Garmin Connect IQ
        "pbw"  // Pebble watchface
    )

    data class PreviewResult(
        val bitmap: Bitmap?,
        val title: String?,
        val subtitle: String?,
        val isWatchfaceCandidate: Boolean
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(2)

    private val cache = object : LruCache<String, PreviewResult>(64) {}

    @JvmStatic
    fun isWatchfaceCandidate(fileName: String): Boolean {
        val ext = extensionOf(fileName)
        return ext in WATCHFACE_EXTENSIONS
    }

    @JvmStatic
    fun cacheKeyFor(file: File): String =
        "${file.absolutePath}|${file.lastModified()}|${file.length()}"

    @JvmStatic
    fun extensionOf(fileName: String): String {
        val idx = fileName.lastIndexOf('.')
        if (idx < 0 || idx == fileName.length - 1) return ""
        return fileName.substring(idx + 1).lowercase(Locale.ROOT)
    }

    @JvmStatic
    fun getCached(file: File): PreviewResult? = cache.get(cacheKeyFor(file))

    fun interface PreviewCallback {
        fun onResult(result: PreviewResult)
    }

    @JvmStatic
    fun loadAsync(
        context: Context,
        file: File,
        callback: PreviewCallback
    ) {
        val key = cacheKeyFor(file)
        cache.get(key)?.let { cached ->
            callback.onResult(cached)
            return
        }
        val appContext = context.applicationContext
        executor.execute {
            val result = resolveBlocking(appContext, file)
            cache.put(key, result)
            mainHandler.post { callback.onResult(result) }
        }
    }

    @JvmStatic
    fun resolveBlocking(context: Context, file: File): PreviewResult {
        if (!file.exists() || !file.isFile) {
            return PreviewResult(null, null, null, false)
        }
        val ext = extensionOf(file.name)
        if (ext !in WATCHFACE_EXTENSIONS) {
            return PreviewResult(null, null, null, false)
        }

        val uri = Uri.fromFile(file)

        // 1. Huawei / Honor (.hwt)
        if (ext == "hwt") {
            tryHuawei(uri, context)?.let { return it }
            tryGenericZipPreview(file)?.let { return it }
            return PreviewResult(null, null, UNSUPPORTED_PREVIEW_LABEL, true)
        }

        // 2. Zepp OS / Amazfit (.zpk / .wfz)
        if (ext == "zpk" || ext == "wfz") {
            tryZeppOs(uri, context)?.let { return it }
            tryGenericZipPreview(file)?.let { return it }
            return PreviewResult(null, null, UNSUPPORTED_PREVIEW_LABEL, true)
        }

        // 3. Xiaomi / Redmi (.bin)
        if (ext == "bin") {
            tryXiaomi(uri, context)?.let { return it }
            return PreviewResult(null, null, UNSUPPORTED_PREVIEW_LABEL, true)
        }

        // 4. Other ZIP-based formats (.wfb / .pbw)
        if (ext == "wfb" || ext == "pbw") {
            tryGenericZipPreview(file)?.let { return it }
            return PreviewResult(null, null, UNSUPPORTED_PREVIEW_LABEL, true)
        }

        // 5. Known non-previewable formats (e.g. Garmin .prg)
        return PreviewResult(null, null, UNSUPPORTED_PREVIEW_LABEL, true)
    }

    private fun tryHuawei(uri: Uri, context: Context): PreviewResult? = runCatching {
        val helper = HuaweiFwHelper(uri, context)
        val bmp = helper.previewBitmap
        val desc = helper.watchfaceDescription
        if (bmp != null) {
            val title = desc?.title_cn?.takeIf { it.isNotBlank() } ?: desc?.title?.takeIf { it.isNotBlank() }
            val meta = listOfNotNull(
                desc?.screen?.takeIf { it.isNotBlank() },
                desc?.author?.takeIf { it.isNotBlank() }
            ).joinToString(" · ").takeIf { it.isNotBlank() }
            PreviewResult(scaleDown(bmp, 160), title, meta, true)
        } else {
            null
        }
    }.getOrNull()

    private fun tryXiaomi(uri: Uri, context: Context): PreviewResult? = runCatching {
        val helper = XiaomiFWHelper(uri, context)
        if (!helper.isWatchface) return null
        val bmp = helper.watchfacePreview ?: return null
        PreviewResult(scaleDown(bmp, 160), null, "小米/红米表盘", true)
    }.getOrNull()

    private fun tryZeppOs(uri: Uri, context: Context): PreviewResult? = runCatching {
        val helper = ZeppOsFwHelper(uri, context, emptyList(), emptySet())
        val bmp = helper.preview ?: return null
        PreviewResult(scaleDown(bmp, 160), null, "Zepp OS 表盘", true)
    }.getOrNull()

    private fun tryGenericZipPreview(file: File): PreviewResult? = runCatching {
        ZipFile(file).use { zip ->
            val entries = zip.entries().asSequence()
                .filter { !it.isDirectory }
                .filter {
                    val lower = it.name.lowercase(Locale.ROOT)
                    (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp")) &&
                        (lower.contains("preview") || lower.contains("cover") || lower.contains("icon") || lower.contains("thumb"))
                }
                .sortedBy { it.name.length }
                .toList()
            for (entry in entries) {
                zip.getInputStream(entry).use { input ->
                    val bmp = BitmapFactory.decodeStream(input)
                    if (bmp != null) {
                        return@runCatching PreviewResult(scaleDown(bmp, 160), null, "本地表盘预览", true)
                    }
                }
            }
            null
        }
    }.getOrNull()

    private fun scaleDown(src: Bitmap, maxEdgePx: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxEdgePx && h <= maxEdgePx) return src
        val ratio = maxEdgePx.toFloat() / maxOf(w, h).toFloat()
        val dstW = (w * ratio).toInt().coerceAtLeast(1)
        val dstH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, dstW, dstH, true)
    }
}
