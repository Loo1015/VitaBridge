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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class VitaBridgeHealthReaderTest {

    private val shanghaiZone = ZoneId.of("Asia/Shanghai")
    private val offset8 = ZoneOffset.ofHours(8)
    private val now = Instant.parse("2026-11-29T06:00:00Z")

    private fun openGymMetadata(id: String): Metadata = mockk {
        every { this@mockk.id } returns id
        every { dataOrigin } returns DataOrigin("com.opengym.app")
        every { clientRecordId } returns null
    }

    private fun vitaMetadata(id: String, clientId: String? = null): Metadata = mockk {
        every { this@mockk.id } returns id
        every { dataOrigin } returns DataOrigin("nodomain.freeyourgadget.vitabridge")
        every { clientRecordId } returns clientId
    }

    @Test
    fun noPermissions_returnsMissingReadPermissions() = runBlocking {
        val permController = mockk<PermissionController>()
        coEvery { permController.getGrantedPermissions() } returns emptySet()
        val client = mockk<HealthConnectClient>()
        coEvery { client.permissionController } returns permController

        val reader = VitaBridgeHealthReader(client, shanghaiZone) { now }
        val result = reader.readDelta(storedToken = null, lookbackDays = 7)

        assertTrue(result.missingReadPermissions)
        assertNull(result.syncPayload)
        assertEquals(0, result.grantedRecordTypeCount)
    }

    @Test
    fun backfillMode_readsAuthorizedRecordsIncludingOpenGymExercises() = runBlocking {
        val permController = mockk<PermissionController>()
        coEvery { permController.getGrantedPermissions() } returns setOf(
            HealthPermission.getReadPermission(WeightRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        )

        val weightRecord = WeightRecord(
            time = Instant.parse("2026-11-29T00:00:00Z"),
            zoneOffset = offset8,
            weight = Mass.kilograms(70.5),
            metadata = vitaMetadata("hc-w-1", "gb-weight-1")
        )
        val exerciseRecord = ExerciseSessionRecord(
            startTime = Instant.parse("2026-11-29T10:00:00Z"),
            startZoneOffset = offset8,
            endTime = Instant.parse("2026-11-29T11:00:00Z"),
            endZoneOffset = offset8,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            title = "Upper Body",
            notes = "Felt strong",
            segments = listOf(
                ExerciseSegment(
                    startTime = Instant.parse("2026-11-29T10:05:00Z"),
                    endTime = Instant.parse("2026-11-29T10:06:00Z"),
                    segmentType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS,
                    repetitions = 8
                )
            ),
            metadata = openGymMetadata("hc-ex-1")
        )

        val client = mockk<HealthConnectClient>()
        coEvery { client.permissionController } returns permController
        coEvery { client.getChangesToken(any()) } returns "token-fresh-1"
        coEvery { client.readRecords(match<androidx.health.connect.client.request.ReadRecordsRequest<*>> { it.recordType == WeightRecord::class }) } returns
            ReadRecordsResponse(listOf(weightRecord), pageToken = null)
        coEvery { client.readRecords(match<androidx.health.connect.client.request.ReadRecordsRequest<*>> { it.recordType == ExerciseSessionRecord::class }) } returns
            ReadRecordsResponse(listOf(exerciseRecord), pageToken = null)

        val reader = VitaBridgeHealthReader(client, shanghaiZone) { now }
        val result = reader.readDelta(storedToken = null, lookbackDays = 7)

        val sync = result.syncPayload!!
        assertEquals(VitaBridgeHealthReader.MODE_BACKFILL, sync.mode)
        assertEquals("token-fresh-1", sync.hcTokenAfter)
        assertEquals(1, sync.records.weight.size)
        assertEquals(70.5, sync.records.weight.single().weightKg, 1e-4)

        assertEquals(1, sync.records.exerciseSessions.size)
        val ex = sync.records.exerciseSessions.single()
        assertEquals("com.opengym.app", ex.dataOrigin)
        assertEquals("Upper Body", ex.title)
        assertEquals("Felt strong", ex.notes)
        assertEquals(1, ex.segments.size)
        assertEquals(8, ex.segments.single().repetitions)
    }

    @Test
    fun incrementalMode_processesMultiPageChangesAndExpiredFallback() = runBlocking {
        val permController = mockk<PermissionController>()
        coEvery { permController.getGrantedPermissions() } returns setOf(
            HealthPermission.getReadPermission(BodyFatRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class)
        )

        val bodyFat = BodyFatRecord(
            time = Instant.parse("2026-11-29T00:00:00Z"),
            zoneOffset = offset8,
            percentage = Percentage(18.2),
            metadata = vitaMetadata("hc-bf-1", "gb-body_fat-1")
        )

        val client = mockk<HealthConnectClient>()
        coEvery { client.permissionController } returns permController
        coEvery { client.getChanges("tok-1") } returns ChangesResponse(
            changes = listOf(UpsertionChange(bodyFat)),
            nextChangesToken = "tok-2",
            hasMore = true,
            changesTokenExpired = false
        )
        coEvery { client.getChanges("tok-2") } returns ChangesResponse(
            changes = listOf(DeletionChange("hc-old-1")),
            nextChangesToken = "tok-3",
            hasMore = false,
            changesTokenExpired = false
        )

        val reader = VitaBridgeHealthReader(client, shanghaiZone) { now }
        val incremental = reader.readDelta(storedToken = "tok-1", lookbackDays = 7).syncPayload!!

        assertEquals(VitaBridgeHealthReader.MODE_INCREMENTAL, incremental.mode)
        assertEquals("tok-1", incremental.hcTokenBefore)
        assertEquals("tok-3", incremental.hcTokenAfter)
        assertEquals(1, incremental.records.bodyFat.size)
        assertEquals(18.2, incremental.records.bodyFat.single().percentage, 1e-4)
        assertEquals(listOf(DeletionEntry("hc-old-1")), incremental.deletions)

        // Token expiry triggers backfill cleanly
        coEvery { client.getChanges("expired-tok") } returns ChangesResponse(
            changes = emptyList(),
            nextChangesToken = "",
            hasMore = false,
            changesTokenExpired = true
        )
        coEvery { client.getChangesToken(any()) } returns "tok-recovered"
        coEvery { client.readRecords(any<androidx.health.connect.client.request.ReadRecordsRequest<*>>()) } returns
            ReadRecordsResponse(emptyList(), pageToken = null)

        val recovered = reader.readDelta(storedToken = "expired-tok", lookbackDays = 7).syncPayload!!
        assertEquals(VitaBridgeHealthReader.MODE_BACKFILL, recovered.mode)
        assertEquals("tok-recovered", recovered.hcTokenAfter)
    }
}
