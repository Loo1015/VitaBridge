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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionEstimates
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatFallback
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatStabilizer
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightPeriodMath
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Universal Template-A 2nd-level Weight screen + 3rd-level Single-Measurement Body Composition sheet.
 *
 * - Orders content latest measurement -> selected period summary and trends -> period history.
 * - Falls back to the most recent valid body fat with "沿用 MM/dd" badge + 7-day valid average.
 * - Supports deleting individual records: deletes from local DB, best-effort deletes VitaBridge-owned
 *   Health Connect records, and records a local tombstone so third-party HC records never re-import.
 */
class VitaBridgeWeightDetailActivity : AppCompatActivity() {

    private data class WeightItem(
        val device: GBDevice,
        val sample: WeightSample,
        val composition: BodyCompositionCalculator.BodyComposition?,
        val rawComposition: BodyCompositionCalculator.BodyComposition? = composition,
        val wasStabilized: Boolean = false
    )

    private lateinit var contentRoot: LinearLayout
    private var items: List<WeightItem> = emptyList()
    private val zone = ZoneId.systemDefault()
    private var hasLoaded = false
    private var endDate = LocalDate.now(zone)
    private var range = MetricDetailRange.MONTH
    private val dtFmt = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        // Page skeleton (collapsing 20sp header + clipped scroll viewport) comes from the scaffold.
        range = MetricDetailRange.entries.getOrNull(
            savedInstanceState?.getInt(STATE_RANGE) ?: MetricDetailRange.MONTH.ordinal
        ) ?: MetricDetailRange.MONTH
        val page = VitaBridgePageScaffold.attach(this, "体重与体成分").content
        page.addView(VitaBridgeSegmentedControl.build(
            this, vitaBridgePeriodLabels, range.ordinal,
            allowVerticalOnLargeFont = true, fillWidth = true,
        ) { index ->
            range = MetricDetailRange.entries[index]
            renderContent()
        }.root)
        contentRoot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(contentRoot, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = VitaBridgeUiMode.dp(this@VitaBridgeWeightDetailActivity, 12) })

        reloadData()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_RANGE, range.ordinal)
        super.onSaveInstanceState(outState)
    }

    private fun reloadData() {
        lifecycleScope.launch {
            val now = Instant.now()
            val date = now.atZone(zone).toLocalDate()
            val loaded = withContext(Dispatchers.IO) {
                val nowMs = now.toEpochMilli()
                val fromMs = VitaBridgeWeightPeriodMath.window(date, zone, MetricDetailRange.YEAR).first
                val queryFromMs = fromMs - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS
                val rawItems = mutableListOf<Triple<GBDevice, WeightSample, BodyCompositionCalculator.BodyComposition?>>()
                val devices = GBApplication.app().deviceManager.devices
                    .filter { it.deviceCoordinator.supportsWeightMeasurement(it) }

                GBApplication.acquireDbReadOnly().use { db ->
                    for (dev in devices) {
                        val provider = dev.deviceCoordinator.getWeightSampleProvider(dev, db.daoSession) ?: continue
                        val samples = provider.getAllSamples(queryFromMs, nowMs)
                        for (s in samples) {
                            if (!s.weightKg.isFinite() || s.weightKg <= 0f) continue
                            if (VitaBridgeBodyFatFallback.isDeleted(applicationContext, s.timestamp, s.weightKg)) continue
                            val comp = BodyCompositionEstimates.composition(db.daoSession, s)
                            rawItems.add(Triple(dev, s, comp))
                        }
                    }
                }
                val stabilized = VitaBridgeBodyFatStabilizer.stabilize(
                    rawItems.map { (_, s, comp) ->
                        VitaBridgeBodyFatStabilizer.Input(
                            timestampMs = s.timestamp,
                            weightKg = s.weightKg,
                            impedanceOhm = s.impedanceOhm,
                            rawComposition = comp
                        )
                    }
                )
                rawItems.indices.mapNotNull { idx ->
                    val (dev, s, _) = rawItems[idx]
                    if (s.timestamp < fromMs) return@mapNotNull null
                    val out = stabilized[idx]
                    WeightItem(
                        device = dev,
                        sample = s,
                        composition = out.effectiveComposition,
                        rawComposition = out.rawComposition,
                        wasStabilized = out.wasStabilized
                    )
                }.sortedByDescending { it.sample.timestamp }
            }
            endDate = date
            items = loaded
            hasLoaded = true
            renderContent()
        }
    }

    private fun renderContent() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        contentRoot.removeAllViews()

        if (!hasLoaded) return

        val window = VitaBridgeWeightPeriodMath.window(endDate, zone, range)
        val periodItems = items.takeWhile { it.sample.timestamp in window }
        val entries = items.map { VitaBridgeBodyFatFallback.Entry(it.sample.timestamp, it.sample.weightKg, it.composition) }
        val summary = VitaBridgeBodyFatFallback.resolve(entries, zone)
        val latest = items.firstOrNull()
        if (latest != null) {
            val heightCm = ActivityUser().heightCm
            val bmi = if (heightCm > 0) latest.sample.weightKg / ((heightCm / 100f) * (heightCm / 100f)) else 0f

            // 1. Latest single measurement — W5 精读卡 (B1 VitaBridgeDetailCardView)
            val latestTimeStr = Instant.ofEpochMilli(latest.sample.timestamp).atZone(zone).format(dtFmt)
            val delta = if (items.size > 1) latest.sample.weightKg - items[1].sample.weightKg else 0f
            val deltaText = if (items.size > 1) {
                String.format(Locale.US, "%s %.1f kg 较上次", if (delta <= 0f) "↓" else "↑", kotlin.math.abs(delta))
            } else "首条记录"
            val sevenDayText = summary?.sevenDayAvgBodyFatPercent?.let {
                String.format(Locale.US, "%.1f%% (%d次)", it, summary.sevenDayValidCount)
            } ?: "--"

            val todayCard = VitaBridgeDetailCardView(this).apply {
                setContent(
                    label = "最近一次称重",
                    meta = "$latestTimeStr · 体成分详情 ›",
                    heroValue = String.format(Locale.US, "%.1f", latest.sample.weightKg),
                    heroUnit = "kg",
                    deltaText = deltaText,
                    deltaPositive = delta <= 0f,
                    lampState = heroLampState(latest.sample.weightKg, bmi, summary),
                    tags = emptyList(),
                    stats = listOf(
                        VitaBridgeDetailCardView.Stat(
                            if (bmi > 0f) String.format(Locale.US, "%.1f", bmi) else "--", "BMI"),
                        VitaBridgeDetailCardView.Stat(sevenDayText, "7 天体脂均值"),
                        VitaBridgeDetailCardView.Stat(
                            latest.composition?.muscleMassKg?.let { String.format(Locale.US, "%.1f", it) } ?: "--", "肌肉量 kg"),
                        VitaBridgeDetailCardView.Stat(
                            latest.composition?.boneMassKg?.let { String.format(Locale.US, "%.1f", it) } ?: "--", "骨量 kg"),
                    ),
                )
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this, cornerRadiusDp = 20)
                setOnClickListener { showSingleMeasurementSheet(latest, summary) }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            contentRoot.addView(todayCard)
        }

        if (periodItems.isEmpty()) {
            val emptyCard = makeCard(topMarginDp = if (latest == null) 0 else 12)
            emptyCard.addView(
                TextView(this).apply {
                    text = "这个周期暂无称重记录。"
                    textSize = 13.5f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    setPadding(dp(18), dp(22), dp(18), dp(22))
                }
            )
            contentRoot.addView(emptyCard)
            return
        }

        val trendReadings = buildTrendReadings(periodItems.size)
        val periodSummary = VitaBridgeWeightPeriodMath.summarize(trendReadings) ?: return
        val trendCard = makeCard(topMarginDp = 12)
        val trendBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val daysLabel = when (range) {
            MetricDetailRange.WEEK -> "近 7 天"
            MetricDetailRange.MONTH -> "近 30 天"
            MetricDetailRange.YEAR -> "近 365 天"
        }
        val deltaText = periodSummary.deltaKg?.let { String.format(Locale.US, "%+.1f kg", it) }
        fun value(number: Number?, unit: String): String =
            number?.let { String.format(Locale.US, "%.1f%s", it.toDouble(), unit) } ?: "—"

        trendBox.addView(TextView(this).apply {
            text = "$daysLabel · ${periodItems.size} 次称重"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
        })
        trendBox.addPeriodRow("体重变化 · 较期内首次", deltaText ?: "—")
        trendBox.addPeriodRow("平均体重", value(periodSummary.averageKg, " kg"))
        trendBox.addPeriodRow("最高 / 最低体重",
            "${value(periodSummary.maxKg, " kg")} / ${value(periodSummary.minKg, " kg")}")
        trendBox.addPeriodRow("平均体脂 · 有记录", value(periodSummary.averageFat, "%"))
        trendBox.addPeriodRow("最高 / 最低体脂 · 有记录",
            "${value(periodSummary.maxFat, "%")} / ${value(periodSummary.minFat, "%")}")
        trendBox.addView(VitaBridgeWeightTrendChartView(this).apply {
            setReadings(trendReadings, window)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        })
        trendCard.addView(trendBox)
        contentRoot.addView(trendCard)

        // 3. History List Card (tap row -> 3rd-level detail & delete)
        val listCard = makeCard(topMarginDp = 12)
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(8))
        }
        listBox.addView(
            TextView(this).apply {
                text = "历史记录（点单条查看体成分 / 删除）"
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                setPadding(0, 0, 0, dp(8))
            }
        )
        periodItems.forEachIndexed { idx, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(2), dp(11), dp(2), dp(11))
                VitaBridgeUiMode.applyRippleForeground(this)
                setOnClickListener {
                    val recordSummary = VitaBridgeBodyFatFallback.resolve(entries.subList(idx, entries.size), zone)
                    showSingleMeasurementSheet(item, recordSummary)
                }
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val fatStr = item.composition?.bodyFatPercent?.takeIf { it > 0f }
                ?.let { String.format(Locale.US, "体脂 %.1f%%", it) } ?: "未测体脂"
            textCol.addView(
                TextView(this).apply {
                    text = String.format(Locale.US, "%.1f kg · %s", item.sample.weightKg, fatStr)
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                }
            )
            val tsStr = Instant.ofEpochMilli(item.sample.timestamp).atZone(zone).format(dtFmt)
            textCol.addView(
                TextView(this).apply {
                    text = "$tsStr · ${item.device.aliasOrName}"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    setPadding(0, dp(2), 0, 0)
                }
            )
            row.addView(textCol)
            row.addView(VitaBridgeRows.chevron(this, tintRes = R.color.vb_ink4))
            listBox.addView(row)
            if (idx < periodItems.lastIndex) {
                listBox.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_hair))
                })
            }
        }
        listCard.addView(listBox)
        contentRoot.addView(listCard)
    }

    private fun buildTrendReadings(count: Int): List<VitaBridgeWeightTrendMath.Reading> {
        var carriedFat: Float? = null
        return buildList {
            for (index in items.indices.reversed()) {
                val item = items[index]
                val measuredFat = item.composition?.bodyFatPercent?.takeIf { it.isFinite() && it > 0f }
                if (measuredFat != null) carriedFat = measuredFat
                if (index >= count) continue
                val weight = VitaBridgeWeightTrendMath.Point(item.sample.timestamp, item.sample.weightKg)
                val fat = carriedFat?.let {
                    VitaBridgeWeightTrendMath.BodyFatPoint(weight.copy(value = it), measuredFat != null)
                }
                add(VitaBridgeWeightTrendMath.Reading(weight, fat))
            }
        }
    }

    private fun showSingleMeasurementSheet(
        item: WeightItem,
        summary: VitaBridgeBodyFatFallback.Summary?
    ) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val zone = ZoneId.systemDefault()
        val tsStr = Instant.ofEpochMilli(item.sample.timestamp).atZone(zone).format(dtFmt)
        val comp = item.composition
        val effFat = comp?.bodyFatPercent?.takeIf { it > 0f } ?: summary?.effectiveBodyFatPercent
        val leanKg = effFat?.let { item.sample.weightKg * (1f - it / 100f) }
        val heightCm = ActivityUser().heightCm
        val bmi = if (heightCm > 0) item.sample.weightKg / ((heightCm / 100f) * (heightCm / 100f)) else 0f

        val deletePill = VitaBridgeButtons.rowCapsule(this, "删除记录", tone = VitaBridgeButtons.Tone.DANGER_TONAL)
        // Shared sheet shell: one drag handle, one 20sp heading block and one EXPANDED behavior.
        val sheet = VitaBridgeBottomSheet.create(
            this,
            title = String.format(Locale.US, "单次称重 · %.1f kg", item.sample.weightKg),
            subtitle = "$tsStr · ${item.device.aliasOrName}",
            headerTrailing = deletePill,
            scrollable = true,
        )
        val dialog = sheet.dialog
        val root = sheet.body
        deletePill.setOnClickListener { confirmDeleteItem(item, dialog) }

        val metrics = buildList {
            add(
                "体脂率" to (comp?.bodyFatPercent?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f%%（实测）", it) }
                    ?: effFat?.let { String.format(Locale.US, "%.1f%%（%s）", it, summary?.bodyFatSourceDateLabel ?: "沿用") } ?: "--")
            )
            add("瘦体重" to (leanKg?.let { String.format(Locale.US, "%.1f kg", it) } ?: "--"))
            add("BMI" to (if (bmi > 0f) String.format(Locale.US, "%.1f", bmi) else "--"))
            add("肌肉量" to (comp?.muscleMassKg?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f kg", it) } ?: "--"))
            add("体水分率" to (comp?.bodyWaterPercent?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--"))
            add("骨量" to (comp?.boneMassKg?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.2f kg", it) } ?: "--"))
            add("基础代谢估算" to (comp?.basalMetabolicRate?.takeIf { it > 0 }?.let { "$it kcal/天" } ?: "--"))
            item.sample.impedanceOhm?.takeIf { it > 0 }?.let { ohm ->
                add("测量阻抗" to "$ohm Ω")
            }
        }
        val detailCard = makeCard()
        val detailBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        metrics.forEachIndexed { idx, (k, v) ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(9), 0, dp(9))
                addView(TextView(this@VitaBridgeWeightDetailActivity).apply {
                    text = k; textSize = 13.5f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink2))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(TextView(this@VitaBridgeWeightDetailActivity).apply {
                    text = v; textSize = 14f; setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                })
            }
            detailBox.addView(r)
            if (idx < metrics.lastIndex) {
                detailBox.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_hair))
                })
            }
        }
        detailCard.addView(detailBox)
        root.addView(detailCard)

        if (item.wasStabilized && item.rawComposition != null) {
            root.addView(
                TextView(this).apply {
                    text = String.format(
                        Locale.US,
                        "原始阻抗估算体脂 %.1f%% 波动偏大，已按近期同体重基线平滑校准",
                        item.rawComposition.bodyFatPercent
                    )
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    setPadding(dp(4), dp(10), dp(4), 0)
                }
            )
        }

        // The shared shell already wired applyVitaBridgeBottomSheet.
        sheet.show()
    }

    private fun confirmDeleteItem(item: WeightItem, parentSheet: BottomSheetDialog) {
        VitaBridgeDialogs.showConfirm(
            this,
            "删除这条称重记录？",
            "将删除本地记录，并尝试同步删除由 VitaBridge 写入 Health Connect 的对应记录；若该记录由第三方 App 写入 Health Connect，VitaBridge 将永久忽略它、不再重新读取。",
            "确认删除",
            destructive = true,
        ) {
            parentSheet.dismiss()
            deleteItemEverywhere(item)
        }
    }

    private fun deleteItemEverywhere(item: WeightItem) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                // 1. Mark tombstone so third-party HC records never bounce back
                VitaBridgeBodyFatFallback.markDeleted(applicationContext, item.sample.timestamp, item.sample.weightKg)

                // 2. Delete from local GreenDAO database
                runCatching {
                    GBApplication.acquireDB().use { db ->
                        db.daoSession.delete(item.sample)
                    }
                }

                // 3. Best-effort delete VitaBridge-owned records in Health Connect within ±1s window
                runCatching {
                    val client = HealthConnectClientProvider.healthConnectInit(applicationContext) ?: return@runCatching
                    val granted = client.permissionController.getGrantedPermissions()
                    val filter = TimeRangeFilter.between(
                        Instant.ofEpochMilli(item.sample.timestamp - 1000L),
                        Instant.ofEpochMilli(item.sample.timestamp + 1000L)
                    )
                    if (HealthPermission.getWritePermission(WeightRecord::class) in granted) {
                        client.deleteRecords(WeightRecord::class, filter)
                    }
                    if (HealthPermission.getWritePermission(BodyFatRecord::class) in granted) {
                        client.deleteRecords(BodyFatRecord::class, filter)
                    }
                }
            }
            Toast.makeText(this@VitaBridgeWeightDetailActivity, "已删除该条称重记录", Toast.LENGTH_SHORT).show()
            reloadData()
        }
    }

    private fun makeCard(topMarginDp: Int = 0): MaterialCardView =
        VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE, topMarginDp = topMarginDp)

    companion object {
        private const val STATE_RANGE = "weight_range"

        internal fun heroLampState(
            weightKg: Float,
            bmi: Float,
            summary: VitaBridgeBodyFatFallback.Summary?,
        ): Pair<VitaBridgeStatusLampView.Kind, String> {
            val fat = summary?.effectiveBodyFatPercent
            val text = when {
                fat != null && summary.bodyFatSourceDateLabel == null ->
                    String.format(Locale.US, "体脂 %.1f%% · 实测", fat)
                fat != null ->
                    String.format(Locale.US, "体脂 %.1f%% · %s", fat, summary.bodyFatSourceDateLabel)
                bmi > 0f ->
                    String.format(Locale.US, "BMI %.1f", bmi)
                else ->
                    String.format(Locale.US, "%.1f kg", weightKg)
            }
            return VitaBridgeStatusLampView.Kind.OK to text
        }

        @JvmStatic
        fun createIntent(context: Context): Intent =
            Intent(context, VitaBridgeWeightDetailActivity::class.java)
    }
}
