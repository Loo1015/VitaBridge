package nodomain.freeyourgadget.gadgetbridge.vitabridge

import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class VitaBridgeDailyBriefFormatterTest {
    private val day = LocalDate.of(2026, 12, 4)

    @Test
    fun formatsAllMetricsInStableOrder() {
        val brief = VitaBridgeDailyBriefFormatter.format(
            DailyBriefInput(
                date = day,
                steps = 8432,
                sleepText = "7小时12分",
                restingHr = 58,
                spo2Percent = 98,
                stressScore = 32,
                activeKcal = 420,
                workoutSummary = "跑步 5.2 km",
            )
        )
        assertEquals(
            listOf(
                "VitaBridge 健康简报 · 2026-12-04",
                "步数：8432",
                "睡眠：7小时12分",
                "静息心率：58 bpm",
                "血氧：98%",
                "压力：32",
                "活动消耗：420 kcal",
                "运动：跑步 5.2 km",
            ).joinToString("\n"),
            brief
        )
    }

    @Test
    fun omitsNullAndBlankMetricsCleanly() {
        val brief = VitaBridgeDailyBriefFormatter.format(
            DailyBriefInput(
                date = day,
                steps = 5000,
                sleepText = "  ",
                restingHr = null,
                spo2Percent = 97,
                stressScore = null,
                activeKcal = 180,
                workoutSummary = null,
            )
        )
        assertEquals(
            listOf(
                "VitaBridge 健康简报 · 2026-12-04",
                "步数：5000",
                "血氧：97%",
                "活动消耗：180 kcal",
            ).joinToString("\n"),
            brief
        )
    }

    @Test
    fun followsCardOrderAndOmitsDisabledMetrics() {
        val brief = VitaBridgeDailyBriefFormatter.format(
            DailyBriefInput(date = day, steps = 8432, restingHr = 58, stressScore = 32),
            order = listOf(TodayCardId.STRESS, TodayCardId.STEPS, TodayCardId.SPO2, TodayCardId.HR),
            enabled = setOf(TodayCardId.HR, TodayCardId.SPO2, TodayCardId.STRESS),
        )
        assertEquals(
            listOf("VitaBridge 健康简报 · 2026-12-04", "压力：32", "静息心率：58 bpm"),
            brief.lines(),
        )
    }

    @Test
    fun fallsBackWhenAllMetricsAreNull() {
        val brief = VitaBridgeDailyBriefFormatter.format(DailyBriefInput(date = day))
        assertEquals(
            "VitaBridge 健康简报 · 2026-12-04\n今日暂无同步数据",
            brief
        )
        assertTrue(brief.contains("VitaBridge"))
    }
}
