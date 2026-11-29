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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId

class VitaBridgeSafExporterTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private val shanghaiZone = ZoneId.of("Asia/Shanghai")
    private val fixedInstant = Instant.parse("2026-11-29T00:05:12Z") // 2026-11-29 08:05:12 +08:00

    private fun tempTreeWriter(): VitaBridgeSafExporter.SafFileWriter =
        object : VitaBridgeSafExporter.SafFileWriter {
            override fun isTreeTarget(): Boolean = true

            override fun writeTreeFile(relativeSegments: List<String>, fileName: String, jsonContent: String) {
                var dir = tempFolder.root
                for (seg in relativeSegments) {
                    dir = File(dir, seg)
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw IOException("mkdirs failed: $dir")
                    }
                }
                File(dir, fileName).writeText(jsonContent, StandardCharsets.UTF_8)
            }

            override fun appendSingleDocumentLine(jsonLine: String) {
                throw UnsupportedOperationException("tree writer")
            }
        }

    private fun tempSingleFileWriter(file: File): VitaBridgeSafExporter.SafFileWriter =
        object : VitaBridgeSafExporter.SafFileWriter {
            override fun isTreeTarget(): Boolean = false

            override fun writeTreeFile(relativeSegments: List<String>, fileName: String, jsonContent: String) {
                throw UnsupportedOperationException("single file writer")
            }

            override fun appendSingleDocumentLine(jsonLine: String) {
                val existing = if (file.exists()) {
                    file.readLines(StandardCharsets.UTF_8).filter { it.isNotBlank() }
                } else {
                    emptyList()
                }
                val merged = VitaBridgeSafExporter.mergeJsonlLines(existing, jsonLine)
                file.writeText(merged.joinToString("\n", postfix = "\n"), StandardCharsets.UTF_8)
            }
        }

    @Test
    fun syncEnvelope_writesToSyncDateSubfolder() {
        val exporter = VitaBridgeSafExporter(
            fileWriter = tempTreeWriter(),
            zoneId = shanghaiZone,
            nowProvider = { fixedInstant }
        )
        val envelope = VitaBridgeEnvelope(
            schemaVersion = 1,
            deliveryId = "550e8400-e29b-41d4-a716-446655440000",
            sentAt = VitaBridgeJson.formatTimestamp(fixedInstant, shanghaiZone),
            timezone = shanghaiZone.id,
            kind = "sync",
            sync = SyncPayload(
                mode = "incremental",
                windowEnd = VitaBridgeJson.formatTimestamp(fixedInstant, shanghaiZone)
            )
        )

        val outcome = exporter.export(envelope)
        assertTrue(outcome is DeliveryOutcome.Success)
        assertEquals("sync/2026-11-29/080512_550e8400.json", (outcome as DeliveryOutcome.Success).details)

        val written = File(tempFolder.root, "sync/2026-11-29/080512_550e8400.json")
        assertTrue(written.exists())
        assertTrue(written.readText(StandardCharsets.UTF_8).contains("\"kind\":\"sync\""))
    }

    @Test
    fun eventEnvelope_writesToEventsDateSubfolder() {
        val exporter = VitaBridgeSafExporter(
            fileWriter = tempTreeWriter(),
            zoneId = shanghaiZone,
            nowProvider = { fixedInstant }
        )
        val envelope = VitaBridgeEnvelope(
            schemaVersion = 1,
            deliveryId = "7f3f2c11-9d2a-4b4e-8f55-1234567890ab",
            sentAt = VitaBridgeJson.formatTimestamp(fixedInstant, shanghaiZone),
            timezone = shanghaiZone.id,
            kind = "event",
            event = EventPayload(
                type = "morning_wakeup",
                occurredAt = VitaBridgeJson.formatTimestamp(fixedInstant, shanghaiZone),
                payload = mapOf("duration_minutes" to 460)
            )
        )

        val outcome = exporter.export(envelope)
        assertTrue(outcome is DeliveryOutcome.Success)
        assertEquals(
            "events/2026-11-29/080512_morning_wakeup_7f3f2c11.json",
            (outcome as DeliveryOutcome.Success).details
        )
    }

    @Test
    fun singleDocumentMode_appendsCompactJsonLinesAndCapsHistory() {
        val target = tempFolder.newFile("vitabridge-export.jsonl")
        val exporter = VitaBridgeSafExporter(
            fileWriter = tempSingleFileWriter(target),
            zoneId = shanghaiZone,
            nowProvider = { fixedInstant }
        )

        val syncEnv = VitaBridgeEnvelope(
            deliveryId = "11111111-0000-0000-0000-000000000001",
            sentAt = VitaBridgeJson.formatTimestamp(fixedInstant, shanghaiZone),
            timezone = shanghaiZone.id,
            kind = "sync"
        )
        val eventEnv = VitaBridgeEnvelope(
            deliveryId = "22222222-0000-0000-0000-000000000002",
            sentAt = VitaBridgeJson.formatTimestamp(fixedInstant, shanghaiZone),
            timezone = shanghaiZone.id,
            kind = "event",
            event = EventPayload(
                type = "scale_weighed",
                occurredAt = VitaBridgeJson.formatTimestamp(fixedInstant, shanghaiZone)
            )
        )

        assertTrue(exporter.export(syncEnv) is DeliveryOutcome.Success)
        assertTrue(exporter.export(eventEnv) is DeliveryOutcome.Success)

        val lines = target.readLines(StandardCharsets.UTF_8)
        assertEquals(2, lines.size)
        assertTrue(lines[0].contains("\"kind\":\"sync\""))
        assertTrue(lines[1].contains("\"scale_weighed\""))

        val capped = VitaBridgeSafExporter.mergeJsonlLines(listOf("1", "2", "3"), "4", maxLines = 3)
        assertEquals(listOf("2", "3", "4"), capped)

        val unlimited = VitaBridgeSafExporter.mergeJsonlLines(listOf("1", "2", "3"), "4", maxLines = 0)
        assertEquals(listOf("1", "2", "3", "4"), unlimited)
    }

    @Test
    fun writerExceptions_mapToExpectedDeliveryOutcomes() {
        val permExporter = VitaBridgeSafExporter(
            fileWriter = object : VitaBridgeSafExporter.SafFileWriter {
                override fun isTreeTarget(): Boolean = true
                override fun writeTreeFile(relativeSegments: List<String>, fileName: String, jsonContent: String) {
                    throw SecurityException("Revoked")
                }
                override fun appendSingleDocumentLine(jsonLine: String) = Unit
            }
        )
        val ioExporter = VitaBridgeSafExporter(
            fileWriter = object : VitaBridgeSafExporter.SafFileWriter {
                override fun isTreeTarget(): Boolean = false
                override fun writeTreeFile(relativeSegments: List<String>, fileName: String, jsonContent: String) = Unit
                override fun appendSingleDocumentLine(jsonLine: String) {
                    throw IOException("Disk full")
                }
            }
        )

        val dummy = VitaBridgeEnvelope(
            deliveryId = "12345678-0000-0000-0000-000000000000",
            sentAt = "2026-11-29T08:00:00+08:00",
            timezone = "Asia/Shanghai",
            kind = "sync"
        )
        assertTrue(permExporter.export(dummy) is DeliveryOutcome.PermanentFailure)
        assertTrue(ioExporter.export(dummy) is DeliveryOutcome.RetryableFailure)
    }
}
