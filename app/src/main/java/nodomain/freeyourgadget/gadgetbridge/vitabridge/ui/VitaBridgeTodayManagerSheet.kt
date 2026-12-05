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
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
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

    private val presetLabelResIds = linkedMapOf(
        TodayPreset.GYM to R.string.vb_r2_tdy_preset_gym,
        TodayPreset.WALKER to R.string.vb_r2_tdy_preset_walker,
        TodayPreset.RECOVERY to R.string.vb_r2_tdy_preset_recovery,
    )

    fun selectionLabel(
        selection: String,
        plans: List<SavedTodayPlan>,
        context: Context? = null,
    ): String {
        Layout.activePlan(selection, plans)?.name?.let { return it }
        val preset = Layout.presetFromPrefValue(selection) ?: TodayPreset.WALKER
        return context?.getString(presetLabelResIds.getValue(preset)) ?: presetLabels.getValue(preset)
    }

    /** True when a layout event is a discrete state change that deserves a tick (not mere scrolling). */
    internal fun shouldTick(
        previousOrder: List<TodayCardId>,
        nextOrder: List<TodayCardId>,
        previousEnabled: Set<TodayCardId>,
        nextEnabled: Set<TodayCardId>,
    ): Boolean = previousOrder != nextOrder || previousEnabled != nextEnabled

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
        private lateinit var sheet: VitaBridgeBottomSheet.SheetHandle
        private val dialog: BottomSheetDialog get() = sheet.dialog
        private val list = RecyclerView(context)
        private val adapter = MetricAdapter(availableIds, ::moveAccessibly, { list })
        private val planSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        // P3-03 guardrail: a scroll viewport and everything it clips must stay clipped.
        private val planScroll = HorizontalScrollView(context).apply {
            clipChildren = true
            clipToPadding = true
            isHorizontalScrollBarEnabled = false
        }
        private val planRow = LinearLayout(context).apply {
            clipChildren = true
            clipToPadding = true
            // Phase 3 shadow audit: include the edge gutters in the scrollable content.
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        private val planButtons = mutableMapOf<String, FrameLayout>()
        private val presetButtons = mutableMapOf<String, FrameLayout>()
        private var shownPlans: List<Pair<String, String>> = emptyList()
        private var unsavedPromptShowing = false

        private fun dp(value: Int) = VitaBridgeUiMode.dp(context, value)

        fun show() {
            val donePill = pill(context.getString(R.string.vb_r2_tdy_done), primary = true, onClick = ::finishEditing)
            sheet = VitaBridgeBottomSheet.create(
                context,
                title = context.getString(R.string.vb_r2_tdy_mgr_title),
                subtitle = context.getString(R.string.vb_r2_tdy_mgr_subtitle),
                headerTrailing = donePill,
                onCancelIntercept = ::handleCancelAttempt,
            )
            val root = sheet.body
            root.addView(planSection.apply {
                addView(
                    sectionLabel(
                        context.getString(R.string.vb_r2_tdy_mgr_my_plans),
                        context.getString(R.string.vb_r2_tdy_mgr_plan_hint),
                    )
                )
                addView(planScroll.apply { addView(planRow) })
            })
            root.addView(sectionLabel(context.getString(R.string.vb_r2_tdy_mgr_presets)))
            root.addView(buildPresetRow())
            root.addView(buildListCard())

            showSelection()
            // The shell already forces STATE_EXPANDED + skipCollapsed; the list must keep the
            // sheet non-draggable only while a row is being dragged (see MetricDragCallback).
            sheet.show()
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
            presetLabelResIds.entries.forEachIndexed { index, (preset, titleRes) ->
                val key = Layout.prefValue(preset)
                val button = pill(context.getString(titleRes)) { select(key) }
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
            return VitaBridgeSurfaces.card(context, VitaBridgeSurfaces.Level.NESTED).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listHeight)
                // The list card always carries the hairline frame (it bounds a scrolling viewport).
                strokeWidth = dp(1)
                strokeColor = color(context, R.color.vb_hair)
                clipChildren = true
                clipToPadding = true
                clipToOutline = true
                addView(list, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                ))
            }
        }

        private inner class MetricDragCallback : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun isLongPressDragEnabled() = false

            override fun onMove(list: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean =
                adapter.move(holder.bindingAdapterPosition, target.bindingAdapterPosition)

            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun onSelectedChanged(holder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(holder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && holder != null) {
                    dialog.behavior.isDraggable = false
                    holder.itemView.setBackgroundColor(color(context, R.color.vb_teal_tint))
                } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                    dialog.behavior.isDraggable = true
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
            val cards = Layout.resolveCardLayout(selection, plans)
            adapter.replace(cards.order, cards.enabled)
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
                        // Keep both gestures on the wrapper so the visual pill cannot consume taps.
                        setOnLongClickListener {
                            plans.firstOrNull { it.id == plan.id }?.let(::showPlanMenu)
                            true
                        }
                    }
                    planButtons[key] = button
                    addPlanPill(button)
                }
                if (plans.size in 1 until Layout.MAX_SAVED_PLANS) {
                    addPlanPill(pill(context.getString(R.string.vb_r2_tdy_mgr_save_as_btn)) { saveAs() })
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

        private fun addPlanPill(button: View) {
            planRow.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { if (planRow.childCount > 0) marginStart = dp(6) })
        }

        private fun persist(key: String, savedPlans: List<SavedTodayPlan>) {
            prefs.saveTodayLayout(key, savedPlans)
            prefs.todayPresetHintDismissed = true
            layout = key to savedPlans
        }

        private fun hasUnsavedChanges(): Boolean {
            val original = Layout.resolveCardLayout(selection, plans)
            return shouldTick(original.order, adapter.order, original.enabled, adapter.enabled)
        }

        private fun handleCancelAttempt(): Boolean {
            if (!hasUnsavedChanges()) return false
            if (unsavedPromptShowing) return true
            unsavedPromptShowing = true
            val confirm = VitaBridgeDialogs.showConfirm(
                context,
                title = context.getString(R.string.vb_r2_tdy_mgr_unsaved_title),
                message = context.getString(R.string.vb_r2_tdy_mgr_unsaved_message),
                positiveLabel = context.getString(R.string.vb_r2_tdy_save),
                negativeLabel = context.getString(R.string.vb_r2_tdy_dont_save),
                onCancel = { dialog.dismiss() },
            ) {
                finishEditing()
            }
            confirm.setOnDismissListener { unsavedPromptShowing = false }
            return true
        }

        private fun finishEditing() {
            if (!hasUnsavedChanges()) {
                dialog.dismiss()
                return
            }
            if (Layout.activePlan(selection, plans) != null) {
                val (key, savedPlans) = Layout.applyUserEdit(selection, plans, adapter.order, adapter.enabled)
                applyEdit(key, savedPlans)
                dialog.dismiss()
                return
            }

            val replacement = plans.lastOrNull()?.takeIf { plans.size >= Layout.MAX_SAVED_PLANS }
            requestName(
                title = context.getString(R.string.vb_r2_tdy_mgr_save_plan_title),
                initialName = replacement?.name ?: Layout.nextDefaultName(plans, context),
                subtitle = replacement?.let {
                    context.getString(R.string.vb_r2_tdy_mgr_replace_subtitle, Layout.MAX_SAVED_PLANS, it.name)
                },
                onDiscard = { dialog.dismiss() },
            ) { name ->
                val (key, savedPlans) = if (replacement == null) {
                    checkNotNull(Layout.saveAsNewPlan(plans, name, adapter.order, adapter.enabled))
                } else {
                    val (key, updated) = Layout.applyUserEdit(selection, plans, adapter.order, adapter.enabled)
                    key to Layout.renamePlan(updated, replacement.id, name)
                }
                applyEdit(key, savedPlans)
                dialog.dismiss()
            }
        }

        private fun applyEdit(key: String, savedPlans: List<SavedTodayPlan>) {
            persist(key, savedPlans)
            renderPlanControls()
            onChanged?.invoke()
        }

        private fun saveAs() {
            requestName(
                context.getString(R.string.vb_r2_tdy_mgr_save_as_title),
                Layout.nextDefaultName(plans, context),
            ) { name ->
                Layout.saveAsNewPlan(plans, name, adapter.order, adapter.enabled)?.let { (key, savedPlans) ->
                    applyEdit(key, savedPlans)
                }
            }
        }

        private fun showPlanMenu(plan: SavedTodayPlan) {
            VitaBridgeDialogs.showActionList(
                context,
                plan.name,
                listOf(
                    context.getString(R.string.vb_r2_tdy_rename),
                    context.getString(R.string.vb_r2_tdy_delete),
                ).map { VitaBridgeDialogs.ChoiceItem(it) },
            ) { item ->
                when (item) {
                    0 -> requestName(context.getString(R.string.vb_r2_tdy_rename), plan.name) { name ->
                        applyEdit(selection, Layout.renamePlan(plans, plan.id, name))
                    }
                    1 -> confirmDelete(plan)
                }
            }
        }

        private fun confirmDelete(plan: SavedTodayPlan) {
            VitaBridgeDialogs.showConfirm(
                context,
                context.getString(R.string.vb_r2_tdy_mgr_confirm_delete, plan.name),
                positiveLabel = context.getString(R.string.vb_r2_tdy_delete),
                destructive = true,
            ) {
                val (key, savedPlans) = Layout.deletePlan(plans, plan.id, selection)
                persist(key, savedPlans)
                showSelection()
                onChanged?.invoke()
            }
        }

        private fun requestName(
            title: String,
            initialName: String,
            subtitle: String? = null,
            onDiscard: (() -> Unit)? = null,
            onSave: (String) -> Unit,
        ) {
            val field = VitaBridgeDialogs.InputFieldSpec(
                hint = context.getString(R.string.vb_r2_tdy_mgr_plan_name_hint),
                initialText = initialName,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
                selectAllOnFocus = true,
            ) { if (it.isBlank()) context.getString(R.string.vb_r2_tdy_mgr_plan_name_empty) else null }
            VitaBridgeDialogs.showTextInput(
                context,
                title,
                field,
                subtitle = subtitle,
                positiveLabel = context.getString(R.string.vb_r2_tdy_save),
                negativeLabel = if (onDiscard == null) {
                    context.getText(android.R.string.cancel)
                } else {
                    context.getString(R.string.vb_r2_tdy_dont_save)
                },
                onCancel = onDiscard,
            ) { value ->
                onSave(value.trim())
                true
            }
        }

        /** Tier-2 capsule. Selection only swaps the tone: TONAL when picked, SECONDARY otherwise. */
        private fun pill(text: String, primary: Boolean = false, onClick: () -> Unit): FrameLayout =
            VitaBridgeButtons.rowCapsule(
                context,
                text,
                tone = if (primary) VitaBridgeButtons.Tone.PRIMARY else VitaBridgeButtons.Tone.SECONDARY,
                onClick = onClick,
            )

        private fun stylePill(button: View, selected: Boolean) {
            VitaBridgeButtons.updateRowCapsule(
                button,
                VitaBridgeButtons.pillOf(button).text,
                if (selected) VitaBridgeButtons.Tone.TONAL else VitaBridgeButtons.Tone.SECONDARY,
            )
        }
    }

    private class MetricAdapter(
        private val availableIds: Set<TodayCardId>?,
        private val onAccessibleMove: (Int, Int) -> Boolean,
        private val hapticAnchor: () -> View,
    ) : RecyclerView.Adapter<MetricHolder>() {
        var startDrag: (RecyclerView.ViewHolder) -> Unit = {}
        var order: List<TodayCardId> = emptyList()
            private set
        var enabled: Set<TodayCardId> = emptySet()
            private set

        init { setHasStableIds(true) }

        /** Fires only when the state actually changed; a repeated toggle or a no-op move stays silent. */
        private fun tickIfChanged(
            view: View,
            previousOrder: List<TodayCardId>,
            previousEnabled: Set<TodayCardId>,
        ) {
            if (shouldTick(previousOrder, order, previousEnabled, enabled)) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }

        override fun getItemCount(): Int = order.size

        override fun getItemId(position: Int): Long = order[position].ordinal.toLong()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MetricHolder =
            MetricHolder(parent.context, { startDrag(it) }, onAccessibleMove).also { holder ->
                holder.toggle.setOnCheckedChangeListener { _, checked ->
                    if (holder.bindingSwitch) return@setOnCheckedChangeListener
                    val id = order.getOrNull(holder.bindingAdapterPosition) ?: return@setOnCheckedChangeListener
                    val previousEnabled = enabled
                    enabled = if (checked) enabled + id else enabled - id
                    tickIfChanged(holder.toggle, order, previousEnabled)
                    holder.updateToggleState(checked)
                }
            }

        override fun onBindViewHolder(holder: MetricHolder, position: Int) {
            val ctx = holder.itemView.context
            val id = order[position]
            val name = cardLabel(ctx, id)
            val desc = cardDesc(ctx, id)
            holder.metricName = name
            holder.title.text = name
            holder.description.text = if (availableIds != null && id !in availableIds) {
                ctx.getString(R.string.vb_r2_tdy_mgr_no_data_suffix, desc)
            } else {
                desc
            }
            holder.bindingSwitch = true
            holder.toggle.isChecked = id in enabled
            holder.bindingSwitch = false
            holder.updateToggleState(id in enabled)
        }

        fun move(from: Int, to: Int): Boolean {
            val previousOrder = order
            val previousEnabled = enabled
            val updated = Layout.moveCard(order, from, to)
            if (updated === order) return false
            order = updated
            notifyItemMoved(from, to)
            // The list is the anchored touch target for drag reorders.
            tickIfChanged(hapticAnchor(), previousOrder, previousEnabled)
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
        val toggle = context.newVitaBridgeSlimSwitch()
        var bindingSwitch = false

        internal var metricName = ""

        /** Keeps the screen-reader label in sync with the switch's current state. */
        fun updateToggleState(checked: Boolean) {
            val ctx = itemView.context
            toggle.contentDescription = ctx.getString(
                if (checked) R.string.vb_r2_tdy_mgr_toggle_shown else R.string.vb_r2_tdy_mgr_toggle_hidden,
                metricName,
            )
        }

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
                // Icon-only control: give touch drag an explicit screen-reader name.
                contentDescription = context.getString(R.string.vb_r2_tdy_mgr_drag_handle)
                isClickable = true
                isFocusable = true
                setOnTouchListener { view, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        startDrag(this@MetricHolder)
                    }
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
            addMoveAction(context.getString(R.string.vb_r2_tdy_mgr_move_up)) { from, _ -> from - 1 }
            addMoveAction(context.getString(R.string.vb_r2_tdy_mgr_move_down)) { from, _ -> from + 1 }
            addMoveAction(context.getString(R.string.vb_r2_tdy_mgr_move_top)) { _, _ -> 0 }
            addMoveAction(context.getString(R.string.vb_r2_tdy_mgr_move_bottom)) { _, last -> last }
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

    private fun cardLabel(context: Context, id: TodayCardId): String = context.getString(
        when (id) {
            TodayCardId.KCAL -> R.string.vb_r2_tdy_card_kcal
            TodayCardId.HR -> R.string.vb_r2_tdy_card_hr
            TodayCardId.SLEEP -> R.string.vb_r2_tdy_card_sleep
            TodayCardId.HRV -> R.string.vb_r2_tdy_card_hrv
            TodayCardId.STEPS -> R.string.vb_r2_tdy_card_steps
            TodayCardId.DISTANCE -> R.string.vb_r2_tdy_card_distance
            TodayCardId.ACTIVE_TIME -> R.string.vb_r2_tdy_card_active_time
            TodayCardId.STRESS -> R.string.vb_r2_tdy_card_stress
            TodayCardId.SPO2 -> R.string.vb_r2_tdy_card_spo2
            TodayCardId.GOALS -> R.string.vb_r2_tdy_mgr_card_goals_title
            TodayCardId.WEIGHT -> R.string.vb_r2_tdy_card_weight
            TodayCardId.WORKOUT -> R.string.vb_r2_tdy_card_workout
        }
    )

    private fun cardDesc(context: Context, id: TodayCardId): String = context.getString(
        when (id) {
            TodayCardId.KCAL -> R.string.vb_r2_tdy_desc_kcal
            TodayCardId.HR -> R.string.vb_r2_tdy_desc_hr
            TodayCardId.SLEEP -> R.string.vb_r2_tdy_desc_sleep
            TodayCardId.HRV -> R.string.vb_r2_tdy_desc_hrv
            TodayCardId.STEPS -> R.string.vb_r2_tdy_desc_steps
            TodayCardId.DISTANCE -> R.string.vb_r2_tdy_desc_distance
            TodayCardId.ACTIVE_TIME -> R.string.vb_r2_tdy_desc_active_time
            TodayCardId.STRESS -> R.string.vb_r2_tdy_desc_stress
            TodayCardId.SPO2 -> R.string.vb_r2_tdy_desc_spo2
            TodayCardId.GOALS -> R.string.vb_r2_tdy_desc_goals
            TodayCardId.WEIGHT -> R.string.vb_r2_tdy_desc_weight
            TodayCardId.WORKOUT -> R.string.vb_r2_tdy_desc_workout
        }
    )
}
