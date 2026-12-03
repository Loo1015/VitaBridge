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
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.SwitchCompat
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.doOnLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint

internal fun Context.newVitaBridgeSlimSwitch(): SwitchCompat =
    SwitchCompat(ContextThemeWrapper(this, R.style.ThemeOverlay_VitaBridge_SlimSwitch))

/**
 * Standard VitaBridge settings page grammar (per docs/_proto_a/settings.html):
 * Single hierarchy: Paper Canvas -> Section Label (13sp bold ink2) -> 20dp White Card -> 5 Standard Rows:
 *   1. toggle()       - switch row (supports 42% alpha disabled state without changing text color)
 *   2. row()          - navigation row (optional icon badge + summary + right chevron)
 *   3. choiceRow()    - single-choice row (right-aligned current value directly before chevron)
 *   4. segmentedRow() - inline or stacked 2-4 option segmented pill track
 *   5. actionRow()    - in-place action row (verb pill at trailing end, no chevron; danger icon tint only)
 */
internal class VitaBridgeSettingsPage(private val activity: Context, val content: LinearLayout) {
    private val theme = ThemeEntryPoint.themeRepository(activity).themeSettings.value
    val isDark = theme.isDark(activity.resources.configuration)

    data class IconBadge(
        @DrawableRes val iconRes: Int,
        @ColorRes val iconColorRes: Int = R.color.vb_ink2,
        @ColorRes val bgColorRes: Int = R.color.vb_sunk,
    )

