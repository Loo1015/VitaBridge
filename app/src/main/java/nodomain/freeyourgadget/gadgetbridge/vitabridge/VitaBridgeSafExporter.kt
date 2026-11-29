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
import java.io.IOException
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
        private val targetUriString: String
    ) : SafFileWriter {
        private val targetUri: Uri = Uri.parse(targetUriString)

        override fun isTreeTarget(): Boolean = DocumentsContract.isTreeUri(targetUri)

        override fun writeTreeFile(relativeSegments: List<String>, fileName: String, jsonContent: String) {
            var currentDir = DocumentFile.fromTreeUri(context, targetUri)
                ?: throw IOException("Unable to open SAF tree URI: $targetUriString")
            if (!currentDir.canWrite()) {
                throw IOException("No write permission for SAF directory: $targetUriString")
            }

            for (segment in relativeSegments) {
                currentDir = currentDir.findFile(segment)?.takeIf { it.isDirectory }
                    ?: currentDir.createDirectory(segment)
                    ?: throw IOException("Failed to create SAF subdirectory: $segment")
            }

            val existing = currentDir.findFile(fileName)
            val target = existing ?: currentDir.createFile("application/json", fileName)
                ?: throw IOException("Failed to create SAF file: $fileName")

            context.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
                out.write(jsonContent.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            } ?: throw IOException("Unable to open output stream for SAF file: $fileName")
        }

        override fun appendSingleDocumentLine(jsonLine: String) {
            val existingLines = runCatching {
                context.contentResolver.openInputStream(targetUri)?.use { input ->
                    input.bufferedReader(StandardCharsets.UTF_8).readLines()
                        .filter { it.isNotBlank() }
                } ?: emptyList()
            }.getOrDefault(emptyList())

            val merged = mergeJsonlLines(existingLines, jsonLine, MAX_SINGLE_FILE_LINES)
            val content = merged.joinToString(separator = "\n", postfix = "\n")

            val outStream = runCatching {
                context.contentResolver.openOutputStream(targetUri, "wt")
            }.getOrNull() ?: context.contentResolver.openOutputStream(targetUri)
                ?: throw IOException("Unable to open output stream for SAF document: $targetUriString")

            outStream.use { out ->
                out.write(content.toByteArray(StandardCharsets.UTF_8))
                out.flush()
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
            return if (combined.size > maxLines) {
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
