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

import android.content.res.Configuration
import nodomain.freeyourgadget.gadgetbridge.model.HrvSummarySample
import nodomain.freeyourgadget.gadgetbridge.model.HrvValueSample
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository.Bounds
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository.Records
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository.Targets
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class VitaBridgeMetricDetailHrvTest : TestBase() {
    private val zone = ZoneId.of("UTC")
    private val day = LocalDate.of(2026, 12, 15)
    private val bounds = Bounds(day.minusDays(6), day, day, zone)
    private val targets = Targets(8000, 5f, 30, 480, 72)

    private fun hrvValue(date: LocalDate, hour: Int, valueMs: Int): HrvValueSample {
        val tsMs = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        return object : HrvValueSample {
            override fun getTimestamp(): Long = tsMs
            override fun getValue(): Int = valueMs
        }
    }

    private fun hrvSummary(date: LocalDate, weeklyAvg: Int?, lastNightAvg: Int?): HrvSummarySample {
        val tsMs = date.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        return object : HrvSummarySample {
            override fun getTimestamp(): Long = tsMs
            override fun getWeeklyAverage(): Int? = weeklyAvg
            override fun getLastNightAverage(): Int? = lastNightAvg
            override fun getLastNight5MinHigh(): Int? = null
            override fun getBaselineLowUpper(): Int? = null
            override fun getBaselineBalancedLower(): Int? = null
            override fun getBaselineBalancedUpper(): Int? = null
            override fun getStatus(): HrvSummarySample.Status = HrvSummarySample.Status.NONE
        }
    }

    private fun localizedContext(locale: Locale) = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply { setLocale(locale) },
    )

    @Test
    fun aggregateHrvValues_mergesAcrossMultipleDevicesWithoutOverwriting() {
        val records = Records()
        val deviceA = listOf(hrvValue(day, 9, 40), hrvValue(day, 11, 50))
        val deviceB = listOf(hrvValue(day, 15, 60), hrvValue(day, 16, 250)) // 250 out-of-range ignored

        VitaBridgeMetricDetailRepository.aggregateHrvValues(listOf(deviceA, deviceB), bounds, records)

        assertEquals(50, records.hrvValueDailyMean[day])
        assertEquals(60, records.hrvValueLatest[day]?.second)
        assertEquals(40..60, records.observedExtrema[day])
    }

    @Test
    fun buildDay_daytimeSpotReadingsWithNullLastNightSummaryRenderSpotViewWithoutContradiction() {
        val records = Records()
        // Simulates ComputedHrvSummarySampleProvider emitting a summary with weeklyAverage but null lastNightAverage
        records.hrv[day] = hrvSummary(day, weeklyAvg = 52, lastNightAvg = null)
        VitaBridgeMetricDetailRepository.aggregateHrvValues(
            listOf(listOf(hrvValue(day, 10, 48), hrvValue(day, 14, 58))),
            bounds,
            records,
        )

        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)
        val detailZh = VitaBridgeMetricDetailRepository.buildDay(
            TodayCardId.HRV, bounds, records, targets, periodAverage = 53f, context = zhCtx,
        )
        assertTrue(detailZh.hasData)
        assertEquals("58", detailZh.heroValue)
        assertEquals("58 ms · 快测", detailZh.lampText)
        assertTrue(VitaBridgeTodayLayoutEngine.isNumericOnlyLamp(detailZh.lampText))
        assertFalse(detailZh.lampText.contains("晚"))
        assertEquals("今日均值", detailZh.stats[0].label)
        assertEquals("53", detailZh.stats[0].value)
        val chartZh = detailZh.miniChart as MetricMiniChart.RoundedBars
        assertEquals("今天", chartZh.xLabels.last())

        val enCtx = localizedContext(Locale.US)
        val detailEn = VitaBridgeMetricDetailRepository.buildDay(
            TodayCardId.HRV, bounds, records, targets, periodAverage = 53f, context = enCtx,
        )
        assertEquals("58", detailEn.heroValue)
        assertEquals("58 ms · Spot", detailEn.lampText)
        assertTrue(VitaBridgeTodayLayoutEngine.isNumericOnlyLamp(detailEn.lampText))
        assertEquals("Today avg", detailEn.stats[0].label)
        assertEquals("Today", (detailEn.miniChart as MetricMiniChart.RoundedBars).xLabels.last())
    }

    @Test
    fun buildDay_spotReadingsAloneWithoutAnySummarySampleRenderSpotView() {
        val records = Records()
        VitaBridgeMetricDetailRepository.aggregateHrvValues(
            listOf(listOf(hrvValue(day, 14, 62))),
            bounds,
            records,
        )

        val detail = VitaBridgeMetricDetailRepository.buildDay(
            TodayCardId.HRV, bounds, records, targets, periodAverage = 62f, context = null,
        )
        assertTrue(detail.hasData)
        assertEquals("62", detail.heroValue)
        assertEquals("62 ms · 快测", detail.lampText)
        assertTrue(VitaBridgeTodayLayoutEngine.isNumericOnlyLamp(detail.lampText))
        assertEquals("今日均值", detail.stats[0].label)
        assertEquals("62", detail.stats[0].value)
    }

    @Test
    fun buildDay_nightlySummaryTakesPrecedenceOverDaytimeSpotReadings() {
        val records = Records()
        records.hrv[day] = hrvSummary(day, weeklyAvg = 55, lastNightAvg = 61)
        VitaBridgeMetricDetailRepository.aggregateHrvValues(
            listOf(listOf(hrvValue(day, 14, 49))),
            bounds,
            records,
        )

        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)
        val detail = VitaBridgeMetricDetailRepository.buildDay(
            TodayCardId.HRV, bounds, records, targets, periodAverage = 61f, context = zhCtx,
        )
        assertTrue(detail.hasData)
        assertEquals("55", detail.heroValue)
        assertEquals("61 ms · 昨夜", detail.lampText)
        assertTrue(VitaBridgeTodayLayoutEngine.isNumericOnlyLamp(detail.lampText))
        assertEquals("昨夜", detail.stats[0].label)
        assertEquals("61", detail.stats[0].value)
        assertEquals("昨夜", (detail.miniChart as MetricMiniChart.RoundedBars).xLabels.last())
    }
}
