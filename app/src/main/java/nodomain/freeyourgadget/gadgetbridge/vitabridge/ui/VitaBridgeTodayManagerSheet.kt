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

import android.annotation.SuppressLint
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine as Layout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.SavedTodayPlan
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayPreset

object VitaBridgeTodayManagerSheet {
    private val presetLabels = linkedMapOf(
        TodayPreset.GYM to "健身 · 体成分",
        TodayPreset.WALKER to "日常散步党",
        TodayPreset.RECOVERY to "睡眠 · 恢复",
    )

    fun selectionLabel(selection: String, plans: List<SavedTodayPlan>): String =
        Layout.activePlan(selection, plans)?.name
            ?: presetLabels.getValue(Layout.presetFromPrefValue(selection) ?: TodayPreset.WALKER)

    fun show(context: Context, availableIds: Set<TodayCardId>? = null, onChanged: (() -> Unit)? = null) {
        Sheet(context, availableIds, onChanged).show()
    }

    private class Sheet(
        private val context: Context,
        availableIds: Set<TodayCardId>?,
        private val onChanged: (() -> Unit)?,
    ) {
        private val prefs = VitaBridgePrefs(context)
        private var layout = prefs.readTodayLayout()
        private val selection get() = layout.first
        private val plans get() = layout.second
        private val dialog = BottomSheetDialog(context)
        private val adapter = MetricAdapter(availableIds, ::saveEdit, ::moveAccessibly)
        private val list = RecyclerView(context)
        private val planSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        private val planScroll = HorizontalScrollView(context).apply {
            clipChildren = true
            clipToPadding = true
            isHorizontalScrollBarEnabled = false
        }
        private val planRow = LinearLayout(context)
        private val planButtons = mutableMapOf<String, AppCompatButton>()
        private val presetButtons = mutableMapOf<String, AppCompatButton>()
        private var shownPlans: List<Pair<String, String>> = emptyList()

        private fun dp(value: Int) = VitaBridgeUiMode.dp(context, value)

        fun show() {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = true
                clipToPadding = true
                setPadding(dp(18), dp(12), dp(18), dp(20))
            }
            root.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(12)
                }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
            })
            root.addView(buildHeader())
            root.addView(planSection.apply {
                addView(sectionLabel("我的方案", "长按改名/删除"))
                addView(planScroll.apply { addView(planRow) })
            })
            root.addView(sectionLabel("预设模板"))
            root.addView(buildPresetRow())
            root.addView(buildListCard())

            showSelection()
            VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, root)
            dialog.behavior.isFitToContents = true
            dialog.behavior.skipCollapsed = true
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dialog.show()
        }

        private fun buildHeader() = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(context, "管理首页指标", 18f, R.color.vb_ink, bold = true))
                addView(label(context, "拖动右侧手柄排序 · 无数据自动隐藏", 12f, R.color.vb_ink2).apply {
                    setPadding(0, dp(3), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            })
            addView(pill("完成") { dialog.dismiss() }.also {
                stylePill(it, selected = false, primary = true)
            })
        }

        private fun sectionLabel(title: String, hint: String? = null) = LinearLayout(context).apply {
            setPadding(0, dp(8), 0, dp(4))
            addView(label(context, title, 12f, R.color.vb_ink, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            hint?.let { addView(label(context, it, 12f, R.color.vb_ink2)) }
        }

        private fun buildPresetRow() = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
            presetLabels.entries.forEachIndexed { index, (preset, title) ->
                val key = Layout.prefValue(preset)
                val button = pill(title, horizontalPadding = 4) { select(key) }
                presetButtons[key] = button
                addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = dp(6)
                })
            }
        }

        private fun buildListCard(): MaterialCardView {
            val divider = GradientDrawable().apply {
                setColor(color(context, R.color.vb_hair))
                setSize(dp(1), dp(1))
            }
            list.apply {
                layoutManager = LinearLayoutManager(context)
                adapter = this@Sheet.adapter
                clipChildren = true
                clipToPadding = true
                overScrollMode = View.OVER_SCROLL_NEVER
                (itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
                addItemDecoration(DividerItemDecoration(context, LinearLayoutManager.VERTICAL).apply {
                    setDrawable(divider)
                })
            }
            val touchHelper = ItemTouchHelper(MetricDragCallback())
            touchHelper.attachToRecyclerView(list)
            adapter.startDrag = { touchHelper.startDrag(it) }

            val height = context.resources.displayMetrics.heightPixels
            val listHeight = minOf(height / 2, (height - dp(250)).coerceAtLeast(dp(64)))
            return MaterialCardView(context).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listHeight)
                radius = dp(20).toFloat()
                cardElevation = dp(1).toFloat()
                strokeWidth = dp(1)
                strokeColor = color(context, R.color.vb_hair)
                setCardBackgroundColor(color(context, R.color.vb_sheet))
                clipChildren = true
                clipToPadding = true
                clipToOutline = true
                addView(list, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                ))
            }
        }

        private inner class MetricDragCallback : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            private var dragStartOrder: List<TodayCardId>? = null

            override fun isLongPressDragEnabled() = false

            override fun onMove(list: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean =
                adapter.move(holder.bindingAdapterPosition, target.bindingAdapterPosition)

            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun onSelectedChanged(holder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(holder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && holder != null) {
                    dragStartOrder = adapter.order
                    dialog.behavior.isDraggable = false
                    holder.itemView.setBackgroundColor(color(context, R.color.vb_teal_tint))
                } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                    dialog.behavior.isDraggable = true
                    val originalOrder = dragStartOrder
                    dragStartOrder = null
                    if (originalOrder != null && originalOrder != adapter.order) saveEdit()
                }
            }

            override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) {
                super.clearView(list, holder)
                holder.itemView.setBackgroundColor(color(context, R.color.vb_sheet))
            }
        }

        private fun moveAccessibly(from: Int, to: Int): Boolean {
            if (!adapter.move(from, to)) return false
            list.scrollToPosition(to)
            saveEdit()
            return true
        }

        private fun select(key: String) {
            if (key == selection) return
            prefs.todayPreset = key
            prefs.todayPresetHintDismissed = true
            layout = key to plans
            showSelection()
            onChanged?.invoke()
        }

        private fun showSelection() {
            val plan = Layout.activePlan(selection, plans)
            val preset = Layout.presetFromPrefValue(selection) ?: TodayPreset.WALKER
            adapter.replace(
                plan?.let { Layout.normalizeOrder(it.order) } ?: Layout.orderedIdsFor(preset),
                plan?.enabled ?: preset.enabled.toSet(),
            )
            renderPlanControls()
        }

        private fun renderPlanControls() {
            planSection.isVisible = plans.isNotEmpty()
            val planLabels = plans.map { it.id to it.name }
            if (planLabels != shownPlans) {
                shownPlans = planLabels
                planRow.removeAllViews()
                planButtons.clear()
                plans.forEach { plan ->
                    val key = Layout.PLAN_PREFIX + plan.id
                    val button = pill(plan.name) { select(key) }.apply {
                        setOnLongClickListener {
                            plans.firstOrNull { it.id == plan.id }?.let(::showPlanMenu)
                            true
                        }
                    }
                    planButtons[key] = button
                    addPlanPill(button)
                }
                if (plans.size in 1 until Layout.MAX_SAVED_PLANS) {
                    addPlanPill(pill("+ 另存") { saveAs() }.also { stylePill(it, selected = false) })
                }
                planButtons[selection]?.let { button ->
                    planScroll.post { planScroll.smoothScrollTo(button.right - planScroll.width, 0) }
                }
            }

            val presetKey = Layout.prefValue(Layout.presetFromPrefValue(selection) ?: TodayPreset.WALKER)
            presetButtons.forEach { (key, button) ->
                stylePill(button, selected = selection !in planButtons && key == presetKey)
            }
            planButtons.forEach { (key, button) -> stylePill(button, selected = selection == key) }
        }

        private fun addPlanPill(button: AppCompatButton) {
            planRow.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { if (planRow.childCount > 0) marginStart = dp(6) })
        }

        private fun persist(key: String, savedPlans: List<SavedTodayPlan>) {
            prefs.saveTodayLayout(key, savedPlans)
            prefs.todayPresetHintDismissed = true
            layout = key to savedPlans
        }

        private fun saveEdit() {
            val (key, savedPlans) = Layout.applyUserEdit(selection, plans, adapter.order, adapter.enabled)
            if (Layout.activePlan(selection, plans) == null && plans.size == Layout.MAX_SAVED_PLANS) {
                var confirmed = false
                MaterialAlertDialogBuilder(context)
                    .setTitle("更新「${plans.last().name}」？")
                    .setMessage("已保存 ${Layout.MAX_SAVED_PLANS} 个方案。确认后，用当前指标设置更新最后一条。")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("更新") { _, _ ->
                        confirmed = true
                        applyEdit(key, savedPlans)
                    }
                    .setOnDismissListener { if (!confirmed) showSelection() }
                    .show()
                return
            }
            applyEdit(key, savedPlans)
        }

        private fun applyEdit(key: String, savedPlans: List<SavedTodayPlan>) {
            persist(key, savedPlans)
            renderPlanControls()
            onChanged?.invoke()
        }

        private fun saveAs() {
            requestName("另存为方案", Layout.nextDefaultName(plans)) { name ->
                Layout.saveAsNewPlan(plans, name, adapter.order, adapter.enabled)?.let { (key, savedPlans) ->
                    applyEdit(key, savedPlans)
                }
            }
        }

        private fun showPlanMenu(plan: SavedTodayPlan) {
            MaterialAlertDialogBuilder(context)
                .setTitle(plan.name)
                .setItems(arrayOf("重命名", "删除")) { _, item ->
                    when (item) {
                        0 -> requestName("重命名", plan.name) { name ->
                            applyEdit(selection, Layout.renamePlan(plans, plan.id, name))
                        }
                        1 -> confirmDelete(plan)
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        private fun confirmDelete(plan: SavedTodayPlan) {
            MaterialAlertDialogBuilder(context)
                .setTitle("删除「${plan.name}」？")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("删除") { _, _ ->
                    val (key, savedPlans) = Layout.deletePlan(plans, plan.id, selection)
                    persist(key, savedPlans)
                    showSelection()
                    onChanged?.invoke()
                }
                .show()
        }

        private fun requestName(title: String, initialName: String, onSave: (String) -> Unit) {
            val input = TextInputEditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setSingleLine()
                hint = "方案名称"
                setText(initialName)
                setSelectAllOnFocus(true)
                requestFocus()
            }
            val field = LinearLayout(context).apply {
                setPadding(dp(24), dp(4), dp(24), 0)
                addView(input, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val prompt = MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setView(field)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("保存", null)
                .create()
            prompt.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
            prompt.show()
            prompt.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text?.toString().orEmpty().trim()
                if (name.isEmpty()) {
                    input.error = "请输入方案名称"
                } else {
                    onSave(name)
                    prompt.dismiss()
                }
            }
        }

        private fun pill(text: String, horizontalPadding: Int = 12, onClick: () -> Unit) =
            AppCompatButton(context).apply {
                this.text = text
                isAllCaps = false
                textSize = 12f
                minimumHeight = dp(48)
                minWidth = 0
                minimumWidth = 0
                maxWidth = dp(180)
                ellipsize = android.text.TextUtils.TruncateAt.END
                maxLines = 2
                supportBackgroundTintList = null
                setPadding(dp(horizontalPadding), dp(4), dp(horizontalPadding), dp(4))
                setOnClickListener { onClick() }
            }

        private fun stylePill(button: AppCompatButton, selected: Boolean, primary: Boolean = false) {
            button.isSelected = selected
            button.setTypeface(null, if (selected || primary) Typeface.BOLD else Typeface.NORMAL)
            button.setTextColor(if (primary) Color.rgb(15, 34, 48) else color(context,
                if (selected) R.color.vb_teal_ink else R.color.vb_ink,
            ))
            val fill = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(color(context, when {
                    primary -> R.color.vb_teal
                    selected -> R.color.vb_teal_tint
                    else -> R.color.vb_sheet
                }))
                if (!primary) setStroke(dp(1), color(context, if (selected) R.color.vb_teal_ink else R.color.vb_hair))
            }
            button.background = RippleDrawable(ColorStateList.valueOf(color(context, R.color.vb_hair)), fill, null)
        }
    }

    private class MetricAdapter(
        private val availableIds: Set<TodayCardId>?,
        private val onEdit: () -> Unit,
        private val onAccessibleMove: (Int, Int) -> Boolean,
    ) : RecyclerView.Adapter<MetricHolder>() {
        var startDrag: (RecyclerView.ViewHolder) -> Unit = {}
        var order: List<TodayCardId> = emptyList()
            private set
        var enabled: Set<TodayCardId> = emptySet()
            private set

        init { setHasStableIds(true) }

        override fun getItemCount(): Int = order.size

        override fun getItemId(position: Int): Long = order[position].ordinal.toLong()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MetricHolder =
            MetricHolder(parent.context, { startDrag(it) }, onAccessibleMove).also { holder ->
                holder.toggle.setOnCheckedChangeListener { _, checked ->
                    if (holder.bindingSwitch) return@setOnCheckedChangeListener
                    val id = order.getOrNull(holder.bindingAdapterPosition) ?: return@setOnCheckedChangeListener
                    enabled = if (checked) enabled + id else enabled - id
                    onEdit()
                }
            }

        override fun onBindViewHolder(holder: MetricHolder, position: Int) {
            val id = order[position]
            holder.title.text = cardLabel(id)
            holder.description.text = if (availableIds != null && id !in availableIds) {
                "${cardDesc(id)} · 今日无数据"
            } else {
                cardDesc(id)
            }
            holder.toggle.contentDescription = cardLabel(id)
            holder.bindingSwitch = true
            holder.toggle.isChecked = id in enabled
            holder.bindingSwitch = false
        }

        fun move(from: Int, to: Int): Boolean {
            val updated = Layout.moveCard(order, from, to)
            if (updated === order) return false
            order = updated
            notifyItemMoved(from, to)
            return true
        }

        fun replace(newOrder: List<TodayCardId>, newEnabled: Set<TodayCardId>) {
            val oldOrder = order
            val oldEnabled = enabled
            val changes = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = oldOrder.size
                override fun getNewListSize() = newOrder.size
                override fun areItemsTheSame(old: Int, new: Int) = oldOrder[old] == newOrder[new]
                override fun areContentsTheSame(old: Int, new: Int) =
                    (oldOrder[old] in oldEnabled) == (newOrder[new] in newEnabled)
            })
            order = newOrder
            enabled = newEnabled
            changes.dispatchUpdatesTo(this)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private class MetricHolder(
        context: Context,
        startDrag: (RecyclerView.ViewHolder) -> Unit,
        onMove: (Int, Int) -> Boolean,
    ) : RecyclerView.ViewHolder(LinearLayout(context)) {
        val title = label(context, "", 13.5f, R.color.vb_ink, bold = true)
        val description = label(context, "", 12f, R.color.vb_ink2)
        val toggle = MaterialSwitch(context)
        var bindingSwitch = false

        init {
            val row = itemView as LinearLayout
            fun dp(value: Int) = VitaBridgeUiMode.dp(context, value)
            row.gravity = Gravity.CENTER_VERTICAL
            row.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            row.setPadding(dp(14), dp(4), dp(6), dp(4))
            row.setBackgroundColor(color(context, R.color.vb_sheet))
            ViewCompat.setScreenReaderFocusable(row, true)
            val textColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(5), dp(8), dp(5))
                addView(title)
                addView(description.apply { setPadding(0, dp(2), 0, 0) })
            }
            row.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(toggle.apply { minHeight = dp(48) })
            row.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_vb_drag_handle)
                imageTintList = ColorStateList.valueOf(color(context, R.color.vb_ink2))
                scaleType = ImageView.ScaleType.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                isClickable = true
                setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) startDrag(this@MetricHolder)
                    true
                }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))

            fun addMoveAction(label: String, target: (Int, Int) -> Int) {
                ViewCompat.addAccessibilityAction(row, label) { _, _ ->
                    val from = bindingAdapterPosition
                    val last = bindingAdapter?.itemCount?.minus(1) ?: return@addAccessibilityAction false
                    from != RecyclerView.NO_POSITION && onMove(from, target(from, last))
                }
            }
            addMoveAction("上移") { from, _ -> from - 1 }
            addMoveAction("下移") { from, _ -> from + 1 }
            addMoveAction("移到最前") { _, _ -> 0 }
            addMoveAction("移到最后") { _, last -> last }
        }
    }

    private fun color(context: Context, res: Int) = ContextCompat.getColor(context, res)

    private fun label(context: Context, text: String, size: Float, colorRes: Int, bold: Boolean = false) =
        TextView(context).apply {
            this.text = text
            textSize = size
            setTextColor(color(context, colorRes))
            if (bold) setTypeface(null, Typeface.BOLD)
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
        TodayCardId.SLEEP -> "睡眠时长、评分与 4 色分期条"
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
