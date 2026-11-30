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
    private val day1Instant = Instant.parse("2026-11-29T00:05:12Z") // 2026-11-29 08:05:12 +08:00
    private val day1LaterInstant = Instant.parse("2026-11-29T14:10:00Z") // 2026-11-29 22:10:00 +08:00
    private val day2Instant = Instant.parse("2026-11-30T00:30:00Z") // 2026-11-30 08:30:00 +08:00

    private fun tempTreeWriter(): VitaBridgeSafExporter.SafFileWriter =
        object : VitaBridgeSafExporter.SafFileWriter {
            override fun isTreeTarget(): Boolean = true

            override fun appendDailyTreeLine(fileName: String, jsonLine: String) {
                val target = File(tempFolder.root, fileName)
                val existing = if (target.exists()) {
                    target.readLines(StandardCharsets.UTF_8).filter { it.isNotBlank() }
                } else {
                    emptyList()
                }
                val merged = VitaBridgeSafExporter.mergeJsonlLines(existing, jsonLine, maxLines = 0)
                target.writeText(merged.joinToString("\n", postfix = "\n"), StandardCharsets.UTF_8)
            }

            override fun appendSingleDocumentLine(jsonLine: String) {
                throw UnsupportedOperationException("tree writer")
            }
        }

    private fun tempSingleFileWriter(file: File): VitaBridgeSafExporter.SafFileWriter =
        object : VitaBridgeSafExporter.SafFileWriter {
            override fun isTreeTarget(): Boolean = false

            override fun appendDailyTreeLine(fileName: String, jsonLine: String) {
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
    fun treeMode_appendsSameDayRecordsIntoSingleDailyJsonlFileAndRotatesNextDay() {
        var clock = day1Instant
        val exporter = VitaBridgeSafExporter(
            fileWriter = tempTreeWriter(),
            zoneId = shanghaiZone,
            nowProvider = { clock }
        )

        val syncEnv = VitaBridgeEnvelope(
            schemaVersion = 1,
            deliveryId = "550e8400-e29b-41d4-a716-446655440000",
            sentAt = VitaBridgeJson.formatTimestamp(day1Instant, shanghaiZone),
            timezone = shanghaiZone.id,
            kind = "sync",
            sync = SyncPayload(
                mode = "incremental",
                windowEnd = VitaBridgeJson.formatTimestamp(day1Instant, shanghaiZone)
            )
        )
        val eventEnv = VitaBridgeEnvelope(
            schemaVersion = 1,
            deliveryId = "7f3f2c11-9d2a-4b4e-8f55-1234567890ab",
            sentAt = VitaBridgeJson.formatTimestamp(day1LaterInstant, shanghaiZone),
            timezone = shanghaiZone.id,
            kind = "event",
            event = EventPayload(
                type = "scale_weighed",
                occurredAt = VitaBridgeJson.formatTimestamp(day1LaterInstant, shanghaiZone),
                payload = mapOf("weight_kg" to 65.4)
            )
        )

        val out1 = exporter.export(syncEnv)
        assertTrue(out1 is DeliveryOutcome.Success)
        assertEquals("2026-11-29.jsonl", (out1 as DeliveryOutcome.Success).details)

        clock = day1LaterInstant
        val out2 = exporter.export(eventEnv)
        assertTrue(out2 is DeliveryOutcome.Success)
        assertEquals("2026-11-29.jsonl", (out2 as DeliveryOutcome.Success).details)

        val day1File = File(tempFolder.root, "2026-11-29.jsonl")
        assertTrue(day1File.exists())
        val day1Lines = day1File.readLines(StandardCharsets.UTF_8)
        assertEquals(2, day1Lines.size)
        assertTrue(day1Lines[0].contains("\"kind\":\"sync\""))
        assertTrue(day1Lines[1].contains("\"scale_weighed\""))

        // Next day creates a brand-new daily file without touching yesterday
        clock = day2Instant
        val out3 = exporter.export(syncEnv)
        assertTrue(out3 is DeliveryOutcome.Success)
        assertEquals("2026-11-30.jsonl", (out3 as DeliveryOutcome.Success).details)
        assertTrue(File(tempFolder.root, "2026-11-30.jsonl").exists())
        assertEquals(2, day1File.readLines(StandardCharsets.UTF_8).size)
    }

    @Test
    fun legacySingleDocumentMode_appendsCompactJsonLinesAndSupportsRetentionCap() {
        val target = tempFolder.newFile("vitabridge-export.jsonl")
        val exporter = VitaBridgeSafExporter(
            fileWriter = tempSingleFileWriter(target),
            zoneId = shanghaiZone,
            nowProvider = { day1Instant }
        )

        val syncEnv = VitaBridgeEnvelope(
            deliveryId = "11111111-0000-0000-0000-000000000001",
            sentAt = VitaBridgeJson.formatTimestamp(day1Instant, shanghaiZone),
            timezone = shanghaiZone.id,
            kind = "sync"
        )
        val eventEnv = VitaBridgeEnvelope(
            deliveryId = "22222222-0000-0000-0000-000000000002",
            sentAt = VitaBridgeJson.formatTimestamp(day1Instant, shanghaiZone),
            timezone = shanghaiZone.id,
            kind = "event",
            event = EventPayload(
                type = "scale_weighed",
                occurredAt = VitaBridgeJson.formatTimestamp(day1Instant, shanghaiZone)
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
                override fun appendDailyTreeLine(fileName: String, jsonLine: String) {
                    throw SecurityException("Revoked")
                }
                override fun appendSingleDocumentLine(jsonLine: String) = Unit
            }
        )
        val ioExporter = VitaBridgeSafExporter(
            fileWriter = object : VitaBridgeSafExporter.SafFileWriter {
                override fun isTreeTarget(): Boolean = true
                override fun appendDailyTreeLine(fileName: String, jsonLine: String) {
                    throw IOException("云盘文档服务正在后台唤醒，稍后将自动重试")
                }
                override fun appendSingleDocumentLine(jsonLine: String) {
                    error("Expected tree document export")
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
