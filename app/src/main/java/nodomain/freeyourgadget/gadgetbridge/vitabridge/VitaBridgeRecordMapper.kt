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
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRouteResult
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
        private val bloodPressure = mutableListOf<BloodPressureEntry>()
        private val bloodGlucose = mutableListOf<BloodGlucoseEntry>()
        private val bodyTemperature = mutableListOf<TemperatureEntry>()
        private val skinTemperature = mutableListOf<SkinTemperatureEntry>()
        private val respiratoryRate = mutableListOf<RespiratoryRateEntry>()
        private val vo2Max = mutableListOf<Vo2MaxEntry>()
        private val hydration = mutableListOf<HydrationEntry>()
        private val elevationGained = mutableListOf<ElevationGainedEntry>()
        private val speed = mutableListOf<SpeedSeriesEntry>()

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
                is ExerciseSessionRecord -> {
                    val (routeStatus, routePoints) = mapExerciseRoute(record)
                    exerciseSessions.add(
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
                            },
                            routeStatus = routeStatus,
                            route = routePoints
                        )
                    )
                }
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
                is BloodPressureRecord -> bloodPressure.add(
                    BloodPressureEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        systolicMmHg = record.systolic.inMillimetersOfMercury,
                        diastolicMmHg = record.diastolic.inMillimetersOfMercury,
                        bodyPosition = record.bodyPosition,
                        measurementLocation = record.measurementLocation
                    )
                )
                is BloodGlucoseRecord -> bloodGlucose.add(
                    BloodGlucoseEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        levelMmolL = record.level.inMillimolesPerLiter,
                        levelMgDl = record.level.inMilligramsPerDeciliter,
                        specimenSource = record.specimenSource,
                        mealType = record.mealType,
                        relationToMeal = record.relationToMeal
                    )
                )
                is BodyTemperatureRecord -> bodyTemperature.add(
                    TemperatureEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        temperatureCelsius = record.temperature.inCelsius,
                        measurementLocation = record.measurementLocation
                    )
                )
                is SkinTemperatureRecord -> skinTemperature.add(
                    SkinTemperatureEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        baselineCelsius = record.baseline?.inCelsius,
                        measurementLocation = record.measurementLocation,
                        deltas = record.deltas.map { delta ->
                            SkinTemperatureDeltaEntry(
                                time = VitaBridgeJson.formatTimestamp(delta.time, zoneId, record.startZoneOffset),
                                deltaCelsius = delta.delta.inCelsius
                            )
                        }
                    )
                )
                is RespiratoryRateRecord -> respiratoryRate.add(
                    RespiratoryRateEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        breathsPerMinute = record.rate
                    )
                )
                is Vo2MaxRecord -> vo2Max.add(
                    Vo2MaxEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        time = VitaBridgeJson.formatTimestamp(record.time, zoneId, record.zoneOffset),
                        vo2MlPerMinKg = record.vo2MillilitersPerMinuteKilogram,
                        measurementMethod = record.measurementMethod
                    )
                )
                is HydrationRecord -> hydration.add(
                    HydrationEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        volumeLiters = record.volume.inLiters
                    )
                )
                is ElevationGainedRecord -> elevationGained.add(
                    ElevationGainedEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        elevationMeters = record.elevation.inMeters
                    )
                )
                is SpeedRecord -> speed.add(
                    SpeedSeriesEntry(
                        hcId = hcId,
                        clientRecordId = clientRecordId,
                        dataOrigin = origin,
                        startTime = VitaBridgeJson.formatTimestamp(record.startTime, zoneId, record.startZoneOffset),
                        endTime = VitaBridgeJson.formatTimestamp(record.endTime, zoneId, record.endZoneOffset),
                        samples = record.samples.map { sample ->
                            SpeedSampleEntry(
                                time = VitaBridgeJson.formatTimestamp(sample.time, zoneId, record.startZoneOffset),
                                metersPerSecond = sample.speed.inMetersPerSecond,
                                kmPerH = sample.speed.inKilometersPerHour
                            )
                        }
                    )
                )
            }
        }

        private fun mapExerciseRoute(
            record: ExerciseSessionRecord
        ): Pair<String?, List<ExerciseRoutePointEntry>> = when (val result = record.exerciseRouteResult) {
            is ExerciseRouteResult.Data -> {
                val points = result.exerciseRoute.route.map { loc ->
                    ExerciseRoutePointEntry(
                        time = VitaBridgeJson.formatTimestamp(loc.time, zoneId, record.startZoneOffset),
                        latitude = loc.latitude,
                        longitude = loc.longitude,
                        altitudeM = loc.altitude?.inMeters,
                        horizontalAccuracyM = loc.horizontalAccuracy?.inMeters,
                        verticalAccuracyM = loc.verticalAccuracy?.inMeters
                    )
                }
                val status = if (points.isEmpty()) "empty" else "available"
                status to points
            }
            is ExerciseRouteResult.ConsentRequired -> "consent_required" to emptyList()
            else -> null to emptyList()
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
            distance = distance.toList(),
            bloodPressure = bloodPressure.toList(),
            bloodGlucose = bloodGlucose.toList(),
            bodyTemperature = bodyTemperature.toList(),
            skinTemperature = skinTemperature.toList(),
            respiratoryRate = respiratoryRate.toList(),
            vo2Max = vo2Max.toList(),
            hydration = hydration.toList(),
            elevationGained = elevationGained.toList(),
            speed = speed.toList()
        )
    }
}
