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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayPreset
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.orderedIdsFor

/**
 * "管理首页指标" bottom sheet (Direction A styling):
 * - Top 3 audience preset pills (one-tap switch)
 * - Scrollable white 20dp card containing per-metric title, description, ↑/↓ ordering, and switch
 * - Preserves disabled items accurately during reorder and never shows widget size pickers
 */
object VitaBridgeTodayManagerSheet {
    private val PRESET_LABELS = listOf(
        TodayPreset.GYM to "健身 · 体成分",
        TodayPreset.WALKER to "日常散步党",
        TodayPreset.RECOVERY to "睡眠 · 恢复",
    )

    fun show(context: Context, onChanged: (() -> Unit)? = null) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val prefs = VitaBridgePrefs(context)

        var currentPreset = VitaBridgeTodayLayoutEngine.presetFromPrefValue(prefs.todayPreset)
        val storedEnabled = prefs.todayCardOrder
            .mapNotNull { runCatching { TodayCardId.valueOf(it) }.getOrNull() }
            .distinct()

        val initialEnabled = when {
            prefs.todayPreset == "custom" || storedEnabled.isNotEmpty() -> storedEnabled
            currentPreset != null -> currentPreset.enabled
            else -> TodayPreset.WALKER.enabled
        }
        val enabledSet = initialEnabled.toMutableSet()
        var order: MutableList<TodayCardId> = (
            initialEnabled + TodayCardId.entries.filterNot { it in initialEnabled }
            ).toMutableList()

        val dialog = BottomSheetDialog(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
            setPadding(dp(18), dp(12), dp(18), dp(20))
        }

