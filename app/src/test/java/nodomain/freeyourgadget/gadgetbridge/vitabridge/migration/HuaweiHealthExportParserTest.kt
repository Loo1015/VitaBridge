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

import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset

class HuaweiHealthExportParserTest {

    private val shanghai = ZoneOffset.ofHours(8)

    @Test
    fun `parses Chinese folder layout, lenient JSON, cross-file activity MAX and milli-kcal, dual wrappers, subUser filter, and visceralFatLevel`() {
        val m1 = Instant.parse("2026-07-01T01:00:00Z").toEpochMilli() // 09:00 +0800
        val m2 = m1 + 60_000L
        val m3 = m1 + 120_000L

        // Activity split across 2 files with overlapping minute m1 (phone vs watch) and lenient trailing comma
        val activityJson1 = """
            [
              {
                "recordDay": "20260701",
                "sportDataUserData": [
                  {
                    "startTime": $m1,
                    "sportBasicInfos": [
                      {"steps": 80, "distance": 60, "calorie": 800},
                      {"steps": 20, "distance": 15, "calorie": 200},
                    ]
                  },
                  {
                    "startTime": $m2,
                    "sportBasicInfos": [
                      {"steps": 50, "distance": 40, "calorie": 600}
                    ]
                  }
                ]
              }
            ]
        """.trimIndent()

        val activityJson2 = """
            [
              {
                "recordDay": "20260701",
                "sportDataUserData": [
                  {
                    "startTime": $m1,
                    "sportBasicInfos": [
                      {"steps": 130, "distance": 95, "calorie": 1600}
                    ]
                  },
                  {
                    "startTime": $m3,
                    "sportBasicInfos": [
                      {"steps": 30, "distance": 20, "calorie": 400}
                    ]
                  }
                ]
              }
            ]
        """.trimIndent()

        val hrTs1 = Instant.parse("2026-07-01T02:00:00Z").toEpochMilli()
        val hrTs2 = Instant.parse("2026-07-01T02:05:00Z").toEpochMilli()
        val wTsPrimary = Instant.parse("2026-07-01T00:15:00Z").toEpochMilli()
        val wTsSubUser = Instant.parse("2026-07-01T00:20:00Z").toEpochMilli()

        // File 1: Top-level JSON array [...] with GMT+08:00 timezone, plain numeric RHR, primary weight + family subUser weight
        val detailFile1 = """
            [
              {
                "timeZone": "GMT+08:00",
                "startTime": $hrTs1,
                "endTime": $hrTs1,
                "samplePoints": [
                  {"key": "DATA_POINT_DYNAMIC_HEARTRATE", "startTime": $hrTs1, "endTime": $hrTs1, "value": "72"},
                  {"key": "DATA_POINT_NEW_REST_HEARTRATE", "startTime": $hrTs1, "endTime": $hrTs1, "value": "54"},
                  {"key": "BLOOD_OXYGEN_SATURATION", "startTime": $hrTs1, "endTime": $hrTs1, "value": "{\"spo2\":98}"},
                  {"key": "STRESS_DATA", "startTime": $hrTs1, "endTime": $hrTs1, "value": "{\"score\":42}"}
                ]
              },
              {
                "timeZone": "+0800",
                "subUser": "0",
                "startTime": $wTsPrimary,
                "endTime": $wTsPrimary,
                "samplePoints": [
                  {
                    "key": "WEIGHT_BODYFAT_BROAD",
                    "value": "{\"bodyWeight\":71.6,\"bodyFatRate\":17.8,\"moistureRate\":56.4,\"visceralFatLevel\":7,\"muscleMass\":53.1,\"boneSalt\":3.1,\"basalMetabolism\":1680,\"bmi\":22.6}"
                  }
                ]
              },
              {
                "timeZone": "+0800",
                "subUser": "family_member_2",
                "startTime": $wTsSubUser,
                "endTime": $wTsSubUser,
                "samplePoints": [
                  {
                    "key": "WEIGHT_BODYFAT_BROAD",
                    "startTime": $wTsSubUser,
                    "endTime": $wTsSubUser,
                    "value": "{\"bodyWeight\":52.0,\"bodyFatRate\":24.0}"
                  }
                ]
              }
            ]
        """.trimIndent()

        // File 2: Wrapper object {"detailInfos": [...]} with duplicate hrTs1 + duplicate primary weight + JSON-object RHR + new hrTs2
        val detailFile2 = """
            {
              "detailInfos": [
                {
                  "samplePoints": [
                    {"key": "DATA_POINT_DYNAMIC_HEARTRATE", "startTime": $hrTs1, "endTime": $hrTs1, "value": "72"},
                    {"key": "DATA_POINT_DYNAMIC_HEARTRATE", "startTime": $hrTs2, "endTime": $hrTs2, "value": "80"},
                    {"key": "DATA_POINT_NEW_REST_HEARTRATE", "startTime": $hrTs2, "endTime": $hrTs2, "value": "{\"restingHeartRate\":56}"}
                  ],
                  "timeZone": "Asia/Shanghai"
                },
                {
                  "timeZone": "+08:00",
                  "samplePoints": [
                    {
                      "key": "WEIGHT_BODYFAT_BROAD",
                      "startTime": $wTsPrimary,
                      "endTime": $wTsPrimary,
                      "value": "{\"bodyWeight\":71.6,\"bodyFatRate\":17.8}"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val archive = InMemoryArchiveSource(
            mapOf(
                "华为运动健康/每分钟运动数据/sport per minute merged data_1.json" to activityJson1.toByteArray(StandardCharsets.UTF_8),
                "华为运动健康/每分钟运动数据/sport per minute merged data_2.json" to activityJson2.toByteArray(StandardCharsets.UTF_8),
                "华为运动健康/健康详情/Health Detail Data_1.json" to detailFile1.toByteArray(StandardCharsets.UTF_8),
                "华为运动健康/健康详情/Health Detail Data_2.json" to detailFile2.toByteArray(StandardCharsets.UTF_8)
            )
        )

        val detected = VendorExportDetector.detect(archive.listEntries())
        assertEquals(ExportVendor.HUAWEI_HEALTH, detected)
        assertTrue(detected!!.experimental)

        val sink = CollectingRecordSink()
        val report = HuaweiHealthExportParser.parse(archive, sink, defaultZone = shanghai)

        assertEquals(4, report.detectedFiles.size)
        assertEquals(1, report.skippedSubUserWeights)
        assertTrue(report.warnings.any { it.contains("subUser") })

        // Activity: m1 MAX(100,130)=130 + m2 50 + m3 30 = 210 steps;
        // calorieMilli: m1 MAX(1000,1600)=1600 + m2 600 + m3 400 = 2600 -> 2.6 kcal -> rounded 3 kcal
        assertEquals(1, sink.dailyActivities.size)
        val act = sink.dailyActivities[0]
        assertEquals("2026-07-01", act.localDate)
        assertEquals(210, act.steps)
        assertEquals(95 + 40 + 20, act.distanceMeters)
        assertEquals(3, act.activeKcal)
        assertEquals(3, act.activeMinutes)

        // Primary weight deduplicated across 2 files; richer record kept; subUser skipped
        assertEquals(1, sink.weights.size)
        val w = sink.weights[0]
        assertEquals(wTsPrimary, w.timestampMs)
        assertEquals(71.6f, w.weightKg, 0.01f)
        assertEquals(17.8f, w.bodyFatPct!!, 0.01f)
        assertEquals(56.4f, w.waterPct!!, 0.01f)
        assertEquals(7.0f, w.visceralFat!!, 0.01f)
        assertEquals(53.1f, w.muscleMassKg!!, 0.01f)
        assertEquals(3.1f, w.boneMassKg!!, 0.01f)
        assertEquals(1680, w.bmrKcal)
        assertEquals(22.6f, w.bmi!!, 0.01f)

        // HR cross-file duplicate hrTs1 deduplicated -> 2 samples (72, 80)
        val hr = sink.vitalDailies.first { it.metric == ImportedVitalMetric.HEART_RATE }
        assertEquals(2, hr.sampleCount)
        assertEquals(72, hr.minValue)
        assertEquals(80, hr.maxValue)
        assertEquals(76.0f, hr.avgValue, 0.01f)

        // RHR parsed both plain numeric string ("54") and JSON object ({"restingHeartRate":56})
        val rhr = sink.vitalDailies.first { it.metric == ImportedVitalMetric.RESTING_HR }
        assertEquals(2, rhr.sampleCount)
        assertEquals(54, rhr.minValue)
        assertEquals(56, rhr.maxValue)

        assertEquals(98, sink.vitalDailies.first { it.metric == ImportedVitalMetric.SPO2 }.latestValue)
        assertEquals(42, sink.vitalDailies.first { it.metric == ImportedVitalMetric.STRESS }.latestValue)
    }

    @Test
    fun `sleep splits by 45-minute gap, deduplicates across files, clips overlapping intervals, strips edge BED and WAKE, and computes totalMinutes`() {
        // Night sleep: 2026-07-01 23:00 (+0800) to 2026-07-02 03:20 (+0800)
        val t0 = Instant.parse("2026-07-01T14:50:00Z").toEpochMilli() // 22:50 +0800 (leading BED 10m)
        val t1 = Instant.parse("2026-07-01T15:00:00Z").toEpochMilli() // 23:00 +0800 (SHALLOW 60m)
        val t2 = Instant.parse("2026-07-01T16:00:00Z").toEpochMilli() // 00:00 +0800 (DEEP 70m -> overlaps next by 10m!)
        val t2OverlapEnd = t2 + 70 * 60_000L                          // 01:10 +0800
        val t3 = Instant.parse("2026-07-01T17:00:00Z").toEpochMilli() // 01:00 +0800 (internal WAKE 10m)
        val t4 = t3 + 10 * 60_000L                                    // 01:10 +0800 (DREAM 60m)
        val t5 = t4 + 60 * 60_000L                                    // 02:10 +0800 (SHALLOW 60m)
        val t6 = t5 + 60 * 60_000L                                    // 03:10 +0800 (trailing WAKE 10m)
        val t7 = t6 + 10 * 60_000L                                    // 03:20 +0800

        // Afternoon NOON nap (> 45 min gap later): 2026-07-02 13:00..13:35 (+0800)
        val napStart = Instant.parse("2026-07-02T05:00:00Z").toEpochMilli()
        val napEnd = napStart + 35 * 60_000L

        val file1 = """
            [
              {
                "timeZone": "+0800",
                "samplePoints": [
                  {"key": "PROFESSIONAL_SLEEP_BED", "startTime": $t0, "endTime": $t1, "value": "1"},
                  {"key": "PROFESSIONAL_SLEEP_SHALLOW", "startTime": $t1, "endTime": $t2, "value": "1"},
                  {"key": "PROFESSIONAL_SLEEP_DEEP", "startTime": $t2, "endTime": $t2OverlapEnd, "value": "1"},
                  {"key": "PROFESSIONAL_SLEEP_WAKE", "startTime": $t3, "endTime": $t4, "value": "1"},
                  {"key": "PROFESSIONAL_SLEEP_DREAM", "startTime": $t4, "endTime": $t5, "value": "1"},
                  {"key": "PROFESSIONAL_SLEEP_SHALLOW", "startTime": $t5, "endTime": $t6, "value": "1"},
                  {"key": "PROFESSIONAL_SLEEP_WAKE", "startTime": $t6, "endTime": $t7, "value": "1"},
                  {"key": "PROFESSIONAL_SLEEP_NOON", "startTime": $napStart, "endTime": $napEnd, "value": "1"}
                ]
              }
            ]
        """.trimIndent()

        // Duplicate segment in file 2 to verify cross-file exact dedup
        val file2 = """
            [
              {
                "timeZone": "+0800",
                "samplePoints": [
                  {"key": "PROFESSIONAL_SLEEP_SHALLOW", "startTime": $t1, "endTime": $t2, "value": "1"}
                ]
              }
            ]
        """.trimIndent()

        val archive = InMemoryArchiveSource(
            mapOf(
                "Health detail data & description/health detail data_1.json" to file1.toByteArray(),
                "Health detail data & description/health detail data_2.json" to file2.toByteArray()
            )
        )
        val sink = CollectingRecordSink()

        HuaweiHealthExportParser.parse(archive, sink, defaultZone = shanghai)

        assertEquals(2, sink.sleeps.size)

        val night = sink.sleeps[0]
        assertEquals("2026-07-02", night.localDate)
        assertFalse(night.isNap)
        // Leading BED (t0..t1) and trailing WAKE (t6..t7) stripped!
        assertEquals(t1, night.startMs)
        assertEquals(t6, night.endMs)
        // DEEP was clipped from 70m to 60m at t3; SHALLOW = 60 + 60 = 120m; DREAM = 60m; internal WAKE = 10m
        assertEquals(60, night.deepMinutes)
        assertEquals(120, night.lightMinutes)
        assertEquals(60, night.remMinutes)
        assertEquals(10, night.awakeMinutes)
        assertEquals(240, night.totalMinutes) // deep + light + rem = 60 + 120 + 60 (excludes awake!)
        assertEquals(1, night.awakeCount)

        val nap = sink.sleeps[1]
        assertEquals("2026-07-02", nap.localDate)
        assertTrue(nap.isNap)
        assertEquals(35, nap.totalMinutes)
        assertEquals(35, nap.lightMinutes)
    }

    @Test
    fun `motion path detail data streams workouts while skipping heavy GPS attributes and normalizes cal vs kcal and ms totalTime`() {
        val runStart = Instant.parse("2026-07-03T00:00:00Z").toEpochMilli() // 08:00 +0800
        val runEnd = runStart + 4546_000L
        val strengthStart = Instant.parse("2026-07-04T09:00:00Z").toEpochMilli() // 17:00 +0800
        val strengthEnd = strengthStart + 2400_000L
        val bigAttributeBlob = "HW_EXT_TRACK_DETAIL@is" + "tp=lbs;k=1;lat=31.2;lon=121.5;".repeat(200)

        // File 1: Wrapper object {"motionPathData":[...]} with cal (925000 -> 925 kcal), ms totalTime, unsigned "0800" timezone, sportType=258
        val motionJson1 = """
            {
              "motionPathData": [
                {
                  "sportType": 258,
                  "startTime": $runStart,
                  "endTime": $runEnd,
                  "totalTime": 4546000,
                  "totalDistance": 12400,
                  "totalCalories": 925000,
                  "avgHeartRate": 156,
                  "maxHeartRate": 182,
                  "totalAscend": 85.5,
                  "avgStepRate": 178,
                  "timeZone": "0800",
                  "attribute": "$bigAttributeBlob",
                  "pathList": [{"lat": 31.2, "lon": 121.5}]
                }
              ]
            }
        """.trimIndent()

        // File 2: Top-level JSON array [...] with HuaweiActivityType=140 (STRENGTH_TRAINING) and kcal-unit totalCalories=290
        val motionJson2 = """
            [
              {
                "sportType": 140,
                "startTime": $strengthStart,
                "endTime": $strengthEnd,
                "totalTime": 2400000,
                "totalCalories": 290,
                "avg_heart_rate": 122,
                "max_heart_rate": 154,
                "timeZone": "+0800"
              }
            ]
        """.trimIndent()

        val archive = InMemoryArchiveSource(
            mapOf(
                "Motion path detail data & description/motion path detail data_1.json" to motionJson1.toByteArray(StandardCharsets.UTF_8),
                "Motion path detail data & description/motion path detail data_2.json" to motionJson2.toByteArray(StandardCharsets.UTF_8)
            )
        )
        assertEquals(ExportVendor.HUAWEI_HEALTH, VendorExportDetector.detect(archive.listEntries()))

        val sink = CollectingRecordSink()
        val report = HuaweiHealthExportParser.parse(archive, sink, defaultZone = shanghai)

        assertEquals(2, report.detectedFiles.size)
        assertEquals(2, sink.workouts.size)

        val strength = sink.workouts[0]
        assertEquals("2026-07-04", strength.localDate)
        assertEquals(WorkoutCategory.STRENGTH, strength.category)
        assertEquals("strength_training", strength.sportTypeKey)
        assertEquals(2400, strength.durationSec)
        assertEquals(290, strength.activeKcal)
        assertEquals(122, strength.avgHeartRate)
        assertEquals(154, strength.maxHeartRate)

        val run = sink.workouts[1]
        assertEquals("2026-07-03", run.localDate)
        assertEquals(WorkoutCategory.RUNNING, run.category)
        assertEquals("outdoor_running", run.sportTypeKey)
        assertEquals(4546, run.durationSec)
        assertEquals(12400.0, run.distanceMeters!!, 0.1)
        assertEquals(925, run.activeKcal) // 925000 cal -> 925 kcal
        assertEquals(156, run.avgHeartRate)
        assertEquals(182, run.maxHeartRate)
        assertEquals(85.5, run.elevationGainMeters!!, 0.1)
        assertEquals(178, run.avgCadenceSpm)
    }
}
