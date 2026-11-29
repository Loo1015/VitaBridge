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
import androidx.documentfile.provider.DocumentFile
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * SAF directory exporter (Sink B) writing the unified VitaBridge JSON envelope under
 * `sync/<yyyy-MM-dd>/...json` or `events/<yyyy-MM-dd>/...json`.
 */
class VitaBridgeSafExporter(
    private val fileWriter: SafFileWriter,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val nowProvider: () -> Instant = { Instant.now() }
) {
    interface SafFileWriter {
        fun writeJsonFile(relativeSegments: List<String>, fileName: String, jsonContent: String)
    }

    class AndroidSafFileWriter(
        private val context: Context,
        private val treeUriString: String
    ) : SafFileWriter {
        override fun writeJsonFile(relativeSegments: List<String>, fileName: String, jsonContent: String) {
            val rootUri = Uri.parse(treeUriString)
            var currentDir = DocumentFile.fromTreeUri(context, rootUri)
                ?: throw IOException("Unable to open SAF tree URI: $treeUriString")
            if (!currentDir.canWrite()) {
                throw IOException("No write permission for SAF directory: $treeUriString")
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
    }

    fun export(
        envelope: VitaBridgeEnvelope,
        rawJson: String = VitaBridgeJson.toJson(envelope)
    ): DeliveryOutcome {
        val now = nowProvider()
        val (segments, fileName) = buildPath(envelope, now, zoneId)
        return try {
            fileWriter.writeJsonFile(segments, fileName, rawJson)
            DeliveryOutcome.Success("${segments.joinToString("/")}/$fileName")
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
