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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.migration

import java.io.File
import java.time.ZoneId
import java.util.UUID

/**
 * High-level coordinator pairing archive opening, vendor detection, streaming dry-run preview,
 * and transactional commit into [VitaBridgeImportedHistoryDb] for Item 2B callers.
 */
object VendorExportMigrationEngine {

    /**
     * Performs a zero-retention streaming dry-run preview of a vendor export archive.
     */
    fun preview(
        zipFile: File,
        fileSha256: String,
        db: VitaBridgeImportedHistoryDb,
        password: CharArray? = null,
        tempRoot: File? = null,
        limits: ArchiveLimits = ArchiveLimits(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): VendorExportPreview {
        return VendorExportArchiveOpener.openForMigration(
            zipFile = zipFile,
            password = password,
            tempRoot = tempRoot,
            limits = limits
        ).use { archive ->
            val vendor = VendorExportDetector.detect(archive.listEntries())
                ?: throw ArchiveUnrecognizedVendorException()
            val parser = VendorExportParserRegistry.parserFor(vendor)
            val sink = CountingPreviewSink(zoneId)
            val report = parser.parse(archive, sink, zoneId)
            val existingBatch = db.findBatchBySha256(fileSha256)
            val existingBatchCanUpgrade = existingBatch != null && (
                sink.workoutCount > existingBatch.workoutCount ||
                    sink.totalCount > existingBatch.totalRecordCount
                )
            val overlapping = db.findOverlappingBatches(vendor, sink.dateMin, sink.dateMax)
                .filter { it.batchId != existingBatch?.batchId }
            VendorExportPreview(
                vendor = vendor,
                detectedFiles = report.detectedFiles,
                dateMin = sink.dateMin,
                dateMax = sink.dateMax,
                weightCount = sink.weightCount,
                dailyActivityCount = sink.dailyActivityCount,
                sleepCount = sink.sleepCount,
                vitalDailyCount = sink.vitalDailyCount,
                vitalPointCount = sink.vitalPointCount,
                workoutCount = sink.workoutCount,
                warnings = report.warnings,
                alreadyImportedBatchId = existingBatch?.batchId,
                existingBatchCanUpgrade = existingBatchCanUpgrade,
                overlappingBatches = overlapping,
                skippedSubUserWeights = report.skippedSubUserWeights
            )
        }
    }

    /**
     * Streams a vendor export archive directly into [VitaBridgeImportedHistoryDb] as a single
     * immutable batch transaction.
     */
    fun import(
        zipFile: File,
        fileName: String,
        fileSha256: String,
        db: VitaBridgeImportedHistoryDb,
        password: CharArray? = null,
        tempRoot: File? = null,
        limits: ArchiveLimits = ArchiveLimits(),
        batchId: String = UUID.randomUUID().toString(),
        importedAtMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        replaceBatchId: String? = null
    ): ImportBatchSummary {
        return VendorExportArchiveOpener.openForMigration(
            zipFile = zipFile,
            password = password,
            tempRoot = tempRoot,
            limits = limits
        ).use { archive ->
            val vendor = VendorExportDetector.detect(archive.listEntries())
                ?: throw ArchiveUnrecognizedVendorException()
            val parser = VendorExportParserRegistry.parserFor(vendor)
            db.commitImport(
                batchId = batchId,
                vendor = vendor,
                fileName = fileName,
                fileSha256 = fileSha256,
                importedAtMs = importedAtMs,
                zoneId = zoneId,
                replaceBatchId = replaceBatchId
            ) { sink ->
                parser.parse(archive, sink, zoneId)
            }
        }
    }
}
