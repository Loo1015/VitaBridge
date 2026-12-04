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
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.huami.amazfitbip.AmazfitBipFWHelper
import java.util.zip.ZipEntry
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import nodomain.freeyourgadget.gadgetbridge.devices.huami.zeppos.ZeppOsFwHelper
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.XiaomiFWHelper
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiFwHelper
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiWatchfaceManager
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipFile

/**
 * Universal multi-ecosystem local watchface preview & metadata resolver for VitaBridge.
 *
 * Covers:
 * - Honor / Huawei (.hnt, .hwt): parses description.xml (title, version, author, screen code such as HNHD05)
 *   and extracts both full-bright preview (preview/cover.jpg) and AOD preview (preview/aod.jpg).
 * - Xiaomi / Redmi (.bin): XiaomiFWHelper.getWatchfacePreview()
 * - Huami / Amazfit Zepp OS (.zpk, .wfz): ZeppOsFwHelper.getPreview() + ZIP preview fallback
 * - Fossil Hybrid HR (.wfb), Pebble (.pbw): ZIP embedded preview/icon fallback
 * - Garmin (.prg) and other non-previewable formats: graceful fallback label
 */
object VitaBridgeWatchfacePreviewResolver {

    const val UNSUPPORTED_PREVIEW_LABEL = "No embedded preview; still installable"
    private const val MAX_METADATA_BYTES = 128 * 1024
    private const val PREVIEW_EDGE = 240

    private const val THUMB_CACHE_DIR = "vb_wf_thumbs"

    private val WATCHFACE_EXTENSIONS = setOf(
        "hnt", // Honor watchface package
        "hwt", // Huawei / Honor watchface package
        "zpk", // Amazfit / Zepp OS package
        "zip", // Zepp OS and ZIP-based watchfaces
        "wfb", // Fossil Hybrid HR watchface
        "wfz", // Amazfit legacy watchface
        "bin", // Xiaomi / Redmi / Huami binary watchface
        "prg", // Garmin Connect IQ
        "pbw"  // Pebble watchface
    )

    data class PreviewResult(
        val bitmap: Bitmap?,
        val aodBitmap: Bitmap? = null,
        val title: String? = null,
        val subtitle: String? = null,
        val version: String? = null,
        val screenSpec: String? = null,
        val isWatchfaceCandidate: Boolean = false
    )

    data class HwtXmlMeta(
        val title: String?,
        val version: String?,
        val author: String?,
        val screen: String?
    )

    data class CachedInstalledThumb(
        val bitmap: Bitmap?,
        val aodBitmap: Bitmap?,
        val title: String?
    )

