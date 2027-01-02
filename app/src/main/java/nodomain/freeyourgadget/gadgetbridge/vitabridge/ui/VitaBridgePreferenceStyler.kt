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
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Checkable
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.preference.DialogPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import androidx.preference.SeekBarPreference
import androidx.preference.TwoStatePreference
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import nodomain.freeyourgadget.gadgetbridge.R
import java.util.Locale
import kotlin.math.abs

/**
 * VitaBridge Preference Styler v4:
 * Globally upgrades all AndroidX PreferenceFragmentCompat secondary & tertiary screens
 * (Debug, Device Settings, Charts, Maps, Notifications Management, Automations, etc.)
 * into the exact same standard 5-row settings template as VitaBridgeSettingsPage:
 * - Strictly clipped RecyclerView viewport (zero card-over-header bleed or flicker)
 * - Compact single-line (48dp) & two-line (56dp) rows (eliminates AndroidX double padding)
 * - Pixel-centered 36dp r12 icon tiles (handles both LinearLayout & FrameLayout icon_frame)
 * - Template-level structural classification of rows:
 *     * Switch / Slider -> interactive widget only
 *     * Sub-screen / Fragment / Intent / Dialog -> trailing '>' chevron
 *     * In-place action (Send / Test / Add / Share / Fetch / Run) -> trailing verb pill, NO chevron
 *     * Destructive action (Reset / Delete / Empty / Reboot) -> soft coral icon tile + coral verb pill, NO chevron
 *     * Non-selectable info -> clean text row, neither chevron nor pill
 * - Adapter-position 20dp grouped card boundaries + 1dp hairline dividers (16dp inset)
 */
object VitaBridgePreferenceStyler {

    private const val TRAILING_WIDGET_TAG = "vb_pref_trailing_widget"

    internal enum class RowKind {
        CATEGORY,
        INTERACTIVE,
        NAVIGATION,
        ACTION,
        DANGER_ACTION,
        INFO,
    }

    internal enum class ActionVerb(@StringRes val labelRes: Int) {
        REBOOT(R.string.vb_pref_action_reboot),
        EMPTY(R.string.vb_pref_action_empty),
        DELETE(R.string.vb_pref_action_delete),
        CLEAR(R.string.vb_pref_action_clear),
        RESET(R.string.vb_pref_action_reset),
        SEND(R.string.vb_pref_action_send),
        ADD(R.string.vb_pref_action_add),
        TEST(R.string.vb_pref_action_test),
        SHARE(R.string.vb_pref_action_share),
        FETCH(R.string.vb_pref_action_fetch),
        RETRY(R.string.vb_pref_action_retry),
        SET(R.string.vb_pref_action_set),
        RUN(R.string.vb_pref_action_run),
    }

    internal data class RowSpec(
        val kind: RowKind,
        val actionVerb: ActionVerb? = null,
    )

    @JvmStatic
    @Suppress("RestrictedApi")
    fun createAdapter(
        fragment: PreferenceFragmentCompat,
        preferenceScreen: PreferenceScreen,
    ): RecyclerView.Adapter<*> = object : PreferenceGroupAdapter(preferenceScreen) {
        private var attachedRv: RecyclerView? = null
        private var pendingSiblingRestyle = false

        private val layoutChangeListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (pendingSiblingRestyle && v is RecyclerView) {
                pendingSiblingRestyle = false
                v.post { restyleVisibleChildren(v.context, v) }
            }
        }

