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
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.BmrMethod
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCalorieEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.widgets.DashboardQuery
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetDataScope
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.CaloriesWidget
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Dedicated Template-A 2nd-level screen for VitaBridge Daily Energy Expenditure.
 *
 * Replaces the legacy single-device picker fallback when tapping [VitaBridgeDailyEnergyWidget].
 * Shows:
 * 1. Selected day's total expenditure + BMR / NEAT / Workout stacked bar.
 * 2. 7-day stacked column comparison (tap any bar to inspect that day).
 * 3. Transparent formula and multi-source deduplication note.
 */
class VitaBridgeEnergyDetailActivity : AppCompatActivity() {

    private data class DayEnergy(
        val date: LocalDate,
        val totalKcal: Int,
        val restingKcal: Int,
        val neatKcal: Int,
        val workoutKcal: Int,
        val bmrMethod: BmrMethod
    )

    private lateinit var contentRoot: LinearLayout
    private var days: List<DayEnergy> = emptyList()
    private var selectedIndex: Int = 6
    private val numFmt = NumberFormat.getIntegerInstance(Locale.US)
    private val mdFmt = DateTimeFormatter.ofPattern("M/d", Locale.US)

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
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(36))
        }
        scroll.addView(contentRoot)
        setContentView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(contentRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(20), bars.top + dp(10), dp(20), bars.bottom + dp(36))
            insets
        }

        val targetEpochSec = intent.getIntExtra(EXTRA_TIMESTAMP_SEC, 0)
        val zone = ZoneId.systemDefault()
        val endDay = if (targetEpochSec > 0) {
            Instant.ofEpochSecond(targetEpochSec.toLong()).atZone(zone).toLocalDate()
        } else {
            LocalDate.now(zone)
        }

        renderLoading()
        loadSevenDays(endDay, zone)
    }

    private fun renderLoading() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        contentRoot.removeAllViews()
        contentRoot.addView(buildHeader("综合热量消耗"))
        contentRoot.addView(
            TextView(this).apply {
                text = "正在汇总近 7 天基础代谢、日常活动与运动消耗…"
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink3))
                setPadding(dp(4), dp(24), dp(4), dp(24))
            }
        )
    }

    private fun loadSevenDays(endDay: LocalDate, zone: ZoneId) {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val ctx = applicationContext
                val profile = VitaBridgeCalorieEstimator.loadUserProfile(ctx)
                val today = LocalDate.now(zone)
                val assembled = runCatching {
                    VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                        context = ctx,
                        lookbackDays = 14,
                        zoneId = zone,
                        weekReferenceDate = endDay
                    )
                }.getOrNull()
                val allWorkouts = assembled?.workouts.orEmpty()
                val devices = GBApplication.app().deviceManager.devices

                (6 downTo 0).map { offset ->
                    val d = endDay.minusDays(offset.toLong())
                    val scope = WidgetDataScope(
                        query = DashboardQuery.forDay(d),
                        devices = devices
                    )
                    val hourlyBand = runCatching { CaloriesWidget.hourlyKcal(scope) }.getOrElse { FloatArray(24) }
                    val dayWorkouts = allWorkouts.filter { w ->
                        Instant.ofEpochMilli(w.startTimeMs).atZone(zone).toLocalDate() == d
                    }
                    val elapsedMinutes = if (d == today) {
                        val now = LocalTime.now(zone)
                        now.hour * 60 + now.minute
                    } else {
                        1440
                    }
                    val est = VitaBridgeCalorieEstimator.estimateDailyEnergy(
                        date = d,
                        profile = profile,
                        elapsedMinutesOfDay = elapsedMinutes,
                        hourlyBandActiveKcal = hourlyBand,
                        dayWorkouts = dayWorkouts,
                        zoneId = zone
                    )
                    DayEnergy(
                        date = d,
                        totalKcal = est.totalKcal,
                        restingKcal = est.restingKcal,
                        neatKcal = est.neatKcal,
                        workoutKcal = est.workoutKcal,
                        bmrMethod = est.bmrMethod
                    )
                }
            }
            days = loaded
            selectedIndex = (days.size - 1).coerceAtLeast(0)
            renderContent()
        }
    }

    private fun renderContent() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        contentRoot.removeAllViews()
        contentRoot.addView(buildHeader("综合热量消耗"))
        val selected = days.getOrNull(selectedIndex) ?: return

        // 1. Primary Summary Card
        val summaryCard = makeCard()
        val sumBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        sumBox.addView(
            TextView(this).apply {
                text = "${selected.date.format(mdFmt)} 总消耗（零重复计算）"
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink3))
            }
        )
        sumBox.addView(
            TextView(this).apply {
                text = "${numFmt.format(selected.totalKcal)} kcal"
                textSize = 30f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink))
                setPadding(0, dp(4), 0, dp(12))
            }
        )

        // Stacked breakdown bar
        val totalSafe = selected.totalKcal.coerceAtLeast(1).toFloat()
        val barRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12))
        }
        fun addBarSeg(kcal: Int, colorRes: Int) {
            if (kcal <= 0) return
            barRow.addView(
                View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, kcal / totalSafe)
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, colorRes))
                }
            )
        }
        addBarSeg(selected.restingKcal, R.color.vb_sky)
        addBarSeg(selected.neatKcal, R.color.vb_teal)
        addBarSeg(selected.workoutKcal, R.color.vb_orange)
        sumBox.addView(barRow)

        // Three breakdown pills
        val metricRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        listOf(
            Triple("基础代谢 BMR", selected.restingKcal, R.color.vb_sky),
            Triple("日常 NEAT", selected.neatKcal, R.color.vb_teal),
            Triple("运动消耗", selected.workoutKcal, R.color.vb_orange)
        ).forEachIndexed { idx, (label, kcal, colorRes) ->
            metricRow.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setBackgroundResource(R.drawable.vb_bg_tile_12)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(8)
                    }
                    addView(
                        TextView(this@VitaBridgeEnergyDetailActivity).apply {
                            text = label
                            textSize = 11f
                            setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, colorRes))
                        }
                    )
                    addView(
                        TextView(this@VitaBridgeEnergyDetailActivity).apply {
                            text = numFmt.format(kcal)
                            textSize = 14f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink))
                            setPadding(0, dp(2), 0, 0)
                        }
                    )
                }
            )
        }
        sumBox.addView(metricRow)
        summaryCard.addView(sumBox)
        contentRoot.addView(summaryCard)

        // 2. 7-Day Stacked Bar Chart Card
        val chartCard = makeCard(topMarginDp = 12)
        val chartBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        chartBox.addView(
            TextView(this).apply {
                text = "近 7 天构成对比（点击柱子切换当天）"
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink))
                setPadding(0, 0, 0, dp(12))
            }
        )
        val maxTotal = (days.maxOfOrNull { it.totalKcal } ?: 2000).coerceAtLeast(1000)
        val barsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(140))
        }
        val maxBarPx = dp(104)
        days.forEachIndexed { idx, item ->
            val isSel = idx == selectedIndex
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    selectedIndex = idx
                    renderContent()
                }
            }
            val stack = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
                alpha = if (isSel) 1f else 0.65f
                layoutParams = LinearLayout.LayoutParams(dp(22), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            fun segH(v: Int): Int = ((v.toFloat() / maxTotal.toFloat()) * maxBarPx).toInt().coerceAtLeast(if (v > 0) dp(3) else 0)
            if (item.workoutKcal > 0) {
                stack.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, segH(item.workoutKcal))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_orange))
                })
            }
            if (item.neatKcal > 0) {
                stack.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, segH(item.neatKcal))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_teal))
                })
            }
            if (item.restingKcal > 0) {
                stack.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, segH(item.restingKcal))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_sky))
                })
            }
            col.addView(stack)
            col.addView(
                TextView(this).apply {
                    text = item.date.format(mdFmt)
                    textSize = 10.5f
                    setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(
                        ContextCompat.getColor(
                            this@VitaBridgeEnergyDetailActivity,
                            if (isSel) R.color.vb_ink else R.color.vb_ink3
                        )
                    )
                    setPadding(0, dp(6), 0, 0)
                }
            )
            barsRow.addView(col)
        }
        chartBox.addView(barsRow)
        chartCard.addView(chartBox)
        contentRoot.addView(chartCard)

        // 3. Methodology & Data Source Card
        val infoCard = makeCard(topMarginDp = 12)
        val infoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val bmrName = if (selected.bmrMethod == BmrMethod.KATCH_MCARDLE) "Katch-McArdle（基于瘦体重）" else "Mifflin-St Jeor（基于身高体重）"
        infoBox.addView(
            TextView(this).apply {
                text = "计算口径与数据来源"
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink))
            }
        )
        infoBox.addView(
            TextView(this).apply {
                text = "• 基础代谢（BMR）：采用 $bmrName 按日内已过时间累计。\n• 日常 NEAT：来自已连接穿戴设备的非运动活动消耗。\n• 运动消耗：合并本地运动与 Health Connect 记录，自动剔除重叠时段防止重复计费。"
                textSize = 12.5f
                setLineSpacing(dp(3).toFloat(), 1f)
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink2))
                setPadding(0, dp(6), 0, 0)
            }
        )
        infoCard.addView(infoBox)
        contentRoot.addView(infoCard)
    }

    private fun buildHeader(titleText: String): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(16))
            addView(
                FrameLayout(this@VitaBridgeEnergyDetailActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    setBackgroundResource(R.drawable.vb_bg_round_btn)
                    elevation = dp(2).toFloat()
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { finish() }
                    addView(
                        ImageView(this@VitaBridgeEnergyDetailActivity).apply {
                            layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                            setImageResource(R.drawable.ic_vb_back)
                            setColorFilter(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink))
                        }
                    )
                }
            )
            addView(
                TextView(this@VitaBridgeEnergyDetailActivity).apply {
                    text = titleText
                    textSize = 21f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink))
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
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_sheet))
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
        private const val EXTRA_TIMESTAMP_SEC = "extra_timestamp_sec"

        @JvmStatic
        fun createIntent(context: Context, timestampSec: Int = 0): Intent =
            Intent(context, VitaBridgeEnergyDetailActivity::class.java).apply {
                putExtra(EXTRA_TIMESTAMP_SEC, timestampSec)
            }
    }
}