        // Drag handle
        root.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            }
            setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
        })

        // Header row: title + subtitle on left, teal "完成" pill on right
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        titleCol.addView(TextView(context).apply {
            text = "管理首页指标"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
        })
        titleCol.addView(TextView(context).apply {
            text = "按顺序展示 · 每日固定模板 · 全天统一排版"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            setPadding(0, dp(3), 0, 0)
        })
        val doneBtn = TextView(context).apply {
            text = "完成"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_sheet))
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(ContextCompat.getColor(context, R.color.vb_teal))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { dialog.dismiss() }
        }
        headerRow.addView(titleCol)
        headerRow.addView(doneBtn)
        root.addView(headerRow)

        // Preset pills row
        val presetButtons = mutableListOf<TextView>()
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        var redraw: () -> Unit = {}

        fun persistCustom() {
            val activeOrdered = order.filter { it in enabledSet }
            prefs.todayPreset = "custom"
            prefs.todayCardOrder = activeOrdered.map(TodayCardId::name)
            prefs.todayPresetHintDismissed = true
            currentPreset = null
            refreshPresetButtons(presetButtons, null)
            onChanged?.invoke()
        }

        PRESET_LABELS.forEachIndexed { idx, (preset, label) ->
            val tv = TextView(context).apply {
                text = label
                textSize = 12f
                maxLines = 1
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(dp(6), dp(9), dp(6), dp(9))
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(8)
                }
                setOnClickListener {
                    currentPreset = preset
                    order = orderedIdsFor(preset).toMutableList()
                    enabledSet.clear()
                    enabledSet.addAll(preset.enabled)
                    prefs.todayPreset = VitaBridgeTodayLayoutEngine.prefValue(preset)
                    prefs.todayCardOrder = emptyList()
                    prefs.todayPresetHintDismissed = true
                    refreshPresetButtons(presetButtons, currentPreset)
                    redraw()
                    onChanged?.invoke()
                }
            }
            presetButtons.add(tv)
            presetRow.addView(tv)
        }
        root.addView(presetRow)
        refreshPresetButtons(presetButtons, currentPreset)

        // Scrollable white 20dp rounded container card for the 12 metrics.
        // Set capped height upfront and enforce clipChildren=true so the list scrolls
        // cleanly inside the sheet without ever flying upward over the header.
        val maxListHeight = (context.resources.displayMetrics.heightPixels * 0.54f).toInt()
        val scroll = NestedScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxListHeight
            )
            clipChildren = true
            clipToPadding = true
            isNestedScrollingEnabled = true
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
        }
        val listCard = MaterialCardView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            radius = dp(20).toFloat()
            cardElevation = dp(1).toFloat()
            strokeWidth = dp(1)
            strokeColor = ContextCompat.getColor(context, R.color.vb_hair)
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
        }
        val cardList = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        listCard.addView(cardList)
        scroll.addView(listCard)
        root.addView(scroll)

        fun moveOrder(index: Int, delta: Int) {
            val target = index + delta
            if (target !in order.indices) return
            val tmp = order[index]
            order[index] = order[target]
            order[target] = tmp
            persistCustom()
            redraw()
        }

        redraw = {
            cardList.removeAllViews()
            order.forEachIndexed { index, id ->
                val active = id in enabledSet
                if (index > 0) {
                    cardList.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
                        ).apply {
                            marginStart = dp(14)
                            marginEnd = dp(14)
                        }
                        setBackgroundColor(ContextCompat.getColor(context, R.color.vb_hair))
                    })
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                textCol.addView(TextView(context).apply {
                    text = cardLabel(id)
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, if (active) R.color.vb_ink else R.color.vb_ink3))
                    alpha = if (active) 1f else 0.55f
                })
                textCol.addView(TextView(context).apply {
                    text = cardDesc(id)
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })

                val upBtn = orderPill(context, "↑", dp, index > 0) { moveOrder(index, -1) }
                val downBtn = orderPill(context, "↓", dp, index < order.lastIndex) { moveOrder(index, +1) }.apply {
                    (layoutParams as LinearLayout.LayoutParams).marginStart = dp(4)
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
                }

                val toggle = MaterialSwitch(context).apply {
                    isChecked = active
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) enabledSet.add(id) else enabledSet.remove(id)
                        persistCustom()
                        redraw()
                    }
                }

                row.addView(textCol)
                row.addView(upBtn)
                row.addView(downBtn)
                row.addView(toggle)
                cardList.addView(row)
            }
        }
        redraw()

        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, root)
        dialog.behavior.isFitToContents = true
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    private fun refreshPresetButtons(buttons: List<TextView>, active: TodayPreset?) {
        buttons.forEachIndexed { idx, tv ->
            val preset = PRESET_LABELS[idx].first
            val selected = preset == active
            tv.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            tv.setTextColor(
                ContextCompat.getColor(
                    tv.context,
                    if (selected) R.color.vb_teal_ink else R.color.vb_ink2
                )
            )
            val dp = { v: Int -> VitaBridgeUiMode.dp(tv.context, v) }
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                if (selected) {
                    setColor(ContextCompat.getColor(tv.context, R.color.vb_teal_tint))
                } else {
                    setColor(ContextCompat.getColor(tv.context, R.color.vb_sheet))
                    setStroke(dp(1), ContextCompat.getColor(tv.context, R.color.vb_hair))
                }
            }
        }
    }

    private fun orderPill(
        ctx: Context,
        label: String,
        dp: (Int) -> Int,
        enabled: Boolean,
        onClick: () -> Unit,
    ): TextView = TextView(ctx).apply {
        text = label
        textSize = 12f
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
        alpha = if (enabled) 1f else 0.30f
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(ContextCompat.getColor(ctx, R.color.vb_paper))
            setStroke(dp(1), ContextCompat.getColor(ctx, R.color.vb_hair))
        }
        isEnabled = enabled
        isClickable = enabled
        isFocusable = enabled
        setOnClickListener { onClick() }
    }

    private fun cardLabel(id: TodayCardId): String = when (id) {
        TodayCardId.KCAL -> "综合热量"
        TodayCardId.HR -> "心率"
        TodayCardId.SLEEP -> "睡眠"
        TodayCardId.HRV -> "HRV"
        TodayCardId.STEPS -> "步数"
        TodayCardId.DISTANCE -> "步行距离"
        TodayCardId.ACTIVE_TIME -> "活动时长"
        TodayCardId.STRESS -> "压力"
        TodayCardId.SPO2 -> "血氧"
        TodayCardId.GOALS -> "今日目标四环"
        TodayCardId.WEIGHT -> "体重与体成分"
        TodayCardId.WORKOUT -> "今日活动记录"
    }

    private fun cardDesc(id: TodayCardId): String = when (id) {
        TodayCardId.KCAL -> "休息与活动消耗拆解"
        TodayCardId.HR -> "实时心率与静息区间"
        TodayCardId.SLEEP -> "全宽卡 · 起止时间、评分、清醒统计与 4 期拆解"
        TodayCardId.HRV -> "夜间恢复与 7 日均值"
        TodayCardId.STEPS -> "日步数、目标进度与剩余提示"
        TodayCardId.DISTANCE -> "全天步行与散步里程"
        TodayCardId.ACTIVE_TIME -> "中高强度步行与活动分钟"
        TodayCardId.STRESS -> "全天压力与波动范围"
        TodayCardId.SPO2 -> "夜间血氧饱和度"
        TodayCardId.GOALS -> "全宽卡 · 四环目标与连续达标"
        TodayCardId.WEIGHT -> "全宽卡 · 体重、体脂、肌肉与 30 天曲线"
        TodayCardId.WORKOUT -> "全宽卡 · 散步或健身记录（无记录隐藏）"
    }
}