    fun interface PreviewCallback {
        fun onResult(result: PreviewResult)
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val executor = Executors.newFixedThreadPool(2)
    private val cache by lazy { LruCache<String, PreviewResult>(64) }

    @JvmStatic
    fun isWatchfaceCandidate(fileName: String): Boolean = extensionOf(fileName) in WATCHFACE_EXTENSIONS

    @JvmStatic
    fun cacheKeyFor(file: File): String = "${file.absolutePath}|${file.lastModified()}|${file.length()}"

    @JvmStatic
    fun extensionOf(fileName: String): String {
        val idx = fileName.lastIndexOf('.')
        if (idx < 0 || idx == fileName.length - 1) return ""
        return fileName.substring(idx + 1).lowercase(Locale.ROOT)
    }

    @JvmStatic
    fun getCached(file: File): PreviewResult? = cache.get(cacheKeyFor(file))

    @JvmStatic
    fun loadAsync(context: Context, file: File, callback: PreviewCallback) {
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
    fun normalizeThumbKey(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9\\u4e00-\\u9fa5_-]+"), "_").take(80)

    @JvmStatic
    fun persistThumbCache(context: Context, rawKey: String, result: PreviewResult) {
        val bmp = result.bitmap ?: return
        val norm = normalizeThumbKey(rawKey)
        if (norm.isBlank()) return
        runCatching {
            val dir = File(File(context.applicationContext.filesDir, THUMB_CACHE_DIR), norm).apply { mkdirs() }
            FileOutputStream(File(dir, "cover.jpg")).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            result.aodBitmap?.let { aod ->
                FileOutputStream(File(dir, "aod.jpg")).use { out ->
                    aod.compress(Bitmap.CompressFormat.JPEG, 85, out)
                }
            }
            result.title?.takeIf { it.isNotBlank() }?.let { t ->
                File(dir, "title.txt").writeText(t, StandardCharsets.UTF_8)
            }
        }
    }

    @JvmStatic
    fun lookupInstalledThumb(context: Context, vararg candidateKeys: String?): CachedInstalledThumb? {
        val root = File(context.applicationContext.filesDir, THUMB_CACHE_DIR)
        if (!root.exists()) return null
        for (raw in candidateKeys) {
            if (raw.isNullOrBlank()) continue
            val norm = normalizeThumbKey(raw)
            if (norm.isBlank()) continue
            val dir = File(root, norm)
            val coverFile = File(dir, "cover.jpg")
            if (coverFile.exists()) {
                val bmp = runCatching { BitmapFactory.decodeFile(coverFile.absolutePath) }.getOrNull()
                val aodFile = File(dir, "aod.jpg")
                val aod = if (aodFile.exists()) runCatching { BitmapFactory.decodeFile(aodFile.absolutePath) }.getOrNull() else null
                val titleFile = File(dir, "title.txt")
                val title = if (titleFile.exists()) runCatching { titleFile.readText(StandardCharsets.UTF_8).trim() }.getOrNull() else null
                if (bmp != null || !title.isNullOrBlank()) {
                    return CachedInstalledThumb(bmp, aod, title)
                }
            }
        }
        return null
    }

    @JvmStatic
    fun resolveBlocking(context: Context, file: File): PreviewResult {
        if (!file.exists() || !file.isFile) {
            return PreviewResult(null, isWatchfaceCandidate = false)
        }
        val ext = extensionOf(file.name)
        if (ext !in WATCHFACE_EXTENSIONS) {
            return PreviewResult(null, isWatchfaceCandidate = false)
        }

        val uri = Uri.fromFile(file)

        val unsupportedLabel = context.getString(R.string.vb_r2_dev_wf_preview_unsupported)

        // 1. Honor / Huawei (.hnt / .hwt): zero-reverse-engineering ZIP extraction of description.xml + cover.jpg + aod.jpg
        if (ext == "hnt" || ext == "hwt") {
            tryHonorHuaweiZip(context, file)?.let { return it }
            tryHuaweiHelper(uri, context)?.let { return it }
            tryGenericZipPreview(context, file)?.let { return it }
            return PreviewResult(null, subtitle = unsupportedLabel, isWatchfaceCandidate = true)
        }

        // 2. Zepp OS / Amazfit (.zpk / .wfz)
        if (ext == "zpk" || ext == "zip" || ext == "wfz") {
            tryZeppOs(uri, context)?.let { return it }
            tryGenericZipPreview(context, file)?.let { return it }
            return PreviewResult(null, subtitle = unsupportedLabel, isWatchfaceCandidate = true)
        }

        // 3. Xiaomi / Redmi (.bin)
        if (ext == "bin") {
            tryXiaomi(uri, context)?.let { return it }
            tryLegacyHuami(uri, context)?.let { return it }
            tryGenericZipPreview(context, file)?.let { return it }
            return PreviewResult(null, subtitle = unsupportedLabel, isWatchfaceCandidate = true)
        }

        // 4. Other ZIP-based formats (.wfb / .pbw)
        if (ext == "wfb" || ext == "pbw") {
            tryGenericZipPreview(context, file)?.let { return it }
            return PreviewResult(null, subtitle = unsupportedLabel, isWatchfaceCandidate = true)
        }

        // 5. Known non-previewable formats (e.g. Garmin .prg)
        return PreviewResult(null, subtitle = unsupportedLabel, isWatchfaceCandidate = true)
    }

    /**
     * Pure-JVM XML metadata extractor for Honor/Huawei description.xml (unit-testable without Android runtime).
     */
    @JvmStatic
    fun parseDescriptionXml(xmlRaw: String): HwtXmlMeta {
        val cleaned = xmlRaw.removePrefix("\uFEFF")
        fun tag(name: String): String? {
            val regex = Regex("<$name>\\s*([^<]*?)\\s*</$name>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            return regex.find(cleaned)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        }
        val title = tag("title-cn") ?: tag("title_cn") ?: tag("title")
        return HwtXmlMeta(
            title = title,
            version = tag("version"),
            author = tag("author") ?: tag("designer"),
            screen = tag("screen")
        )
    }

    private fun tryHonorHuaweiZip(context: Context, file: File): PreviewResult? = runCatching {
        ZipFile(file).use { zip ->
            val xmlEntry = zip.getEntry("description.xml") ?: zip.entries().asSequence().firstOrNull {
                !it.isDirectory && it.name.substringAfterLast('/').equals("description.xml", ignoreCase = true)
            }
            val meta = xmlEntry?.let { entry ->
                zip.getInputStream(entry).use { input ->
                    val bytes = ByteArray(MAX_METADATA_BYTES + 1)
                    var read = 0
                    while (read < bytes.size) {
                        val count = input.read(bytes, read, bytes.size - read)
                        if (count <= 0) break
                        read += count
                    }
                    if (read <= MAX_METADATA_BYTES) parseDescriptionXml(String(bytes, 0, read, StandardCharsets.UTF_8))
                    else null
                }
            }

            fun decodeEntry(candidates: List<String>): Bitmap? {
                for (name in candidates) {
                    val entry = zip.getEntry(name) ?: zip.entries().asSequence()
                        .firstOrNull { !it.isDirectory && (it.name.equals(name, ignoreCase = true) ||
                            it.name.endsWith("/$name", ignoreCase = true)) }
                    if (entry != null) {
                        decodeZipBitmap(zip, entry)?.let { return it }
                    }
                }
                return null
            }

            val images = zip.entries().asSequence()
                .filter { !it.isDirectory && extensionOf(it.name) in setOf("jpg", "jpeg", "png", "webp") }
                .sortedByDescending { it.size }
                .toList()
            val cover = decodeEntry(
                listOf("preview/cover.jpg", "preview/cover.png", "preview/preview.png", "preview/icon_small.jpg", "preview/icon_small.png")
            ) ?: run {
                val fallbackEntry = zip.entries().asSequence()
                    .filter { !it.isDirectory }
                    .firstOrNull {
                        val lower = it.name.lowercase(Locale.ROOT)
                        (lower.startsWith("preview/") || lower.contains("/preview/")) &&
                            !lower.contains("aod") &&
                            (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp"))
                    }
                fallbackEntry?.let { decodeZipBitmap(zip, it) }
                    ?: images.asSequence()
                        .filterNot { it.name.contains("aod", ignoreCase = true) }
                        .firstNotNullOfOrNull { decodeZipBitmap(zip, it) }
            }

            val aod = decodeEntry(listOf("preview/aod.jpg", "preview/aod.png", "preview/preview_aod.png", "preview/aod_cover.jpg"))
                ?: images.asSequence().filter { it.name.contains("aod", ignoreCase = true) }
                    .firstNotNullOfOrNull { decodeZipBitmap(zip, it) }

            if (cover == null && aod == null && meta == null) return@runCatching null

            val resolvedScreen = meta?.screen?.let { raw ->
                runCatching {
                    val mapped = HuaweiWatchfaceManager.Resolution().screenByThemeVersion(raw)
                    if (!mapped.isNullOrBlank() && mapped != raw) "$raw ($mapped)" else raw
                }.getOrDefault(raw)
            }
            val subParts = listOfNotNull(
                resolvedScreen,
                meta?.version?.let { "v$it" },
                meta?.author,
                if (aod != null) context.getString(R.string.vb_r2_dev_wf_preview_has_aod) else null
            )
            PreviewResult(
                bitmap = cover,
                aodBitmap = aod,
                title = meta?.title,
                subtitle = subParts.joinToString(" · ").takeIf { it.isNotBlank() },
                version = meta?.version,
                screenSpec = meta?.screen,
                isWatchfaceCandidate = true
            )
        }
    }.getOrNull()

    private fun tryHuaweiHelper(uri: Uri, context: Context): PreviewResult? = runCatching {
        val helper = HuaweiFwHelper(uri, context)
        val bmp = helper.previewBitmap ?: return null
        val desc = helper.watchfaceDescription
        val title = desc?.title_cn?.takeIf { it.isNotBlank() } ?: desc?.title?.takeIf { it.isNotBlank() }
        val meta = listOfNotNull(
            desc?.screen?.takeIf { it.isNotBlank() },
            desc?.author?.takeIf { it.isNotBlank() }
        ).joinToString(" · ").takeIf { it.isNotBlank() }
        PreviewResult(scaleDown(bmp, 240), null, title, meta, desc?.version, desc?.screen, true)
    }.getOrNull()

    private fun tryXiaomi(uri: Uri, context: Context): PreviewResult? = runCatching {
        val helper = XiaomiFWHelper(uri, context)
        if (!helper.isWatchface) return null
        val bmp = helper.watchfacePreview ?: return null
        PreviewResult(scaleDown(bmp, 240), null, null, context.getString(R.string.vb_r2_dev_wf_preview_xiaomi), null, null, true)
    }.getOrNull()

    private fun tryLegacyHuami(uri: Uri, context: Context): PreviewResult? = runCatching {
        val helper = AmazfitBipFWHelper(uri, context)
        if (!helper.firmwareType.isWatchface) return null
        val preview = helper.preview ?: return null
        PreviewResult(scaleDown(preview, PREVIEW_EDGE), subtitle = context.getString(R.string.vb_r2_dev_wf_preview_amazfit), isWatchfaceCandidate = true)
    }.getOrNull()

    private fun tryZeppOs(uri: Uri, context: Context): PreviewResult? = runCatching {
        val helper = ZeppOsFwHelper(uri, context, emptyList(), emptySet())
        val bmp = helper.preview ?: return null
        PreviewResult(scaleDown(bmp, 240), null, null, context.getString(R.string.vb_r2_dev_wf_preview_zeppos), null, null, true)
    }.getOrNull()

    private fun tryGenericZipPreview(context: Context, file: File): PreviewResult? = runCatching {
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
                val bmp = decodeZipBitmap(zip, entry)
                if (bmp != null) return@runCatching PreviewResult(bmp, subtitle = context.getString(R.string.vb_r2_dev_wf_preview_local), isWatchfaceCandidate = true)
            }
            null
        }
    }.getOrNull()

    private fun decodeZipBitmap(zip: ZipFile, entry: ZipEntry): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        val edge = maxOf(options.outWidth, options.outHeight)
        while (edge / options.inSampleSize > PREVIEW_EDGE * 2) options.inSampleSize *= 2
        return zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
            ?.let { scaleDown(it, PREVIEW_EDGE) }
    }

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
