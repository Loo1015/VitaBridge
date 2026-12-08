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

import android.app.Application
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.response.ReadRecordResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.model.Spo2Sample
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager.HealthConnectDataType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.Spo2Syncer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VitaBridgeHealthConnectMaintenanceTest {

    @Test
    fun calibrationScopeDeletesFiveRecordClassesWithoutDeletingWeightAndRebuildsBothCursors() = runBlocking {
        val classes = listOf(
            BodyFatRecord::class, BodyWaterMassRecord::class, LeanBodyMassRecord::class,
            BoneMassRecord::class, BasalMetabolicRateRecord::class,
        )
        val client = FakeClient(granted = (classes + WeightRecord::class).mapTo(HashSet()) {
            HealthPermission.getWritePermission(it)
        })
        val scope = VitaBridgeHealthConnectMaintenance.RebuildScope.BODY_COMPOSITION_AND_BMR
        val dataTypes = setOf(HealthConnectDataType.BODY_COMPOSITION, HealthConnectDataType.BASAL_METABOLIC_RATE)
        val report = VitaBridgeHealthConnectMaintenance.deleteOwnedRecordsAndResetCursors(
            context = RuntimeEnvironment.getApplication(),
            healthConnectClient = client,
            scope = scope,
            resetLocalCursors = { assertEquals(dataTypes, it) },
        )
        assertEquals(classes, client.deletedTypes)
        assertEquals(dataTypes, report.resetDataTypes)
        assertEquals(dataTypes, report.reexportDataTypes)
    }

    @Test
    @Config(application = GBTestApplication::class)
    fun enqueueCalibrationResyncReplacesTheExistingJobWithARebuildRequest() {
        val app = RuntimeEnvironment.getApplication()
        GBApplication.getPrefs().preferences.edit()
            .putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, true)
            .putStringSet(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION, setOf("00:11:22:33:44:55"))
            .commit()
        val manager = mockk<WorkManager>()
        val work = slot<OneTimeWorkRequest>()
        mockkObject(WorkManager.Companion)
        try {
            every { WorkManager.getInstance(app) } returns manager
            every {
                manager.enqueueUniqueWork(
                    VitaBridgeHealthConnectMaintenance.BODY_COMP_RESYNC_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    capture(work),
                )
            } returns mockk()
            assertTrue(VitaBridgeHealthConnectMaintenance.enqueueBodyCompositionResync(app))
            val spec = work.captured.workSpec
            assertEquals(HealthConnectSyncWorker::class.java.name, spec.workerClassName)
            assertEquals(
                VitaBridgeHealthConnectMaintenance.RebuildScope.BODY_COMPOSITION_AND_BMR.name,
                spec.input.getString(HealthConnectSyncWorker.INPUT_REBUILD_SCOPE),
            )
            verify(exactly = 1) { manager.enqueueUniqueWork(any(), ExistingWorkPolicy.REPLACE, any<OneTimeWorkRequest>()) }
        } finally {
            unmockkObject(WorkManager.Companion)
        }
    }

    @Test
    fun calibrationScopeReexportsOnlyTypesWithGrantedClassesWithoutResettingPartialCursors() = runBlocking {
        val scope = VitaBridgeHealthConnectMaintenance.RebuildScope.BODY_COMPOSITION_AND_BMR
        for (recordClass in listOf(BodyFatRecord::class, BasalMetabolicRateRecord::class)) {
            val client = FakeClient(granted = setOf(HealthPermission.getWritePermission(recordClass)))
            val report = VitaBridgeHealthConnectMaintenance.deleteOwnedRecordsAndResetCursors(
                context = RuntimeEnvironment.getApplication(),
                healthConnectClient = client,
                scope = scope,
                resetLocalCursors = {},
            )
            assertEquals(listOf(recordClass), client.deletedTypes)
            val types = if (recordClass == BasalMetabolicRateRecord::class) scope.dataTypes
                else setOf(HealthConnectDataType.BODY_COMPOSITION)
            assertEquals(types, report.reexportDataTypes)
            assertTrue(HealthConnectDataType.BODY_COMPOSITION !in report.resetDataTypes)
        }
    }

    @Test
    fun deleteOwnedRecords_bodyWeightScope_deletesOnlyPermittedTypes_continuesOnFailure_andResetsMatchingCursors() = runBlocking {
        val granted = setOf(
            HealthPermission.getWritePermission(WeightRecord::class),
            HealthPermission.getWritePermission(BodyFatRecord::class),
            HealthPermission.getWritePermission(LeanBodyMassRecord::class),
            HealthPermission.getWritePermission(SleepSessionRecord::class), // outside BODY_WEIGHT scope!
        )
        val client = FakeClient(
            granted = granted,
            failingTypes = setOf(BodyFatRecord::class),
        )
        var resetTypes: Set<HealthConnectDataType>? = null
        val fixedNow = Instant.ofEpochSecond(1_765_000_000L)

        val report = VitaBridgeHealthConnectMaintenance.deleteOwnedRecordsAndResetCursors(
            context = RuntimeEnvironment.getApplication(),
            healthConnectClient = client,
            scope = VitaBridgeHealthConnectMaintenance.RebuildScope.BODY_WEIGHT,
            nowProvider = { fixedNow },
            resetLocalCursors = { resetTypes = it },
        )

        assertEquals(2, report.clearedRecordTypes)
        assertEquals(1, report.failedRecordTypes)
        assertEquals(3, report.skippedUnpermittedTypes) // water, bone, bmr
        assertEquals(
            listOf(WeightRecord::class, BodyFatRecord::class, LeanBodyMassRecord::class),
            client.deletedTypes,
        )
        assertEquals(setOf(HealthConnectDataType.WEIGHT), resetTypes)
        assertEquals(setOf(HealthConnectDataType.BODY_COMPOSITION), report.failedDataTypes)
        assertEquals(setOf(HealthConnectDataType.BASAL_METABOLIC_RATE), report.skippedDataTypes)
        assertEquals(setOf(HealthConnectDataType.WEIGHT), report.resetDataTypes)
        // LeanBodyMassRecord inside BODY_COMPOSITION was cleared -> must still re-export!
        assertEquals(
            setOf(HealthConnectDataType.WEIGHT, HealthConnectDataType.BODY_COMPOSITION),
            report.reexportDataTypes,
        )
        assertTrue(SleepSessionRecord::class !in client.deletedTypes)
        assertTrue(BasalMetabolicRateRecord::class !in client.deletedTypes)
    }

    @Test
    fun deleteOwnedRecords_unpermittedSleep_doesNotResetCursorOrReexport() = runBlocking {
        val client = FakeClient(granted = emptySet())
        var resetCalled = false

        val report = VitaBridgeHealthConnectMaintenance.deleteOwnedRecordsAndResetCursors(
            context = RuntimeEnvironment.getApplication(),
            healthConnectClient = client,
            scope = VitaBridgeHealthConnectMaintenance.RebuildScope.SLEEP,
            resetLocalCursors = { resetCalled = true },
        )

        assertEquals(0, report.clearedRecordTypes)
        assertEquals(1, report.skippedUnpermittedTypes)
        assertEquals(0, report.failedRecordTypes)
        assertEquals(setOf(HealthConnectDataType.SLEEP), report.skippedDataTypes)
        assertTrue(report.resetDataTypes.isEmpty())
        assertTrue(report.reexportDataTypes.isEmpty())
        assertTrue(!resetCalled)
    }

    @Test
    fun deleteOwnedRecords_sleepFailure_doesNotResetSleepCursorOrSessionRows() = runBlocking {
        val granted = setOf(HealthPermission.getWritePermission(SleepSessionRecord::class))
        val client = FakeClient(
            granted = granted,
            failingTypes = setOf(SleepSessionRecord::class),
        )
        var resetCalled = false

        val report = VitaBridgeHealthConnectMaintenance.deleteOwnedRecordsAndResetCursors(
            context = RuntimeEnvironment.getApplication(),
            healthConnectClient = client,
            scope = VitaBridgeHealthConnectMaintenance.RebuildScope.SLEEP,
            resetLocalCursors = { resetCalled = true },
        )

        assertEquals(0, report.clearedRecordTypes)
        assertEquals(1, report.failedRecordTypes)
        assertEquals(setOf(HealthConnectDataType.SLEEP), report.failedDataTypes)
        assertTrue(report.resetDataTypes.isEmpty())
        assertTrue(!resetCalled)
    }

    @Test
    fun deleteOwnedRecords_sleepScope_touchesOnlySleepSessionRecord() = runBlocking {
        val granted = setOf(
            HealthPermission.getWritePermission(SleepSessionRecord::class),
            HealthPermission.getWritePermission(WeightRecord::class),
        )
        val client = FakeClient(granted = granted)
        var resetTypes: Set<HealthConnectDataType>? = null

        val report = VitaBridgeHealthConnectMaintenance.deleteOwnedRecordsAndResetCursors(
            context = RuntimeEnvironment.getApplication(),
            healthConnectClient = client,
            scope = VitaBridgeHealthConnectMaintenance.RebuildScope.SLEEP,
            resetLocalCursors = { resetTypes = it },
        )

        assertEquals(1, report.clearedRecordTypes)
        assertEquals(0, report.skippedUnpermittedTypes)
        assertEquals(0, report.failedRecordTypes)
        assertEquals(listOf(SleepSessionRecord::class), client.deletedTypes)
        assertEquals(setOf(HealthConnectDataType.SLEEP), resetTypes)
    }

    @Test
    fun spo2Syncer_preservesDeterministicClientRecordIdAcrossRecordingMethods() {
        val device = Device(manufacturer = "Acme", model = "Band", type = Device.TYPE_FITNESS_BAND)
        val base = Metadata.autoRecorded(
            device = device,
            clientRecordId = "gb-oxygensaturation-Acme-Band-1765000000000",
            clientRecordVersion = 42L,
        )
        for (mode in listOf(Spo2Sample.Type.MANUAL, Spo2Sample.Type.AUTOMATIC, Spo2Sample.Type.UNKNOWN)) {
            val sample = object : Spo2Sample {
                override fun getTimestamp(): Long = 1_765_000_000_000L
                override fun getSpo2(): Int = 98
                override fun getType(): Spo2Sample.Type = mode
            }
            val rec = Spo2Syncer.convertSample(sample, ZoneOffset.UTC, base, "Band")
            assertNotNull(rec)
            assertEquals("gb-oxygensaturation-Acme-Band-1765000000000", rec!!.metadata.clientRecordId)
            assertEquals(42L, rec.metadata.clientRecordVersion)
        }
    }

    private class FakeClient(
        private val granted: Set<String>,
        private val failingTypes: Set<KClass<out Record>> = emptySet(),
    ) : HealthConnectClient {
        val deletedTypes = mutableListOf<KClass<out Record>>()

        override val permissionController: PermissionController = object : PermissionController {
            override suspend fun getGrantedPermissions(): Set<String> = granted
            override suspend fun revokeAllPermissions() {}
        }

        override suspend fun deleteRecords(recordType: KClass<out Record>, timeRangeFilter: TimeRangeFilter) {
            deletedTypes.add(recordType)
            if (recordType in failingTypes) throw IllegalStateException("simulated failure")
        }

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse = throw NotImplementedError()
        override suspend fun updateRecords(records: List<Record>) = throw NotImplementedError()
        override suspend fun deleteRecords(recordType: KClass<out Record>, recordIdsList: List<String>, clientRecordIdsList: List<String>) = throw NotImplementedError()
        override suspend fun <T : Record> readRecord(recordType: KClass<T>, recordId: String): ReadRecordResponse<T> = throw NotImplementedError()
        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> = throw NotImplementedError()
        override suspend fun aggregate(request: AggregateRequest): AggregationResult = throw NotImplementedError()
        override suspend fun aggregateGroupByDuration(request: AggregateGroupByDurationRequest): List<AggregationResultGroupedByDuration> = throw NotImplementedError()
        override suspend fun aggregateGroupByPeriod(request: AggregateGroupByPeriodRequest): List<AggregationResultGroupedByPeriod> = throw NotImplementedError()
        override suspend fun getChangesToken(request: ChangesTokenRequest): String = throw NotImplementedError()
        override suspend fun getChanges(changesToken: String): ChangesResponse = throw NotImplementedError()
    }
}
