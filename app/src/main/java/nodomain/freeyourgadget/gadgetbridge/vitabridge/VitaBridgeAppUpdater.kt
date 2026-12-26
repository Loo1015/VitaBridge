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
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.slf4j.LoggerFactory
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure GitHub Releases updater for the VitaBridge flavor.
 *
 * Checks `Loo1015/VitaBridge` releases with ETag caching, compares SemVer (including
 * pre-release identifiers such as `-beta.2`), downloads the signed APK with bounded
 * HTTPS host allowlisting, verifies `.sha256` when attached, and hands off to the
 * system package installer via a flavor-scoped [FileProvider].
 */
object VitaBridgeAppUpdater {

    private val LOG = LoggerFactory.getLogger(VitaBridgeAppUpdater::class.java)

    const val MIRROR_RELEASES_API_URL = "https://api.vitabridge.org/v1/app/releases"
    const val MIRROR_DOWNLOAD_API_URL = "https://api.vitabridge.org/v1/app/download"
    const val RELEASES_API_URL = "https://api.github.com/repos/Loo1015/VitaBridge/releases?per_page=10"
    const val RELEASES_ATOM_URL = "https://github.com/Loo1015/VitaBridge/releases.atom"
    const val RELEASES_WEB_URL = "https://github.com/Loo1015/VitaBridge/releases"
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private const val MAX_REDIRECT_HOPS = 5
    private const val UPDATES_CACHE_DIR = "updates"
    private const val VERIFIED_SIDECAR_SUFFIX = ".verified"

    internal data class VerifiedSidecar(
        val tagName: String,
        val sizeBytes: Long,
        val sha256: String,
    )

