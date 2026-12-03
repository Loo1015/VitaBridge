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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Universal Template-A 2nd-level Weight screen + 3rd-level Single-Measurement Body Composition sheet.
 *
 * - Orders content Today-first -> 30-day summary -> History measurement list.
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
    private val dtFmt = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val scroll = NestedScrollView(this).apply {
            VitaBridgeUiMode.applyPaperOrBlackBackground(this)
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        contentRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(36))
        }
        scroll.addView(contentRoot)
        setContentView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(contentRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(20), bars.top + dp(10), dp(20), bars.bottom + dp(36))
            insets
        }

        reloadData()
    }

    private fun reloadData() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val nowMs = System.currentTimeMillis()
                val fromMs = nowMs - 90L * 24L * 60L * 60L * 1000L
                val queryFromMs = fromMs - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS
                val rawItems = mutableListOf<Triple<GBDevice, WeightSample, BodyCompositionCalculator.BodyComposition?>>()
                val devices = GBApplication.app().deviceManager.devices
                    .filter { it.deviceCoordinator.supportsWeightMeasurement(it) }

                GBApplication.acquireDbReadOnly().use { db ->
                    for (dev in devices) {
                        val provider = dev.deviceCoordinator.getWeightSampleProvider(dev, db.daoSession) ?: continue
                        val samples = provider.getAllSamples(queryFromMs, nowMs)
                        for (s in samples) {
                            if (s.weightKg <= 0f) continue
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
            items = loaded
            renderContent()
        }
    }

    private fun renderContent() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        contentRoot.removeAllViews()
        contentRoot.addView(buildHeader("体重与体成分"))

        if (items.isEmpty()) {
            val emptyCard = makeCard()
            emptyCard.addView(
                TextView(this).apply {
                    text = "最近 90 天暂无称重记录。上秤测量并同步后，这里将优先展示今日称重、近 7 天体脂均值与历史记录。"
                    textSize = 13.5f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    setPadding(dp(18), dp(22), dp(18), dp(22))
                }
            )
            contentRoot.addView(emptyCard)
            return
        }

        val zone = ZoneId.systemDefault()
        val entries = items.map { VitaBridgeBodyFatFallback.Entry(it.sample.timestamp, it.sample.weightKg, it.composition) }
        val summary = VitaBridgeBodyFatFallback.resolve(entries, zone)
        val latest = items.first()
        val heightCm = ActivityUser().heightCm
        val bmi = if (heightCm > 0) latest.sample.weightKg / ((heightCm / 100f) * (heightCm / 100f)) else 0f

        // 1. Latest single measurement — W5 精读卡 (B1 VitaBridgeDetailCardView)
        val latestTimeStr = Instant.ofEpochMilli(latest.sample.timestamp).atZone(zone).format(dtFmt)
        val delta = if (items.size > 1) latest.sample.weightKg - items[1].sample.weightKg else 0f
        val deltaText = if (items.size > 1) {
            String.format(Locale.US, "%s %.1f kg 较上次", if (delta <= 0f) "↓" else "↑", kotlin.math.abs(delta))
        } else "首条记录"
        val fatTag = summary?.bodyFatSourceDateLabel ?: if (summary?.effectiveBodyFatPercent != null) "实测体脂" else "暂无体脂"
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
                lampState = if (delta <= 0f) {
                    VitaBridgeStatusLampView.Kind.OK to "目标区间内 · 体脂 $fatTag"
                } else {
                    VitaBridgeStatusLampView.Kind.WARN to "较上次回升 · 体脂 $fatTag"
                },
                tags = listOfNotNull(summary?.effectiveBodyFatPercent?.let {
                    String.format(Locale.US, "体脂 %.1f%%", it)
                }),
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
            setOnClickListener { showSingleMeasurementSheet(latest, summary) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        contentRoot.addView(todayCard)

        // 2. Trend card — W5 一句话结论 + 平滑趋势线 + 汇总数字
        val recent30 = items.take(30)
        val minKg = recent30.minOf { it.sample.weightKg }
        val maxKg = recent30.maxOf { it.sample.weightKg }
        val avgKg = recent30.map { it.sample.weightKg }.average().toFloat()
        val change30 = if (recent30.size > 1) recent30.first().sample.weightKg - recent30.last().sample.weightKg else 0f
        val trendCard = makeCard(topMarginDp = 12)
        val trendBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        trendBox.addView(VitaBridgeConclusionView(this).apply {
            setContent(
                avgText = "近 30 次均重 ${String.format(Locale.US, "%.1f", avgKg)} kg",
                changeText = String.format(Locale.US, "%s%.1f kg · 较首次", if (change30 <= 0f) "" else "+", change30),
                positive = change30 <= 0f,
            )
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        // 平滑趋势线：时间从旧到新，复用已有 MiniSparkView（不引入新图表引擎）
        val trendPoints = recent30.asReversed().map { it.sample.weightKg }
        if (trendPoints.size >= 2) {
            trendBox.addView(VitaBridgeMiniSparkView(this).apply {
                setPoints(trendPoints, R.color.vb_leaf)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(92)).apply { topMargin = dp(8) }
                contentDescription = "近 30 次体重平滑趋势线"
            })
        }
        val statRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        listOf(
            "最低" to String.format(Locale.US, "%.1f", minKg),
            "最高" to String.format(Locale.US, "%.1f", maxKg),
            "变化" to String.format(Locale.US, "%s%.1f", if (change30 <= 0f) "" else "+", change30),
            "次数" to recent30.size.toString(),
        ).forEachIndexed { idx, (lbl, valStr) ->
            if (idx > 0) {
                statRow.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(1), dp(30)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_hair))
                })
            }
            statRow.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@VitaBridgeWeightDetailActivity).apply {
                    text = valStr
                    setTextAppearance(R.style.TextAppearance_VitaBridge_Num)
                    textSize = 17f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                    gravity = Gravity.CENTER
                })
                addView(TextView(this@VitaBridgeWeightDetailActivity).apply {
                    text = lbl
                    textSize = 11.5f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    gravity = Gravity.CENTER
                    setPadding(0, dp(3), 0, 0)
                })
            })
        }
        trendBox.addView(statRow)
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
        items.forEachIndexed { idx, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(2), dp(11), dp(2), dp(11))
                setOnClickListener { showSingleMeasurementSheet(item, summary) }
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
                    textSize = 11.5f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    setPadding(0, dp(2), 0, 0)
                }
            )
            row.addView(textCol)
            row.addView(
                ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                    setImageResource(R.drawable.ic_vb_chev)
                    setColorFilter(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink4))
                }
            )
            listBox.addView(row)
            if (idx < items.lastIndex) {
                listBox.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_hair))
                })
            }
        }
        listCard.addView(listBox)
        contentRoot.addView(listCard)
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

        val dialog = BottomSheetDialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(26))
        }
        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
            setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
        })

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        header.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@VitaBridgeWeightDetailActivity).apply {
                    text = String.format(Locale.US, "单次称重 · %.1f kg", item.sample.weightKg)
                    textSize = 18f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                })
                addView(TextView(this@VitaBridgeWeightDetailActivity).apply {
                    text = "$tsStr · ${item.device.aliasOrName}"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                })
            }
        )
        header.addView(
            TextView(this).apply {
                text = "删除记录"
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_amber_ink))
                setBackgroundResource(R.drawable.vb_bg_pill_amber_tint)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                isFocusable = true
                setOnClickListener { confirmDeleteItem(item, dialog) }
            }
        )
        root.addView(header)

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
                    textSize = 11.5f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink3))
                    setPadding(dp(4), dp(10), dp(4), 0)
                }
            )
        }

        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, root)
        dialog.show()
    }

    private fun confirmDeleteItem(item: WeightItem, parentSheet: BottomSheetDialog) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除这条称重记录？")
            .setMessage("将删除本地记录，并尝试同步删除由 VitaBridge 写入 Health Connect 的对应记录；若该记录由第三方 App 写入 Health Connect，VitaBridge 将永久忽略它、不再重新读取。")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("确认删除") { _, _ ->
                parentSheet.dismiss()
                deleteItemEverywhere(item)
            }
            .show()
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

    private fun buildHeader(titleText: String): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(16))
            addView(
                FrameLayout(this@VitaBridgeWeightDetailActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    setBackgroundResource(R.drawable.vb_bg_round_btn)
                    elevation = dp(2).toFloat()
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { finish() }
                    addView(
                        ImageView(this@VitaBridgeWeightDetailActivity).apply {
                            layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                            setImageResource(R.drawable.ic_vb_back)
                            setColorFilter(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                        }
                    )
                }
            )
            addView(
                TextView(this@VitaBridgeWeightDetailActivity).apply {
                    text = titleText
                    textSize = 21f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_ink))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(12)
                    }
                }
            )
        }
    }

    private fun makeCard(topMarginDp: Int = 0): MaterialCardView {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeWeightDetailActivity, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (topMarginDp > 0) topMargin = dp(topMarginDp)
            }
        }
    }

    companion object {
        @JvmStatic
        fun createIntent(context: Context): Intent =
            Intent(context, VitaBridgeWeightDetailActivity::class.java)
    }
}
