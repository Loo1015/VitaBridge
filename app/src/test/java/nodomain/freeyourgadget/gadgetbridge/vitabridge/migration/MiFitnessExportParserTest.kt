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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset

class MiFitnessExportParserTest {

    private val utc = ZoneOffset.UTC

    @Test
    fun `parses naive outer-quoted csv, quarter-hour timezone, numeric strings, low-freq UpdateTime dedup, and malformed json tolerance`() {
        // Exact Xiaomi naive outer-quoted CSV style with UTF-8 BOM and UpTimeData header alias
        val tBase = Instant.parse("2026-03-08T00:00:00Z").epochSecond
        val csv = "\uFEFF" + """
            "Uid,Sid,Key,Time,Value,UpTimeData"
            "1000000001,2000000001,heart_rate,${tBase + 240},"{""time"":${tBase + 240},""bpm"":59,""type"":0,""timezone"":4}",1772931331"
            "1000000001,2000000001,heart_rate,${tBase + 300},"{""time"":${tBase + 300},""bpm"":0,""type"":0,""timezone"":4}",1772931331"
            "1000000001,2000000001,single_heart_rate,${tBase + 3600},"{""time"":${tBase + 3600},""bpm"":""71"",""timezone"":4}",1772956900"
            "1000000001,2000000001,resting_heart_rate,${tBase},"{""date_time"":${tBase},""bpm"":58,""timezone"":32}",100"
            "1000000001,2000000001,resting_heart_rate,${tBase},"{""date_time"":${tBase},""bpm"":52,""timezone"":32}",200"
            "1000000001,2000000001,spo2,${tBase + 1800},"{""time"":${tBase + 1800},""spo2"":97,""timezone"":4}",1772945200"
            "1000000001,2000000001,stress,${tBase + 7200},"{""time"":${tBase + 7200},""stress"":35,""timezone"":4}",1772961000"
            "1000000001,2000000001,weight,${tBase + 5400},"{""weight"":""73.0"",""body_fat_rate"":""19.0"",""timezone"":32}",100"
            "1000000001,2000000001,weight,${tBase + 5400},"{""weight"":""72.4"",""body_fat_rate"":""18.2"",""muscle_rate"":75.0,""bmi"":22.9,""timezone"":32}",300"
            "1000000001,2000000001,heart_rate,${tBase + 7260},not json,1772961000"
        """.trimIndent()

        val archive = InMemoryArchiveSource(
            mapOf("20260308_1000000001_MiFitness_hlth_center_fitness_data.csv" to csv.toByteArray(StandardCharsets.UTF_8))
        )
        assertEquals(ExportVendor.MI_FITNESS, VendorExportDetector.detect(archive.listEntries()))

        val sink = CollectingRecordSink()
        val report = MiFitnessExportParser.parse(archive, sink, defaultZone = utc)

        assertEquals(1, report.skippedMalformedRows)

        // Low-frequency weight kept max UpdateTime (300 -> 72.4 kg)
        assertEquals(1, sink.weights.size)
        assertEquals(72.4f, sink.weights[0].weightKg, 0.01f)
        assertEquals(18.2f, sink.weights[0].bodyFatPct!!, 0.01f)
        assertEquals(54.3f, sink.weights[0].muscleMassKg!!, 0.05f)
        assertEquals(22.9f, sink.weights[0].bmi!!, 0.01f)

        // Resting HR kept max UpdateTime (200 -> 52 bpm)
        val rhr = sink.vitalDailies.first { it.metric == ImportedVitalMetric.RESTING_HR }
        assertEquals("2026-03-08", rhr.localDate)
        assertEquals(52, rhr.latestValue)

        // HR: 59 & 71 (0 placeholder dropped, malformed JSON skipped)
        val hr = sink.vitalDailies.first { it.metric == ImportedVitalMetric.HEART_RATE }
        assertEquals(2, hr.sampleCount)
        assertEquals(59, hr.minValue)
        assertEquals(71, hr.maxValue)
        assertEquals(65.0f, hr.avgValue, 0.01f)

        // SpO2 and Stress
        assertEquals(97, sink.vitalDailies.first { it.metric == ImportedVitalMetric.SPO2 }.latestValue)
        assertEquals(35, sink.vitalDailies.first { it.metric == ImportedVitalMetric.STRESS }.latestValue)
    }