    internal fun apkFileName(release: UpdateRelease): String =
        (release.apkName ?: "VitaBridge-${release.tagName}.apk")
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }

    internal fun updatesCacheDir(context: Context): File = File(context.cacheDir, UPDATES_CACHE_DIR)

    internal fun cachedApkFile(context: Context, release: UpdateRelease): File =
        File(updatesCacheDir(context), apkFileName(release))

    internal fun verifiedSidecarFile(apkFile: File): File =
        File(apkFile.parentFile, "${apkFile.name}$VERIFIED_SIDECAR_SUFFIX")

    internal fun writeVerifiedSidecar(apkFile: File, tagName: String, sha256: String) {
        val sidecar = verifiedSidecarFile(apkFile)
        val content = "$tagName:${apkFile.length()}:${sha256.lowercase(Locale.US)}"
        runCatching { sidecar.writeText(content, Charsets.UTF_8) }
    }

    internal fun parseVerifiedSidecar(file: File): VerifiedSidecar? {
        if (!file.isFile) return null
        val text = runCatching { file.readText(Charsets.UTF_8).trim() }.getOrNull() ?: return null
        val parts = text.split(':')
        if (parts.size != 3) return null
        val tag = parts[0].trim().takeIf { it.isNotEmpty() } ?: return null
        val size = parts[1].trim().toLongOrNull()?.takeIf { it > 0L } ?: return null
        val sha = parseExpectedSha256(parts[2].trim()) ?: return null
        return VerifiedSidecar(tag, size, sha)
    }

    /**
     * Fast local check (no network): returns the cached APK iff it exists, passes ZIP magic,
     * matches the release size (when known), and has a matching `.verified` sidecar.
     */
    fun findReusableCachedApk(context: Context, release: UpdateRelease): File? {
        val apkFile = cachedApkFile(context, release)
        if (!apkFile.isFile || !hasZipMagic(apkFile)) return null
        if (release.apkSizeBytes > 0L && apkFile.length() != release.apkSizeBytes) return null
        val sidecar = parseVerifiedSidecar(verifiedSidecarFile(apkFile)) ?: return null
        if (sidecar.tagName != release.tagName || sidecar.sizeBytes != apkFile.length()) return null
        return apkFile
    }

    internal fun isCachedApkVerified(
        apkFile: File,
        release: UpdateRelease,
        remoteExpectedSha256: String?,
    ): Boolean {
        if (!apkFile.isFile || !hasZipMagic(apkFile)) return false
        if (release.apkSizeBytes > 0L && apkFile.length() != release.apkSizeBytes) return false
        val actualSha = computeSha256(apkFile)
        if (remoteExpectedSha256 != null) {
            return actualSha.equals(remoteExpectedSha256, ignoreCase = true)
        }
        val sidecar = parseVerifiedSidecar(verifiedSidecarFile(apkFile)) ?: return false
        return sidecar.tagName == release.tagName &&
            sidecar.sizeBytes == apkFile.length() &&
            actualSha.equals(sidecar.sha256, ignoreCase = true)
    }

    private fun pruneStaleCacheFiles(cacheDir: File, keep: Set<File> = emptySet()) {
        val keepPaths = keep.map { it.canonicalPath }.toSet()
        cacheDir.listFiles()?.forEach { file ->
            if (runCatching { file.canonicalPath }.getOrNull() !in keepPaths) {
                runCatching { file.delete() }
            }
        }
    }

    data class AppVersion(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val prerelease: List<String> = emptyList(),
    ) : Comparable<AppVersion> {

        val isPrerelease: Boolean get() = prerelease.isNotEmpty()

        override fun compareTo(other: AppVersion): Int {
            if (major != other.major) return major.compareTo(other.major)
            if (minor != other.minor) return minor.compareTo(other.minor)
            if (patch != other.patch) return patch.compareTo(other.patch)
            if (prerelease.isEmpty() && other.prerelease.isEmpty()) return 0
            if (prerelease.isEmpty()) return 1
            if (other.prerelease.isEmpty()) return -1
            val len = maxOf(prerelease.size, other.prerelease.size)
            for (i in 0 until len) {
                if (i >= prerelease.size) return -1
                if (i >= other.prerelease.size) return 1
                val a = prerelease[i]
                val b = other.prerelease[i]
                if (a == b) continue
                val aNum = a.toLongOrNull()
                val bNum = b.toLongOrNull()
                return when {
                    aNum != null && bNum != null -> aNum.compareTo(bNum)
                    aNum != null -> -1
                    bNum != null -> 1
                    else -> a.compareTo(b, ignoreCase = true)
                }
            }
            return 0
        }

        companion object {
            private val PATTERN = Regex("""^[vV]?(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?(?:\+.*)?$""")

            fun parse(raw: String?): AppVersion? {
                val cleaned = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                val match = PATTERN.matchEntire(cleaned) ?: return null
                val major = match.groupValues[1].toIntOrNull() ?: return null
                val minor = match.groupValues[2].toIntOrNull() ?: return null
                val patch = match.groupValues[3].toIntOrNull() ?: 0
                val pre = match.groupValues[4]
                    .takeIf { it.isNotEmpty() }
                    ?.split('.')
                    ?.filter { it.isNotEmpty() }
                    ?: emptyList()
                return AppVersion(major, minor, patch, pre)
            }
        }
    }

    data class UpdateRelease(
        val tagName: String,
        val version: AppVersion,
        val title: String,
        val notes: String,
        val htmlUrl: String,
        val apkUrl: String?,
        val apkName: String?,
        val apkSizeBytes: Long,
        val sha256Url: String?,
        val isPrerelease: Boolean,
        val publishedAt: String?,
    )

    sealed class CheckResult {
        data class UpdateAvailable(val release: UpdateRelease) : CheckResult()
        data object UpToDate : CheckResult()
        data object Skipped : CheckResult()
        data class NetworkError(val message: String) : CheckResult()
    }

    enum class InstallLaunchResult {
        LAUNCHED,
        NEEDS_UNKNOWN_SOURCES_PERMISSION,
        FAILED,
    }

    class ChecksumMismatchException(message: String) : IOException(message)

    fun defaultIncludePrerelease(currentVersionName: String = BuildConfig.VERSION_NAME): Boolean =
        AppVersion.parse(currentVersionName)?.isPrerelease == true

    fun shouldRunAutoCheck(
        autoEnabled: Boolean,
        lastCheckMs: Long,
        nowMs: Long,
        intervalMs: Long = AUTO_CHECK_INTERVAL_MS,
    ): Boolean {
        if (!autoEnabled) return false
        if (lastCheckMs <= 0L) return true
        if (nowMs < lastCheckMs) return true
        return nowMs - lastCheckMs >= intervalMs
    }

    fun hasCachedNewerUpdate(
        context: Context,
        currentVersionName: String = BuildConfig.VERSION_NAME,
    ): String? {
        if (!BuildConfig.INTERNET_ACCESS) return null
        return hasCachedNewerUpdate(VitaBridgePrefs(context), currentVersionName)
    }

    internal fun hasCachedNewerUpdate(
        prefs: VitaBridgePrefs,
        currentVersionName: String = BuildConfig.VERSION_NAME,
    ): String? {
        val cachedTag = prefs.availableUpdateTag ?: return null
        val current = AppVersion.parse(currentVersionName) ?: return null
        val remote = AppVersion.parse(cachedTag) ?: return null
        if (remote.isPrerelease && !prefs.includePrereleaseUpdates(defaultIncludePrerelease(currentVersionName))) {
            return null
        }
        return if (remote > current) cachedTag else null
    }

    fun isTrustedUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return host == "github.com" ||
            host == "api.github.com" ||
            host == "objects.githubusercontent.com" ||
            host == "release-assets.githubusercontent.com" ||
            host == "api.vitabridge.org" ||
            host == "dl.vitabridge.org" ||
            host.endsWith(".githubusercontent.com")
    }

    /** Builds the official download-tracking URL with app/channel attribution for this update. */
    fun trackedApkUrl(
        release: UpdateRelease,
        currentVersionName: String = BuildConfig.VERSION_NAME,
    ): String? {
        val apkName = release.apkName ?: return null
        if (!isTrustedUrl(release.apkUrl)) return null
        if (!apkName.equals("VitaBridge-${release.tagName}-release.apk", ignoreCase = true)) return null
        val safeFrom = currentVersionName.takeIf { Regex("^[0-9A-Za-z._-]{1,32}$").matches(it) }
        val query = if (safeFrom != null) {
            "channel=app&from=${java.net.URLEncoder.encode(safeFrom, "UTF-8")}"
        } else {
            "channel=app"
        }
        return "$MIRROR_DOWNLOAD_API_URL/${release.tagName}/$apkName?$query"
    }

    fun parseExpectedSha256(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val token = Regex("""\b([0-9a-fA-F]{64})\b""").find(raw)?.groupValues?.get(1) ?: return null
        return token.lowercase(Locale.US)
    }

    fun parseLatestUpdate(
        releasesJson: String,
        currentVersionName: String,
        includePrerelease: Boolean,
        preferChineseNotes: Boolean = false,
    ): UpdateRelease? {
        val current = AppVersion.parse(currentVersionName) ?: return null
        val arr = runCatching { JSONArray(releasesJson) }.getOrNull() ?: return null
        var best: UpdateRelease? = null
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false)) continue
            val tagName = obj.optString("tag_name", "").trim()
            val version = AppVersion.parse(tagName) ?: continue
            val prerelease = obj.optBoolean("prerelease", false) || version.isPrerelease
            if (prerelease && !includePrerelease) continue
            if (version <= current) continue
            if (best != null && version <= best.version) continue

            val htmlUrl = obj.optString("html_url", "").trim().takeIf { isTrustedUrl(it) } ?: RELEASES_WEB_URL
            val assets = obj.optJSONArray("assets")
            var apkUrl: String? = null
            var apkName: String? = null
            var apkSize = 0L
            val shaCandidates = mutableListOf<Pair<String, String>>()

            if (assets != null) {
                for (j in 0 until assets.length()) {
                    val asset = assets.optJSONObject(j) ?: continue
                    val name = asset.optString("name", "").trim()
                    val url = asset.optString("browser_download_url", "").trim()
                    if (name.isEmpty() || !isTrustedUrl(url)) continue
                    val lower = name.lowercase(Locale.US)
                    if (lower.endsWith(".apk")) {
                        val isPreferred = lower.contains("release")
                        if (apkUrl == null || (isPreferred && apkName?.lowercase(Locale.US)?.contains("release") != true)) {
                            apkUrl = url
                            apkName = name
                            apkSize = asset.optLong("size", 0L).coerceAtLeast(0L)
                        }
                    } else if (lower.endsWith(".sha256")) {
                        shaCandidates += name to url
                    }
                }
            }
            val matchedShaUrl = apkName?.let { targetApk ->
                shaCandidates.firstOrNull { it.first.equals("$targetApk.sha256", ignoreCase = true) }?.second
            } ?: shaCandidates.firstOrNull()?.second

            val title = obj.optString("name", "").trim().ifEmpty { tagName }
            val body = extractConciseNotes(obj.optString("body", ""), preferChineseNotes)
            best = UpdateRelease(
                tagName = tagName,
                version = version,
                title = title,
                notes = body,
                htmlUrl = htmlUrl,
                apkUrl = apkUrl,
                apkName = apkName,
                apkSizeBytes = apkSize,
                sha256Url = matchedShaUrl,
                isPrerelease = prerelease,
                publishedAt = obj.optString("published_at", "").trim().takeIf { it.isNotEmpty() },
            )
        }
        return best
    }

    /**
     * Parses GitHub's rate-limit-free `releases.atom` feed as a resilient fallback when
     * `api.github.com` returns 403/429 on shared IPs.
     */
    fun parseLatestUpdateFromAtom(
        atomXml: String,
        currentVersionName: String,
        includePrerelease: Boolean,
        preferChineseNotes: Boolean = false,
    ): UpdateRelease? {
        val current = AppVersion.parse(currentVersionName) ?: return null
        val doc = runCatching {
            val dbf = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            dbf.newDocumentBuilder().parse(atomXml.byteInputStream(Charsets.UTF_8))
        }.getOrNull() ?: return null

        val entries = doc.getElementsByTagName("entry")
        var best: UpdateRelease? = null
        for (i in 0 until entries.length) {
            val entry = entries.item(i) as? org.w3c.dom.Element ?: continue
            var href = ""
            val links = entry.getElementsByTagName("link")
            if (links.length > 0) {
                href = (links.item(0) as? org.w3c.dom.Element)?.getAttribute("href")?.trim().orEmpty()
            }
            val idText = entry.getElementsByTagName("id").item(0)?.textContent?.trim().orEmpty()
            val tagName = when {
                href.contains("/releases/tag/") -> href.substringAfterLast("/releases/tag/").trim()
                idText.contains('/') -> idText.substringAfterLast('/').trim()
                else -> ""
            }
            if (tagName.isEmpty()) continue
            val version = AppVersion.parse(tagName) ?: continue
            val prerelease = version.isPrerelease
            if (prerelease && !includePrerelease) continue
            if (version <= current) continue
            if (best != null && version <= best.version) continue

            val title = entry.getElementsByTagName("title").item(0)?.textContent?.trim().orEmpty().ifEmpty { tagName }
            val updated = entry.getElementsByTagName("updated").item(0)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
            val rawContent = entry.getElementsByTagName("content").item(0)?.textContent.orEmpty()
            val plainContent = rawContent
                .replace(Regex("""<[^>]+>"""), "\n")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ")
            val notes = extractConciseNotes(plainContent, preferChineseNotes)
            val htmlUrl = href.takeIf { isTrustedUrl(it) }
                ?: "https://github.com/Loo1015/VitaBridge/releases/tag/$tagName"
            val apkName = "VitaBridge-$tagName-release.apk"
            val dlBase = "https://github.com/Loo1015/VitaBridge/releases/download/$tagName"
            val apkUrl = "$dlBase/$apkName".takeIf { isTrustedUrl(it) }
            val shaUrl = "$dlBase/$apkName.sha256".takeIf { isTrustedUrl(it) }
            best = UpdateRelease(
                tagName = tagName,
                version = version,
                title = title,
                notes = notes,
                htmlUrl = htmlUrl,
                apkUrl = apkUrl,
                apkName = apkName,
                apkSizeBytes = 0L,
                sha256Url = shaUrl,
                isPrerelease = prerelease,
                publishedAt = updated,
            )
        }
        return best
    }

    internal fun extractConciseNotes(body: String, preferChinese: Boolean): String {
        val normalized = body.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return ""
        val zhMarker = Regex("""(?m)^##\s*简体中文\s*$""").find(normalized)
        val section = if (zhMarker != null) {
            if (preferChinese) {
                normalized.substring(zhMarker.range.last + 1).trim()
            } else {
                normalized.substring(0, zhMarker.range.first).trim()
            }
        } else {
            normalized
        }
        val lines = section.lines()
            .filterNot { line ->
                val t = line.trim()
                t.startsWith("---") ||
                    t.startsWith("|") ||
                    t.startsWith("SHA-256", ignoreCase = true) ||
                    t.startsWith("APK SHA-256", ignoreCase = true)
            }
            .joinToString("\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        return if (lines.length > 1400) lines.take(1400).trimEnd() + "\n…" else lines
    }

    suspend fun checkForUpdateSuspend(
        context: Context,
        force: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        currentVersionName: String = BuildConfig.VERSION_NAME,
    ): CheckResult {
        val activeCall = AtomicReference<Call?>(null)
        val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                activeCall.get()?.cancel()
            }
        }
        return try {
            withContext(Dispatchers.IO) {
                checkForUpdate(
                    context = context,
                    force = force,
                    nowMs = nowMs,
                    currentVersionName = currentVersionName,
                    activeCallCallback = { activeCall.set(it) },
                )
            }
        } finally {
            completionHandle?.dispose()
            activeCall.set(null)
        }
    }

    fun checkForUpdate(
        context: Context,
        force: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        currentVersionName: String = BuildConfig.VERSION_NAME,
        activeCallCallback: ((Call?) -> Unit)? = null,
    ): CheckResult {
        if (!BuildConfig.INTERNET_ACCESS) return CheckResult.Skipped
        val prefs = VitaBridgePrefs(context)
        if (!force && !shouldRunAutoCheck(
                autoEnabled = prefs.autoCheckUpdatesEnabled,
                lastCheckMs = prefs.lastUpdateCheckMs,
                nowMs = nowMs,
            )
        ) {
            return CheckResult.Skipped
        }
        val includePrerelease = prefs.includePrereleaseUpdates(defaultIncludePrerelease(currentVersionName))
        val preferZh = isChineseLocale(context)
        val cachedJson = prefs.cachedUpdateReleasesJson
        val etag = prefs.updateCheckEtag
        val client = apiClient()

        // Tier 1: cached mirror on api.vitabridge.org (fast in China without VPN, immune to shared-IP 403).
        // Tier 2: direct GitHub Releases JSON API.
        // Tier 3: rate-limit-free GitHub releases.atom feed.
        val errors = mutableListOf<String>()
        var resolvedUpdate: UpdateRelease? = null
        var succeeded = false

        for ((sourceIdx, url) in listOf(MIRROR_RELEASES_API_URL, RELEASES_API_URL).withIndex()) {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json, application/json")
                .header("User-Agent", "VitaBridge/$currentVersionName")
            if (sourceIdx == 0 && !etag.isNullOrBlank() && !cachedJson.isNullOrBlank()) {
                reqBuilder.header("If-None-Match", etag)
            }
            val jsonText = try {
                val call = client.newCall(reqBuilder.build())
                activeCallCallback?.invoke(call)
                try {
                    call.execute().use { resp ->
                        when (resp.code) {
                            304 -> cachedJson
                            in 200..299 -> {
                                val body = resp.body.string()
                                if (body.isNotBlank()) {
                                    prefs.cachedUpdateReleasesJson = body
                                    if (sourceIdx == 0) {
                                        prefs.updateCheckEtag = resp.header("ETag")?.takeIf { it.isNotBlank() }
                                    } else {
                                        prefs.updateCheckEtag = null
                                    }
                                    body
                                } else {
                                    errors += "Empty response ($url)"
                                    null
                                }
                            }
                            else -> {
                                LOG.warn("Update check tier {} returned HTTP {}", sourceIdx + 1, resp.code)
                                errors += "HTTP ${resp.code}"
                                null
                            }
                        }
                    }
                } finally {
                    activeCallCallback?.invoke(null)
                }
            } catch (e: Exception) {
                LOG.warn("Update check tier {} failed: {}", sourceIdx + 1, e.javaClass.simpleName)
                errors += (e.message ?: e.javaClass.simpleName)
                null
            }
            if (jsonText != null) {
                resolvedUpdate = parseLatestUpdate(
                    releasesJson = jsonText,
                    currentVersionName = currentVersionName,
                    includePrerelease = includePrerelease,
                    preferChineseNotes = preferZh,
                )
                succeeded = true
                break
            }
        }

        if (!succeeded) {
            val atomReq = Request.Builder()
                .url(RELEASES_ATOM_URL)
                .header("Accept", "application/atom+xml, application/xml")
                .header("User-Agent", "VitaBridge/$currentVersionName")
                .build()
            val atomXml = try {
                val call = client.newCall(atomReq)
                activeCallCallback?.invoke(call)
                try {
                    call.execute().use { resp ->
                        if (resp.code in 200..299) {
                            resp.body.string().takeIf { it.isNotBlank() }
                        } else {
                            errors += "Atom HTTP ${resp.code}"
                            null
                        }
                    }
                } finally {
                    activeCallCallback?.invoke(null)
                }
            } catch (e: Exception) {
                LOG.warn("Update check tier 3 (atom) failed: {}", e.javaClass.simpleName)
                errors += (e.message ?: e.javaClass.simpleName)
                null
            }
            if (atomXml != null) {
                resolvedUpdate = parseLatestUpdateFromAtom(
                    atomXml = atomXml,
                    currentVersionName = currentVersionName,
                    includePrerelease = includePrerelease,
                    preferChineseNotes = preferZh,
                )
                succeeded = true
            }
        }

        if (!succeeded) {
            return CheckResult.NetworkError(errors.lastOrNull() ?: "Network error")
        }

        prefs.lastUpdateCheckMs = nowMs
        if (prefs.includePrereleaseUpdates(defaultIncludePrerelease(currentVersionName)) == includePrerelease) {
            prefs.availableUpdateTag = resolvedUpdate?.tagName
        }
        return if (resolvedUpdate != null) CheckResult.UpdateAvailable(resolvedUpdate) else CheckResult.UpToDate
    }

    suspend fun downloadAndVerifyApk(
        context: Context,
        release: UpdateRelease,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
        onVerifying: () -> Unit,
    ): File {
        val trackedUrl = trackedApkUrl(release)
        val fallbackUrl = release.apkUrl?.takeIf { isTrustedUrl(it) }
        val candidates = listOfNotNull(trackedUrl, fallbackUrl).distinct()
        if (candidates.isEmpty()) throw IOException("No trusted APK download URL")
        val cacheDir = updatesCacheDir(context).apply { mkdirs() }
        val safeName = apkFileName(release)
        val partFile = File(cacheDir, "$safeName.part")
        val targetFile = File(cacheDir, safeName)
        val sidecarFile = verifiedSidecarFile(targetFile)
        val shaUrl = release.sha256Url?.takeIf { isTrustedUrl(it) }

        // Cache hit path: never delete existing verified APK upfront.
        if (targetFile.isFile && hasZipMagic(targetFile) &&
            (release.apkSizeBytes <= 0L || targetFile.length() == release.apkSizeBytes)
        ) {
            onVerifying()
            currentCoroutineContext().ensureActive()
            val remoteExpectedSha = if (shaUrl != null) {
                runCatching {
                    executeTrustedGetCancellable(shaUrl, apiClient()).use { resp ->
                        if (resp.isSuccessful) parseExpectedSha256(resp.body?.string().orEmpty()) else null
                    }
                }.getOrNull()
            } else {
                null
            }
            currentCoroutineContext().ensureActive()
            if (isCachedApkVerified(targetFile, release, remoteExpectedSha)) {
                val actualSha = remoteExpectedSha ?: parseVerifiedSidecar(sidecarFile)?.sha256 ?: computeSha256(targetFile)
                writeVerifiedSidecar(targetFile, release.tagName, actualSha)
                pruneStaleCacheFiles(cacheDir, keep = setOf(targetFile, sidecarFile))
                onProgress(targetFile.length(), targetFile.length())
                return targetFile
            }
        }

        // Cache miss path: prune stale cache files before downloading fresh APK.
        pruneStaleCacheFiles(cacheDir)

        try {
            var lastFailure: IOException? = null
            var downloaded = false
            for (url in candidates) {
                try {
                    downloadApkPart(url, release, partFile, onProgress)
                    downloaded = true
                    break
                } catch (e: IOException) {
                    lastFailure = e
                    runCatching { partFile.delete() }
                }
            }
            if (!downloaded) {
                throw lastFailure ?: IOException("Download failed")
            }

            if (!hasZipMagic(partFile)) {
                throw IOException("Downloaded file is not a valid APK archive")
            }

            val actualSha = computeSha256(partFile)
            if (shaUrl != null) {
                onVerifying()
                currentCoroutineContext().ensureActive()
                val shaText = executeTrustedGetCancellable(shaUrl, apiClient()).use { resp ->
                    if (!resp.isSuccessful) throw IOException("SHA-256 HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }
                val expected = parseExpectedSha256(shaText)
                    ?: throw ChecksumMismatchException("Invalid .sha256 file format")
                if (!actualSha.equals(expected, ignoreCase = true)) {
                    throw ChecksumMismatchException("SHA-256 mismatch")
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
            writeVerifiedSidecar(targetFile, release.tagName, actualSha)
            return targetFile
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            runCatching { targetFile.delete() }
            runCatching { sidecarFile.delete() }
            throw t
        }
    }

    private suspend fun downloadApkPart(
        url: String,
        release: UpdateRelease,
        partFile: File,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
    ) {
        executeTrustedGetCancellable(url, downloadClient()).use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Empty APK body")
            val total = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
            var downloaded = 0L
            val buf = ByteArray(16 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        downloaded += n
                        onProgress(downloaded, total)
                    }
                    output.flush()
                }
            }
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): InstallLaunchResult {
        if (!apkFile.isFile) return InstallLaunchResult.FAILED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            return InstallLaunchResult.NEEDS_UNKNOWN_SOURCES_PERMISSION
        }
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.update_provider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            InstallLaunchResult.LAUNCHED
        } catch (_: Exception) {
            InstallLaunchResult.FAILED
        }
    }

    fun openUnknownSourcesSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun hasZipMagic(file: File): Boolean {
        if (file.length() < 4L) return false
        val header = ByteArray(4)
        FileInputStream(file).use { input ->
            if (input.read(header) != 4) return false
        }
        return header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
    }

    private suspend fun executeTrustedGetCancellable(initialUrl: String, client: OkHttpClient): Response {
        val activeCall = AtomicReference<Call?>(null)
        val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                activeCall.get()?.cancel()
            }
        }
        return try {
            executeTrustedGet(initialUrl, client) { activeCall.set(it) }
        } finally {
            completionHandle?.dispose()
            activeCall.set(null)
        }
    }

    private fun executeTrustedGet(
        initialUrl: String,
        client: OkHttpClient,
        activeCallCallback: ((Call?) -> Unit)? = null,
    ): Response {
        var url = initialUrl
        repeat(MAX_REDIRECT_HOPS + 1) {
            if (!isTrustedUrl(url)) throw IOException("Untrusted update host")
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "VitaBridge/${BuildConfig.VERSION_NAME}")
                .build()
            val call = client.newCall(req)
            activeCallCallback?.invoke(call)
            val resp = try {
                call.execute()
            } finally {
                activeCallCallback?.invoke(null)
            }
            if (resp.code in listOf(301, 302, 303, 307, 308)) {
                val loc = resp.header("Location")
                resp.close()
                if (loc.isNullOrBlank()) throw IOException("Missing redirect location")
                url = URI(url).resolve(loc).toString()
            } else {
                return resp
            }
        }
        throw IOException("Too many redirects")
    }

    private fun isChineseLocale(context: Context): Boolean {
        val locale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.resources.configuration.locales[0]
        } else {
            @Suppress("DEPRECATION")
            context.resources.configuration.locale
        } ?: Locale.getDefault()
        return locale.language.equals("zh", ignoreCase = true)
    }

    private val sharedApiClient: OkHttpClient by lazy {
        VitaBridgeHttp.derive(
            connectTimeoutMs = 10_000L,
            readTimeoutMs = 15_000L,
            followRedirects = false,
        )
    }

    private val sharedDownloadClient: OkHttpClient by lazy {
        VitaBridgeHttp.derive(
            connectTimeoutMs = 15_000L,
            readTimeoutMs = 60_000L,
            followRedirects = false,
        )
    }

    private fun apiClient(): OkHttpClient = sharedApiClient

    private fun downloadClient(): OkHttpClient = sharedDownloadClient
}

/** Flavor-scoped FileProvider for sharing downloaded APK updates with the system installer. */
class VitaBridgeUpdateFileProvider : FileProvider()
