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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.FileType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.AbstractFitRecord
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.AbstractFitSession
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitFileId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutHrPoint
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutRawItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class VitaBridgeImportedWorkoutStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        val filesDir = tempFolder.newFolder("files")
        context = mockk(relaxed = true) {
            every { this@mockk.filesDir } returns filesDir
            every { applicationContext } returns null
        }
    }

    private fun sampleOpenTracksGpx(): ByteArray = """
        <?xml version="1.0" encoding="UTF-8"?>
        <gpx version="1.1" creator="OpenTracks v4.10.0"
             xmlns="http://www.topografix.com/GPX/1/1"
             xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">
          <trk>
            <name>Riverside Morning Run</name>
            <type>running</type>
            <trkseg>
              <trkpt lat="31.230400" lon="121.473700">
                <ele>12.0</ele>
                <time>2026-11-28T08:00:00Z</time>
                <extensions>
                  <gpxtpx:TrackPointExtension>
                    <gpxtpx:hr>142</gpxtpx:hr>
                    <gpxtpx:cad>172</gpxtpx:cad>
                  </gpxtpx:TrackPointExtension>
                </extensions>
              </trkpt>
              <trkpt lat="31.239393" lon="121.473700">
                <ele>24.0</ele>
                <time>2026-11-28T08:05:00Z</time>
                <extensions>
                  <gpxtpx:TrackPointExtension>
                    <gpxtpx:hr>158</gpxtpx:hr>
                    <gpxtpx:cad>176</gpxtpx:cad>
                  </gpxtpx:TrackPointExtension>
                </extensions>
              </trkpt>
            </trkseg>
          </trk>
        </gpx>
    """.trimIndent().toByteArray(StandardCharsets.UTF_8)

    private fun sampleFitBytes(): ByteArray {
        val startSec = 1_795_000_000L
        val fileId = FitFileId.Builder()
            .setType(FileType.FILETYPE.ACTIVITY)
            .setManufacturer(294) // Coros
            .setTimeCreated(startSec)
            .build(0)
        val session = AbstractFitSession.Builder()
            .setStartTime(startSec)
            .setTotalElapsedTime(600.0)
            .setTotalTimerTime(600.0)
            .setSport(1) // running
            .setSubSport(0)
            .setTotalCalories(210)
            .setMetabolicCalories(20)
            .build()
        val rec1 = AbstractFitRecord.Builder()
            .setTimestamp(startSec)
            .setPositionLat(31.2304)
            .setPositionLong(121.4737)
            .setHeartRate(146)
            .setCadence(86)
            .build()
        val rec2 = AbstractFitRecord.Builder()
            .setTimestamp(startSec + 600)
            .setPositionLat(31.2484)
            .setPositionLong(121.4737)
            .setHeartRate(156)
            .setCadence(88)
            .build()
        return FitFile(listOf(fileId, rec1, rec2, session)).outgoingMessage
    }

    @Test
    fun `imports GPX with OpenTracks creator detection, deduplicates by sha256, and deletes cleanly`() {
        val gpx = sampleOpenTracksGpx()
        val first = VitaBridgeImportedWorkoutStore.importBytes(context, gpx, "morning_run.gpx")
        assertTrue(first is ImportResult.Imported)
        val record = (first as ImportResult.Imported).record

        assertEquals("OpenTracks", record.sourceLabel)
        assertEquals("Riverside Morning Run", record.title)
        assertEquals(WorkoutCategory.RUNNING, record.category)
        assertEquals("gpx", record.format)
        assertEquals(150, record.avgHeartRate)
        assertEquals(158, record.maxHeartRate)
        assertEquals(2, record.hrSampleCount)
        assertEquals(174, record.avgCadenceSpm)
        assertTrue((record.distanceMeters ?: 0.0) > 950.0)
        assertTrue((record.activeCaloriesKcal ?: 0) > 0)
        assertTrue(VitaBridgeImportedWorkoutStore.getTrackFile(context, record).isFile)

        val duplicate = VitaBridgeImportedWorkoutStore.importBytes(context, gpx, "copy_of_run.gpx")
        assertTrue(duplicate is ImportResult.Duplicate)
        assertEquals(record.id, (duplicate as ImportResult.Duplicate).existing.id)
        assertEquals(1, VitaBridgeImportedWorkoutStore.listAll(context).size)

        val rangeMatches = VitaBridgeImportedWorkoutStore.listInRange(
            context,
            record.startTimeMs - 1_000L,
            record.endTimeMs + 1_000L,
        )
        assertEquals(1, rangeMatches.size)

        assertTrue(VitaBridgeImportedWorkoutStore.delete(context, record.id))
        assertFalse(VitaBridgeImportedWorkoutStore.delete(context, record.id))
        assertTrue(VitaBridgeImportedWorkoutStore.listAll(context).isEmpty())
        assertFalse(VitaBridgeImportedWorkoutStore.getTrackFile(context, record).exists())
    }

    @Test
    fun `imports FIT workout bytes with manufacturer and sport detection`() {
        val fitBytes = sampleFitBytes()
        val res = VitaBridgeImportedWorkoutStore.importBytes(context, fitBytes, "coros_run.fit")
        assertTrue("Expected Imported but got $res", res is ImportResult.Imported)
        val record = (res as ImportResult.Imported).record

        assertEquals("fit", record.format)
        assertEquals("Coros", record.sourceLabel)
        assertEquals(WorkoutCategory.RUNNING, record.category)
        assertEquals(190, record.activeCaloriesKcal)
        assertEquals(151, record.avgHeartRate)
        assertEquals(156, record.maxHeartRate)
        assertTrue((record.distanceMeters ?: 0.0) > 1900.0)
        assertTrue(VitaBridgeImportedWorkoutStore.getTrackFile(context, record).isFile)

        val unified = VitaBridgeImportedWorkoutStore.toUnifiedWorkout(context, record)
        assertEquals(record.id, unified.id)
        assertNotNull(unified.importedTrackPath)
        assertEquals("vitabridge.import.fit", unified.sourcePackage)
    }

    @Test
    fun `rejects empty, oversized, and non-GPX files`() {
        assertTrue(VitaBridgeImportedWorkoutStore.importBytes(context, ByteArray(0), "empty.gpx") is ImportResult.Invalid)
        assertTrue(
            VitaBridgeImportedWorkoutStore.importBytes(
                context,
                "<?xml version=\"1.0\"?><html>not gpx</html>".toByteArray(),
                "bad.xml",
            ) is ImportResult.Invalid
        )
        val oversized = ByteArray(VitaBridgeImportedWorkoutStore.MAX_FILE_BYTES + 1)
        assertTrue(VitaBridgeImportedWorkoutStore.importBytes(context, oversized, "huge.gpx") is ImportResult.Invalid)
    }

    @Test
    fun `assembler merges at 60pct overlap and does not merge below 60pct`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.of(2026, 11, 28)
        val t0 = day.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val dur30 = 30 * 60_000L

        val gpxAt60 = WorkoutRawItem(
            id = "import_60",
            title = "Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = t0,
            endTimeMs = t0 + dur30,
            sourcePackage = "vitabridge.import.gpx",
            sourceLabel = "OpenTracks",
            isLocalDb = false,
            distanceMeters = 5_000.0,
            importedTrackPath = "/tmp/run60.gpx",
        )
        // Starts 12 min later -> 18/30 = 60% overlap
        val bandAt60 = WorkoutRawItem(
            id = "local_60",
            title = "Band Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = t0 + 12 * 60_000L,
            endTimeMs = t0 + 42 * 60_000L,
            sourcePackage = "nodomain.freeyourgadget.vitabridge",
            sourceLabel = "Honor Band",
            isLocalDb = true,
            localSummaryId = 10L,
            avgHeartRate = 152,
            hrSeries = List(48) { 152f },
            hrSampleCount = 1800,
        )
        val merged60 = VitaBridgeWorkoutAssembler.assemble(
            localItems = listOf(bandAt60),
            hcItems = emptyList(),
            hrPoints = emptyList(),
            importedItems = listOf(gpxAt60),
            zoneId = zone,
            weekReferenceDate = day,
        ).workouts
        assertEquals(1, merged60.size)
        assertEquals(2, merged60.single().mergedSourceCount)

        // 15 min overlap out of 30 min = 50% < 60% -> must stay separate
        val bandAt50 = bandAt60.copy(
            id = "local_50",
            startTimeMs = t0 + 15 * 60_000L,
            endTimeMs = t0 + 45 * 60_000L,
        )
        val separate50 = VitaBridgeWorkoutAssembler.assemble(
            localItems = listOf(bandAt50),
            hcItems = emptyList(),
            hrPoints = emptyList(),
            importedItems = listOf(gpxAt60),
            zoneId = zone,
            weekReferenceDate = day,
        ).workouts
        assertEquals(2, separate50.size)
    }

    @Test
    fun `assembler preserves GPX track backbone AND high-density wearable workout HR regardless of merge direction`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.of(2026, 11, 28)
        val start = day.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val end = start + 30 * 60_000L

        val gpxLowHr = WorkoutRawItem(
            id = "import_gpx",
            title = "OpenTracks Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = start,
            endTimeMs = end,
            sourcePackage = "vitabridge.import.gpx",
            sourceLabel = "OpenTracks",
            isLocalDb = false,
            avgHeartRate = 135,
            maxHeartRate = 145,
            hrSeries = listOf(130f, 135f, 140f),
            hrSampleCount = 3, // sparse HR (0.1/min)
            distanceMeters = 5_240.0,
            avgSpeedMps = 2.91,
            elevationGainMeters = 42.0,
            importedTrackPath = "/tmp/opentracks.gpx",
            avgCadenceSpm = 176,
        )

        val wearableDenseHr = WorkoutRawItem(
            id = "local_band",
            title = "Outdoor Running",
            category = WorkoutCategory.RUNNING,
            startTimeMs = start + 20_000L,
            endTimeMs = end - 10_000L,
            sourcePackage = "nodomain.freeyourgadget.vitabridge",
            sourceLabel = "Honor Band 10",
            isLocalDb = true,
            localSummaryId = 42L,
            avgHeartRate = 158,
            maxHeartRate = 179,
            hrSeries = List(48) { 158f },
            hrSampleCount = 1800, // 1Hz high-density HR (60/min)
            distanceMeters = 4_850.0, // step-estimated distance without GPS
            avgSpeedMps = 2.69,
        )

        // Direction 1: local wearable workout seeded first, GPX imported item merges in
        val mergedFromLocal = VitaBridgeWorkoutAssembler.assemble(
            localItems = listOf(wearableDenseHr),
            hcItems = emptyList(),
            hrPoints = emptyList(),
            importedItems = listOf(gpxLowHr),
            zoneId = zone,
            weekReferenceDate = day,
        ).workouts.single()

        assertEquals(2, mergedFromLocal.mergedSourceCount)
        assertEquals("/tmp/opentracks.gpx", mergedFromLocal.importedTrackPath)
        assertEquals(5_240.0, mergedFromLocal.distanceMeters ?: 0.0, 0.1)
        assertEquals(42.0, mergedFromLocal.elevationGainMeters ?: 0.0, 0.1)
        assertEquals(176, mergedFromLocal.avgCadenceSpm)
        assertEquals(158, mergedFromLocal.avgHeartRate)
        assertEquals(179, mergedFromLocal.maxHeartRate)
        assertEquals(48, mergedFromLocal.hrSeries.size)
        assertEquals("Honor Band 10", mergedFromLocal.hrSourceLabel)

        // Direction 2: GPX imported item first, wearable HC workout merges in
        val hcWearable = wearableDenseHr.copy(
            id = "hc_watch",
            isLocalDb = false,
            localSummaryId = null,
            sourcePackage = "com.heytap.health",
            sourceLabel = "Watch HR",
        )
        val mergedIntoGpx = VitaBridgeWorkoutAssembler.assemble(
            localItems = emptyList(),
            hcItems = listOf(hcWearable),
            hrPoints = emptyList(),
            importedItems = listOf(gpxLowHr),
            zoneId = zone,
            weekReferenceDate = day,
        ).workouts.single()

        assertEquals(2, mergedIntoGpx.mergedSourceCount)
        assertEquals("/tmp/opentracks.gpx", mergedIntoGpx.importedTrackPath)
        assertEquals(5_240.0, mergedIntoGpx.distanceMeters ?: 0.0, 0.1)
        assertEquals(158, mergedIntoGpx.avgHeartRate)
        assertEquals(179, mergedIntoGpx.maxHeartRate)
        assertEquals(48, mergedIntoGpx.hrSeries.size)
        assertEquals("Watch HR", mergedIntoGpx.hrSourceLabel)
    }

    @Test
    fun `external GPX without HR falls back to continuous band HR attachment`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.of(2026, 11, 28)
        val start = day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val end = start + 20 * 60_000L

        val gpxNoHr = WorkoutRawItem(
            id = "import_no_hr",
            title = "Park Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = start,
            endTimeMs = end,
            sourcePackage = "vitabridge.import.gpx",
            sourceLabel = "OpenTracks",
            isLocalDb = false,
            distanceMeters = 3_400.0,
            importedTrackPath = "/tmp/no_hr.gpx",
        )

        val bandContinuous = listOf(128, 136, 144, 152).mapIndexed { i, bpm ->
            WorkoutHrPoint(
                timeMs = start + (i + 1) * 4 * 60_000L,
                bpm = bpm,
                sourceLabel = "Honor Band 10",
                isBandOrigin = true,
            )
        }

        val unified = VitaBridgeWorkoutAssembler.assemble(
            localItems = emptyList(),
            hcItems = emptyList(),
            hrPoints = bandContinuous,
            importedItems = listOf(gpxNoHr),
            zoneId = zone,
            weekReferenceDate = day,
        ).workouts.single()

        assertTrue(unified.hrLinkedByTimeWindow)
        assertEquals("Honor Band 10", unified.hrSourceLabel)
        assertEquals(140, unified.avgHeartRate)
        assertEquals(152, unified.maxHeartRate)
        assertEquals(4, unified.hrSeries.size)
    }

    @Test
    fun `self-written HC copy of imported workout is deduplicated without inflating source count`() {
        val start = Instant.parse("2026-11-28T08:00:00Z").toEpochMilli()
        val end = start + 1_800_000L

        val imported = WorkoutRawItem(
            id = "import_abcd1234",
            title = "Morning Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = start,
            endTimeMs = end,
            sourcePackage = "vitabridge.import.gpx",
            sourceLabel = "OpenTracks",
            isLocalDb = false,
            distanceMeters = 5_000.0,
            importedTrackPath = "/tmp/abcd1234.gpx",
        )
        val hcSelf = WorkoutRawItem(
            id = "hc_self_1",
            title = "Morning Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = start,
            endTimeMs = end,
            sourcePackage = "nodomain.freeyourgadget.vitabridge",
            sourceLabel = "VitaBridge",
            isLocalDb = false,
            hcRecordId = "hc-1",
        )

        val unified = VitaBridgeWorkoutAssembler.assemble(
            localItems = emptyList(),
            hcItems = listOf(hcSelf),
            hrPoints = emptyList(),
            ownPackages = setOf("nodomain.freeyourgadget.vitabridge"),
            importedItems = listOf(imported),
        ).workouts.single()

        assertEquals(1, unified.mergedSourceCount)
        assertEquals("/tmp/abcd1234.gpx", unified.importedTrackPath)
        assertEquals("hc-1", unified.hcRecordId)
    }
}
