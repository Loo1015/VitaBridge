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
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * Direction A single source of truth for VitaBridge buttons.
 *
 * Three strict tiers, each pairing a touch target with a visual pill:
 *
 * - [full]        Tier 1, full / modal / CTA. 38dp visual pill inside a 48dp touch target.
 * - [rowCapsule]  Tier 2, row / card inline action. 32dp visual pill inside a 48dp touch wrapper.
 * - [inline]      Tier 3, compact micro-pill. 28dp visual pill inside a 48dp touch wrapper.
 *
 * All tiers use full-pill 999dp corners, bold weight and allCaps = false.
 * [Tone] maps 1:1 onto the semantic colour tokens, so call sites never pick raw
 * colours: [Tone.PRIMARY] is `vb_on_accent` on `vb_teal`, [Tone.DANGER_SOLID] is `vb_on_danger` on
 * `vb_coral`, and so on.
 */
object VitaBridgeButtons {
    enum class Tone {
        PRIMARY,        // vb_bg_pill_teal_solid + vb_on_accent
        SELECTED,       // vb_bg_pill_selected + vb_on_teal_deep
        TONAL,          // vb_bg_pill_teal_tint  + vb_teal_ink
        SECONDARY,      // full() uses flat 1dp outlined vb_bg_pill_secondary_outlined; compact floating chips use vb_bg_pill_secondary + elevation
        DANGER_SOLID,   // vb_bg_pill_coral_solid + vb_on_danger
        DANGER_TONAL,   // vb_bg_pill_coral_tint + vb_coral
    }

    const val PILL_CORNER_DP = 999
    const val TOUCH_TARGET_DP = 48
    const val DEFAULT_FULL_HEIGHT_DP = 38
    private const val MAX_FULL_VISUAL_HEIGHT_DP = 40
    const val ROW_CAPSULE_VISUAL_HEIGHT_DP = 32
    const val INLINE_VISUAL_HEIGHT_DP = 28
    const val DISABLED_ALPHA = 0.45f

    @DrawableRes
    private fun backgroundRes(tone: Tone): Int = when (tone) {
        Tone.PRIMARY -> R.drawable.vb_bg_pill_teal_solid
        Tone.SELECTED -> R.drawable.vb_bg_pill_selected
        Tone.TONAL -> R.drawable.vb_bg_pill_teal_tint
        Tone.SECONDARY -> R.drawable.vb_bg_pill_secondary
        Tone.DANGER_SOLID -> R.drawable.vb_bg_pill_coral_solid
        Tone.DANGER_TONAL -> R.drawable.vb_bg_pill_coral_tint
    }

    @DrawableRes
    private fun fullBackgroundRes(tone: Tone): Int =
        if (tone == Tone.SECONDARY) R.drawable.vb_bg_pill_secondary_outlined else backgroundRes(tone)

    @ColorRes
    private fun inkRes(tone: Tone): Int = when (tone) {
        Tone.PRIMARY -> R.color.vb_button_primary_ink
        Tone.SELECTED -> R.color.vb_button_primary_ink
        Tone.TONAL -> R.color.vb_button_tonal_ink
        Tone.SECONDARY -> R.color.vb_ink2
        Tone.DANGER_SOLID -> R.color.vb_on_danger
        Tone.DANGER_TONAL -> R.color.vb_coral
    }

