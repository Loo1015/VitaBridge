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
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * Direction A single source of truth for bottom sheet chrome.
 *
 * Every VitaBridge sheet shares one shell: the rounded `vb_bg_bottom_sheet` paper, a strict
 * `STATE_EXPANDED` non-collapsing behavior ([VitaBridgeUiMode.applyVitaBridgeBottomSheet]), one
 * 38x4dp drag handle, one 20SP bold heading with an optional 12.5SP caption and optional trailing
 * action, and one body column that callers fill.
 *
 * Two modes cover both shapes:
 * - [create] with `scrollable = false` (default): the body is a plain column. Sheets that own a
 *   capped inner list ([VitaBridgeDeliveryLogSheet]) or a compact grid ([VitaBridgeCalendarSheet],
 *   [VitaBridgeAccentColorSheet]) compose without double-nested scroll views.
 * - [create] with `scrollable = true`: the body sits inside a strictly clipped [NestedScrollView],
 *   so tall sheets scroll while the handle and heading stay pinned.
 *
 * The shell clips the scrolling viewport to its own bounds. The body keeps its gutters
 * unclipped so nested `MaterialCardView` shadows render inside the viewport.
 */
object VitaBridgeBottomSheet {
    const val HANDLE_WIDTH_DP = 38
    const val HANDLE_HEIGHT_DP = 4
    const val HANDLE_BOTTOM_MARGIN_DP = 14
    const val ROOT_TOP_PADDING_DP = 12
    const val ROOT_BOTTOM_PADDING_DP = 24
    const val DEFAULT_HORIZONTAL_PADDING_DP = 20
    const val TITLE_SP = 20f
    const val SUBTITLE_SP = 12.5f
    const val HEADER_BOTTOM_MARGIN_DP = 14
    const val SUBTITLE_PADDING_TOP_DP = 4
    const val SCROLL_MAX_HEIGHT_FRACTION = 0.86f

    data class SheetHandle(
        val dialog: BottomSheetDialog,
        /** The sheet shell column (handle + header + body); always a [LinearLayout] in practice. */
        val root: LinearLayout,
        val body: LinearLayout,
        /** The clipped scroll viewport in `scrollable = true` mode; null otherwise. */
        val scroller: NestedScrollView?,
        val header: LinearLayout?,
        val titleView: TextView?,
        val subtitleView: TextView?,
    ) {
        fun show(): BottomSheetDialog = dialog.also { it.show() }
    }

