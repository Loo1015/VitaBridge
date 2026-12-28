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
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity

/**
 * Direction A single source of truth for every VitaBridge page skeleton and header bar.
 *
 * One skeleton for every 2nd-level screen:
 *
 *   CoordinatorLayout (canvas, strict viewport clipping)
 *   ├─ AppBarLayout (scroll-linked collapsing header, elevation 0, no state animator)
 *   │   └─ header: [48dp back wrapper → 40dp circle] + 20sp bold title
 *   │       (+ optional 12.5sp subtitle, + optional trailing view)
 *   └─ NestedScrollView (fillViewport, strict clipping)
 *       └─ content LinearLayout (20/4/20/36, NON-clipping so card shadows render)
 *
 * The 40dp visual back circle always sits inside a transparent 48dp x 48dp touch wrapper, so the
 * tap target is generous without enlarging the visual. Every bit of chrome outside the content
 * canvas comes from here; screens only supply their content.
 */
object VitaBridgePageScaffold {
    const val TITLE_TEXT_SIZE_SP = 20f
    const val SUBTITLE_TEXT_SIZE_SP = 12.5f
    const val BACK_VISUAL_DP = 40
    const val BACK_TOUCH_TARGET_DP = 48
    const val BACK_ICON_DP = 18
    internal const val STATUS_BAR_MASK_TAG = "vb_scaffold_status_bar_mask"

    data class Scaffold(
        val root: CoordinatorLayout,
        val appBar: AppBarLayout,
        val header: LinearLayout,
        val titleView: TextView,
        val subtitleView: TextView,
        val scrollView: NestedScrollView,
        val content: LinearLayout,
    ) {
        /** Dynamic subtitle update; blank/null collapses the subtitle without leaving a gap. */
        fun setSubtitle(text: CharSequence?) {
            subtitleView.text = text
            subtitleView.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
        }
    }

    data class HeaderHandle(
        val header: LinearLayout,
        val titleView: TextView,
        val subtitleView: TextView,
    )

    /**
     * Mounts the full skeleton into [activity] and returns the [Scaffold] handles.
     * Hides the support ActionBar so the collapsing header is the only chrome.
     */
    @JvmStatic
    @JvmOverloads
    fun attach(
        activity: AppCompatActivity,
        title: CharSequence,
        subtitle: CharSequence? = null,
        trailing: View? = null,
        avoidKeyboard: Boolean = false,
        collapsing: Boolean = true,
        onBack: () -> Unit = { activity.finish() },
        content: LinearLayout = newContent(activity),
    ): Scaffold {
        val scaffold = assemble(
            context = activity,
            handle = buildHeader(activity, title, subtitle, trailing, onBack),
            avoidKeyboard = avoidKeyboard,
            collapsing = collapsing,
            content = content,
            applyInsetsOnSelf = false,
        )
        activity.supportActionBar?.hide()
        // Mount CoordinatorLayout directly as content child 0 (several callers/tests expect it).
        // Route system-bar / cutout / IME insets to the outer android.R.id.content FrameLayout so
        // CoordinatorLayout keeps 0 padding (AppBarLayout$BaseBehavior.canScrollChildren() never
        // locks) AND the collapsing AppBarLayout is clipped strictly below the status bar.
        activity.setContentView(scaffold.root)
        if (activity is AbstractGBActivity) {
            activity.setTopShade(null)
        }
        activity.findViewById<View>(android.R.id.content)?.let { contentFrame ->
            contentFrame.setBackgroundColor(VitaBridgeUiMode.canvasColor(activity))
            val bars = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            val insetTypes = if (avoidKeyboard) bars or WindowInsetsCompat.Type.ime() else bars
            ViewCompat.setOnApplyWindowInsetsListener(contentFrame) { v, insets ->
                val safeArea = insets.getInsets(insetTypes)
                v.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
                insets
            }
            ViewCompat.requestApplyInsets(contentFrame)
        }
        return scaffold
    }

    /**
     * Builds the skeleton around a caller-provided content column. The column is reused as the
     * scrollable canvas so screens that re-render can simply `removeAllViews()` on it.
     */
    @JvmStatic
    @JvmOverloads
    fun buildRoot(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence? = null,
        trailing: View? = null,
        avoidKeyboard: Boolean = false,
        collapsing: Boolean = true,
        onBack: () -> Unit = {},
        content: LinearLayout = newContent(context),
    ): Scaffold = assemble(context, buildHeader(context, title, subtitle, trailing, onBack), avoidKeyboard, collapsing, content)

    /**
     * Builds the skeleton around a header produced by [buildHeader]. Used by per-view hosts
     * (e.g. a tab fragment) that need a different [onBack] chrome while sharing the same chrome.
     */
    @JvmStatic
    fun buildRoot(
        context: Context,
        headerHandle: HeaderHandle,
        avoidKeyboard: Boolean = false,
        collapsing: Boolean = true,
        content: LinearLayout = newContent(context),
    ): Scaffold = assemble(context, headerHandle, avoidKeyboard, collapsing, content)