    constructor(activity: AppCompatActivity, title: String, avoidKeyboard: Boolean = false) : this(
        activity, LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    ) {
        activity.supportActionBar?.hide()
        val header = LinearLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            layoutParams = AppBarLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                scrollFlags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                    AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS or
                    AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
            }
            addView(FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setBackgroundResource(R.drawable.vb_bg_round_btn)
                elevation = dp(2).toFloat()
                contentDescription = activity.getString(R.string.vb_settings_back)
                setOnClickListener { activity.finish() }
                isFocusable = true
                isClickable = true
                VitaBridgeUiMode.applyRippleForeground(this, 20)
                addView(ImageView(activity).apply {
                    setImageResource(R.drawable.ic_vb_back)
                    setColorFilter(color(R.color.vb_ink))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                })
            })
            addView(label(title, 20f, R.color.vb_ink, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                }
                ViewCompat.setAccessibilityHeading(this, true)
            })
        }

        val appBar = AppBarLayout(activity).apply {
            layoutParams = CoordinatorLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            setBackgroundColor(VitaBridgeUiMode.canvasColor(activity))
            elevation = 0f
            stateListAnimator = null
            outlineProvider = null
            isLiftOnScroll = false
            addView(header)
        }

        content.setPadding(dp(20), dp(4), dp(20), dp(36))
        content.clipChildren = false
        content.clipToPadding = false

        val scroll = NestedScrollView(activity).apply {
            layoutParams = CoordinatorLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
                behavior = AppBarLayout.ScrollingViewBehavior()
            }
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = true
            clipToPadding = true
            addView(content)
        }

        val coordinator = CoordinatorLayout(activity).apply {
            setBackgroundColor(VitaBridgeUiMode.canvasColor(activity))
            clipChildren = true
            clipToPadding = true
            addView(appBar)
            addView(scroll)
        }

        activity.setContentView(coordinator)
        val bars = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        val insetTypes = if (avoidKeyboard) bars or WindowInsetsCompat.Type.ime() else bars
        ViewCompat.setOnApplyWindowInsetsListener(coordinator) { view, insets ->
            val safeArea = insets.getInsets(insetTypes)
            view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }
    }

    fun dp(value: Int): Int = VitaBridgeUiMode.dp(activity, value)
    fun color(@ColorRes res: Int): Int = ContextCompat.getColor(activity, res)

    fun label(text: String, size: Float, @ColorRes colorRes: Int, bold: Boolean = false) = TextView(activity).apply {
        this.text = text
        textSize = size
        setTextColor(color(colorRes))
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    /** Creates a section label (13sp bold ink2) followed by a single 20dp rounded white card. */
    fun section(title: String? = null, topMarginDp: Int = 0): LinearLayout {
        if (title != null) {
            content.addView(label(title, 13f, R.color.vb_ink2, bold = true).apply {
                setPadding(dp(2), dp(14), 0, dp(8))
                ViewCompat.setAccessibilityHeading(this, true)
            })
        }
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(MaterialCardView(activity).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            strokeWidth = if (theme.areContrastingSurfacesEnabled(isDark)) dp(1) else 0
            setStrokeColor(color(R.color.vb_hair))
            setCardBackgroundColor(color(R.color.vb_sheet))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(topMarginDp)
                bottomMargin = dp(4)
            }
            addView(rows)
        })
        return rows
    }

    /** 1dp hairline divider with 16dp horizontal inset; never placed after the last row in a card. */
    fun divider(parent: LinearLayout) {
        parent.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
            }
            setBackgroundColor(color(R.color.vb_hair))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }

    fun iconTile(badge: IconBadge): FrameLayout = FrameLayout(activity).apply {
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) }
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(color(badge.bgColorRes))
        }
        addView(ImageView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER)
            setImageResource(badge.iconRes)
            setColorFilter(color(badge.iconColorRes))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }

    /** Standard Row 2 (Navigation / Custom Trailing Row). */
    fun row(
        parent: LinearLayout,
        title: String,
        subtitle: String? = null,
        trailing: View? = null,
        badge: IconBadge? = null,
        enabled: Boolean = true,
        showChevron: Boolean = true,
        onClick: (() -> Unit)? = null,
    ): TextView? {
        val subtitleView = subtitle?.let {
            label(it, 12f, R.color.vb_ink3).apply {
                setPadding(0, dp(3), 0, 0)
            }
        }
        val line = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(if (subtitleView == null) 48 else 56)
            setPadding(dp(16), dp(11), dp(14), dp(11))
            alpha = if (enabled) 1f else 0.42f
            isEnabled = enabled
            if (badge != null) addView(iconTile(badge))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) }
                addView(label(title, 15f, R.color.vb_ink, bold = true))
                subtitleView?.let { addView(it) }
            })
            if (trailing != null) addView(trailing)
            if (onClick != null) {
                if (enabled) {
                    setOnClickListener { onClick() }
                    isFocusable = true
                    foreground = ripple()
                }
            }
            if (onClick != null && showChevron) {
                addView(ImageView(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        if (trailing != null) marginStart = dp(8)
                    }
                    setImageResource(R.drawable.ic_vb_chev)
                    setColorFilter(color(R.color.vb_ink3))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
        }
        parent.addView(line)
        return subtitleView
    }

    /** Standard Row 1: The whole row acts as one accessible switch. */
    fun toggle(
        parent: LinearLayout,
        title: String,
        checked: Boolean,
        subtitle: String? = null,
        badge: IconBadge? = null,
        enabled: Boolean = true,
        onChange: (Boolean) -> Unit,
    ): SwitchCompat {
        val control = activity.newVitaBridgeSlimSwitch().apply {
            isChecked = checked
            isEnabled = enabled
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row(parent, title, subtitle, trailing = control, badge = badge, enabled = enabled, showChevron = false) {
            control.toggle()
        }
        val line = control.parent as LinearLayout
        line.contentDescription = listOfNotNull(title, subtitle).joinToString(", ")
        (0 until line.childCount).forEach {
            line.getChildAt(it).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        ViewCompat.setAccessibilityDelegate(line, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Switch::class.java.name
                info.isCheckable = true
                info.setChecked(
                    if (control.isChecked) AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                    else AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE
                )
            }
        })
        control.setOnCheckedChangeListener { _, value ->
            onChange(value)
            line.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        }
        return control
    }

    /**
     * Standard Row 3: Single-choice row.
     * Right-aligns the current [value] directly before the chevron instead of repeating it in subtitle.
     */
    fun choiceRow(
        parent: LinearLayout,
        title: String,
        value: String,
        subtitle: String? = null,
        badge: IconBadge? = null,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ): TextView {
        val valueView = label(value, 13.5f, R.color.vb_ink3, bold = true).apply {
            maxLines = 2
            maxWidth = dp(144)
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END
        }
        row(parent, title, subtitle, trailing = valueView, badge = badge, enabled = enabled, onClick = onClick)
        return valueView
    }

    /**
     * Standard Row 4: Segmented pill row for 2-4 mutually exclusive immediate-effect options.
     * Set [stacked] = true when labels are long or there are 4 options so nothing truncates.
     */
    fun segmentedRow(
        parent: LinearLayout,
        title: String,
        options: List<String>,
        selectedIndex: Int,
        subtitle: String? = null,
        stacked: Boolean = options.size >= 4,
        onSelect: (Int) -> Unit,
    ): View {
        val track = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                cornerRadius = dp(11).toFloat()
                setColor(color(R.color.vb_sunk))
            }
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val itemViews = mutableListOf<TextView>()
        fun styleItems(activeIdx: Int) {
            itemViews.forEachIndexed { idx, tv ->
                val selected = idx == activeIdx
                tv.isSelected = selected
                tv.setTextColor(color(if (selected) R.color.vb_ink else R.color.vb_ink3))
                tv.setTypeface(null, Typeface.BOLD)
                tv.elevation = if (selected) dp(1).toFloat() else 0f
                tv.background = if (selected) {
                    GradientDrawable().apply {
                        cornerRadius = dp(9).toFloat()
                        setColor(color(R.color.vb_sheet))
                    }
                } else {
                    null
                }
            }
        }
        options.forEachIndexed { idx, text ->
            val tv = TextView(activity).apply {
                this.text = text
                textSize = 12f
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(10), dp(7), dp(10), dp(7))
                minimumHeight = dp(36)
                foreground = ripple()
                isClickable = true
                isFocusable = true
                layoutParams = if (stacked) {
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                } else {
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
                }
                setOnClickListener {
                    styleItems(idx)
                    onSelect(idx)
                }
            }
            itemViews.add(tv)
            track.addView(tv)
        }
        styleItems(selectedIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0)))

        if (stacked) {
            val block = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(13), dp(16), dp(14))
                addView(label(title, 15f, R.color.vb_ink, bold = true))
                subtitle?.let {
                    addView(label(it, 12f, R.color.vb_ink3).apply { setPadding(0, dp(3), 0, 0) })
                }
                addView(track.apply {
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(10)
                    }
                })
            }
            parent.addView(block)
        } else {
            row(parent, title, subtitle, trailing = track)
        }
        return parent.getChildAt(parent.childCount - 1)
    }

    /**
     * Standard Row 5: In-place action row (verb pill at trailing end, NO chevron).
     * Destructive actions use [danger] = true (soft coral icon tile only, never a full red row).
     */
    fun actionRow(
        parent: LinearLayout,
        title: String,
        actionLabel: String,
        subtitle: String? = null,
        @DrawableRes iconRes: Int? = null,
        danger: Boolean = false,
        primary: Boolean = false,
        onClick: () -> Unit,
    ): TextView? {
        val badge = iconRes?.let {
            if (danger) IconBadge(it, R.color.vb_coral, R.color.vb_coral_tint)
            else IconBadge(it, R.color.vb_ink2, R.color.vb_sunk)
        }
        val btn = TextView(activity).apply {
            text = actionLabel
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(
                when {
                    primary -> Color.rgb(15, 34, 48)
                    danger -> color(R.color.vb_coral)
                    else -> color(R.color.vb_ink)
                }
            )
            setPadding(dp(14), dp(8), dp(14), dp(8))
            minimumHeight = dp(34)
            isClickable = true
            isFocusable = true
            val bg = ContextCompat.getDrawable(
                activity,
                if (primary) R.drawable.vb_bg_pill_teal_solid else R.drawable.vb_bg_pill_sunk
            )
            background = RippleDrawable(ColorStateList.valueOf(color(R.color.vb_hair)), bg, null)
            setOnClickListener { onClick() }
        }
        return row(parent, title, subtitle, trailing = btn, badge = badge)
    }

    fun pill(text: String, primary: Boolean, onClick: () -> Unit) = AppCompatButton(activity).apply {
        this.text = text
        isAllCaps = false
        textSize = 13f
        setTypeface(null, Typeface.BOLD)
        setTextColor(if (primary) Color.rgb(15, 34, 48) else color(R.color.vb_ink))
        setPadding(dp(14), 0, dp(14), 0)
        minimumHeight = dp(48)
        minWidth = 0
        minimumWidth = 0
        supportBackgroundTintList = null
        val fill = ContextCompat.getDrawable(
            activity,
            if (primary) R.drawable.vb_bg_pill_teal_solid else R.drawable.vb_bg_pill_sunk
        )
        background = RippleDrawable(ColorStateList.valueOf(color(R.color.vb_hair)), fill, null)
        setOnClickListener { onClick() }
    }

    fun dot(@ColorRes colorRes: Int) = View(activity).apply {
        layoutParams = LinearLayout.LayoutParams(dp(10), dp(10))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color(colorRes))
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun reveal(target: View) {
        target.doOnLayout {
            target.requestRectangleOnScreen(Rect(0, 0, target.width, target.height), true)
            val highlight = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setStroke(dp(2), color(R.color.vb_teal))
                setBounds(0, 0, target.width, target.height)
            }
            target.overlay.add(highlight)
            target.postDelayed({ target.overlay.remove(highlight) }, 1800)
        }
    }

    private fun ripple() = RippleDrawable(
        ColorStateList.valueOf(color(R.color.vb_hair)),
        null,
        GradientDrawable().apply { setColor(Color.WHITE) }
    )
}
