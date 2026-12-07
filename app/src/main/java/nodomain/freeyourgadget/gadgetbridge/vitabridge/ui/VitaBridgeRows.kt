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
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import nodomain.freeyourgadget.gadgetbridge.R

/** Standard Direction A slim switch (44x22 track) for every VitaBridge toggle, row or not. */
internal fun Context.newVitaBridgeSlimSwitch(): SwitchCompat =
    SwitchCompat(ContextThemeWrapper(this, R.style.ThemeOverlay_VitaBridge_SlimSwitch))

/**
 * Direction A single source of truth for list rows, icon tiles and trailing chevrons.
 *
 * Grammar (per docs/_proto_a/settings.html): every list row shares the same geometry —
 * optional 36dp r12 icon tile, a 15sp bold `vb_ink` title, an optional 12.5sp `vb_ink3`
 * subtitle, an optional right-aligned 13sp `vb_ink2` value, an optional custom trailing view
 * (lamp, capsule, slim switch) and an optional 16dp `vb_ink3` chevron. Screens compose these
 * builders instead of hand-rolling `LinearLayout` rows, so paddings, touch targets, disabled
 * alpha and TalkBack semantics stay identical across every page.
 */
object VitaBridgeRows {
    const val TITLE_SP = 15f
    const val SUBTITLE_SP = 12.5f
    const val VALUE_SP = 13f
    const val VALUE_MAX_WIDTH_DP = 168
    const val VALUE_PADDING_START_DP = 8
    const val SUBTITLE_PADDING_TOP_DP = 2
    const val MIN_HEIGHT_SINGLE_DP = 50
    const val MIN_HEIGHT_TWO_LINE_DP = 56
    const val PADDING_START_DP = 16
    const val PADDING_END_DP = 14
    const val PADDING_VERTICAL_DP = 12
    const val DISABLED_ALPHA = 0.45f
    const val CHEVRON_SIZE_DP = 16
    const val CHEVRON_MARGIN_START_DP = 8
    const val ICON_TILE_SIZE_DP = 36
    const val ICON_TILE_RADIUS_DP = 12
    const val ICON_TILE_INNER_DP = 19
    const val ICON_TILE_MARGIN_END_DP = 12
    const val TEXT_COLUMN_MARGIN_END_DP = 10
    const val SWITCH_TOUCH_TARGET_DP = 48

    data class IconBadge(
        @DrawableRes val iconRes: Int,
        @ColorRes val iconColorRes: Int = R.color.vb_ink2,
        @ColorRes val bgColorRes: Int = R.color.vb_sunk,
    )

    data class RowHandle(
        val root: LinearLayout,
        val titleView: TextView,
        val subtitleView: TextView?,
        val valueView: TextView?,
    )

    data class SwitchRowHandle(
        val root: LinearLayout,
        val titleView: TextView,
        val subtitleView: TextView?,
        val toggle: SwitchCompat,
    )

    data class ActionRowHandle(
        val root: LinearLayout,
        val titleView: TextView,
        val subtitleView: TextView?,
        val actionView: FrameLayout,
    )

