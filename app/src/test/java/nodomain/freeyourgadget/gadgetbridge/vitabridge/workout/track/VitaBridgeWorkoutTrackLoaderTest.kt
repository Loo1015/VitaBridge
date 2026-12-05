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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.response.ReadRecordResponse
import androidx.health.connect.client.units.Length
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutRawItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.StandardCharsets
import java.time.Instant

class VitaBridgeWorkoutTrackLoaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun workoutStub(
        importedTrackPath: String? = null,
        hcRecordId: String? = null,
        isLocalDb: Boolean = false,
        localSummaryId: Long? = null,
        startTimeMs: Long = 1_700_000_000_000L,
        endTimeMs: Long = 1_700_000_600_000L,
    ) = UnifiedWorkout(
        id = "w1",
        title = "Outdoor Run",
        category = WorkoutCategory.RUNNING,
        startTimeMs = startTimeMs,
        endTimeMs = endTimeMs,
        durationMinutes = 10,
        sourcePackage = "de.dennisguse.opentracks",
        sourceLabel = "OpenTracks",
        isLocalDb = isLocalDb,
        localSummaryId = localSummaryId,
        localDeviceAddress = null,
        mergedSourceCount = 1,
        avgHeartRate = null,
        maxHeartRate = null,
        hrSeries = emptyList(),
        hrSourceLabel = null,
        hrLinkedByTimeWindow = false,
        activeCaloriesKcal = 120,
        distanceMeters = null,
        avgSpeedMps = null,
        elevationGainMeters = null,
        hcRecordId = hcRecordId,
        importedTrackPath = importedTrackPath,
    )

    @Test
    fun `parses OpenTracks and Strava GPX extensions including gpxtpx hr and cad`() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="OpenTracks"
                 xmlns="http://www.topografix.com/GPX/1/1"
                 xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">
              <trk>
                <name>Morning Run</name>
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
                  <trkpt lat="31.242091" lon="121.473700">
                    <ele>24.0</ele>
                    <time>2026-11-28T08:06:36Z</time>
                    <extensions>
                      <gpxtpx:TrackPointExtension>
                        <gpxtpx:hr>160</gpxtpx:hr>
                        <gpxtpx:cad>178</gpxtpx:cad>
                      </gpxtpx:TrackPointExtension>
                    </extensions>
                  </trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val samples = VitaBridgeWorkoutTrackLoader.parseGpxTrackSamples(gpx)
        assertEquals(3, samples.size)
        assertEquals(142, samples[0].heartRateBpm)
        assertEquals(172, samples[0].cadenceSpm)
        assertEquals(158, samples[1].heartRateBpm)
        assertEquals(176, samples[1].cadenceSpm)

        val file = tempFolder.newFile("opentracks_run.gpx")
        file.writeBytes(gpx)
        val context = mockk<Context>(relaxed = true)
        val result = runBlocking {
            VitaBridgeWorkoutTrackLoader.loadTrack(context, workoutStub(importedTrackPath = file.absolutePath))
        }
        assertTrue(result is TrackLoadResult.Loaded)
        val summary = (result as TrackLoadResult.Loaded).summary
        assertEquals(1300.0, summary.totalDistanceMeters, 15.0)
        assertEquals(396, summary.movingDurationSeconds)
        assertEquals(175, summary.avgCadenceSpm)
        assertEquals(12.0, summary.elevationGainMeters, 0.1)
        assertEquals(2, summary.splits.size)
        assertEquals(150, summary.splits[0].avgHeartRateBpm)
        assertEquals(160, summary.splits[1].avgHeartRateBpm)
    }

    @Test
    fun `parses plain hr and cad extension tags without namespace`() {
        val gpx = """
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
              <trk>
                <trkseg>
                  <trkpt lat="31.2304" lon="121.4737">
                    <time>2026-11-28T08:00:00Z</time>
                    <extensions><hr>144</hr><cad>168</cad></extensions>
                  </trkpt>
                  <trkpt lat="31.2314" lon="121.4737">
                    <time>2026-11-28T08:00:35Z</time>
                    <extensions><hr>152</hr><cad>170</cad></extensions>
                  </trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val samples = VitaBridgeWorkoutTrackLoader.parseGpxTrackSamples(gpx)
        assertEquals(2, samples.size)
        assertEquals(144, samples[0].heartRateBpm)
        assertEquals(168, samples[0].cadenceSpm)
        assertEquals(152, samples[1].heartRateBpm)
        assertEquals(170, samples[1].cadenceSpm)
    }

    @Test
    fun `analyzeExerciseRoute and ConsentRequired map cleanly`() {
        val t0 = Instant.parse("2026-11-28T08:00:00Z")
        val t1 = t0.plusSeconds(300)
        val route = ExerciseRoute(
            listOf(
                ExerciseRoute.Location(
                    time = t0,
                    latitude = 31.2304,
                    longitude = 121.4737,
                    altitude = Length.meters(10.0),
                ),
                ExerciseRoute.Location(
                    time = t1,
                    latitude = 31.239393,
                    longitude = 121.4737,
                    altitude = Length.meters(25.0),
                ),
            )
        )

        val summary = VitaBridgeWorkoutTrackLoader.analyzeExerciseRoute(route, WorkoutCategory.RUNNING)
        assertNotNull(summary)
        summary!!
        assertEquals(1000.0, summary.totalDistanceMeters, 10.0)
        assertEquals(300, summary.movingDurationSeconds)
        assertEquals(15.0, summary.elevationGainMeters, 0.1)

        val consentMapped = VitaBridgeWorkoutTrackLoader.mapExerciseRouteResult(
            result = ExerciseRouteResult.ConsentRequired(),
            hcSessionId = "hc-session-42",
            category = WorkoutCategory.RUNNING,
        )
        assertEquals(TrackLoadResult.ConsentRequired("hc-session-42"), consentMapped)

        val noDataMapped = VitaBridgeWorkoutTrackLoader.mapExerciseRouteResult(
            result = ExerciseRouteResult.NoData(),
            hcSessionId = "hc-session-42",
            category = WorkoutCategory.RUNNING,
        )
        assertEquals(TrackLoadResult.Unavailable, noDataMapped)
    }

    @Test
    fun `loadHealthConnectTrack enriches route with band HR within 90s and handles ConsentRequired`() {
        val t0 = Instant.parse("2026-11-28T08:00:00Z")
        val t1 = t0.plusSeconds(300)
        val route = ExerciseRoute(
            listOf(
                ExerciseRoute.Location(time = t0, latitude = 31.2304, longitude = 121.4737),
                ExerciseRoute.Location(time = t1, latitude = 31.239393, longitude = 121.4737),
            )
        )

        val recordWithData = mockk<ExerciseSessionRecord> {
            every { startTime } returns t0
            every { endTime } returns t1
            every { exerciseRouteResult } returns ExerciseRouteResult.Data(route)
        }
        val responseWithData = mockk<ReadRecordResponse<ExerciseSessionRecord>> {
            every { record } returns recordWithData
        }
        val client = mockk<HealthConnectClient> {
            coEvery { permissionController.getGrantedPermissions() } returns setOf(
                HealthPermission.getReadPermission(ExerciseSessionRecord::class)
            )
            coEvery { readRecord(ExerciseSessionRecord::class, "hc-1") } returns responseWithData
        }

        val loaded = runBlocking {
            VitaBridgeWorkoutTrackLoader.loadHealthConnectTrack(
                client = client,
                hcSessionId = "hc-1",
                category = WorkoutCategory.RUNNING,
                loadLocalHr = {
                    listOf(
                        (t0.toEpochMilli() + 20_000L) to 146,
                        (t1.toEpochMilli() - 10_000L) to 164,
                    )
                },
            )
        }
        assertTrue(loaded is TrackLoadResult.Loaded)
        val summary = (loaded as TrackLoadResult.Loaded).summary
        assertEquals(1, summary.splits.size)
        assertEquals(155, summary.splits[0].avgHeartRateBpm)

        val consentRecord = mockk<ExerciseSessionRecord> {
            every { exerciseRouteResult } returns ExerciseRouteResult.ConsentRequired()
        }
        val consentResp = mockk<ReadRecordResponse<ExerciseSessionRecord>> {
            every { record } returns consentRecord
        }
        coEvery { client.readRecord(ExerciseSessionRecord::class, "hc-2") } returns consentResp

        val consentResult = runBlocking {
            VitaBridgeWorkoutTrackLoader.loadHealthConnectTrack(
                client = client,
                hcSessionId = "hc-2",
                category = WorkoutCategory.RUNNING,
            )
        }
        assertEquals(TrackLoadResult.ConsentRequired("hc-2"), consentResult)
    }

    @Test
    fun `corrupt empty or missing files return empty samples and Unavailable`() {
        assertTrue(VitaBridgeWorkoutTrackLoader.parseGpxTrackSamples(ByteArray(0)).isEmpty())
        assertTrue(VitaBridgeWorkoutTrackLoader.parseGpxTrackSamples("not xml at all".toByteArray()).isEmpty())
        assertTrue(
            VitaBridgeWorkoutTrackLoader.parseGpxTrackSamples(
                "<?xml version=\"1.0\"?><gpx><trk><trkseg><trkpt lat=\"bad\"></trkpt></trkseg></trk></gpx>"
                    .toByteArray()
            ).isEmpty()
        )
        assertTrue(VitaBridgeWorkoutTrackLoader.parseFitTrackSamples(byteArrayOf(1, 2, 3, 4)).isEmpty())
        assertNull(VitaBridgeWorkoutTrackLoader.analyzeExerciseRoute(ExerciseRoute(emptyList()), WorkoutCategory.RUNNING))

        val emptyFile = tempFolder.newFile("empty.gpx")
        val corruptFile = tempFolder.newFile("corrupt.fit")
        corruptFile.writeBytes(byteArrayOf(0x0E, 0x10, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x2E, 0x46, 0x49, 0x54, 0x00, 0x00))

        val context = mockk<Context>(relaxed = true)
        runBlocking {
            assertEquals(
                TrackLoadResult.Unavailable,
                VitaBridgeWorkoutTrackLoader.loadTrack(context, workoutStub(importedTrackPath = emptyFile.absolutePath))
            )
            assertEquals(
                TrackLoadResult.Unavailable,
                VitaBridgeWorkoutTrackLoader.loadTrack(context, workoutStub(importedTrackPath = corruptFile.absolutePath))
            )
            assertEquals(
                TrackLoadResult.Unavailable,
                VitaBridgeWorkoutTrackLoader.loadTrack(context, workoutStub(importedTrackPath = "/non/existent/track.gpx"))
            )
            assertEquals(
                TrackLoadResult.Unavailable,
                VitaBridgeWorkoutTrackLoader.loadTrack(context, workoutStub())
            )
        }
    }

    @Test
    fun `assembler preserves hcRecordId importedTrackPath and avgCadenceSpm through merging`() {
        val local = WorkoutRawItem(
            id = "local_1",
            title = "Outdoor Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = 1_700_000_000_000L,
            endTimeMs = 1_700_001_800_000L,
            sourcePackage = "nodomain.freeyourgadget.vitabridge",
            sourceLabel = "Honor Band",
            isLocalDb = true,
            localSummaryId = 1L,
            avgCadenceSpm = 174,
        )
        val hc = WorkoutRawItem(
            id = "hc_abc",
            title = "Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = 1_700_000_060_000L,
            endTimeMs = 1_700_001_740_000L,
            sourcePackage = "com.strava",
            sourceLabel = "Strava",
            isLocalDb = false,
            hcRecordId = "hc-uuid-123",
            importedTrackPath = "/tmp/run.gpx",
        )

        val unified = VitaBridgeWorkoutAssembler.assemble(
            localItems = listOf(local),
            hcItems = listOf(hc),
            hrPoints = emptyList(),
            ownPackages = setOf("nodomain.freeyourgadget.vitabridge"),
        ).workouts.single()

        assertEquals("hc-uuid-123", unified.hcRecordId)
        assertEquals("/tmp/run.gpx", unified.importedTrackPath)
        assertEquals(174, unified.avgCadenceSpm)
    }
}
