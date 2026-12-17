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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class ZeppLifeExportParserTest {

    private val utc = ZoneOffset.UTC
    private val shanghai = ZoneOffset.ofHours(8)

    @Test
    fun `body csv parses muscleRate percent vs kg including no-fatRate boundary, visceraFat alias, null literals, and colon-less offset`() {
        val bodyCsv = "\uFEFF" + """
            time,weight,height,bmi,fatRate,bodyWaterRate,boneMass,metabolism,muscleRate,visceraFat
            2026-06-04 08:30:00+0000,70.0,175,22.9,20.0,55.2,3.1,1650,60.0,8.0
            2026-06-05 08:30:00+0000,50.0,162,19.1,null,NaN,2.3,1250,48.0,5.0
            2026-06-06 08:30:00+0000,70.0,175,22.9,20.0,54.0,3.0,1640,52.3,7.5
            2026-06-07 08:30:00+0800,72.5,175,23.7,18.5,56.0,3.2,1700,null,9.0
            2026-06-08 08:30:00+0000,5.0,175,1.6,10.0,50.0,2.0,1000,40.0,5.0
        """.trimIndent()

        // Also test muscleMass direct kg column + visceralFat spelling + duplicate timestamp dedup
        val bodyCsv2 = """
            timestamp,weight,bmi,fatRate,muscleMass,muscleRate,visceralFat
            1780561800,70.0,22.9,20.0,51.0,60.0,8.5
        """.trimIndent()

        val archive = InMemoryArchiveSource(
            mapOf(
                "BODY/BODY_20260608.csv" to bodyCsv.toByteArray(StandardCharsets.UTF_8),
                "BODY/BODY_20260609.csv" to bodyCsv2.toByteArray(StandardCharsets.UTF_8)
            )
        )
        assertEquals(ExportVendor.ZEPP_LIFE, VendorExportDetector.detect(archive.listEntries()))

        val sink = CollectingRecordSink()
        val report = ZeppLifeExportParser.parse(archive, sink, defaultZone = utc)

        assertEquals(ExportVendor.ZEPP_LIFE, report.vendor)
        assertEquals(2, report.detectedFiles.size)
        // Row 5 (weight=5.0) dropped by sanity bounds; row 1 & bodyCsv2 share exact timestamp 2026-06-04T08:30:00Z
        assertEquals(4, sink.weights.size)

        // 1. 2026-06-04: 70 kg, fatRate=20%, muscleRate=60 > 70*(1-0.2)=56 -> % -> 70*60/100 = 42.0 kg
        // (bodyCsv row 1 has 7 non-null body comp fields vs bodyCsv2's 4, so row 1 wins dedup; let's also verify muscleMass below)
        val w1 = sink.weights[0]
        assertEquals(Instant.parse("2026-06-04T08:30:00Z").toEpochMilli(), w1.timestampMs)
        assertEquals(70.0f, w1.weightKg, 0.01f)
        assertEquals(20.0f, w1.bodyFatPct!!, 0.01f)
        assertEquals(42.0f, w1.muscleMassKg!!, 0.01f)
        assertEquals(55.2f, w1.waterPct!!, 0.01f)
        assertEquals(3.1f, w1.boneMassKg!!, 0.01f)
        assertEquals(1650, w1.bmrKcal)
        assertEquals(8.0f, w1.visceralFat!!, 0.01f)

        // 2. 2026-06-05: 50 kg, fatRate=null, muscleRate=48 > 50*0.85(42.5) -> % -> 50*48/100 = 24.0 kg (Reviewer #2)
        val w2 = sink.weights[1]
        assertEquals(50.0f, w2.weightKg, 0.01f)
        assertNull(w2.bodyFatPct)
        assertNull(w2.waterPct)
        assertEquals(24.0f, w2.muscleMassKg!!, 0.01f)
        assertEquals(5.0f, w2.visceralFat!!, 0.01f)

        // 3. 2026-06-06: 70 kg, fatRate=20%, muscleRate=52.3 <= 56 and in 10..59.5 -> kg = 52.3 kg
        val w3 = sink.weights[2]
        assertEquals(52.3f, w3.muscleMassKg!!, 0.01f)

        // 4. 2026-06-07 08:30:00+0800 -> 00:30:00Z
        val w4 = sink.weights[3]
        assertEquals(Instant.parse("2026-06-07T00:30:00Z").toEpochMilli(), w4.timestampMs)
        assertNull(w4.muscleMassKg)
        assertEquals(9.0f, w4.visceralFat!!, 0.01f)
    }

    @Test
    fun `body csv prefers direct muscleMass kg column and visceralFat spelling`() {
        val csv = """
            timestamp,weight,fatRate,muscleMass,muscleRate,visceralFat
            2026-06-10T07:00:00Z,75.0,19.0,54.5,78.0,10.0
        """.trimIndent()
        val archive = InMemoryArchiveSource(mapOf("BODY_20260610.csv" to csv.toByteArray()))
        val sink = CollectingRecordSink()

        ZeppLifeExportParser.parse(archive, sink, defaultZone = utc)

        assertEquals(1, sink.weights.size)
        val w = sink.weights[0]
        assertEquals(54.5f, w.muscleMassKg!!, 0.01f)
        assertEquals(10.0f, w.visceralFat!!, 0.01f)
    }

    @Test
    fun `activity csv parses valid rows and filters zero placeholders`() {
        val csv = """
            date,steps,distance,runDistance,calories
            2026-06-01,8432,6120,1200,315
            2026-06-02,0,0,0,0
            2026-06-03,12500,9100.4,0,480.6
        """.trimIndent()
        val archive = InMemoryArchiveSource(mapOf("ACTIVITY/ACTIVITY_20260603.csv" to csv.toByteArray()))
        val sink = CollectingRecordSink()

        ZeppLifeExportParser.parse(archive, sink, defaultZone = utc)

        assertEquals(2, sink.dailyActivities.size)
        assertEquals("2026-06-01", sink.dailyActivities[0].localDate)
        assertEquals(8432, sink.dailyActivities[0].steps)
        assertEquals(6120, sink.dailyActivities[0].distanceMeters)
        assertEquals(315, sink.dailyActivities[0].activeKcal)

        assertEquals("2026-06-03", sink.dailyActivities[1].localDate)
        assertEquals(12500, sink.dailyActivities[1].steps)
        assertEquals(9100, sink.dailyActivities[1].distanceMeters)
        assertEquals(481, sink.dailyActivities[1].activeKcal)
    }

    @Test
    fun `sleep csv assigns localDate by stop wake day, filters zeros, synthesizes unique midnight anchors, and parses numeric and JSON naps`() {
        val napStartSec = Instant.parse("2026-06-05T05:00:00Z").epochSecond // 13:00 +0800
        val napStopSec = Instant.parse("2026-06-05T05:40:00Z").epochSecond  // 13:40 +0800
        val csv = """
            date,deepSleepTime,shallowSleepTime,wakeTime,start,stop,REMTime,naps
            2026-06-03,100,240,15,2026-06-03 23:10:00+0800,2026-06-04 06:50:00+0800,80,35
            2026-06-05,0,0,0,null,null,0,"[{""start"":$napStartSec,""stop"":$napStopSec}]"
            2026-06-06,90,210,10,,,60,
            2026-06-07,80,220,5,,,50,
        """.trimIndent()
        val archive = InMemoryArchiveSource(mapOf("SLEEP/SLEEP_20260607.csv" to csv.toByteArray()))
        val sink = CollectingRecordSink()

        ZeppLifeExportParser.parse(archive, sink, defaultZone = shanghai)

        // Expected:
        // - 2026-06-03 numeric nap (35 min on date=2026-06-03)
        // - 2026-06-04 main sleep (stop wake day = 2026-06-04! total = 100+240+80 = 420)
        // - 2026-06-05 JSON nap (40 min, main sleep was 0 so filtered out)
        // - 2026-06-06 main sleep (synthetic non-zero midnight anchor, total = 360)
        // - 2026-06-07 main sleep (distinct synthetic non-zero midnight anchor, total = 350)
        assertEquals(5, sink.sleeps.size)

        val mainJun4 = sink.sleeps.first { it.localDate == "2026-06-04" && !it.isNap }
        assertEquals(420, mainJun4.totalMinutes)
        assertEquals(100, mainJun4.deepMinutes)
        assertEquals(240, mainJun4.lightMinutes)
        assertEquals(80, mainJun4.remMinutes)
        assertEquals(15, mainJun4.awakeMinutes)

        val numNap = sink.sleeps.first { it.localDate == "2026-06-03" && it.isNap }
        assertEquals(35, numNap.totalMinutes)
        assertTrue(numNap.startMs > 0L && numNap.endMs > numNap.startMs)

        val jsonNap = sink.sleeps.first { it.localDate == "2026-06-05" && it.isNap }
        assertEquals(40, jsonNap.totalMinutes)
        assertEquals(napStartSec * 1000L, jsonNap.startMs)
        assertEquals(napStopSec * 1000L, jsonNap.endMs)
        assertTrue(sink.sleeps.none { it.localDate == "2026-06-05" && !it.isNap })

        val synthJun6 = sink.sleeps.first { it.localDate == "2026-06-06" && !it.isNap }
        val synthJun7 = sink.sleeps.first { it.localDate == "2026-06-07" && !it.isNap }
        assertEquals(360, synthJun6.totalMinutes)
        assertEquals(350, synthJun7.totalMinutes)
        assertTrue(synthJun6.startMs > 0L)
        assertTrue(synthJun7.startMs > 0L)
        assertNotEquals(synthJun6.startMs, synthJun7.startMs)
        assertEquals(
            LocalDate.of(2026, 6, 6).atStartOfDay(shanghai).toInstant().toEpochMilli(),
            synthJun6.startMs
        )
    }

    @Test
    fun `heartrate auto csv handles date plus HH_mm without seconds and deduplicates same minute`() {
        val csv = """
            date,time,heartRate
            2026-06-04,08:00,62
            2026-06-04,08:00,65
            2026-06-04,08:10,68
            2026-06-04,08:20,76
            2026-06-04,08:25,0
        """.trimIndent()
        val archive = InMemoryArchiveSource(
            mapOf("HEARTRATE_AUTO/HEARTRATE_AUTO_20260604.csv" to csv.toByteArray())
        )
        val sink = CollectingRecordSink()

        ZeppLifeExportParser.parse(archive, sink, defaultZone = utc)

        assertEquals(1, sink.vitalDailies.size)
        val daily = sink.vitalDailies[0]
        assertEquals("2026-06-04", daily.localDate)
        assertEquals(ImportedVitalMetric.HEART_RATE, daily.metric)
        // 08:00 duplicate skipped (kept 62), 08:10=68, 08:20=76, 08:25=0 dropped -> 3 samples
        assertEquals(3, daily.sampleCount)
        assertEquals(62, daily.minValue)
        assertEquals(76, daily.maxValue)
        assertEquals(76, daily.latestValue)
        assertEquals((62 + 68 + 76) / 3.0f, daily.avgValue, 0.01f)

        // Two 15-min buckets: [08:00..08:14] avg(62,68)=65, [08:15..08:29] avg(76)=76
        assertEquals(2, sink.vitalPoints.size)
        assertEquals(65, sink.vitalPoints[0].value)
        assertEquals(76, sink.vitalPoints[1].value)
        assertNotNull(sink.vitalPoints[0].timestampMs)
        assertFalse(sink.vitalPoints[0].timestampMs == sink.vitalPoints[1].timestampMs)
    }

    @Test
    fun `sport csv detects workout-only archive, parses parenthesized headers, maps type codes, and derives speed`() {
        val csv = """
            type,startTime,sportTime(s),maxPace(/meter),minPace(/meter),distance(m),avgPace(/meter),calories(kcal)
            1,2026-06-05 07:00:00+0800,1800,0.28,0.42,5000,0.36,340
            9,2026-06-06 18:00:00+0800,3600,0.12,0.25,21600,0.166,520
            14,2026-06-07 09:00:00+0800,1500,0,0,1000,0,280
            6,2026-06-07 12:00:00+0800,5,0,0,10,0,1
        """.trimIndent()
        val archive = InMemoryArchiveSource(
            mapOf("SPORT/SPORT_20260607.csv" to csv.toByteArray(StandardCharsets.UTF_8))
        )
        assertEquals(ExportVendor.ZEPP_LIFE, VendorExportDetector.detect(archive.listEntries()))

        val sink = CollectingRecordSink()
        val report = ZeppLifeExportParser.parse(archive, sink, defaultZone = shanghai)

        assertEquals(1, report.detectedFiles.size)
        // 5-second walk noise rejected -> 3 workouts sorted reverse-chronologically
        assertEquals(3, sink.workouts.size)

        val swim = sink.workouts[0]
        assertEquals("2026-06-07", swim.localDate)
        assertEquals(WorkoutCategory.SWIMMING, swim.category)
        assertEquals("pool_swim", swim.sportTypeKey)
        assertEquals(1500, swim.durationSec)
        assertEquals(1000.0, swim.distanceMeters!!, 0.1)
        assertEquals(280, swim.activeKcal)

        val cycle = sink.workouts[1]
        assertEquals("2026-06-06", cycle.localDate)
        assertEquals(WorkoutCategory.CYCLING, cycle.category)
        assertEquals("outdoor_cycling", cycle.sportTypeKey)
        assertEquals(21600.0, cycle.distanceMeters!!, 0.1)
        assertEquals(6.0, cycle.avgSpeedMps!!, 0.01)
        assertEquals(520, cycle.activeKcal)

        val run = sink.workouts[2]
        assertEquals("2026-06-05", run.localDate)
        assertEquals(WorkoutCategory.RUNNING, run.category)
        assertEquals("outdoor_running", run.sportTypeKey)
        assertEquals(5000.0, run.distanceMeters!!, 0.1)
        assertEquals(340, run.activeKcal)
        assertEquals(5000.0 / 1800.0, run.avgSpeedMps!!, 0.01)
    }
}
