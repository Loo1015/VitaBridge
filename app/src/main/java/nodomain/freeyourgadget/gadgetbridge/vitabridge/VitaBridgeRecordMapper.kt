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

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import java.time.ZoneId

/**
 * Maps Health Connect [Record] instances into VitaBridge v1 DTO collections.
 */
object VitaBridgeRecordMapper {

    class Builder(private val zoneId: ZoneId = ZoneId.systemDefault()) {
        private val weight = mutableListOf<WeightEntry>()
        private val bodyFat = mutableListOf<PercentageEntry>()
        private val bodyWaterMass = mutableListOf<MassEntry>()
        private val leanBodyMass = mutableListOf<MassEntry>()
        private val boneMass = mutableListOf<MassEntry>()
        private val basalMetabolicRate = mutableListOf<BmrEntry>()
        private val sleepSessions = mutableListOf<SleepSessionEntry>()
        private val heartRate = mutableListOf<HeartRateSeriesEntry>()
        private val restingHeartRate = mutableListOf<HeartRatePointEntry>()
        private val hrvRmssd = mutableListOf<HrvEntry>()
        private val spo2 = mutableListOf<PercentageEntry>()
        private val steps = mutableListOf<StepsEntry>()
        private val exerciseSessions = mutableListOf<ExerciseSessionEntry>()
        private val activeCaloriesBurned = mutableListOf<CaloriesEntry>()
        private val totalCaloriesBurned = mutableListOf<CaloriesEntry>()
        private val distance = mutableListOf<DistanceEntry>()

        fun add(record: Record) {
            val meta = record.metadata
            val hcId = meta.id
            val clientRecordId = meta.clientRecordId
            val origin = meta.dataOrigin.packageName

            when (record) {
                is WeightRecord -> weight.add(
                    WeightEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        weightKg = record.weight.inKilograms
                    )
                )
                is BodyFatRecord -> bodyFat.add(
                    PercentageEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        percentage = record.percentage.value
                    )
                )
                is BodyWaterMassRecord -> bodyWaterMass.add(
                    MassEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        massKg = record.mass.inKilograms
                    )
                )
                is LeanBodyMassRecord -> leanBodyMass.add(
                    MassEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        massKg = record.mass.inKilograms
                    )
                )
                is BoneMassRecord -> boneMass.add(
                    MassEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        massKg = record.mass.inKilograms
                    )
                )
                is BasalMetabolicRateRecord -> basalMetabolicRate.add(
                    BmrEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        kcalPerDay = record.basalMetabolicRate.inKilocaloriesPerDay
                    )
                )
                is SleepSessionRecord -> sleepSessions.add(
                    SleepSessionEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        title = record.title,
                        notes = record.notes,
                        stages = record.stages.map { stage ->
                            SleepStageEntry(
                                startTime = VitaBridgeJson.formatTimestamp(stage.startTime, zoneId, record.startZoneOffset),
                                endTime = VitaBridgeJson.formatTimestamp(stage.endTime, zoneId, record.endZoneOffset),
                                stage = stage.stage
                            )
                        }
                    )
                )
                is HeartRateRecord -> heartRate.add(
                    HeartRateSeriesEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        samples = record.samples.map { sample ->
                            HeartRateSampleEntry(
                                time = VitaBridgeJson.formatTimestamp(sample.time, zoneId, record.startZoneOffset),
                                bpm = sample.beatsPerMinute
                            )
                        }
                    )
                )
                is RestingHeartRateRecord -> restingHeartRate.add(
                    HeartRatePointEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        bpm = record.beatsPerMinute
                    )
                )
                is HeartRateVariabilityRmssdRecord -> hrvRmssd.add(
                    HrvEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        rmssdMs = record.heartRateVariabilityMillis
                    )
                )
                is OxygenSaturationRecord -> spo2.add(
                    PercentageEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        percentage = record.percentage.value
                    )
                )
                is StepsRecord -> steps.add(
                    StepsEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        count = record.count
                    )
                )
                is ExerciseSessionRecord -> exerciseSessions.add(
                    ExerciseSessionEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        exerciseType = record.exerciseType,
                        title = record.title,
                        notes = record.notes,
                        segments = record.segments.map { segment ->
                            ExerciseSegmentEntry(
                                startTime = VitaBridgeJson.formatTimestamp(segment.startTime, zoneId, record.startZoneOffset),
                                endTime = VitaBridgeJson.formatTimestamp(segment.endTime, zoneId, record.endZoneOffset),
                                segmentType = segment.segmentType,
                                repetitions = segment.repetitions
                            )
                        }
                    )
                )
                is ActiveCaloriesBurnedRecord -> activeCaloriesBurned.add(
                    CaloriesEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        kcal = record.energy.inKilocalories
                    )
                )
                is TotalCaloriesBurnedRecord -> totalCaloriesBurned.add(
                    CaloriesEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        kcal = record.energy.inKilocalories
                    )
                )
                is DistanceRecord -> distance.add(
                    DistanceEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        meters = record.distance.inMeters
                    )
                )
            }
        }

        fun build(): SyncRecords = SyncRecords(
            weight = weight.toList(),
            bodyFat = bodyFat.toList(),
            bodyWaterMass = bodyWaterMass.toList(),
            leanBodyMass = leanBodyMass.toList(),
            boneMass = boneMass.toList(),
            basalMetabolicRate = basalMetabolicRate.toList(),
            sleepSessions = sleepSessions.toList(),
            heartRate = heartRate.toList(),
            restingHeartRate = restingHeartRate.toList(),
            hrvRmssd = hrvRmssd.toList(),
            spo2 = spo2.toList(),
            steps = steps.toList(),
            exerciseSessions = exerciseSessions.toList(),
            activeCaloriesBurned = activeCaloriesBurned.toList(),
            totalCaloriesBurned = totalCaloriesBurned.toList(),
            distance = distance.toList()
        )
    }
}
