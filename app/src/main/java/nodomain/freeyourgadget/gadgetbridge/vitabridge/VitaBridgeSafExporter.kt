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
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import nodomain.freeyourgadget.gadgetbridge.R
import org.slf4j.LoggerFactory
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * SAF exporter (Sink B) supporting:
 * - Directory tree URIs (`ACTION_OPEN_DOCUMENT_TREE`, primary mode): writes one daily JSONL file
 *   `<yyyy-MM-dd>.jsonl` directly inside the chosen folder (Google Drive or local storage),
 *   appending each sync/event record without ever overwriting historical days.
 * - Legacy single document URIs (`ACTION_CREATE_DOCUMENT`): backward-compatible rolling JSONL fallback.
 */
class VitaBridgeSafExporter(
    private val fileWriter: SafFileWriter,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val nowProvider: () -> Instant = { Instant.now() },
    private val context: Context? = null,
) {
    interface SafFileWriter {
        fun isTreeTarget(): Boolean
        fun appendDailyTreeLine(fileName: String, jsonLine: String)
        fun appendSingleDocumentLine(jsonLine: String)
    }

    class AndroidSafFileWriter(
        private val context: Context,
        private val targetUriString: String,
        private val maxLines: Int = MAX_SINGLE_FILE_LINES
    ) : SafFileWriter {
        private val targetUri: Uri = Uri.parse(targetUriString)

        override fun isTreeTarget(): Boolean = DocumentsContract.isTreeUri(targetUri)

        override fun appendDailyTreeLine(fileName: String, jsonLine: String) {
            if (!hasPersistedWritePermission()) {
                throw SecurityException(context.getString(R.string.vb_r2_hc_saf_permission_revoked))
            }
            try {
                writeDailyTreeLine(fileName, jsonLine)
            } catch (e: SecurityException) {
                if (!hasPersistedWritePermission()) {
                    throw SecurityException(context.getString(R.string.vb_r2_hc_saf_permission_revoked), e)
                }
                throw IOException(context.getString(R.string.vb_r2_hc_saf_provider_waking), e)
            }
        }

        private fun writeDailyTreeLine(fileName: String, jsonLine: String) {
            val rootDir = requireWritableTree()
            var existing = findDailyFile(rootDir, fileName)
            var created = if (existing == null) createDailyFile(rootDir, fileName) else null
            if (existing == null && created == null) {
                warmUpProviderIfNeeded()
                Thread.sleep(800L)
                // A provider can create the file before returning an empty result.
                existing = findDailyFile(rootDir, fileName)
                if (existing == null) created = createDailyFile(rootDir, fileName)
            }
            val target = existing
                ?: created
                ?: throw IOException(context.getString(R.string.vb_r2_hc_saf_create_file_failed, fileName))

            val shadow = dayShadowFile(fileName)
            val existingLines = if (existing != null) {
                readExistingLinesSafely(target.uri, shadow, capLines = 0)
            } else {
                loadShadowLines(shadow, capLines = 0)
            }
            val merged = mergeJsonlLines(existingLines, jsonLine, maxLines = 0)
            val content = merged.joinToString(separator = "\n", postfix = "\n")

            openWritableStreamWithRetry(target.uri).use { out ->
                out.write(content.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }

            saveShadowLines(shadow, merged, capLines = 0)
            pruneOldDayShadows()
        }

        private fun hasPersistedWritePermission(): Boolean =
            context.contentResolver.persistedUriPermissions.any {
                it.uri == targetUri && it.isWritePermission
            }

        private fun requireWritableTree(): DocumentFile {
            // Drive can return canWrite=false while its document provider is waking up.
            for (delayMs in longArrayOf(0L, 600L, 1_600L)) {
                warmUpProviderIfNeeded()
                if (delayMs > 0L) Thread.sleep(delayMs)
                val rootDir = DocumentFile.fromTreeUri(context, targetUri)
                if (rootDir?.canWrite() == true) return rootDir
            }
            throw IOException(context.getString(R.string.vb_r2_hc_saf_provider_waking))
        }

        private fun createDailyFile(rootDir: DocumentFile, fileName: String): DocumentFile? =
            rootDir.createFile("application/json", fileName)
                ?: rootDir.createFile("application/octet-stream", fileName)

        override fun appendSingleDocumentLine(jsonLine: String) {
            val shadow = singleShadowFile()
            val existingLines = readExistingLinesSafely(targetUri, shadow, capLines = maxLines)
            val merged = mergeJsonlLines(existingLines, jsonLine, maxLines)
            val content = merged.joinToString(separator = "\n", postfix = "\n")

            openWritableStreamWithRetry(targetUri).use { out ->
                out.write(content.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }

            saveShadowLines(shadow, merged, capLines = maxLines)
        }

        private fun findDailyFile(rootDir: DocumentFile, fileName: String): DocumentFile? {
            rootDir.findFile(fileName)?.let { return it }
            return runCatching {
                rootDir.listFiles().firstOrNull { file ->
                    file.isFile && (
                        file.name.equals(fileName, ignoreCase = true) ||
                            file.name.equals("$fileName.json", ignoreCase = true) ||
                            file.name.equals("$fileName.txt", ignoreCase = true)
                        )
                }
            }.getOrNull()
        }

        private fun warmUpProviderIfNeeded() {
            if (targetUri.scheme != "content") return
            try {
                context.contentResolver.acquireUnstableContentProviderClient(targetUri)?.close()
            } catch (_: Exception) {
                // Best-effort warm-up only; actual I/O errors are handled below.
            }
        }

        private fun readExistingLinesSafely(uri: Uri, shadowFile: File, capLines: Int): List<String> {
            val shadow = loadShadowLines(shadowFile, capLines)
            var lastError: IOException? = null
            for (attempt in 0..1) {
                try {
                    if (attempt > 0) {
                        warmUpProviderIfNeeded()
                        Thread.sleep(400L)
                    }
                    val stream = context.contentResolver.openInputStream(uri)
                    if (stream == null) {
                        return shadow
                    }
                    val lines = stream.use { input ->
                        input.bufferedReader(StandardCharsets.UTF_8).readLines()
                            .filter { it.isNotBlank() }
                    }
                    // If cloud provider returned an empty stub while we have a verified local mirror, keep mirror.
                    return if (lines.isEmpty() && shadow.isNotEmpty()) shadow else lines
                } catch (e: FileNotFoundException) {
                    lastError = e
                    if (isNoContentProviderError(e) && attempt == 0) {
                        continue
                    }
                    if (isNoContentProviderError(e)) {
                        throw IOException(buildProviderUnavailableMessage(e), e)
                    }
                    // Newly created empty file may not yet have remote bytes on some providers
                    return shadow
                } catch (e: SecurityException) {
                    throw e
                } catch (e: IOException) {
                    lastError = e
                    if (attempt == 0) continue
                    // Do NOT silently wipe existing cloud history if read failed due to transient network error
                    throw IOException(
                        context.getString(R.string.vb_r2_hc_saf_read_existing_failed, e.message.orEmpty()),
                        e,
                    )
                }
            }
            if (lastError != null && isNoContentProviderError(lastError)) {
                throw IOException(buildProviderUnavailableMessage(lastError), lastError)
            }
            return shadow
        }

        private fun openWritableStreamWithRetry(uri: Uri): OutputStream {
            var lastError: Exception? = null
            for (attempt in 0..1) {
                if (attempt > 0) {
                    warmUpProviderIfNeeded()
                    runCatching { Thread.sleep(400L) }
                }
                try {
                    // Prefer "wt" (truncate+write), then "w", then ParcelFileDescriptor fallback
                    val wtStream = runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
                    if (wtStream != null) return wtStream
                    val fallbackStream = runCatching { context.contentResolver.openOutputStream(uri, "w") }.getOrNull()
                        ?: context.contentResolver.openOutputStream(uri)
                    if (fallbackStream != null) {
                        truncateFileStreamIfSeekable(fallbackStream)
                        return fallbackStream
                    }
                } catch (e: SecurityException) {
                    throw e
                } catch (e: FileNotFoundException) {
                    lastError = e
                    if (isNoContentProviderError(e) && attempt == 0) {
                        continue
                    }
                    if (isNoContentProviderError(e)) {
                        throw IOException(buildProviderUnavailableMessage(e), e)
                    }
                } catch (e: IOException) {
                    lastError = e
                }

                // Fallback via ParcelFileDescriptor (some DocumentsProviders reject mode "wt")
                try {
                    val pfd = context.contentResolver.openFileDescriptor(uri, "w")
                    if (pfd != null) {
                        val fos = object : FileOutputStream(pfd.fileDescriptor) {
                            override fun close() {
                                try {
                                    super.close()
                                } finally {
                                    runCatching { pfd.close() }
                                }
                            }
                        }
                        truncateFileStreamIfSeekable(fos)
                        return fos
                    }
                } catch (e: SecurityException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    if (isNoContentProviderError(e) && attempt == 0) {
                        continue
                    }
                }
            }

            if (lastError != null && isNoContentProviderError(lastError)) {
                throw IOException(buildProviderUnavailableMessage(lastError), lastError)
            }
            throw IOException(
                "Unable to open output stream for SAF document: ${lastError?.message ?: targetUriString}",
                lastError
            )
        }

        private fun truncateFileStreamIfSeekable(stream: OutputStream) {
            if (stream !is FileOutputStream) return
            runCatching {
                val channel = stream.channel
                channel.truncate(0L)
                channel.position(0L)
            }.onFailure {
                LOG.debug("Skipping FileChannel.truncate(0) on non-seekable SAF stream: {}", it.message)
            }
        }

        private fun isNoContentProviderError(t: Throwable): Boolean {
            val msg = t.message ?: return false
            return msg.contains("No content provider", ignoreCase = true)
        }

        private fun buildProviderUnavailableMessage(e: Throwable): String {
            val isDrive = targetUriString.contains("google.android.apps.docs", ignoreCase = true)
            return if (isDrive) {
                context.getString(R.string.vb_r2_hc_saf_drive_unavailable)
            } else {
                context.getString(R.string.vb_r2_hc_saf_provider_unavailable, e.message ?: "No content provider")
            }
        }

        private fun singleShadowFile(): File {
            val hash = targetUriString.hashCode().toUInt().toString(16)
            return File(context.filesDir, "vitabridge_saf_shadow_$hash.jsonl")
        }

        private fun dayShadowFile(fileName: String): File {
            val hash = targetUriString.hashCode().toUInt().toString(16)
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            return File(context.filesDir, "vitabridge_saf_day_${hash}_$safeName")
        }

        private fun pruneOldDayShadows() {
            runCatching {
                val cutoff = System.currentTimeMillis() - 14L * 86_400_000L
                context.filesDir.listFiles()?.forEach { file ->
                    if (file.name.startsWith("vitabridge_saf_day_") && file.lastModified() < cutoff) {
                        file.delete()
                    }
                }
            }
        }

        private fun loadShadowLines(file: File, capLines: Int): List<String> = runCatching {
            if (!file.exists()) return emptyList()
            val lines = file.readLines(StandardCharsets.UTF_8).filter { it.isNotBlank() }
            if (capLines > 0) lines.takeLast(capLines) else lines
        }.getOrDefault(emptyList())

        private fun saveShadowLines(file: File, lines: List<String>, capLines: Int) {
            runCatching {
                val kept = if (capLines > 0) lines.takeLast(capLines) else lines
                file.writeText(
                    kept.joinToString(separator = "\n", postfix = "\n"),
                    StandardCharsets.UTF_8
                )
            }
        }
    }

    fun export(
        envelope: VitaBridgeEnvelope,
        rawJson: String = VitaBridgeJson.toJson(envelope)
    ): DeliveryOutcome {
        val now = nowProvider()
        return try {
            val compactLine = rawJson.replace("\r", "").replace("\n", "")
            if (fileWriter.isTreeTarget()) {
                val fileName = buildDailyFileName(now, zoneId)
                fileWriter.appendDailyTreeLine(fileName, compactLine)
                DeliveryOutcome.Success(fileName)
            } else {
                fileWriter.appendSingleDocumentLine(compactLine)
                DeliveryOutcome.Success(
                    context?.getString(R.string.vb_r2_hc_saf_exported_single) ?: "Exported to file"
                )
            }
        } catch (e: SecurityException) {
            LOG.error("SAF permission revoked during export", e)
            val fallback = context?.getString(R.string.vb_r2_hc_saf_perm_expired_fallback)
                ?: "Export folder permission expired; please reselect"
            DeliveryOutcome.PermanentFailure(
                e.message?.takeIf { it.isNotBlank() } ?: fallback,
                errorKind = SinkErrorKind.SAF_URI,
            )
        } catch (e: IOException) {
            LOG.warn("SAF export I/O error: {}", e.message)
            val fallback = context?.getString(R.string.vb_r2_hc_saf_write_failed_fallback)
                ?: "Failed to write export file; will retry later"
            DeliveryOutcome.RetryableFailure(e.message?.takeIf { it.isNotBlank() } ?: fallback)
        } catch (e: Exception) {
            LOG.error("Unexpected SAF export error", e)
            val fallback = context?.getString(R.string.vb_r2_hc_saf_export_error_fallback)
                ?: "File export error; please check the export folder"
            DeliveryOutcome.PermanentFailure(e.message?.takeIf { it.isNotBlank() } ?: fallback)
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeSafExporter::class.java)
        private val DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        private val TIME_FMT = DateTimeFormatter.ofPattern("HHmmss")
        const val MAX_SINGLE_FILE_LINES = 500

        fun buildDailyFileName(
            instant: Instant,
            zoneId: ZoneId = ZoneId.systemDefault()
        ): String {
            val dateStr = DATE_FMT.format(instant.atZone(zoneId))
            return "$dateStr.jsonl"
        }

        /**
         * Formats the selected SAF folder/document into a clean human-readable location
         * following Gadgetbridge's native UriUtils logic, plus today's daily filename preview.
         */
        fun formatLocationSummary(
            context: Context,
            uriString: String,
            now: Instant = Instant.now(),
            zoneId: ZoneId = ZoneId.systemDefault()
        ): String {
            if (uriString.isBlank()) return ""
            val uri = Uri.parse(uriString)
            val resolved = nodomain.freeyourgadget.gadgetbridge.util.UriUtils
                .resolveLocationSummary(context, uriString)
                .trim()
            val isDrive = uriString.contains("google.android.apps.docs", ignoreCase = true)
            val internalStorage = context.getString(R.string.vb_r2_hc_saf_internal_storage)
            val googleDrive = context.getString(R.string.vb_r2_hc_saf_google_drive)
            val cleanBase = when {
                resolved.startsWith("/storage/emulated/0/") ->
                    "$internalStorage/" + resolved.removePrefix("/storage/emulated/0/")
                resolved == "/storage/emulated/0" -> internalStorage
                isDrive && resolved.isNotBlank() && !resolved.startsWith("content://") && !resolved.contains("encoded=") ->
                    "$googleDrive / $resolved"
                isDrive -> googleDrive
                resolved.isNotBlank() && !resolved.startsWith("content://") -> resolved
                else -> Uri.decode(uriString).substringAfterLast('/').substringAfterLast(':').ifBlank {
                    context.getString(R.string.vb_r2_hc_saf_selected_folder)
                }
            }
            return if (DocumentsContract.isTreeUri(uri)) {
                val todayFile = buildDailyFileName(now, zoneId)
                context.getString(R.string.vb_r2_hc_saf_tree_summary, cleanBase, todayFile)
            } else {
                context.getString(R.string.vb_r2_hc_saf_legacy_file_summary, cleanBase)
            }
        }

        fun formatShortTarget(context: Context, uriString: String): String {
            if (uriString.isBlank()) return context.getString(R.string.vb_r2_hc_saf_not_selected)
            val resolved = nodomain.freeyourgadget.gadgetbridge.util.UriUtils
                .resolveLocationSummary(context, uriString)
                .trim()
            val isDrive = uriString.contains("google.android.apps.docs", ignoreCase = true)
            val localFolder = context.getString(R.string.vb_r2_hc_saf_local_folder)
            return when {
                isDrive && resolved.isNotBlank() && !resolved.startsWith("content://") && !resolved.contains("encoded=") ->
                    context.getString(R.string.vb_r2_hc_saf_google_drive_sub, resolved)
                isDrive -> context.getString(R.string.vb_r2_hc_saf_google_drive)
                resolved.startsWith("/storage/emulated/0/") ->
                    resolved.removePrefix("/storage/emulated/0/").substringAfterLast('/').ifBlank { localFolder }
                resolved.isNotBlank() && !resolved.startsWith("content://") ->
                    resolved.substringAfterLast('/').take(24)
                else -> Uri.decode(uriString).substringAfterLast('/').substringAfterLast(':').take(24).ifBlank { localFolder }
            }
        }

        fun mergeJsonlLines(
            existingLines: List<String>,
            newLine: String,
            maxLines: Int = MAX_SINGLE_FILE_LINES
        ): List<String> {
            val combined = existingLines + newLine
            return if (maxLines > 0 && combined.size > maxLines) {
                combined.takeLast(maxLines)
            } else {
                combined
            }
        }

        fun buildPath(
            envelope: VitaBridgeEnvelope,
            instant: Instant,
            zoneId: ZoneId = ZoneId.systemDefault()
        ): Pair<List<String>, String> {
            val zdt = instant.atZone(zoneId)
            val dateDir = DATE_FMT.format(zdt)
            val timePrefix = TIME_FMT.format(zdt)
            val shortId = envelope.deliveryId.take(8)
            val eventType = envelope.event?.type

            return if (envelope.kind == "event" && !eventType.isNullOrBlank()) {
                val safeEvent = eventType.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                listOf("events", dateDir) to "${timePrefix}_${safeEvent}_${shortId}.json"
            } else {
                listOf("sync", dateDir) to "${timePrefix}_${shortId}.json"
            }
        }
    }
}