    /**
     * Builds (but does not show) a VitaBridge sheet shell.
     *
     * @param title optional 20SP bold heading.
     * @param subtitle optional caption under the heading.
     * @param headerTrailing optional end-aligned action in the heading row (e.g. Calendar "回到今天").
     * @param horizontalPaddingDp inner gutter for the heading and body.
     * @param scrollable wrap the body in a clipped [NestedScrollView] (tall sheets).
     */
    @JvmStatic
    @JvmOverloads
    fun create(
        context: Context,
        title: CharSequence? = null,
        subtitle: CharSequence? = null,
        headerTrailing: View? = null,
        horizontalPaddingDp: Int = DEFAULT_HORIZONTAL_PADDING_DP,
        scrollable: Boolean = false,
        onCancelIntercept: (() -> Boolean)? = null,
    ): SheetHandle {
        val theme = R.style.ThemeOverlay_VitaBridge_BottomSheetDialog
        val dialog = if (onCancelIntercept == null) {
            BottomSheetDialog(context, theme)
        } else {
            object : BottomSheetDialog(context, theme) {
                override fun cancel() {
                    if (onCancelIntercept.invoke()) {
                        if (behavior.state == BottomSheetBehavior.STATE_HIDDEN) {
                            behavior.state = BottomSheetBehavior.STATE_EXPANDED
                        }
                        return
                    }
                    super.cancel()
                }
            }
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // The parent bounds the scroller itself. Clipping only the scroller's children
            // still lets the tall body paint over the pinned header when the IME opens.
            clipChildren = scrollable
            clipToPadding = false
            setPadding(0, dp(context, ROOT_TOP_PADDING_DP), 0, dp(context, ROOT_BOTTOM_PADDING_DP))
        }
        val baseBottomPx = dp(context, ROOT_BOTTOM_PADDING_DP)
        root.setTag(R.id.vb_sheet_insets_managed, true)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, baseBottomPx + maxOf(navBottom, imeBottom))
            insets
        }

        root.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, HANDLE_WIDTH_DP), dp(context, HANDLE_HEIGHT_DP)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(context, HANDLE_BOTTOM_MARGIN_DP)
                }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
        )

        val header = buildHeader(context, title, subtitle, headerTrailing, horizontalPaddingDp)
        header?.let { root.addView(it) }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // Non-scrolling column: shadows of nested cards must be able to render.
            clipChildren = false
            clipToPadding = false
            setPadding(dp(context, horizontalPaddingDp), 0, dp(context, horizontalPaddingDp), if (scrollable) dp(context, 12) else 0)
        }

        var scroller: NestedScrollView? = null
        if (scrollable) {
            val viewport = NestedScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                // Red line: a scroll viewport always clips its children.
                clipChildren = true
                clipToPadding = true
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                addView(body, MATCH_PARENT, WRAP_CONTENT)
            }
            root.addView(viewport, MATCH_PARENT, WRAP_CONTENT)
            scroller = viewport
            // Focus may arrive before the keyboard. Reveal the whole field once the
            // viewport has its new bounds, including when the IME changes height.
            viewport.addOnLayoutChangeListener { view, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top < oldBottom - oldTop) {
                    val editor = view.findFocus() as? EditText ?: return@addOnLayoutChangeListener
                    val rect = Rect()
                    editor.getDrawingRect(rect)
                    editor.requestRectangleOnScreen(rect, true)
                }
            }
            // The shared shell hands the sheet a plain LinearLayout, so the NestedScrollView height
            // cap that applyVitaBridgeBottomSheet normally derives cannot trigger; apply it here.
            dialog.behavior.maxHeight = scrollMaxHeight(dialog)
        } else {
            root.addView(body, MATCH_PARENT, WRAP_CONTENT)
        }

        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, root)
        return SheetHandle(dialog, root, body, scroller, header, headerTitle(header), headerSubtitle(header))
    }

    private fun buildHeader(
        context: Context,
        title: CharSequence?,
        subtitle: CharSequence?,
        trailing: View?,
        horizontalPaddingDp: Int,
    ): LinearLayout? {
        if (title == null && subtitle == null && trailing == null) return null
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(context, horizontalPaddingDp), 0, dp(context, horizontalPaddingDp), 0)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(context, HEADER_BOTTOM_MARGIN_DP)
            }
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        if (title != null) {
            titleRow.addView(
                TextView(context).apply {
                    text = title
                    textSize = TITLE_SP
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                    ViewCompat.setAccessibilityHeading(this, true)
                },
            )
        } else {
            // Keeps an end-aligned action pinned to the far end even without a heading.
            titleRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        }
        trailing?.let {
            titleRow.addView(
                it,
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    marginStart = dp(context, 8)
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
        }
        header.addView(titleRow)
        if (subtitle != null) {
            header.addView(
                TextView(context).apply {
                    text = subtitle
                    textSize = SUBTITLE_SP
                    setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                    setPadding(0, dp(context, SUBTITLE_PADDING_TOP_DP), 0, 0)
                },
            )
        }
        return header
    }

    private fun headerTitle(header: LinearLayout?): TextView? =
        (header?.getChildAt(0) as? LinearLayout)?.getChildAt(0) as? TextView

    private fun headerSubtitle(header: LinearLayout?): TextView? =
        header?.getChildAt(1) as? TextView

    private fun scrollMaxHeight(dialog: BottomSheetDialog): Int {
        val context = dialog.context
        val windowHeight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            dialog.window?.windowManager?.currentWindowMetrics?.bounds?.height()
        } else {
            null
        } ?: dp(context, context.resources.configuration.screenHeightDp)
        return (windowHeight * SCROLL_MAX_HEIGHT_FRACTION).toInt()
    }

    private fun dp(context: Context, value: Int): Int = VitaBridgeUiMode.dp(context, value)
}
