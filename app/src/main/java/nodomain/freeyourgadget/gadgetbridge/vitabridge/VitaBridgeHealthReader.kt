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
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

/**
 * Incremental reader over Health Connect using Changes API with clean lookback backfill
 * on first sync or when a ChangesToken expires.
 */
class VitaBridgeHealthReader(
    private val client: HealthConnectClient,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val nowProvider: () -> Instant = { Instant.now() }
) {
    data class ReadResult(
        val syncPayload: SyncPayload?,
        val grantedRecordTypeCount: Int,
        val missingReadPermissions: Boolean
    )

    /** Counts recent records from other apps without changing any export cursor. */
    suspend fun countRecentExternalRecords(packageName: String, lookbackDays: Int): Int {
        val granted = client.permissionController.getGrantedPermissions()
        val now = nowProvider()
        val range = TimeRangeFilter.between(now.minusSeconds(lookbackDays.coerceIn(1, 30) * 86_400L), now)
        var count = 0
        for (type in SUPPORTED_RECORD_TYPES) {
            if (HealthPermission.getReadPermission(type) in granted) {
                readAllPages(type, range) { record ->
                    if (record.metadata.dataOrigin.packageName != packageName) count++
                }
            }
        }
        return count
    }

    suspend fun readDelta(
        storedToken: String?,
        lookbackDays: Int
    ): ReadResult {
        val grantedPermissions = client.permissionController.getGrantedPermissions()
        val authorizedTypes = SUPPORTED_RECORD_TYPES.filter {
            HealthPermission.getReadPermission(it) in grantedPermissions
        }.toSet()

        if (authorizedTypes.isEmpty()) {
            LOG.warn("No Health Connect READ_* permissions granted; skipping VitaBridge HC read")
            return ReadResult(
                syncPayload = null,
                grantedRecordTypeCount = 0,
                missingReadPermissions = true
            )
        }

        val now = nowProvider()
        if (!storedToken.isNullOrBlank()) {
            val incrementalResult = tryReadIncremental(storedToken, now)
            if (incrementalResult != null) {
                return ReadResult(
                    syncPayload = incrementalResult,
                    grantedRecordTypeCount = authorizedTypes.size,
                    missingReadPermissions = false
                )
            }
            LOG.info("Health Connect ChangesToken expired or invalid; falling back to backfill")
        }

        val windowStart = now.minusSeconds(lookbackDays.coerceIn(1, 30) * 86400L)
        val backfillPayload = readBackfill(authorizedTypes, windowStart, now)
        return ReadResult(
            syncPayload = backfillPayload,
            grantedRecordTypeCount = authorizedTypes.size,
            missingReadPermissions = false
        )
    }

    private suspend fun tryReadIncremental(
        startToken: String,
        windowEnd: Instant
    ): SyncPayload? {
        val builder = VitaBridgeRecordMapper.Builder(zoneId)
        val deletions = mutableListOf<DeletionEntry>()
        var currentToken = startToken

        while (true) {
            val response = client.getChanges(currentToken)
            if (response.changesTokenExpired) {
                return null
            }
            for (change in response.changes) {
                when (change) {
                    is UpsertionChange -> builder.add(change.record)
                    is DeletionChange -> deletions.add(DeletionEntry(hcId = change.recordId))
                }
            }
            currentToken = response.nextChangesToken
            if (!response.hasMore) {
                break
            }
        }

        return SyncPayload(
            mode = MODE_INCREMENTAL,
            windowStart = null,
            windowEnd = VitaBridgeJson.formatTimestamp(windowEnd, zoneId),
            hcTokenBefore = startToken,
            hcTokenAfter = currentToken,
            records = builder.build(),
            deletions = deletions.toList()
        )
    }

    private suspend fun readBackfill(
        authorizedTypes: Set<KClass<out Record>>,
        windowStart: Instant,
        windowEnd: Instant
    ): SyncPayload {
        // Acquire the ChangesToken before enumerating slices so concurrent writes are not missed.
        val nextToken = client.getChangesToken(
            ChangesTokenRequest(recordTypes = authorizedTypes)
        )

        val builder = VitaBridgeRecordMapper.Builder(zoneId)
        val filter = TimeRangeFilter.between(windowStart, windowEnd)

        for (recordClass in authorizedTypes) {
            readAllPages(recordClass, filter) { builder.add(it) }
        }

        return SyncPayload(
            mode = MODE_BACKFILL,
            windowStart = VitaBridgeJson.formatTimestamp(windowStart, zoneId),
            windowEnd = VitaBridgeJson.formatTimestamp(windowEnd, zoneId),
            hcTokenBefore = null,
            hcTokenAfter = nextToken,
            records = builder.build(),
            deletions = emptyList()
        )
    }

    /**
     * Acquires a fresh incremental ChangesToken covering all currently granted read record types
     * without scanning historical records (returns `null` when no read permissions are granted).
     */
    suspend fun acquireChangesToken(): String? {
        val grantedPermissions = client.permissionController.getGrantedPermissions()
        val authorizedTypes = SUPPORTED_RECORD_TYPES.filter {
            HealthPermission.getReadPermission(it) in grantedPermissions
        }.toSet()
        if (authorizedTypes.isEmpty()) return null
        return client.getChangesToken(ChangesTokenRequest(recordTypes = authorizedTypes))
    }

    /**
     * Reads authorized Health Connect records inside [windowStart]..[windowEnd] without touching
     * any incremental ChangesToken cursor (used by reverse-chronological cloud backfill slices).
     */
    suspend fun readWindow(
        windowStart: Instant,
        windowEnd: Instant,
    ): SyncRecords? {
        if (!windowStart.isBefore(windowEnd)) return SyncRecords()
        val grantedPermissions = client.permissionController.getGrantedPermissions()
        val authorizedTypes = SUPPORTED_RECORD_TYPES.filter {
            HealthPermission.getReadPermission(it) in grantedPermissions
        }.toSet()
        if (authorizedTypes.isEmpty()) return null
        val builder = VitaBridgeRecordMapper.Builder(zoneId)
        val filter = TimeRangeFilter.between(windowStart, windowEnd)
        for (recordClass in authorizedTypes) {
            runCatching { readAllPages(recordClass, filter) { builder.add(it) } }
                .onFailure { LOG.debug("Failed reading HC window for {}", recordClass.simpleName, it) }
        }
        return builder.build()
    }

    private suspend fun <T : Record> readAllPages(
        recordClass: KClass<T>,
        filter: TimeRangeFilter,
        onRecord: (T) -> Unit
    ) {
        var pageToken: String? = null
        do {
            val response = client.readRecords(
                ReadRecordsRequest(
                    recordType = recordClass,
                    timeRangeFilter = filter,
                    pageToken = pageToken
                )
            )
            response.records.forEach(onRecord)
            pageToken = response.pageToken?.takeIf { it.isNotBlank() }
        } while (pageToken != null)
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeHealthReader::class.java)
        const val MODE_INCREMENTAL = "incremental"
        const val MODE_BACKFILL = "backfill"

        val SUPPORTED_RECORD_TYPES: List<KClass<out Record>> = listOf(
            WeightRecord::class,
            BodyFatRecord::class,
            BodyWaterMassRecord::class,
            LeanBodyMassRecord::class,
            BoneMassRecord::class,
            BasalMetabolicRateRecord::class,
            SleepSessionRecord::class,
            HeartRateRecord::class,
            RestingHeartRateRecord::class,
            HeartRateVariabilityRmssdRecord::class,
            OxygenSaturationRecord::class,
            StepsRecord::class,
            ExerciseSessionRecord::class,
            ActiveCaloriesBurnedRecord::class,
            TotalCaloriesBurnedRecord::class,
            DistanceRecord::class,
            BloodPressureRecord::class,
            BloodGlucoseRecord::class,
            BodyTemperatureRecord::class,
            SkinTemperatureRecord::class,
            RespiratoryRateRecord::class,
            Vo2MaxRecord::class,
            HydrationRecord::class,
            ElevationGainedRecord::class,
            SpeedRecord::class
        )

        fun getRequiredReadPermissions(includeBackgroundRead: Boolean = true): Set<String> {
            val permissions = SUPPORTED_RECORD_TYPES
                .map { HealthPermission.getReadPermission(it) }
                .toMutableSet()
            if (includeBackgroundRead) {
                permissions.add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
            }
            return permissions
        }
    }
}