        private val observer = object : RecyclerView.AdapterDataObserver() {
            private fun scheduleSiblingRestyle() {
                val rv = attachedRv ?: return
                pendingSiblingRestyle = true
                rv.postOnAnimation {
                    if (pendingSiblingRestyle && !rv.isComputingLayout) {
                        pendingSiblingRestyle = false
                        restyleVisibleChildren(rv.context, rv)
                    }
                }
            }

            override fun onChanged() = scheduleSiblingRestyle()
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = scheduleSiblingRestyle()
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) = scheduleSiblingRestyle()
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = scheduleSiblingRestyle()
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = scheduleSiblingRestyle()
            override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = scheduleSiblingRestyle()
        }

        override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
            super.onAttachedToRecyclerView(recyclerView)
            detachObserver()
            attachedRv = recyclerView
            registerAdapterDataObserver(observer)
            recyclerView.addOnLayoutChangeListener(layoutChangeListener)
        }

        override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
            detachObserver()
            super.onDetachedFromRecyclerView(recyclerView)
        }

        private fun detachObserver() {
            val prev = attachedRv ?: return
            runCatching { unregisterAdapterDataObserver(observer) }
            prev.removeOnLayoutChangeListener(layoutChangeListener)
            pendingSiblingRestyle = false
            attachedRv = null
        }

        override fun onBindViewHolder(holder: PreferenceViewHolder, position: Int) {
            super.onBindViewHolder(holder, position)
            val rv = runCatching { fragment.listView }.getOrNull() ?: return
            styleRow(holder.itemView.context, rv, holder.itemView, getItem(position), position)
        }
    }

    @JvmStatic
    fun highlightRow(fragment: PreferenceFragmentCompat, position: Int): Boolean {
        val rv = runCatching { fragment.listView }.getOrNull() ?: return false
        val holder = rv.findViewHolderForAdapterPosition(position) ?: return false
        val ctx = holder.itemView.context
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val (isStart, isEnd) = computeGroupFlags(rv, position)
        val r = dp(20).toFloat()
        val topR = if (isStart) r else 0f
        val botR = if (isEnd) r else 0f
        val contrasting = VitaBridgeUiMode.isContrastingSurfaces(ctx)
        val highlightColor = ColorUtils.blendARGB(
            ContextCompat.getColor(ctx, R.color.vb_sheet),
            ContextCompat.getColor(ctx, R.color.vb_ink),
            0.12f,
        )
        holder.itemView.background = GradientDrawable().apply {
            setColor(highlightColor)
            cornerRadii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)
            if (contrasting) {
                setStroke(dp(1).coerceAtLeast(1), ContextCompat.getColor(ctx, R.color.vb_hair))
            }
        }
        rv.postDelayed({
            if (!fragment.isAdded) return@postDelayed
            val currentRv = runCatching { fragment.listView }.getOrNull() ?: return@postDelayed
            restyleVisibleChildren(currentRv.context, currentRv)
        }, 1000L)
        return true
    }

    @JvmStatic
    fun apply(fragment: PreferenceFragmentCompat) {
        val ctx = fragment.context ?: return
        val rv = runCatching { fragment.listView }.getOrNull() ?: return

        fragment.setDivider(null)
        fragment.setDividerHeight(0)

        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        rv.setBackgroundColor(VitaBridgeUiMode.canvasColor(ctx))
        rv.setPadding(dp(20), dp(4), dp(20), dp(36))
        // Keep clipChildren=true so scrolled cards never bleed upward into the collapsing header;
        // 20dp horizontal padding already gives card elevation room inside the viewport.
        rv.clipChildren = true
        rv.clipToPadding = false
        rv.isNestedScrollingEnabled = true
        rv.isVerticalScrollBarEnabled = false
        rv.overScrollMode = View.OVER_SCROLL_NEVER

        // Disable cross-fade change animations so toggling SwitchPreferenceCompat never
        // leaves recycled/transitioning rows in NO_POSITION with stale alpha or missing siblings.
        (rv.itemAnimator as? SimpleItemAnimator)?.apply {
            supportsChangeAnimations = false
            moveDuration = 160L
            addDuration = 140L
            removeDuration = 120L
        }

        val tagKey = R.id.vb_pref_styler_tag
        if (rv.getTag(tagKey) == true) {
            restyleVisibleChildren(ctx, rv)
            return
        }
        rv.setTag(tagKey, true)

        rv.addItemDecoration(GroupedCardDecoration(ctx))
        rv.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                styleRow(ctx, rv, view)
            }

            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })
    }

    private fun restyleVisibleChildren(ctx: Context, rv: RecyclerView) {
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i) ?: continue
            styleRow(ctx, rv, child)
        }
        rv.invalidateItemDecorations()
    }

    @Suppress("RestrictedApi")
    private fun preferenceAt(rv: RecyclerView, position: Int): Preference? {
        val adapter = rv.adapter as? PreferenceGroupAdapter ?: return null
        if (position < 0 || position >= adapter.itemCount) return null
        return adapter.getItem(position)
    }

    @Suppress("RestrictedApi")
    private fun isPositionCategory(rv: RecyclerView, position: Int): Boolean {
        val adapter = rv.adapter ?: return false
        if (position < 0 || position >= adapter.itemCount) return false
        if (adapter is PreferenceGroupAdapter) {
            return adapter.getItem(position) is PreferenceCategory
        }
        val vh = rv.findViewHolderForAdapterPosition(position)
        return vh != null && isCategoryHeaderView(vh.itemView)
    }

    private fun isCategoryHeaderView(view: View): Boolean {
        val widgetFrame = view.findViewById<View?>(android.R.id.widget_frame)
        return widgetFrame == null && !view.isClickable
    }

    private fun computeGroupFlags(rv: RecyclerView, position: Int): Pair<Boolean, Boolean> {
        val adapter = rv.adapter ?: return true to true
        val count = adapter.itemCount
        if (position < 0 || position >= count) return true to true
        val isStart = position == 0 || isPositionCategory(rv, position - 1)
        val isEnd = position == count - 1 || isPositionCategory(rv, position + 1)
        return isStart to isEnd
    }

    /**
     * Pure structural classifier for AndroidX Preference rows (also unit-tested on JVM).
     */
    internal fun classifyMetadata(
        isCategory: Boolean,
        isInteractiveWidget: Boolean,
        isSelectable: Boolean,
        isNavigationType: Boolean,
        isPersistent: Boolean,
        key: String?,
        dependency: String?,
        title: String?,
    ): RowSpec {
        if (isCategory) return RowSpec(RowKind.CATEGORY)
        if (isInteractiveWidget) return RowSpec(RowKind.INTERACTIVE)
        if (!isSelectable) return RowSpec(RowKind.INFO)
        if (isNavigationType) return RowSpec(RowKind.NAVIGATION)

        val k = key.orEmpty().lowercase(Locale.ROOT)
        val t = title.orEmpty().lowercase(Locale.ROOT)
        val dep = dependency.orEmpty().lowercase(Locale.ROOT)

        // Destructive in-place actions (coral icon tile + coral verb pill, no chevron)
        val isDanger = dep == "dangerous_actions" ||
            k.contains("factory_reset") ||
            k.contains("delete") ||
            k.contains("empty_") ||
            k.contains("wipe") ||
            k.contains("reboot") ||
            k.endsWith("_reset") ||
            k.contains("clear_cache") ||
            k.contains("clear_data")
        if (isDanger) {
            val verb = when {
                k.contains("reboot") || t.contains("reboot") || t.contains("重启") -> ActionVerb.REBOOT
                k.contains("empty") || t.contains("empty") || t.contains("清空") -> ActionVerb.EMPTY
                k.contains("delete") || t.contains("delete") || t.contains("删除") -> ActionVerb.DELETE
                k.contains("clear") || t.contains("clear") || t.contains("清除") -> ActionVerb.CLEAR
                else -> ActionVerb.RESET
            }
            return RowSpec(RowKind.DANGER_ACTION, verb)
        }

        // Plain Preferences that navigate to another screen via click listener
        val isExplicitScreenJump = k.startsWith("pref_debug_activity_") ||
            k.contains("browse") ||
            k.contains("world_clock") ||
            k.contains("contact") ||
            k.contains("widget") ||
            k.contains("calendar") ||
            k.contains("canned") ||
            k.contains("music_management") ||
            k.contains("workout_template") ||
            k.contains("icon_upload")
        if (isExplicitScreenJump) return RowSpec(RowKind.NAVIGATION)

        // Constructive in-place actions (e.g. Send / Test / Add / Share / Fetch / Restart / Set / Vacuum)
        val isInPlaceAction = (!isPersistent && k.startsWith("pref_debug_")) ||
            k.contains("_send") ||
            k.contains("create_test") ||
            k.contains("add_test") ||
            k.contains("share_log") ||
            k.contains("log_restart") ||
            k.contains("_fetch") ||
            k.contains("vacuum") ||
            k.contains("set_time") ||
            k.contains("trigger_") ||
            k.contains("calibrate") ||
            k.contains("export_") ||
            k.contains("import_") ||
            (!isPersistent && (
                t.startsWith("send ") || t.startsWith("发送") ||
                    t.startsWith("create test") || t.startsWith("测试") ||
                    t.startsWith("fetch ") || t.startsWith("获取") ||
                    t.startsWith("share ") || t.startsWith("分享") ||
                    t.startsWith("add ") || t.startsWith("添加") ||
                    t.startsWith("set ") || t.startsWith("defragment")
                ))
        if (isInPlaceAction) {
            val verb = when {
                k.contains("send") || k.contains("notification") && !k.contains("create_test") && t.contains("send") || t.startsWith("send ") || t.startsWith("发送") -> ActionVerb.SEND
                k.contains("test") || t.contains("test") || t.contains("测试") -> if (k.contains("add_test") || t.startsWith("add ") || t.contains("添加")) ActionVerb.ADD else ActionVerb.TEST
                k.contains("share") || t.contains("share") || t.contains("分享") -> ActionVerb.SHARE
                k.contains("fetch") || t.startsWith("fetch") || t.contains("获取") -> ActionVerb.FETCH
                k.contains("add") || t.startsWith("add ") || t.contains("添加") -> ActionVerb.ADD
                k.contains("restart") || t.contains("restart") || t.contains("重启") -> ActionVerb.RETRY
                k.contains("set_") || t.startsWith("set ") -> ActionVerb.SET
                else -> ActionVerb.RUN
            }
            return RowSpec(RowKind.ACTION, verb)
        }

        return RowSpec(RowKind.NAVIGATION)
    }

    private fun classifyRow(pref: Preference?, hasInteractiveWidget: Boolean, isClickable: Boolean): RowSpec {
        if (pref == null) {
            return when {
                hasInteractiveWidget -> RowSpec(RowKind.INTERACTIVE)
                isClickable -> RowSpec(RowKind.NAVIGATION)
                else -> RowSpec(RowKind.INFO)
            }
        }
        val isNavigationType = pref is PreferenceScreen ||
            pref is DialogPreference ||
            !pref.fragment.isNullOrBlank() ||
            pref.intent != null
        return classifyMetadata(
            isCategory = pref is PreferenceCategory,
            isInteractiveWidget = hasInteractiveWidget || pref is TwoStatePreference || pref is SeekBarPreference,
            isSelectable = pref.isSelectable && isClickable,
            isNavigationType = isNavigationType,
            isPersistent = pref.isPersistent,
            key = pref.key,
            dependency = pref.dependency,
            title = pref.title?.toString(),
        )
    }

    private fun styleRow(
        ctx: Context,
        rv: RecyclerView,
        view: View,
        prefOverride: Preference? = null,
        posOverride: Int = RecyclerView.NO_POSITION,
    ) {
        val pos = if (posOverride != RecyclerView.NO_POSITION) posOverride else rv.getChildAdapterPosition(view)
        val pref = prefOverride ?: if (pos != RecyclerView.NO_POSITION) preferenceAt(rv, pos) else null
        val isCategory = if (pref != null) {
            pref is PreferenceCategory
        } else if (pos != RecyclerView.NO_POSITION) {
            isPositionCategory(rv, pos)
        } else {
            isCategoryHeaderView(view)
        }

        val title = view.findViewById<TextView?>(android.R.id.title)
        val summary = view.findViewById<TextView?>(android.R.id.summary)
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }

        if (isCategory) {
            view.background = null
            view.foreground = null
            view.elevation = 0f
            view.outlineProvider = ViewOutlineProvider.BACKGROUND
            view.clipToOutline = false
            view.alpha = 1f
            view.minimumHeight = 0
            view.findViewById<View?>(androidx.preference.R.id.icon_frame)?.visibility = View.GONE
            view.findViewById<View?>(android.R.id.icon_frame)?.visibility = View.GONE
            view.setPadding(dp(2), dp(if (pos == 0) 6 else 12), dp(2), dp(6))
            (title?.parent as? View)?.let { parent ->
                if (parent !== view) {
                    parent.setPaddingRelative(0, 0, 0, 0)
                    (parent.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                        marginStart = 0
                        marginEnd = 0
                        parent.layoutParams = this
                    }
                }
            }
            title?.apply {
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                setPaddingRelative(0, 0, 0, 0)
                alpha = 1f
            }
            summary?.apply {
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                setPaddingRelative(0, dp(2), 0, 0)
                alpha = 1f
            }
            removeTrailingWidget(view)
            return
        }

        val widgetFrame = view.findViewById<ViewGroup?>(android.R.id.widget_frame)
        val hasInteractiveWidget = widgetFrame != null && hasCheckableOrControl(widgetFrame)
        val spec = classifyRow(pref, hasInteractiveWidget, view.isClickable)

        // Regular preference row
        val (isStart, isEnd) = computeGroupFlags(rv, pos)
        val r = dp(20).toFloat()
        val topR = if (isStart) r else 0f
        val botR = if (isEnd) r else 0f
        val contrasting = VitaBridgeUiMode.isContrastingSurfaces(ctx)

        val bg = GradientDrawable().apply {
            setColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            cornerRadii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)
            if (contrasting) {
                setStroke(dp(1).coerceAtLeast(1), ContextCompat.getColor(ctx, R.color.vb_hair))
            }
        }
        view.background = bg
        view.outlineProvider = SafeRoundedRowOutlineProvider(topR, botR)
        view.clipToOutline = topR > 0f || botR > 0f
        view.elevation = dp(1).toFloat()

        // Strip AndroidX's built-in 16dp top/bottom inner container padding so single-line
        // rows stay crisp & compact (48dp) instead of bloated 80dp+ blocks.
        (title?.parent as? View)?.let { textParent ->
            if (textParent !== view) {
                textParent.setPaddingRelative(0, 0, 0, 0)
                (textParent.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                    marginStart = 0
                    marginEnd = dp(8)
                    topMargin = 0
                    bottomMargin = 0
                    textParent.layoutParams = this
                }
            }
        }

        // Unify leading icons into pixel-centered 36dp r12 tiles (soft coral tile on danger actions).
        styleIconBadge(ctx, view, dp, isDanger = spec.kind == RowKind.DANGER_ACTION)

        val hasSummary = summary != null &&
            summary.visibility == View.VISIBLE &&
            !summary.text.isNullOrBlank()
        view.minimumHeight = dp(if (hasSummary) 56 else 48)
        view.setPaddingRelative(dp(16), dp(11), dp(14), dp(11))

        if (view.isClickable && view.isEnabled && spec.kind != RowKind.INFO) {
            VitaBridgeUiMode.applyQuietPressForeground(
                view,
                if (isStart) 20f else 0f,
                if (isStart) 20f else 0f,
                if (isEnd) 20f else 0f,
                if (isEnd) 20f else 0f,
            )
        } else {
            view.foreground = null
        }

        val enabled = view.isEnabled && (title?.isEnabled != false)
        view.alpha = if (enabled) 1f else 0.42f

        title?.apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
            setPaddingRelative(0, 0, 0, 0)
        }
        summary?.apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
            setPaddingRelative(0, dp(2), 0, 0)
        }

        if (widgetFrame != null) {
            (widgetFrame.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                marginStart = 0
                marginEnd = 0
                leftMargin = 0
                rightMargin = 0
                widgetFrame.layoutParams = this
            }
            widgetFrame.minimumWidth = 0
            widgetFrame.setPaddingRelative(dp(8), 0, 0, 0)
            tightenInteractiveControls(widgetFrame, dp)
        }

        if (widgetFrame == null) {
            removeTrailingWidget(view)
            return
        }

        when (spec.kind) {
            RowKind.NAVIGATION -> {
                val isDisclosure = pref?.key?.let { it.startsWith("vb_") && it.endsWith("_toggle") } == true
                val expanded = if (isDisclosure) isDisclosureExpanded(rv, pos, pref) else null
                setTrailingChevron(ctx, widgetFrame, disclosureExpanded = expanded)
            }
            RowKind.ACTION -> setTrailingActionPill(
                ctx,
                widgetFrame,
                ctx.getString(spec.actionVerb?.labelRes ?: R.string.vb_pref_action_run),
                danger = false
            )
            RowKind.DANGER_ACTION -> setTrailingActionPill(
                ctx,
                widgetFrame,
                ctx.getString(spec.actionVerb?.labelRes ?: R.string.vb_pref_action_reset),
                danger = true
            )
            RowKind.INTERACTIVE, RowKind.INFO, RowKind.CATEGORY -> removeTrailingWidget(view)
        }
    }

    private fun styleIconBadge(ctx: Context, view: View, dp: (Int) -> Int, isDanger: Boolean) {
        val iconFrame = view.findViewById<View?>(androidx.preference.R.id.icon_frame)
            ?: view.findViewById<View?>(android.R.id.icon_frame)
        val iconView = view.findViewById<ImageView?>(android.R.id.icon)
        val hasIcon = iconView != null && iconView.drawable != null && iconView.visibility == View.VISIBLE

        if (hasIcon && iconFrame != null) {
            iconFrame.visibility = View.VISIBLE
            iconFrame.minimumWidth = dp(36)
            iconFrame.minimumHeight = dp(36)
            // Clear BOTH physical and relative padding (AndroidX preference_material.xml sets paddingEnd=12dp!)
            iconFrame.setPadding(0, 0, 0, 0)
            iconFrame.setPaddingRelative(0, 0, 0, 0)
            if (iconFrame is LinearLayout) {
                iconFrame.gravity = Gravity.CENTER
            }
            iconFrame.backgroundTintList = null
            iconFrame.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(ContextCompat.getColor(ctx, if (isDanger) R.color.vb_coral_tint else R.color.vb_sunk))
            }
            iconFrame.outlineProvider = ViewOutlineProvider.BACKGROUND
            iconFrame.clipToOutline = true
            (iconFrame.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                width = dp(36)
                height = dp(36)
                marginStart = 0
                marginEnd = dp(12)
                leftMargin = 0
                rightMargin = dp(12)
                topMargin = 0
                bottomMargin = 0
                if (this is LinearLayout.LayoutParams) {
                    gravity = Gravity.CENTER_VERTICAL
                }
                iconFrame.layoutParams = this
            }

            iconView.apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(0, 0, 0, 0)
                setPaddingRelative(0, 0, 0, 0)
                maxWidth = dp(18)
                maxHeight = dp(18)
                setColorFilter(ContextCompat.getColor(ctx, if (isDanger) R.color.vb_coral else R.color.vb_ink2))
                val lp = layoutParams
                if (lp is ViewGroup.MarginLayoutParams) {
                    lp.width = dp(18)
                    lp.height = dp(18)
                    lp.setMargins(0, 0, 0, 0)
                    lp.marginStart = 0
                    lp.marginEnd = 0
                    if (lp is FrameLayout.LayoutParams) lp.gravity = Gravity.CENTER
                    if (lp is LinearLayout.LayoutParams) lp.gravity = Gravity.CENTER
                    layoutParams = lp
                } else if (lp != null) {
                    lp.width = dp(18)
                    lp.height = dp(18)
                    layoutParams = lp
                }
            }
        } else {
            iconFrame?.visibility = View.GONE
            iconView?.visibility = View.GONE
        }
    }

    private fun tightenInteractiveControls(group: ViewGroup, dp: (Int) -> Int) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.tag == TRAILING_WIDGET_TAG) continue
            if (child is CompoundButton) {
                child.minHeight = 0
                child.minimumHeight = dp(36)
            } else if (child is ViewGroup) {
                tightenInteractiveControls(child, dp)
            }
        }
    }

    private fun hasCheckableOrControl(group: ViewGroup): Boolean {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.tag == TRAILING_WIDGET_TAG) continue
            if (child.visibility == View.VISIBLE && (child is Checkable || child is ViewGroup)) {
                return true
            }
        }
        return false
    }

    private fun isDisclosureExpanded(rv: RecyclerView, pos: Int, pref: Preference?): Boolean {
        val key = pref?.key ?: return false
        val parentGroup = pref.parent ?: return false
        if (parentGroup.preferenceCount <= 1) return false
        val nextVisible = (0 until parentGroup.preferenceCount)
            .map { parentGroup.getPreference(it) }
            .any { it.key != key && it.isVisible }
        return nextVisible
    }

    private fun setTrailingChevron(ctx: Context, widgetFrame: ViewGroup, disclosureExpanded: Boolean? = null) {
        widgetFrame.visibility = View.VISIBLE
        val existing = widgetFrame.findViewWithTag<View?>(TRAILING_WIDGET_TAG)
        val chev = if (existing is ImageView) {
            existing.visibility = View.VISIBLE
            existing
        } else {
            if (existing != null) widgetFrame.removeView(existing)
            val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
            VitaBridgeRows.chevron(ctx, marginStartDp = 0).apply {
                tag = TRAILING_WIDGET_TAG
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
            }.also { widgetFrame.addView(it) }
        }
        val targetRotation = when (disclosureExpanded) {
            true -> 270f
            false -> 90f
            null -> 0f
        }
        if (chev.rotation != targetRotation) {
            if (disclosureExpanded != null && chev.isAttachedToWindow) {
                chev.animate().cancel()
                chev.animate().rotation(targetRotation).setDuration(180L).start()
            } else {
                chev.rotation = targetRotation
            }
        }
    }

    private fun setTrailingActionPill(ctx: Context, widgetFrame: ViewGroup, label: String, danger: Boolean) {
        widgetFrame.visibility = View.VISIBLE
        val tone = if (danger) VitaBridgeButtons.Tone.DANGER_TONAL else VitaBridgeButtons.Tone.TONAL
        val existing = widgetFrame.findViewWithTag<View?>(TRAILING_WIDGET_TAG)
        if (existing is FrameLayout && existing.findViewById<TextView?>(R.id.vb_button_pill) != null) {
            VitaBridgeButtons.updateRowCapsule(existing, label, tone)
        } else {
            if (existing != null) widgetFrame.removeView(existing)
            widgetFrame.addView(VitaBridgeButtons.rowCapsule(ctx, label, tone).also { it.tag = TRAILING_WIDGET_TAG })
        }
        // Decorative, non-interactive capsule: the whole preference row owns the click.
        widgetFrame.findViewWithTag<View?>(TRAILING_WIDGET_TAG)?.apply {
            visibility = View.VISIBLE
            isClickable = false
            isFocusable = false
            isEnabled = false
            alpha = 1f
            (layoutParams as? LinearLayout.LayoutParams)?.gravity = Gravity.CENTER_VERTICAL
        }
    }

    private fun removeTrailingWidget(view: View) {
        val existing = view.findViewWithTag<View?>(TRAILING_WIDGET_TAG) ?: return
        (existing.parent as? ViewGroup)?.removeView(existing)
    }

    private class SafeRoundedRowOutlineProvider(
        private val topRadius: Float,
        private val bottomRadius: Float,
    ) : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            if (view.width <= 0 || view.height <= 0) {
                outline.setEmpty()
                return
            }
            val bg = view.background
            if (bg != null) {
                bg.getOutline(outline)
                if (!outline.isEmpty) {
                    return
                }
            }
            if (topRadius > 0f && topRadius == bottomRadius) {
                outline.setRoundRect(0, 0, view.width, view.height, topRadius)
            } else {
                outline.setRect(0, 0, view.width, view.height)
            }
        }
    }

    private class GroupedCardDecoration(ctx: Context) : RecyclerView.ItemDecoration() {
        private val baseHairColor = ContextCompat.getColor(ctx, R.color.vb_hair)
        private val baseHairAlpha = Color.alpha(baseHairColor)
        private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = baseHairColor
        }
        private val dividerInset = VitaBridgeUiMode.dp(ctx, 16).toFloat()
        private val dividerHeight = VitaBridgeUiMode.dp(ctx, 1).toFloat().coerceAtLeast(1f)
        private val groupGapBottom = VitaBridgeUiMode.dp(ctx, 10)

        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State
        ) {
            val pos = parent.getChildAdapterPosition(view)
            if (pos == RecyclerView.NO_POSITION) {
                outRect.set(0, 0, 0, 0)
                return
            }
            if (isPositionCategory(parent, pos)) {
                outRect.set(0, VitaBridgeUiMode.dp(view.context, 2), 0, 0)
                return
            }
            val (_, isEnd) = computeGroupFlags(parent, pos)
            outRect.set(0, 0, 0, if (isEnd) groupGapBottom else 0)
        }

        override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            val childCount = parent.childCount
            if (childCount == 0) return

            val left = parent.paddingLeft.toFloat()
            val right = (parent.width - parent.paddingRight).toFloat()
            if (right <= left) return

            for (i in 0 until childCount) {
                val child = parent.getChildAt(i)
                val pos = parent.getChildAdapterPosition(child)
                if (pos == RecyclerView.NO_POSITION) continue
                if (isPositionCategory(parent, pos)) continue

                val (_, isEnd) = computeGroupFlags(parent, pos)
                if (!isEnd) {
                    val childBottom = child.bottom.toFloat() + child.translationY
                    val nextView = parent.findViewHolderForAdapterPosition(pos + 1)?.itemView
                    if (nextView != null) {
                        val nextTop = nextView.top.toFloat() + nextView.translationY
                        if (abs(nextTop - childBottom) > dividerHeight * 2f) continue
                    }
                    val effectiveAlpha = (if (nextView != null) minOf(child.alpha, nextView.alpha) else child.alpha).coerceIn(0f, 1f)
                    if (effectiveAlpha <= 0.01f) continue
                    dividerPaint.alpha = (baseHairAlpha * effectiveAlpha).toInt()
                    c.drawRect(
                        left + dividerInset,
                        childBottom - dividerHeight,
                        right - dividerInset,
                        childBottom,
                        dividerPaint
                    )
                }
            }
            dividerPaint.alpha = baseHairAlpha
            if (parent.itemAnimator?.isRunning == true) {
                parent.postInvalidateOnAnimation()
            }
        }
    }
}