    /**
     * Reusable header bar: 48dp back touch wrapper around a 40dp visual circle, 20sp bold title,
     * optional 12.5sp subtitle and optional trailing view. Used by the scaffold itself and by
     * view-based hosts (navigation tabs) that supply their own scroll skeleton.
     */
    @JvmStatic
    @JvmOverloads
    fun buildHeader(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence? = null,
        trailing: View? = null,
        onBack: () -> Unit,
    ): HeaderHandle {
        val back = buildBackButton(context, onBack)
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            addView(titleView(context, title))
            addView(subtitleView(context, subtitle))
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            // start = 16dp optically aligns the 40dp visual circle to 20dp because it sits
            // centred inside the 48dp touch wrapper (48/2 - 40/2 = 4dp).
            setPadding(dp(context, 16), dp(context, 6), dp(context, 20), dp(context, 6))
            addView(back)
            addView(titleCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                // 4dp inside 48dp touch wrapper + 8dp margin = 12dp visual gap from the 40dp back circle.
                marginStart = dp(context, 8)
            })
        }
        if (trailing != null) {
            header.addView(trailing, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = dp(context, 8)
            })
        }
        return HeaderHandle(header, titleCol.getChildAt(0) as TextView, titleCol.getChildAt(1) as TextView)
    }

    /** 48dp transparent touch wrapper (Button semantics) holding the 40dp visual back circle. */
    @JvmStatic
    @JvmOverloads
    fun buildBackButton(context: Context, onBack: () -> Unit = {}): FrameLayout {
        val visual = FrameLayout(context).apply {
            setBackgroundResource(R.drawable.vb_bg_round_btn)
            elevation = dp(context, 2).toFloat()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(dp(context, BACK_ICON_DP), dp(context, BACK_ICON_DP), Gravity.CENTER)
                setImageResource(R.drawable.ic_vb_back)
                setColorFilter(ContextCompat.getColor(context, R.color.vb_ink))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
        return object : FrameLayout(context) {
            override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
        }.apply {
            val touchPx = dp(context, BACK_TOUCH_TARGET_DP)
            layoutParams = LinearLayout.LayoutParams(touchPx, touchPx)
            minimumWidth = touchPx
            minimumHeight = touchPx
            isFocusable = true
            isClickable = true
            isEnabled = true
            contentDescription = context.getString(R.string.vb_settings_back)
            VitaBridgeUiMode.applyRippleForeground(this, BACK_VISUAL_DP / 2)
            addView(
                visual,
                FrameLayout.LayoutParams(dp(context, BACK_VISUAL_DP), dp(context, BACK_VISUAL_DP), Gravity.CENTER),
            )
            setOnClickListener { onBack() }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun buildIconButton(
        context: Context,
        @androidx.annotation.DrawableRes iconRes: Int,
        contentDescription: CharSequence,
        visualSizeDp: Int = BACK_VISUAL_DP,
        touchSizeDp: Int = BACK_TOUCH_TARGET_DP,
        iconSizeDp: Int = BACK_ICON_DP,
        onClick: () -> Unit = {},
    ): FrameLayout = object : FrameLayout(context) {
        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
    }.apply {
        val touchPx = dp(context, touchSizeDp)
        val visualPx = dp(context, visualSizeDp)
        val iconPx = dp(context, iconSizeDp)
        layoutParams = LinearLayout.LayoutParams(touchPx, touchPx)
        minimumWidth = touchPx
        minimumHeight = touchPx
        isFocusable = true
        this.contentDescription = contentDescription
        VitaBridgeUiMode.applyRippleForeground(this, visualSizeDp / 2)
        val visual = FrameLayout(context).apply {
            setBackgroundResource(R.drawable.vb_bg_round_btn)
            elevation = dp(context, 2).toFloat()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(ImageView(context).apply {
                setImageResource(iconRes)
                setColorFilter(ContextCompat.getColor(context, R.color.vb_ink))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER))
        }
        addView(visual, FrameLayout.LayoutParams(visualPx, visualPx, Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    /**
     * A fresh canvas content column (clipChildren=false so 2dp card shadows render).
     * Defaults to the standard 20/4/20/36 page padding; pass explicit paddings for denser pages.
     */
    @JvmStatic
    @JvmOverloads
    fun newContent(
        context: Context,
        paddingStartDp: Int = 20,
        paddingTopDp: Int = 4,
        paddingEndDp: Int = 20,
        paddingBottomDp: Int = 36,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            dp(context, paddingStartDp),
            dp(context, paddingTopDp),
            dp(context, paddingEndDp),
            dp(context, paddingBottomDp),
        )
        clipChildren = false
        clipToPadding = false
    }

    // ---------------------------------------------------------------------------------------
    // Internals
    // ---------------------------------------------------------------------------------------

    internal fun buildRootInternal(
        context: Context,
        headerHandle: HeaderHandle,
        avoidKeyboard: Boolean = false,
        collapsing: Boolean = true,
        content: LinearLayout = newContent(context),
        applyInsetsOnSelf: Boolean = true,
    ): Scaffold = assemble(context, headerHandle, avoidKeyboard, collapsing, content, applyInsetsOnSelf)

    private fun assemble(
        context: Context,
        handle: HeaderHandle,
        avoidKeyboard: Boolean,
        collapsing: Boolean,
        content: LinearLayout,
        applyInsetsOnSelf: Boolean = true,
    ): Scaffold {
        content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                // Collapse a blank subtitle before the first frame so no gap flashes.
                if (v.isLaidOut) settleHeader(handle) else v.post { settleHeader(handle) }
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        })

        val appBar = AppBarLayout(context).apply {
            layoutParams = CoordinatorLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            setBackgroundColor(VitaBridgeUiMode.canvasColor(context))
            elevation = 0f
            stateListAnimator = null
            outlineProvider = null
            isLiftOnScroll = false
            addView(handle.header, AppBarLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                scrollFlags = if (collapsing) {
                    AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                        AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS or
                        AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
                } else {
                    0
                }
            })
        }

        val scroll = NestedScrollView(context).apply {
            layoutParams = CoordinatorLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
                behavior = AppBarLayout.ScrollingViewBehavior()
            }
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            // Strict viewport clipping: scrolled rows must never bleed over the header.
            clipChildren = true
            clipToPadding = true
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        val coordinator = CoordinatorLayout(context).apply {
            setBackgroundColor(VitaBridgeUiMode.canvasColor(context))
            clipChildren = true
            clipToPadding = true
            addView(appBar)
            addView(scroll)
        }

        val baseAppBarLeft = appBar.paddingLeft
        val baseAppBarTop = appBar.paddingTop
        val baseAppBarRight = appBar.paddingRight
        val baseAppBarBottom = appBar.paddingBottom
        val baseContentLeft = content.paddingLeft
        val baseContentTop = content.paddingTop
        val baseContentRight = content.paddingRight
        val baseContentBottom = content.paddingBottom
        if (applyInsetsOnSelf) {
            val statusBarMask = View(context).apply {
                tag = STATUS_BAR_MASK_TAG
                setBackgroundColor(VitaBridgeUiMode.canvasColor(context))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            coordinator.addView(
                statusBarMask,
                CoordinatorLayout.LayoutParams(MATCH_PARENT, 0).apply {
                    gravity = Gravity.TOP
                },
            )
            val bars = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            val insetTypes = if (avoidKeyboard) bars or WindowInsetsCompat.Type.ime() else bars
            ViewCompat.setOnApplyWindowInsetsListener(coordinator) { _, insets ->
                val safeArea = insets.getInsets(insetTypes)
                // Keep CoordinatorLayout padding at 0 so AppBarLayout$BaseBehavior.canScrollChildren()
                // never locks the header expanded on devices with tall system bars or open IME.
                val maskLp = statusBarMask.layoutParams
                if (maskLp.height != safeArea.top) {
                    maskLp.height = safeArea.top
                    statusBarMask.layoutParams = maskLp
                }
                appBar.setPadding(
                    baseAppBarLeft + safeArea.left,
                    baseAppBarTop + safeArea.top,
                    baseAppBarRight + safeArea.right,
                    baseAppBarBottom,
                )
                content.setPadding(
                    baseContentLeft + safeArea.left,
                    baseContentTop,
                    baseContentRight + safeArea.right,
                    baseContentBottom + safeArea.bottom,
                )
                insets
            }
        }

        return Scaffold(
            root = coordinator,
            appBar = appBar,
            header = handle.header,
            titleView = handle.titleView,
            subtitleView = handle.subtitleView,
            scrollView = scroll,
            content = content,
        )
    }

    private fun settleHeader(handle: HeaderHandle) {
        if (handle.subtitleView.text.isNullOrBlank()) handle.subtitleView.visibility = View.GONE
    }

    private fun titleView(context: Context, title: CharSequence): TextView = TextView(context).apply {
        text = title
        textSize = TITLE_TEXT_SIZE_SP
        setTypeface(null, Typeface.BOLD)
        setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        ViewCompat.setAccessibilityHeading(this, true)
    }

    private fun subtitleView(context: Context, subtitle: CharSequence?): TextView = TextView(context).apply {
        textSize = SUBTITLE_TEXT_SIZE_SP
        setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
        setPadding(0, dp(context, 2), 0, 0)
        if (subtitle.isNullOrBlank()) {
            visibility = View.GONE
        } else {
            text = subtitle
        }
    }

    private fun dp(context: Context, value: Int): Int = VitaBridgeUiMode.dp(context, value)
}
