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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatStabilizer
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.IdentityHashMap

/**
 * Synchronizes derived BIA body composition metrics (body fat percentage, body water mass,
 * lean body mass, bone mass, and basal metabolic rate) from weight scale impedance samples
 * to Health Connect.
 */
internal object BodyCompositionSyncer : HealthConnectSyncer {
    private val LOG: Logger = LoggerFactory.getLogger(BodyCompositionSyncer::class.java)

    private const val MAX_PLAUSIBLE_MASS_KG = 1000.0
    private const val MIN_PLAUSIBLE_BMR_KCAL = 1.0
    private const val MAX_PLAUSIBLE_BMR_KCAL = 10000.0

    private val PERM_BODY_FAT = HealthPermission.getWritePermission(BodyFatRecord::class)
    private val PERM_BODY_WATER = HealthPermission.getWritePermission(BodyWaterMassRecord::class)
    private val PERM_LEAN_BODY_MASS = HealthPermission.getWritePermission(LeanBodyMassRecord::class)
    private val PERM_BONE_MASS = HealthPermission.getWritePermission(BoneMassRecord::class)
    private val PERM_BMR = HealthPermission.getWritePermission(BasalMetabolicRateRecord::class)

    override suspend fun sync(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>
    ): SyncerStatistics {
        val deviceName = gbDevice.aliasOrName
        val hasAnyPermission = listOf(
            PERM_BODY_FAT,
            PERM_BODY_WATER,
            PERM_LEAN_BODY_MASS,
            PERM_BONE_MASS,
            PERM_BMR
        ).any { it in grantedPermissions }

        if (!hasAnyPermission) {
            LOG.info("Skipping BodyComposition sync for device '$deviceName'; no body composition permissions granted.")
            return SyncerStatistics(recordType = "BodyComposition")
        }

        val samplesWithCompositions: List<Pair<WeightSample, BodyCompositionCalculator.BodyComposition?>> = try {
            GBApplication.acquireDbReadOnly().use { dbInstance ->
                val provider = gbDevice.deviceCoordinator.getWeightSampleProvider(gbDevice, dbInstance.daoSession)
                if (provider == null) {
                    LOG.info("WeightSampleProvider not available for device '$deviceName'.")
                    return SyncerStatistics(recordType = "BodyComposition")
                }
                val lookbackStartMs = (sliceStartBoundary.toEpochMilli() - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS)
                    .coerceAtLeast(0L)
                val contextSamples = provider.getAllSamples(
                    lookbackStartMs,
                    sliceEndBoundary.toEpochMilli()
                )
                val stabilized = VitaBridgeBodyFatStabilizer.stabilizeSamples(dbInstance.daoSession, contextSamples)
                val compositionBySample = IdentityHashMap<WeightSample, BodyCompositionCalculator.BodyComposition?>()
                for (i in contextSamples.indices) {
                    compositionBySample[contextSamples[i]] = stabilized[i].effectiveComposition
                }
                samplesWithinWriteRange(contextSamples, sliceStartBoundary, sliceEndBoundary).map { sample ->
                    sample to compositionBySample[sample]
                }
            }
        } catch (e: Exception) {
            throw SyncException(
                "Error fetching body composition samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.",
                e
            )
        }

        if (samplesWithCompositions.isEmpty()) {
            LOG.info("No body composition samples in slice $sliceStartBoundary to $sliceEndBoundary for '$deviceName'.")
            return SyncerStatistics(recordType = "BodyComposition")
        }

        val recordsToInsert = mutableListOf<Record>()
        var skippedSamples = 0
        var latestSyncedTimestamp: Instant? = null

        for ((sample, composition) in samplesWithCompositions) {
            val timestamp = Instant.ofEpochMilli(sample.timestamp)
            val zoneOffset = offset.rules.getOffset(timestamp)
            val sampleRecords = convertSample(
                sample = sample,
                composition = composition,
                offset = zoneOffset,
                metadata = metadata,
                deviceName = deviceName,
                grantedPermissions = grantedPermissions
            )
            if (sampleRecords.isEmpty()) {
                skippedSamples++
            } else {
                recordsToInsert.addAll(sampleRecords)
                if (latestSyncedTimestamp == null || timestamp.isAfter(latestSyncedTimestamp)) {
                    latestSyncedTimestamp = timestamp
                }
            }
        }

        if (recordsToInsert.isEmpty()) {
            return SyncerStatistics(recordsSkipped = skippedSamples, recordType = "BodyComposition")
        }

        HealthConnectUtils.insertRecords(recordsToInsert, healthConnectClient)
        LOG.info("Successfully inserted ${recordsToInsert.size} BodyComposition record(s) for '$deviceName'.")
        return SyncerStatistics(
            recordsSynced = recordsToInsert.size,
            recordsSkipped = skippedSamples,
            recordType = "BodyComposition",
            latestRecordTimestamp = latestSyncedTimestamp
        )
    }