    /**
     * Tier 1: Full / Modal / CTA button.
     * 38dp default visual height inside a 48dp touch target, full-pill corners, 14sp bold.
     * Custom visual heights are capped at 40dp.
     */
    @JvmStatic
    @JvmOverloads
    fun full(
        context: Context,
        text: CharSequence,
        tone: Tone = Tone.PRIMARY,
        heightDp: Int = DEFAULT_FULL_HEIGHT_DP,
        horizontalPaddingDp: Int = 18,
        onClick: (() -> Unit)? = null,
    ): AppCompatButton {
        val touchHeight = VitaBridgeUiMode.dp(context, TOUCH_TARGET_DP)
        val visualHeight = VitaBridgeUiMode.dp(context, heightDp.coerceIn(DEFAULT_FULL_HEIGHT_DP, MAX_FULL_VISUAL_HEIGHT_DP))
        val topInset = (touchHeight - visualHeight) / 2
        val bottomInset = touchHeight - visualHeight - topInset
        val padH = VitaBridgeUiMode.dp(context, horizontalPaddingDp)
        return AppCompatButton(context, null, 0).apply {
            this.text = text
            isAllCaps = false
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            supportBackgroundTintList = null
            stateListAnimator = null
            elevation = 0f
            minWidth = touchHeight
            minimumWidth = touchHeight
            minHeight = touchHeight
            minimumHeight = touchHeight
            setTextColor(ContextCompat.getColor(context, inkRes(tone)))
            setBackgroundResource(fullBackgroundRes(tone))
            elevation = 0f
            background = InsetDrawable(background, 0, topInset, 0, bottomInset)
            setPadding(padH, topInset, padH, bottomInset)
            VitaBridgeUiMode.applyRippleForeground(this, PILL_CORNER_DP)
            foreground = InsetDrawable(foreground, 0, topInset, 0, bottomInset)
            if (onClick != null) setOnClickListener { onClick() }
        }
    }

    /**
     * Tier 2: Row / Card inline action capsule.
     * 32dp visual pill inside a transparent 48dp touch wrapper. Click, focus and accessibility
     * live on the wrapper so the whole touch target is actionable; the inner pill is decorative.
     */
    @JvmStatic
    @JvmOverloads
    fun rowCapsule(
        context: Context,
        text: CharSequence,
        tone: Tone = Tone.TONAL,
        horizontalPaddingDp: Int = 14,
        onClick: (() -> Unit)? = null,
        @DrawableRes leadingIconRes: Int? = null,
        enabled: Boolean = true,
    ): FrameLayout = capsule(
        context = context,
        text = text,
        tone = tone,
        visualHeightDp = ROW_CAPSULE_VISUAL_HEIGHT_DP,
        textSizePx = context.resources.getDimension(R.dimen.vb_button_capsule_text),
        horizontalPaddingDp = horizontalPaddingDp,
        onClick = onClick,
        leadingIconRes = leadingIconRes,
        enabled = enabled,
    )

    /**
     * Update an existing [rowCapsule] (dynamic states such as Connect/Disconnect or Grant/Granted).
     */
    @JvmStatic
    @JvmOverloads
    fun updateRowCapsule(
        wrapper: View,
        text: CharSequence,
        tone: Tone,
        enabled: Boolean = true,
        onClick: (() -> Unit)? = null,
    ) {
        val pill = pillOf(wrapper)
        pill.text = text
        val visualParent = pill.parent
        val ink = ContextCompat.getColor(wrapper.context, inkRes(tone))
        if (visualParent is LinearLayout) {
            applySurface(visualParent, tone)
            pill.setTextColor(ink)
            pill.setBackgroundColor(Color.TRANSPARENT)
        } else {
            applyTone(pill, tone)
        }
        wrapper.findViewById<ImageView?>(R.id.vb_button_icon)?.setColorFilter(ink)
        wrapper.contentDescription = text
        wrapper.isEnabled = enabled
        wrapper.alpha = if (enabled) 1f else DISABLED_ALPHA
        wrapper.isFocusable = enabled
        if (onClick != null) wrapper.setOnClickListener { if (wrapper.isEnabled) onClick() }
        wrapper.isClickable = enabled
    }