    @Test
    fun `quarter-hour timezone offsets shift UTC timestamps to correct localDate`() {
        // 2026-03-08T23:30:00Z -> at timezone=4 (+01:00) it is 2026-03-09 00:30!
        // 2026-03-08T17:00:00Z -> at timezone=32 (+08:00) it is 2026-03-09 01:00!
        val t1 = Instant.parse("2026-03-08T23:30:00Z").epochSecond
        val t2 = Instant.parse("2026-03-08T17:00:00Z").epochSecond
        val csv = """
            Uid,Sid,Key,Time,Value,UpdateTime
            1,s1,heart_rate,$t1,"{""time"":$t1,""bpm"":64,""timezone"":4}",1000
            1,s1,spo2,$t2,"{""time"":$t2,""spo2"":98,""timezone"":32}",1000
        """.trimIndent()
        val archive = InMemoryArchiveSource(
            mapOf("export_hlth_center_fitness_data.csv" to csv.toByteArray())
        )
        val sink = CollectingRecordSink()

        MiFitnessExportParser.parse(archive, sink, defaultZone = utc)

        assertEquals("2026-03-09", sink.vitalDailies.first { it.metric == ImportedVitalMetric.HEART_RATE }.localDate)
        assertEquals("2026-03-09", sink.vitalDailies.first { it.metric == ImportedVitalMetric.SPO2 }.localDate)
    }

    @Test
    fun `multi-Sid same-minute steps and calories take MAX and accumulate fractional calories in Double`() {
        val tMin1 = Instant.parse("2026-03-09T09:00:00Z").epochSecond
        val tMin2 = Instant.parse("2026-03-09T09:01:00Z").epochSecond
        val tMin3 = Instant.parse("2026-03-09T09:02:00Z").epochSecond
        // Day 2 has NO explicit calories rows -> falls back to steps-row calories
        val tDay2 = Instant.parse("2026-03-10T09:00:00Z").epochSecond

        val csv = """
            Uid,Sid,Key,Time,Value,UpdateTime
            1,phone,steps,$tMin1,"{""time"":$tMin1,""steps"":80,""distance"":60,""calories"":3,""timezone"":0}",100
            1,watch,steps,$tMin1,"{""time"":$tMin1,""steps"":120,""distance"":90,""calories"":5,""timezone"":0}",100
            1,watch,steps,$tMin2,"{""time"":$tMin2,""steps"":50,""distance"":35,""calories"":2,""timezone"":0}",100
            1,phone,calories,$tMin1,"{""time"":$tMin1,""calories"":0.6,""timezone"":0}",100
            1,watch,calories,$tMin1,"{""time"":$tMin1,""calories"":1.4,""timezone"":0}",100
            1,watch,calories,$tMin2,"{""time"":$tMin2,""calories"":1.4,""timezone"":0}",100
            1,watch,calories,$tMin3,"{""time"":$tMin3,""calories"":1.4,""timezone"":0}",100
            1,watch,steps,$tDay2,"{""time"":$tDay2,""steps"":300,""distance"":210,""calories"":12.6,""timezone"":0}",100
        """.trimIndent()

        val archive = InMemoryArchiveSource(mapOf("hlth_center_fitness_data.csv" to csv.toByteArray()))
        val sink = CollectingRecordSink()

        MiFitnessExportParser.parse(archive, sink, defaultZone = utc)

        assertEquals(2, sink.dailyActivities.size)
        val day1 = sink.dailyActivities[0]
        assertEquals("2026-03-09", day1.localDate)
        // min1 MAX(80,120)=120 + min2 50 = 170 steps; activeMinutes = 2
        assertEquals(170, day1.steps)
        assertEquals(125, day1.distanceMeters)
        assertEquals(2, day1.activeMinutes)
        // Explicit calories: min1 MAX(0.6,1.4)=1.4 + min2 1.4 + min3 1.4 = 4.2 -> rounded 4 kcal (not truncated 1+1+1=3!)
        assertEquals(4, day1.activeKcal)

        val day2 = sink.dailyActivities[1]
        assertEquals("2026-03-10", day2.localDate)
        assertEquals(300, day2.steps)
        assertEquals(13, day2.activeKcal) // fallback from steps-row calories 12.6 -> 13
    }