    /** Standard Direction A trailing chevron (`ic_vb_chev`, 16dp, `vb_ink3`), decorative for TalkBack. */
    @JvmStatic
    @JvmOverloads
    fun chevron(
        context: Context,
        marginStartDp: Int = CHEVRON_MARGIN_START_DP,
        @ColorRes tintRes: Int = R.color.vb_ink3,
    ): ImageView = ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, CHEVRON_SIZE_DP), dp(context, CHEVRON_SIZE_DP)).apply {
            if (marginStartDp > 0) marginStart = dp(context, marginStartDp)
        }
        setImageResource(R.drawable.ic_vb_chev)
        setColorFilter(ContextCompat.getColor(context, tintRes))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Standard Direction A 36dp r12 icon tile for list rows. */
    @JvmStatic
    fun iconTile(context: Context, badge: IconBadge): FrameLayout = FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, ICON_TILE_SIZE_DP), dp(context, ICON_TILE_SIZE_DP)).apply {
            marginEnd = dp(context, ICON_TILE_MARGIN_END_DP)
        }
        backgroundTintList = null
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, ICON_TILE_RADIUS_DP).toFloat()
            setColor(ContextCompat.getColor(context, badge.bgColorRes))
        }
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        addView(ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(context, ICON_TILE_INNER_DP), dp(context, ICON_TILE_INNER_DP), Gravity.CENTER)
            setImageResource(badge.iconRes)
            setColorFilter(ContextCompat.getColor(context, badge.iconColorRes))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }

    /**
     * Standard row: optional icon badge or custom leading view + title + optional subtitle
     * + optional right-aligned value + optional custom trailing view + optional chevron.
     *
     * A non-null [subtitle] (even a blank one) always creates [RowHandle.subtitleView] so callers
     * can update the text later. When [showChevron] is null (default), the chevron is added
     * automatically iff [onClick] is non-null and no custom [trailing] view is supplied; passing
     * an explicit `true`/`false` overrides that default. A disabled row never takes clicks and
     * uses the uniform [DISABLED_ALPHA].
     */
    @JvmStatic
    @JvmOverloads
    fun row(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence? = null,
        badge: IconBadge? = null,
        leading: View? = null,
        value: CharSequence? = null,
        trailing: View? = null,
        showChevron: Boolean? = null,
        enabled: Boolean = true,
        onClick: (() -> Unit)? = null,
    ): RowHandle {
        val titleView = titleLabel(context, title)
        val subtitleView = subtitle?.let {
            TextView(context).apply {
                text = it
                textSize = SUBTITLE_SP
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                setPadding(0, dp(context, SUBTITLE_PADDING_TOP_DP), 0, 0)
            }
        }
        val textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, TEXT_COLUMN_MARGIN_END_DP)
            }
            addView(titleView)
            subtitleView?.let { addView(it) }
        }
        val valueView = value?.let {
            TextView(context).apply {
                text = it
                textSize = VALUE_SP
                maxLines = 2
                maxWidth = dp(context, VALUE_MAX_WIDTH_DP)
                setPadding(dp(context, VALUE_PADDING_START_DP), 0, 0, 0)
                gravity = Gravity.END
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
            }
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, if (subtitleView == null) MIN_HEIGHT_SINGLE_DP else MIN_HEIGHT_TWO_LINE_DP)
            setPadding(
                dp(context, PADDING_START_DP),
                dp(context, PADDING_VERTICAL_DP),
                dp(context, PADDING_END_DP),
                dp(context, PADDING_VERTICAL_DP),
            )
            if (badge != null) addView(iconTile(context, badge))
            if (leading != null) addView(leading)
            addView(textColumn)
            valueView?.let { addView(it) }
            trailing?.let { addView(it) }
            if (!enabled) {
                isEnabled = false
                isClickable = false
                alpha = DISABLED_ALPHA
            }
            if (enabled && onClick != null) {
                val callback = onClick
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this)
                setOnClickListener { callback() }
            }
            val effectiveChevron = showChevron ?: (onClick != null && trailing == null)
            if (effectiveChevron) {
                addView(chevron(context))
            }
        }
        return RowHandle(root, titleView, subtitleView, valueView)
    }

    /**
     * Standard switch row using [newVitaBridgeSlimSwitch].
     *
     * The row root owns the full-row click, ripple, and single TalkBack `Switch` node with a
     * combined title + subtitle description, while the text column and decorative child switch are
     * hidden from TalkBack so users never hit duplicate focus stops.
     */
    @JvmStatic
    @JvmOverloads
    fun switchRow(
        context: Context,
        title: CharSequence,
        checked: Boolean,
        subtitle: CharSequence? = null,
        badge: IconBadge? = null,
        enabled: Boolean = true,
        onChanged: (Boolean) -> Unit,
    ): SwitchRowHandle {
        val description = listOfNotNull(title, subtitle)
            .map { it.toString() }
            .filter { it.isNotBlank() }
            .joinToString(", ")
        val toggle = context.newVitaBridgeSlimSwitch().apply {
            contentDescription = description
            isChecked = checked
            isEnabled = enabled
            isFocusable = false
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            minimumHeight = dp(context, SWITCH_TOUCH_TARGET_DP)
            minimumWidth = dp(context, SWITCH_TOUCH_TARGET_DP)
        }
        val handle = row(
            context,
            title,
            subtitle,
            badge = badge,
            trailing = toggle,
            showChevron = false,
            enabled = enabled,
        )
        handle.root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        handle.root.isFocusable = enabled
        if (enabled) {
            VitaBridgeUiMode.applyRippleForeground(handle.root)
            handle.root.setOnClickListener { toggle.toggle() }
        }
        handle.titleView.parent?.let { textColumn ->
            (textColumn as View).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        handle.root.contentDescription = description
        ViewCompat.setAccessibilityDelegate(handle.root, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Switch::class.java.name
                info.isCheckable = true
                info.isEnabled = enabled
                info.setChecked(
                    if (toggle.isChecked) AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                    else AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE
                )
            }
        })
        toggle.setOnCheckedChangeListener { _, value ->
            onChanged(value)
            handle.root.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        }
        return SwitchRowHandle(handle.root, handle.titleView, handle.subtitleView, toggle)
    }

    /** Standard single-choice row: right-aligned current value directly before the chevron. */
    @JvmStatic
    @JvmOverloads
    fun choiceRow(
        context: Context,
        title: CharSequence,
        value: CharSequence,
        subtitle: CharSequence? = null,
        badge: IconBadge? = null,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ): RowHandle = row(
        context,
        title,
        subtitle,
        badge = badge,
        value = value,
        showChevron = true,
        enabled = enabled,
        onClick = onClick,
    )

    /**
     * Standard in-place action row: trailing [VitaBridgeButtons.rowCapsule] and NO chevron.
     * The capsule is driven by the caller (see [VitaBridgeButtons.updateRowCapsule]) for dynamic states.
     */
    @JvmStatic
    @JvmOverloads
    fun actionRow(
        context: Context,
        title: CharSequence,
        actionLabel: CharSequence,
        subtitle: CharSequence? = null,
        badge: IconBadge? = null,
        tone: VitaBridgeButtons.Tone = VitaBridgeButtons.Tone.TONAL,
        enabled: Boolean = true,
        onAction: () -> Unit,
    ): ActionRowHandle {
        val actionView = VitaBridgeButtons.rowCapsule(
            context,
            actionLabel,
            tone = tone,
            onClick = onAction,
            enabled = enabled,
        )
        val handle = row(
            context,
            title,
            subtitle,
            badge = badge,
            trailing = actionView,
            showChevron = false,
            enabled = enabled,
        )
        return ActionRowHandle(handle.root, handle.titleView, handle.subtitleView, actionView)
    }

    /**
     * Slim switch pre-wired with TalkBack description + change listener, for rows that own their
     * own layout (the shared [switchRow] semantics without adopting the shared row geometry).
     */
    @JvmStatic
    @JvmOverloads
    fun slimSwitch(
        context: Context,
        description: CharSequence,
        checked: Boolean,
        enabled: Boolean = true,
        onChanged: (Boolean) -> Unit,
    ): SwitchCompat = context.newVitaBridgeSlimSwitch().apply {
        contentDescription = description
        isChecked = checked
        isEnabled = enabled
        minimumHeight = dp(context, SWITCH_TOUCH_TARGET_DP)
        minimumWidth = dp(context, SWITCH_TOUCH_TARGET_DP)
        setOnCheckedChangeListener { _, value -> onChanged(value) }
    }

    /** Standard Direction A hairline ripple clipped to [cornerRadiusDp]; used by rows and hosts. */
    @JvmStatic
    @JvmOverloads
    fun ripple(context: Context, cornerRadiusDp: Int = 0): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(ContextCompat.getColor(context, R.color.vb_hair)),
        null,
        GradientDrawable().apply {
            setColor(android.graphics.Color.WHITE)
            if (cornerRadiusDp > 0) cornerRadius = dp(context, cornerRadiusDp).toFloat()
        },
    )

    private fun titleLabel(context: Context, title: CharSequence): TextView = TextView(context).apply {
        // Single-line bold label; the subtitle (if any) wraps freely below it.
        text = title
        textSize = TITLE_SP
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTypeface(null, Typeface.BOLD)
        setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
    }

    private fun dp(context: Context, value: Int): Int = VitaBridgeUiMode.dp(context, value)
}
