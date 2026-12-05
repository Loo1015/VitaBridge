package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatFallback
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class VitaBridgeHealthDataTruthTest {

    @Test
    fun weightHeroLampUsesNumericBodyFatOrBmiAndAlwaysStaysOk() {
        val measured = VitaBridgeBodyFatFallback.Summary(
            latestWeightKg = 71.2f,
            latestTimestampMs = 1_700_000_000_000L,
            effectiveComposition = null,
            effectiveBodyFatPercent = 18.4f,
            isBodyFatFallback = false,
            bodyFatSourceDateLabel = null,
            sevenDayAvgBodyFatPercent = 18.5f,
            sevenDayValidCount = 3,
        )
        val measuredLamp = VitaBridgeWeightDetailActivity.heroLampState(71.2f, 22.8f, measured)
        assertEquals(VitaBridgeStatusLampView.Kind.OK, measuredLamp.first)
        assertEquals("体脂 18.4% · 实测", measuredLamp.second)
        assertFalse(measuredLamp.second.contains("目标区间内"))
        assertFalse(measuredLamp.second.contains("体脂 实测体脂"))

        val carried = measured.copy(isBodyFatFallback = true, bodyFatSourceDateLabel = "沿用 12/01")
        val carriedLamp = VitaBridgeWeightDetailActivity.heroLampState(71.2f, 22.8f, carried)
        assertEquals(VitaBridgeStatusLampView.Kind.OK, carriedLamp.first)
        assertEquals("体脂 18.4% · 沿用 12/01", carriedLamp.second)

        val bmiFallback = VitaBridgeWeightDetailActivity.heroLampState(71.2f, 22.8f, null)
        assertEquals(VitaBridgeStatusLampView.Kind.OK, bmiFallback.first)
        assertEquals("BMI 22.8", bmiFallback.second)

        val weightFallback = VitaBridgeWeightDetailActivity.heroLampState(71.2f, 0f, null)
        assertEquals(VitaBridgeStatusLampView.Kind.OK, weightFallback.first)
        assertEquals("71.2 kg", weightFallback.second)
    }

    @Test
    fun goalsIncludeAllSupportedConfiguredTargetsWhenSleepIsMetAndStepsAreZero() {
        var streakLookbackInvoked = false
        val goals = VitaBridgeTodaySnapshotLoader.buildGoalsData(
            supportsSteps = true,
            supportsSleep = true,
            stepsGoal = 8_000,
            distanceGoalMeters = 5_000,
            activeTimeGoalMinutes = 30,
            sleepGoalMinutes = 480,
            steps = null,
            distance = null,
            activeTime = null,
            sleep = TodaySnapshot.SleepData(
                totalMinutes = 480,
                score = 88,
                deepMinutes = 110,
                lightMinutes = 270,
                remMinutes = 100,
                awakeMinutes = 10,
            ),
            computeStreak = {
                streakLookbackInvoked = true
                5
            },
        )
        assertNotNull(goals)
        goals!!
        assertEquals(1, goals.metCount)
        assertEquals(4, goals.totalCount)
        assertEquals(0, goals.streakDays)
        assertFalse(streakLookbackInvoked)
        assertEquals(listOf("步数", "距离", "活动", "睡眠"), goals.items.map { it.label })
        assertEquals(1f, goals.items[3].fraction, 0.001f)
        assertEquals(0f, goals.items[0].fraction, 0.001f)

        assertFalse(
            VitaBridgeTodaySnapshotLoader.didDayMeetAllGoals(
                hasStepDevice = true,
                hasSleepDevice = true,
                stepsGoal = 8_000,
                distanceGoalMeters = 5_000,
                activeTimeGoalMinutes = 30,
                sleepDurationGoal = 480,
                totalSteps = 0L,
                totalDistanceCm = 0L,
                totalActiveMin = 0L,
                sleepMin = 480,
            )
        )
    }

    @Test
    fun goalsReturnNullWhenDayHasNoMovementOrSleepData() {
        val goals = VitaBridgeTodaySnapshotLoader.buildGoalsData(
            supportsSteps = true,
            supportsSleep = true,
            stepsGoal = 8_000,
            distanceGoalMeters = 5_000,
            activeTimeGoalMinutes = 30,
            sleepGoalMinutes = 480,
            steps = null,
            distance = null,
            activeTime = null,
            sleep = null,
        )
        assertNull(goals)
    }

    @Test
    fun metricDetailGoalProgressMatchesTodayDenominatorAndUnsyncedBehavior() {
        val day = LocalDate.of(2026, 12, 3)
        val targets = VitaBridgeMetricDetailRepository.Targets(
            steps = 8_000,
            km = 5f,
            active = 30,
            sleep = 480,
            stepLengthCm = 70,
            supportsSteps = true,
            supportsSleep = true,
        )
        val emptyRecords = VitaBridgeMetricDetailRepository.Records()
        val emptyProgress = VitaBridgeMetricDetailRepository.goalProgress(day, targets, emptyRecords)
        assertEquals(0, emptyProgress.total)
        assertNull(emptyProgress.percent)

        val sleepOnlyRecords = VitaBridgeMetricDetailRepository.Records().apply {
            sleep[day] = VitaBridgeMetricDetailRepository.Night(
                total = 480,
                stages = listOf(10, 100, 270, 100),
                mainStages = emptyList(),
                awakeCount = 1,
            )
        }
        val sleepOnlyProgress = VitaBridgeMetricDetailRepository.goalProgress(day, targets, sleepOnlyRecords)
        assertEquals(1, sleepOnlyProgress.met)
        assertEquals(4, sleepOnlyProgress.total)
        assertEquals(25f, sleepOnlyProgress.percent ?: -1f, 0.01f)

        val bounds = VitaBridgeMetricDetailRepository.Bounds(day, day, day, ZoneId.of("UTC"))
        val detail = VitaBridgeMetricDetailRepository.buildDay(
            TodayCardId.GOALS, bounds, sleepOnlyRecords, targets, 25f,
        )
        assertEquals("1/4", detail.heroValue)
        assertEquals("1/4 项达标", detail.lampText)
        assertEquals(VitaBridgeStatusLampView.Kind.ACTIVE, detail.lampKind)
    }

    @Test
    fun unsyncedHistoricalDayLeavesAvailableIdsEmptyWhileTodayPreservesBmrAndCarriedWeight() {
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 12, 1)
        val priorWeightMs = day.minusDays(2).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()

        val pastHasActivity = VitaBridgeTodaySnapshotLoader.hasDayActivity(
            isToday = false,
            day = day,
            zone = zone,
            hasWorkouts = false,
            hasHr = false,
            hasSleep = false,
            hasHrv = false,
            hasSteps = false,
            hasDistance = false,
            hasActiveTime = false,
            hasStress = false,
            hasSpo2 = false,
            weightTimestampMs = priorWeightMs,
        )
        assertFalse(pastHasActivity)

        val pastAvailable = VitaBridgeTodaySnapshotLoader.resolveAvailableIds(
            isToday = false,
            hasDayActivity = pastHasActivity,
            hasKcal = true,
            hasHr = false,
            hasSleep = false,
            hasHrv = false,
            hasSteps = false,
            hasDistance = false,
            hasActiveTime = false,
            hasStress = false,
            hasSpo2 = false,
            hasWeight = true,
            hasWorkout = false,
            hasGoals = false,
        )
        assertTrue(pastAvailable.isEmpty())

        val todayHasActivity = VitaBridgeTodaySnapshotLoader.hasDayActivity(
            isToday = true,
            day = day,
            zone = zone,
            hasWorkouts = false,
            hasHr = false,
            hasSleep = false,
            hasHrv = false,
            hasSteps = false,
            hasDistance = false,
            hasActiveTime = false,
            hasStress = false,
            hasSpo2 = false,
            weightTimestampMs = priorWeightMs,
        )
        assertTrue(todayHasActivity)

        val todayAvailable = VitaBridgeTodaySnapshotLoader.resolveAvailableIds(
            isToday = true,
            hasDayActivity = todayHasActivity,
            hasKcal = true,
            hasHr = false,
            hasSleep = false,
            hasHrv = false,
            hasSteps = false,
            hasDistance = false,
            hasActiveTime = false,
            hasStress = false,
            hasSpo2 = false,
            hasWeight = true,
            hasWorkout = false,
            hasGoals = false,
        )
        assertEquals(setOf(TodayCardId.KCAL, TodayCardId.WEIGHT), todayAvailable)
    }

    @Test
    fun stressDetailLampUsesNumericRangeWithoutSubjectiveLabelAndStepsUsesActiveMinutes() {
        val day = LocalDate.of(2026, 12, 3)
        val zone = ZoneId.of("UTC")
        val bounds = VitaBridgeMetricDetailRepository.Bounds(day, day, day, zone)
        val targets = VitaBridgeMetricDetailRepository.Targets(
            steps = 8_000,
            km = 5f,
            active = 30,
            sleep = 480,
            stepLengthCm = 70,
        )

        val stressRecords = VitaBridgeMetricDetailRepository.Records().apply {
            stressRanges = intArrayOf(1, 30, 60, 80, 100)
            vitals[day] = VitaBridgeMetricDetailRepository.Vitals(
                latest = 84,
                mean = 82f,
                min = 24,
                max = 91,
                count = 18,
            )
            dayReadings += listOf(
                VitaBridgeMetricDetailRepository.Reading(bounds.dayStart + 3_600L, 24),
                VitaBridgeMetricDetailRepository.Reading(bounds.dayStart + 7_200L, 91),
            )
        }
        val highStress = VitaBridgeMetricDetailRepository.buildDay(
            TodayCardId.STRESS, bounds, stressRecords, targets, null,
        )
        assertEquals("24–91 · 监测 18 次", highStress.lampText)
        assertEquals(VitaBridgeStatusLampView.Kind.WARN, highStress.lampKind)
        for (subjective in listOf("放松", "温和", "适度", "高")) {
            assertFalse(highStress.lampText.contains(subjective))
        }

        stressRecords.vitals[day] = VitaBridgeMetricDetailRepository.Vitals(
            latest = 42,
            mean = 38f,
            min = 20,
            max = 55,
            count = 12,
        )
        val normalStress = VitaBridgeMetricDetailRepository.buildDay(
            TodayCardId.STRESS, bounds, stressRecords, targets, null,
        )
        assertEquals("20–55 · 监测 12 次", normalStress.lampText)
        assertEquals(VitaBridgeStatusLampView.Kind.OK, normalStress.lampKind)

        val stepRecords = VitaBridgeMetricDetailRepository.Records().apply {
            movement[day] = VitaBridgeMetricDetailRepository.Movement(
                steps = 4_200,
                km = 3.1f,
                activeSeconds = 25 * 60L,
            )
        }
        val stepsDetail = VitaBridgeMetricDetailRepository.buildDay(
            TodayCardId.STEPS, bounds, stepRecords, targets, 4_000f,
        )
        assertTrue(stepsDetail.stats.any { it.label == "活动分钟" && it.value == "25" })
        assertFalse(stepsDetail.stats.any { it.label == "活动分" })
    }

    @Test
    fun historicalWeighTimeLabelDoesNotClaimTodayOrYesterdayRelativeToWallClock() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 4)
        val yesterday = today.minusDays(1)
        val tsYesterdayMorning = yesterday.atTime(8, 15).atZone(zone).toInstant().toEpochMilli()
        val tsTodayMorning = today.atTime(7, 30).atZone(zone).toInstant().toEpochMilli()

        assertEquals(
            "今晨 07:30 · 体脂秤",
            VitaBridgeTodayFragment.formatWeighTime(tsTodayMorning, today, zone, today),
        )
        assertEquals(
            "昨日 08:15 · 体脂秤",
            VitaBridgeTodayFragment.formatWeighTime(tsYesterdayMorning, today, zone, today),
        )
        val historicalSameDay = VitaBridgeTodayFragment.formatWeighTime(tsYesterdayMorning, yesterday, zone, today)
        assertEquals("08:15 · 体脂秤", historicalSameDay)
        assertFalse(historicalSameDay.contains("今"))
        assertFalse(historicalSameDay.contains("昨"))

        val twoDaysAgoMs = today.minusDays(2).atTime(9, 5).atZone(zone).toInstant().toEpochMilli()
        assertEquals(
            "12月2日 09:05 · 体脂秤",
            VitaBridgeTodayFragment.formatWeighTime(twoDaysAgoMs, yesterday, zone, today),
        )
    }
}