    internal fun convertSample(
        sample: WeightSample,
        composition: BodyCompositionCalculator.BodyComposition?,
        offset: ZoneOffset,
        metadata: Metadata,
        deviceName: String,
        grantedPermissions: Set<String>
    ): List<Record> {
        if (composition == null) {
            return emptyList()
        }

        val weightKg = sample.weightKg.toDouble()
        if (!weightKg.isFinite() || weightKg <= 0.0 || weightKg > MAX_PLAUSIBLE_MASS_KG) {
            LOG.skipOutOfRange(deviceName, "BodyComposition.weight", weightKg, ">0..$MAX_PLAUSIBLE_MASS_KG kg")
            return emptyList()
        }

        val time = Instant.ofEpochMilli(sample.timestamp)
        val version = System.currentTimeMillis()
        val records = mutableListOf<Record>()

        val bodyFatPercent = composition.bodyFatPercent.toDouble()
        if (PERM_BODY_FAT in grantedPermissions) {
            if (bodyFatPercent.isFinite() && bodyFatPercent > 0.0 && bodyFatPercent < 100.0) {
                records.add(
                    BodyFatRecord(
                        time = time,
                        zoneOffset = offset,
                        percentage = Percentage(bodyFatPercent),
                        metadata = clientRecordMetadata(metadata, "body_fat", sample.timestamp, version)
                    )
                )
            } else {
                LOG.skipOutOfRange(deviceName, "BodyFat", bodyFatPercent, ">0..<100 %")
            }
        }

        val bodyWaterMassKg = weightKg * (composition.bodyWaterPercent.toDouble() / 100.0)
        if (PERM_BODY_WATER in grantedPermissions) {
            if (bodyWaterMassKg.isFinite() && bodyWaterMassKg > 0.0 && bodyWaterMassKg <= MAX_PLAUSIBLE_MASS_KG) {
                records.add(
                    BodyWaterMassRecord(
                        time = time,
                        zoneOffset = offset,
                        mass = Mass.kilograms(bodyWaterMassKg),
                        metadata = clientRecordMetadata(metadata, "body_water_mass", sample.timestamp, version)
                    )
                )
            } else {
                LOG.skipOutOfRange(deviceName, "BodyWaterMass", bodyWaterMassKg, ">0..$MAX_PLAUSIBLE_MASS_KG kg")
            }
        }

        val leanBodyMassKg = weightKg * (1.0 - bodyFatPercent / 100.0)
        if (PERM_LEAN_BODY_MASS in grantedPermissions) {
            if (leanBodyMassKg.isFinite() && leanBodyMassKg > 0.0 && leanBodyMassKg <= MAX_PLAUSIBLE_MASS_KG) {
                records.add(
                    LeanBodyMassRecord(
                        time = time,
                        zoneOffset = offset,
                        mass = Mass.kilograms(leanBodyMassKg),
                        metadata = clientRecordMetadata(metadata, "lean_body_mass", sample.timestamp, version)
                    )
                )
            } else {
                LOG.skipOutOfRange(deviceName, "LeanBodyMass", leanBodyMassKg, ">0..$MAX_PLAUSIBLE_MASS_KG kg")
            }
        }

        val boneMassKg = composition.boneMassKg.toDouble()
        if (PERM_BONE_MASS in grantedPermissions) {
            if (boneMassKg.isFinite() && boneMassKg > 0.0 && boneMassKg <= MAX_PLAUSIBLE_MASS_KG) {
                records.add(
                    BoneMassRecord(
                        time = time,
                        zoneOffset = offset,
                        mass = Mass.kilograms(boneMassKg),
                        metadata = clientRecordMetadata(metadata, "bone_mass", sample.timestamp, version)
                    )
                )
            } else {
                LOG.skipOutOfRange(deviceName, "BoneMass", boneMassKg, ">0..$MAX_PLAUSIBLE_MASS_KG kg")
            }
        }

        val bmrKcal = composition.basalMetabolicRate.toDouble()
        if (PERM_BMR in grantedPermissions) {
            if (bmrKcal.isFinite() && bmrKcal in MIN_PLAUSIBLE_BMR_KCAL..MAX_PLAUSIBLE_BMR_KCAL) {
                records.add(
                    BasalMetabolicRateRecord(
                        time = time,
                        zoneOffset = offset,
                        basalMetabolicRate = Power.kilocaloriesPerDay(bmrKcal),
                        metadata = clientRecordMetadata(metadata, "scale_bmr", sample.timestamp, version)
                    )
                )
            } else {
                LOG.skipOutOfRange(
                    deviceName,
                    "ScaleBasalMetabolicRate",
                    bmrKcal,
                    "$MIN_PLAUSIBLE_BMR_KCAL..$MAX_PLAUSIBLE_BMR_KCAL kcal/day"
                )
            }
        }

        return records
    }
}