    @Test
    fun `sleep self-calibrates inverted state 2 and 3, deduplicates watch_night_sleep overlap, inherits top sleep_score, and marks watch_daytime_sleep as nap`() {
        val bed = Instant.parse("2026-03-07T22:00:00Z").epochSecond
        val wake = Instant.parse("2026-03-08T05:00:00Z").epochSecond // 420 min span
        val napStart = Instant.parse("2026-03-08T13:00:00Z").epochSecond
        val napEnd = Instant.parse("2026-03-08T13:30:00Z").epochSecond

        // Inverted export: summary says deep=90, light=240, rem=80, awake=10,
        // while items[] has state=2 for 240 min and state=3 for 90 min -> self-calibrates 2=light, 3=deep!
        val sleepJson = """{"total_duration":410,"sleep_score":86,"timezone":0,"segment_details":[{"bedtime":$bed,"wake_up_time":$wake,"sleep_deep_duration":90,"sleep_light_duration":240,"sleep_rem_duration":80,"sleep_awake_duration":10,"items":[{"start_time":$bed,"end_time":${bed + 14400},"state":2},{"start_time":${bed + 14400},"end_time":${bed + 19800},"state":3},{"start_time":${bed + 19800},"end_time":${bed + 24600},"state":4},{"start_time":${bed + 24600},"end_time":$wake,"state":5}]}]}"""
        // Overlapping watch_night_sleep without items[] should be deduped in favor of richer sleep(segment_details[])
        val overlapNightJson = """{"bedtime":${bed + 60},"wake_up_time":${wake - 60},"timezone":0,"sleep_deep_duration":88,"sleep_light_duration":238,"sleep_rem_duration":78,"sleep_awake_duration":10}"""
        val napJson = """{"bedtime":$napStart,"wake_up_time":$napEnd,"timezone":0,"sleep_light_duration":30,"duration":30}"""

        val csv = """
            Uid,Sid,Key,Time,Value,UpdateTime
            1,s1,watch_night_sleep,$bed,"${overlapNightJson.replace("\"", "\"\"")}",100
            1,s1,sleep,$bed,"${sleepJson.replace("\"", "\"\"")}",200
            1,s1,watch_daytime_sleep,$napStart,"${napJson.replace("\"", "\"\"")}",300
        """.trimIndent()

        val archive = InMemoryArchiveSource(mapOf("hlth_center_fitness_data.csv" to csv.toByteArray()))
        val sink = CollectingRecordSink()

        MiFitnessExportParser.parse(archive, sink, defaultZone = utc)

        assertEquals(2, sink.sleeps.size)
        val main = sink.sleeps[0]
        assertEquals("2026-03-08", main.localDate)
        assertFalse(main.isNap)
        assertEquals(86, main.score) // inherited from top-level sleep_score
        assertEquals(410, main.totalMinutes)
        assertEquals(90, main.deepMinutes)
        assertEquals(240, main.lightMinutes)
        assertEquals(80, main.remMinutes)
        assertEquals(10, main.awakeMinutes)
        assertEquals(4, main.stages.size)
        // Verify inverted mapping was self-calibrated: 240-min state=2 became LIGHT, 90-min state=3 became DEEP!
        assertEquals(ImportedSleepStage.STAGE_LIGHT, main.stages[0].stage)
        assertEquals(ImportedSleepStage.STAGE_DEEP, main.stages[1].stage)
        assertEquals(ImportedSleepStage.STAGE_REM, main.stages[2].stage)
        assertEquals(ImportedSleepStage.STAGE_AWAKE, main.stages[3].stage)

        val nap = sink.sleeps[1]
        assertEquals("2026-03-08", nap.localDate)
        assertTrue(nap.isNap)
        assertEquals(30, nap.totalMinutes)
    }

    @Test
    fun `aggregated fitness data fallback filters only daily_report and fills only dates missing from fine-grained table`() {
        val tDay1 = Instant.parse("2026-03-08T08:00:00Z").epochSecond
        val tDay2 = Instant.parse("2026-03-09T00:00:00Z").epochSecond
        val tWeek = Instant.parse("2026-03-10T00:00:00Z").epochSecond

        val fineCsv = """
            Uid,Sid,Key,Time,Value,UpdateTime
            1,s1,steps,$tDay1,"{""time"":$tDay1,""steps"":6000,""distance"":4200,""calories"":210,""timezone"":0}",100
        """.trimIndent()

        val aggCsv = """
            Uid,Sid,Tag,Key,Time,Value,UpdateTime
            1,s1,daily_report,steps,$tDay1,"{""steps"":9999,""distance"":7000,""calories"":400,""timezone"":0}",100
            1,s1,daily_report,steps,$tDay2,"{""steps"":8200,""distance"":5800,""calories"":310,""timezone"":0}",100
            1,s1,weekly_report,steps,$tWeek,"{""steps"":55000,""distance"":40000,""calories"":2100,""timezone"":0}",100
        """.trimIndent()

        val archive = InMemoryArchiveSource(
            mapOf(
                "20260310_1_MiFitness_hlth_center_fitness_data.csv" to fineCsv.toByteArray(),
                "20260310_1_MiFitness_hlth_center_aggregated_fitness_data.csv" to aggCsv.toByteArray()
            )
        )
        val sink = CollectingRecordSink()

        MiFitnessExportParser.parse(archive, sink, defaultZone = utc)

        // Day 1 comes from fine-grained (6000, NOT overwritten by agg 9999);
        // Day 2 filled from agg daily_report (8200);
        // weekly_report on 2026-03-10 filtered out!
        assertEquals(2, sink.dailyActivities.size)
        assertEquals("2026-03-08", sink.dailyActivities[0].localDate)
        assertEquals(6000, sink.dailyActivities[0].steps)
        assertEquals("2026-03-09", sink.dailyActivities[1].localDate)
        assertEquals(8200, sink.dailyActivities[1].steps)
        assertEquals(310, sink.dailyActivities[1].activeKcal)
    }

