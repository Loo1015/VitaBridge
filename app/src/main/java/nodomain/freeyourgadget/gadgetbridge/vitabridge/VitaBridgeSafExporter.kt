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
 * SAF exporter (Sink B) supporting both:
 * - Directory tree URIs (`ACTION_OPEN_DOCUMENT_TREE`): writes per-delivery JSON files under
 *   `sync/<yyyy-MM-dd>/...json` or `events/<yyyy-MM-dd>/...json`.
 * - Single document URIs (`ACTION_CREATE_DOCUMENT`, compatible with Google Drive & local files):
 *   maintains rolling newline-delimited JSON (`JSONL`) records in one persistent file.
 */
class VitaBridgeSafExporter(
    private val fileWriter: SafFileWriter,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val nowProvider: () -> Instant = { Instant.now() }
) {
    interface SafFileWriter {
        fun isTreeTarget(): Boolean
        fun writeTreeFile(relativeSegments: List<String>, fileName: String, jsonContent: String)
        fun appendSingleDocumentLine(jsonLine: String)
    }

    class AndroidSafFileWriter(
        private val context: Context,
        private val targetUriString: String,
        private val maxLines: Int = MAX_SINGLE_FILE_LINES
    ) : SafFileWriter {
        private val targetUri: Uri = Uri.parse(targetUriString)

        override fun isTreeTarget(): Boolean = DocumentsContract.isTreeUri(targetUri)

        override fun writeTreeFile(relativeSegments: List<String>, fileName: String, jsonContent: String) {
            warmUpProviderIfNeeded()

            var currentDir = DocumentFile.fromTreeUri(context, targetUri)
                ?: throw IOException("Unable to open SAF tree URI: $targetUriString")
            if (!currentDir.canWrite()) {
                throw SecurityException("目标文件夹写入授权已失效，请重新选择导出文件夹")
            }

            for (segment in relativeSegments) {
                currentDir = currentDir.findFile(segment)?.takeIf { it.isDirectory }
                    ?: currentDir.createDirectory(segment)
                    ?: throw IOException("Failed to create SAF subdirectory: $segment")
            }

            val existing = currentDir.findFile(fileName)
            val target = existing ?: currentDir.createFile("application/json", fileName)
                ?: throw IOException("Failed to create SAF file: $fileName")

            openWritableStreamWithRetry(target.uri).use { out ->
                out.write(jsonContent.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }
        }

        override fun appendSingleDocumentLine(jsonLine: String) {
            val existingLines = readExistingLinesSafely()
            val merged = mergeJsonlLines(existingLines, jsonLine, maxLines)
            val content = merged.joinToString(separator = "\n", postfix = "\n")

            openWritableStreamWithRetry(targetUri).use { out ->
                out.write(content.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }

            saveShadowLines(merged)
        }

        private fun warmUpProviderIfNeeded() {
            if (targetUri.scheme != "content") return
            try {
                context.contentResolver.acquireUnstableContentProviderClient(targetUri)?.close()
            } catch (_: Exception) {
                // Best-effort warm-up only; actual I/O errors are handled below.
            }
        }

        private fun readExistingLinesSafely(): List<String> {
            val shadow = loadShadowLines()
            var lastError: IOException? = null
            for (attempt in 0..1) {
                try {
                    if (attempt > 0) {
                        warmUpProviderIfNeeded()
                        Thread.sleep(400L)
                    }
                    val stream = context.contentResolver.openInputStream(targetUri)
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
                    throw IOException("读取已有 JSONL 文件失败，为防止覆盖历史记录已推迟本次写入: ${e.message}", e)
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
                    val stream = runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
                        ?: runCatching { context.contentResolver.openOutputStream(uri, "w") }.getOrNull()
                        ?: context.contentResolver.openOutputStream(uri)
                    if (stream != null) return stream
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
                        return object : FileOutputStream(pfd.fileDescriptor) {
                            override fun close() {
                                try {
                                    super.close()
                                } finally {
                                    runCatching { pfd.close() }
                                }
                            }
                        }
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

        private fun isNoContentProviderError(t: Throwable): Boolean {
            val msg = t.message ?: return false
            return msg.contains("No content provider", ignoreCase = true)
        }

        private fun buildProviderUnavailableMessage(e: Throwable): String {
            val isDrive = targetUriString.contains("google.android.apps.docs", ignoreCase = true)
            return if (isDrive) {
                "Google 云盘文档服务暂不可用（请允许 Google 云盘后台运行并检查网络，或重新选择导出文件）"
            } else {
                "目标文档服务暂不可用，请重新选择导出文件 (${e.message ?: "No content provider"})"
            }
        }

        private fun shadowFile(): File {
            val hash = targetUriString.hashCode().toUInt().toString(16)
            return File(context.filesDir, "vitabridge_saf_shadow_$hash.jsonl")
        }

        private fun loadShadowLines(): List<String> = runCatching {
            val file = shadowFile()
            if (!file.exists()) return emptyList()
            val lines = file.readLines(StandardCharsets.UTF_8).filter { it.isNotBlank() }
            if (maxLines > 0) lines.takeLast(maxLines) else lines
        }.getOrDefault(emptyList())

        private fun saveShadowLines(lines: List<String>) {
            runCatching {
                val kept = if (maxLines > 0) lines.takeLast(maxLines) else lines
                shadowFile().writeText(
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
            if (fileWriter.isTreeTarget()) {
                val (segments, fileName) = buildPath(envelope, now, zoneId)
                fileWriter.writeTreeFile(segments, fileName, rawJson)
                DeliveryOutcome.Success("${segments.joinToString("/")}/$fileName")
            } else {
                val compactLine = rawJson.replace("\r", "").replace("\n", "")
                fileWriter.appendSingleDocumentLine(compactLine)
                DeliveryOutcome.Success("Appended ${envelope.kind} (${envelope.deliveryId.take(8)})")
            }
        } catch (e: SecurityException) {
            LOG.error("SAF permission revoked during export", e)
            DeliveryOutcome.PermanentFailure("SAF permission error: ${e.message ?: "Permission revoked"}")
        } catch (e: IOException) {
            LOG.warn("SAF export I/O error: {}", e.message)
            DeliveryOutcome.RetryableFailure("SAF write error: ${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            LOG.error("Unexpected SAF export error", e)
            DeliveryOutcome.PermanentFailure("SAF error: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeSafExporter::class.java)
        private val DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        private val TIME_FMT = DateTimeFormatter.ofPattern("HHmmss")
        const val MAX_SINGLE_FILE_LINES = 500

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