    /**
     * Tier 3: compact inline micro-pill (Calendar "回到今天", small secondary triggers).
     * 28dp visual pill inside a 48dp touch wrapper, 12sp Bold.
     */
    @JvmStatic
    @JvmOverloads
    fun inline(
        context: Context,
        text: CharSequence,
        tone: Tone = Tone.TONAL,
        horizontalPaddingDp: Int = 12,
        enabled: Boolean = true,
        onClick: (() -> Unit)? = null,
    ): FrameLayout = capsule(
        context = context,
        text = text,
        tone = tone,
        visualHeightDp = INLINE_VISUAL_HEIGHT_DP,
        textSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, context.resources.displayMetrics),
        horizontalPaddingDp = horizontalPaddingDp,
        onClick = onClick,
        enabled = enabled,
    )

    /** Shared styling helper: applies the [tone] fill, ink colour and pill shape. */
    @JvmStatic
    fun applyTone(view: TextView, tone: Tone) {
        val ctx = view.context
        view.setTextColor(ContextCompat.getColor(ctx, inkRes(tone)))
        applySurface(view, tone)
    }

    internal fun applySurface(view: View, tone: Tone) {
        view.setBackgroundResource(backgroundRes(tone))
        view.elevation = if (tone == Tone.SECONDARY) view.resources.getDimension(R.dimen.vb_button_secondary_elevation) else 0f
    }

    /** Resolves the inner visual pill of a [rowCapsule] / [inline] wrapper. */
    @JvmStatic
    fun pillOf(wrapper: View): TextView = requireNotNull(wrapper.findViewById(R.id.vb_button_pill)) {
        "View is not a VitaBridgeButtons capsule"
    }

    private fun capsule(
        context: Context,
        text: CharSequence,
        tone: Tone,
        visualHeightDp: Int,
        textSizePx: Float,
        horizontalPaddingDp: Int,
        onClick: (() -> Unit)?,
        @DrawableRes leadingIconRes: Int? = null,
        enabled: Boolean = true,
    ): FrameLayout {
        val visualHeight = VitaBridgeUiMode.dp(context, visualHeightDp)
        val padH = VitaBridgeUiMode.dp(context, horizontalPaddingDp)
        val padV = VitaBridgeUiMode.dp(context, 2)
        val ink = ContextCompat.getColor(context, inkRes(tone))
        val pill = TextView(context).apply {
            id = R.id.vb_button_pill
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
            minWidth = 0
            minimumWidth = 0
            minHeight = visualHeight
            minimumHeight = visualHeight
            setPadding(padH, padV, padH, padV)
            setTextColor(ink)
            if (leadingIconRes == null) applySurface(this, tone)
        }
        val visual: View = if (leadingIconRes == null) {
            pill
        } else {
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = visualHeight
                setPadding(padH, padV, padH, padV)
                applySurface(this, tone)
                addView(ImageView(context).apply {
                    id = R.id.vb_button_icon
                    layoutParams = LinearLayout.LayoutParams(
                        VitaBridgeUiMode.dp(context, 13), VitaBridgeUiMode.dp(context, 13),
                    )
                    setImageResource(leadingIconRes)
                    setColorFilter(ink)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                addView(pill.apply {
                    setBackgroundColor(Color.TRANSPARENT)
                    setPadding(VitaBridgeUiMode.dp(context, 4), 0, 0, 0)
                    minHeight = 0
                    minimumHeight = 0
                })
            }
        }
        return object : FrameLayout(context) {
            override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
        }.apply {
            minimumHeight = VitaBridgeUiMode.dp(context, TOUCH_TARGET_DP)
            minimumWidth = VitaBridgeUiMode.dp(context, TOUCH_TARGET_DP)
            clipChildren = false
            contentDescription = text
            addView(
                visual,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
            )
            visual.isDuplicateParentStateEnabled = true
            visual.foreground = quietFeedback(context, PILL_CORNER_DP)
            if (onClick != null) setOnClickListener { if (isEnabled) onClick() }
            isEnabled = enabled
            isFocusable = enabled
            isClickable = enabled && onClick != null
        }
    }

    internal fun quietFeedback(context: Context, radiusDp: Int): StateListDrawable {
        val ink = ContextCompat.getColor(context, R.color.vb_ink)
        val radius = VitaBridgeUiMode.dp(context, radiusDp).toFloat()
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_enabled, android.R.attr.state_focused),
                GradientDrawable().apply {
                    cornerRadius = radius
                    setColor(Color.TRANSPARENT)
                    setStroke(VitaBridgeUiMode.dp(context, 1), ink)
                })
            addState(intArrayOf(android.R.attr.state_enabled, android.R.attr.state_pressed),
                GradientDrawable().apply {
                    cornerRadius = radius
                    setColor(Color.argb(20, Color.red(ink), Color.green(ink), Color.blue(ink)))
                })
            addState(intArrayOf(), GradientDrawable().apply { setColor(Color.TRANSPARENT) })
        }
    }
}