    @Test
    fun `parses Mi Fitness hlth_center_sport_record csv with outer quotes, UpdateTime and multi-Sid dedup, quarter-hour timezone, and Xiaomi sport_type codes`() {
        val tRunStart = Instant.parse("2026-03-08T23:30:00Z").epochSecond // at timezone=4 (+01:00) -> 2026-03-09 00:30
        val tRunEnd = tRunStart + 1800L // 30 min
        val tStrengthStart = Instant.parse("2026-03-09T10:00:00Z").epochSecond
        val tStrengthEnd = tStrengthStart + 2400L // 40 min
        val tShortNoise = Instant.parse("2026-03-09T12:00:00Z").epochSecond

        val sportCsv = "\uFEFF" + """
            "Uid,Sid,Key,Time,Category,Value,UpTimeData"
            "1000000001,watch1,outdoor_running,$tRunStart,running,"{""start_time"":$tRunStart,""end_time"":$tRunEnd,""duration"":1800,""distance"":5000,""calories"":320,""total_cal"":380,""avg_hrm"":148,""max_hrm"":172,""rise_height"":42.5,""avg_step_freq"":174,""timezone"":4}",100"
            "1000000001,watch1,outdoor_running,$tRunStart,running,"{""start_time"":$tRunStart,""end_time"":$tRunEnd,""duration"":1800,""distance"":5100,""calories"":335,""total_cal"":395,""avg_hrm"":150,""max_hrm"":175,""rise_height"":45.0,""avg_step_freq"":176,""timezone"":4}",200"
            "1000000001,phone1,outdoor_running,${tRunStart + 30},running,"{""start_time"":${tRunStart + 30},""end_time"":$tRunEnd,""duration"":1770,""distance"":5050,""calories"":330,""timezone"":4}",250"
            "1000000001,watch1,sport_record,$tStrengthStart,fitness,"{""start_time"":$tStrengthStart,""end_time"":$tStrengthEnd,""duration"":2400,""sport_type"":308,""total_cal"":260,""avg_hrm"":124,""max_hrm"":152,""timezone"":0}",300"
            "1000000001,watch1,walking,$tShortNoise,walking,"{""start_time"":$tShortNoise,""duration"":5,""calories"":1,""timezone"":0}",300"
            "1000000001,watch1,walking,${tShortNoise + 60},walking,not-json,300"
        """.trimIndent()

        val archive = InMemoryArchiveSource(
            mapOf("20260310_1000000001_MiFitness_hlth_center_sport_record.csv" to sportCsv.toByteArray(StandardCharsets.UTF_8))
        )
        // Workout-only Mi Fitness archive must still be detected!
        assertEquals(ExportVendor.MI_FITNESS, VendorExportDetector.detect(archive.listEntries()))

        val sink = CollectingRecordSink()
        val report = MiFitnessExportParser.parse(archive, sink, defaultZone = utc)

        assertEquals(1, report.detectedFiles.size)
        assertEquals(1, report.skippedMalformedRows)
        // Multi-Sid phone duplicate & 5-second noise dropped -> 2 workouts (strength newer, run older)
        assertEquals(2, sink.workouts.size)

        val strength = sink.workouts[0]
        assertEquals("2026-03-09", strength.localDate)
        assertEquals(WorkoutCategory.STRENGTH, strength.category)
        assertEquals("strength_training", strength.sportTypeKey)
        assertEquals(2400, strength.durationSec)
        assertEquals(260, strength.activeKcal) // fallback to total_cal when calories absent
        assertEquals(124, strength.avgHeartRate)
        assertEquals(152, strength.maxHeartRate)
        assertNull(strength.distanceMeters)

        val run = sink.workouts[1]
        assertEquals("2026-03-09", run.localDate) // shifted by quarter-hour timezone=+4 (+01:00)
        assertEquals(WorkoutCategory.RUNNING, run.category)
        assertEquals("outdoor_running", run.sportTypeKey)
        assertEquals(tRunStart * 1000L, run.startMs)
        assertEquals(tRunEnd * 1000L, run.endMs)
        assertEquals(5100.0, run.distanceMeters!!, 0.1) // newer UpdateTime=200 & richer watch1 won over phone1
        assertEquals(335, run.activeKcal) // active calories preferred over total_cal
        assertEquals(150, run.avgHeartRate)
        assertEquals(175, run.maxHeartRate)
        assertEquals(45.0, run.elevationGainMeters!!, 0.1)
        assertEquals(176, run.avgCadenceSpm)
        assertEquals(5100.0 / 1800.0, run.avgSpeedMps!!, 0.01)
    }
}
