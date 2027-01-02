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

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.NestedScrollView
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.vitabridge.SinkErrorKind
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs

/**
 * Flavor switch & navigation shell helper for VitaBridge 4-Tab UI.
 * Keeps ControlCenterv2 changes minimal and cleanly isolated from upstream Gadgetbridge.
 */
object VitaBridgeUiMode {
    const val TAB_TODAY = 0
    const val TAB_WORKOUTS = 1
    const val TAB_DEVICES = 2
    const val TAB_SETTINGS = 3

    const val EXTRA_OPEN_SEARCH = "vitabridge_open_search"

    @JvmStatic
    fun isAmoledBlack(context: Context): Boolean = runCatching {
        val theme = ThemeEntryPoint.themeRepository(context).themeSettings.value
        theme.isDark(context.resources.configuration) && theme.amoledBlack
    }.getOrDefault(false)

    @JvmStatic
    fun isContrastingSurfaces(context: Context): Boolean = runCatching {
        val theme = ThemeEntryPoint.themeRepository(context).themeSettings.value
        val dark = theme.isDark(context.resources.configuration)
        theme.areContrastingSurfacesEnabled(dark)
    }.getOrDefault(false)

    @JvmStatic
    fun canvasColor(context: Context): Int {
        if (isAmoledBlack(context)) return Color.BLACK
        val configuration = context.resources.configuration
        val currentNightMode = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isDark = runCatching {
            ThemeEntryPoint.themeRepository(context).themeSettings.value
                .isDark(configuration)
        }.getOrElse { currentNightMode == Configuration.UI_MODE_NIGHT_YES }
        val nightMode = if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        // The app theme can override the system resource mode before the activity is recreated.
        val colorContext = if (currentNightMode == nightMode) {
            context
        } else {
            context.createConfigurationContext(Configuration().apply { uiMode = nightMode })
        }
        return ContextCompat.getColor(colorContext, R.color.vb_paper)
    }

    @JvmStatic
    fun applyPaperOrBlackBackground(view: View) {
        if (isAmoledBlack(view.context)) {
            view.setBackgroundColor(Color.BLACK)
        } else {
            view.setBackgroundResource(R.drawable.vb_bg_paper_canvas)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun quietPressDrawable(context: Context, cornerRadiusDp: Int = 0): StateListDrawable {
        val r = cornerRadiusDp.toFloat()
        return quietPressDrawable(context, r, r, r, r)
    }

    @JvmStatic
    fun quietPressDrawable(
        context: Context,
        topLeftDp: Float,
        topRightDp: Float,
        bottomRightDp: Float,
        bottomLeftDp: Float,
    ): StateListDrawable {
        val d = context.resources.displayMetrics.density
        val radii = floatArrayOf(
            topLeftDp * d, topLeftDp * d,
            topRightDp * d, topRightDp * d,
            bottomRightDp * d, bottomRightDp * d,
            bottomLeftDp * d, bottomLeftDp * d,
        )
        val ink = ContextCompat.getColor(context, R.color.vb_ink)
        val pressTint = ContextCompat.getColor(context, R.color.vb_press_tint)
        return StateListDrawable().apply {
            setEnterFadeDuration(50)
            setExitFadeDuration(120)
            addState(
                intArrayOf(android.R.attr.state_enabled, android.R.attr.state_focused),
                GradientDrawable().apply {
                    cornerRadii = radii
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(context, 1).coerceAtLeast(1), ColorUtils.setAlphaComponent(ink, 90))
                },
            )
            addState(
                intArrayOf(android.R.attr.state_enabled, android.R.attr.state_pressed),
                GradientDrawable().apply {
                    cornerRadii = radii
                    setColor(pressTint)
                },
            )
            addState(intArrayOf(), GradientDrawable().apply { setColor(Color.TRANSPARENT) })
        }
    }

    @JvmStatic
    @JvmOverloads
    fun applyRippleForeground(view: View, cornerRadiusDp: Int = 0) {
        view.foreground = quietPressDrawable(view.context, cornerRadiusDp)
    }

    @JvmStatic
    fun applyQuietPressForeground(
        view: View,
        topLeftDp: Float,
        topRightDp: Float,
        bottomRightDp: Float,
        bottomLeftDp: Float,
    ) {
        view.foreground = quietPressDrawable(view.context, topLeftDp, topRightDp, bottomRightDp, bottomLeftDp)
    }

    @JvmStatic
    fun formatIntervalMinutes(context: Context, minutes: Int): String = when {
        minutes >= 60 && minutes % 60 == 0 -> {
            val hours = minutes / 60
            context.resources.getQuantityString(R.plurals.vb_interval_hours, hours, hours)
        }
        else -> context.resources.getQuantityString(R.plurals.vb_interval_minutes, minutes, minutes)
    }

    @JvmStatic
    fun formatIntervalMinutes(minutes: Int): String {
        val ctx = runCatching { GBApplication.getContext() }.getOrNull()
        if (ctx != null) return formatIntervalMinutes(ctx, minutes)
        return when {
            minutes >= 60 && minutes % 60 == 0 -> {
                val hours = minutes / 60
                if (hours == 1) "1 hour" else "$hours hours"
            }
            else -> if (minutes == 1) "1 minute" else "$minutes minutes"
        }
    }

    @JvmStatic
    fun formatSinkErrorKind(context: Context, kind: SinkErrorKind?): String = when (kind) {
        SinkErrorKind.AUTH -> context.getString(R.string.vb_sink_error_auth)
        SinkErrorKind.CONFIG -> context.getString(R.string.vb_sink_error_config)
        SinkErrorKind.HC_PERMISSION -> context.getString(R.string.vb_sink_error_hc_permission)
        SinkErrorKind.SAF_URI -> context.getString(R.string.vb_sink_error_saf_uri)
        SinkErrorKind.NETWORK -> context.getString(R.string.vb_sink_error_network)
        SinkErrorKind.SERVER -> context.getString(R.string.vb_sink_error_server)
        SinkErrorKind.NONE, SinkErrorKind.UNKNOWN, null -> context.getString(R.string.vb_sink_error_generic)
    }

    @JvmStatic
    fun formatSinkErrorKind(kind: SinkErrorKind?): String {
        val ctx = runCatching { GBApplication.getContext() }.getOrNull()
        if (ctx != null) return formatSinkErrorKind(ctx, kind)
        return when (kind) {
            SinkErrorKind.AUTH -> "Authentication failed. Check your token or secret."
            SinkErrorKind.CONFIG -> "Invalid configuration. Check your URL or folder."
            SinkErrorKind.HC_PERMISSION -> "Health Connect read permission is missing"
            SinkErrorKind.SAF_URI -> "Export folder permission expired. Please select it again."
            SinkErrorKind.NETWORK -> "Network connection failed. Please try again later."
            SinkErrorKind.SERVER -> "Server returned an error. Will retry later."
            SinkErrorKind.NONE, SinkErrorKind.UNKNOWN, null -> "Sync encountered an issue. Tap to view."
        }
    }

    /**
     * Matches system bars and the DrawerLayout status bar background to the activity canvas,
     * including the AMOLED black theme.
     */
    @JvmStatic
    @Suppress("DEPRECATION")
    fun syncSystemBars(activity: Activity) {
        val paper = canvasColor(activity)
        val isDark = runCatching {
            ThemeEntryPoint.themeRepository(activity).themeSettings.value
                .isDark(activity.resources.configuration)
        }.getOrElse {
            (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
        val window = activity.window ?: return
        window.statusBarColor = if (android.os.Build.VERSION.SDK_INT >= 35) Color.TRANSPARENT else paper
        window.navigationBarColor = if (android.os.Build.VERSION.SDK_INT >= 35) Color.TRANSPARENT else paper
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val decor = window.decorView
        val controller = WindowInsetsControllerCompat(window, decor)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark

        // Let the continuous VitaBridge paper/glow canvas draw seamlessly behind the status bar
        // instead of DrawerLayout painting a flat contrasting strip over y = 0..insets.top.
        activity.findViewById<DrawerLayout?>(R.id.drawer_layout)?.let { drawer ->
            drawer.setStatusBarBackground(null)
            activity.findViewById<View?>(R.id.main_content)?.let { main ->
                applyPaperOrBlackBackground(main)
            }
        }
    }

    @JvmStatic
    fun styleBottomNav(context: Context, nav: BottomNavigationView) {
        nav.setBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
        nav.foreground = ContextCompat.getDrawable(context, R.drawable.vb_bg_nav_divider)
        nav.itemIconTintList = ContextCompat.getColorStateList(context, R.color.vb_bottom_nav_icon_color)
        nav.itemTextColor = ContextCompat.getColorStateList(context, R.color.vb_bottom_nav_text_color)
        nav.itemActiveIndicatorColor = ContextCompat.getColorStateList(context, R.color.vb_nav_indicator)
        nav.itemActiveIndicatorWidth = dp(context, 64)
        nav.itemActiveIndicatorHeight = dp(context, 32)
        nav.itemTextAppearanceActive = R.style.TextAppearance_VitaBridge_NavActive
        nav.itemTextAppearanceInactive = R.style.TextAppearance_VitaBridge_NavInactive
        nav.elevation = dp(context, 6).toFloat()
    }

    @JvmStatic
    fun updateDevicesBadge(context: Context, nav: BottomNavigationView) {
        val prefs = VitaBridgePrefs(context)
        val store = VitaBridgeHealthStore(context)
        val needsAction = store.hasAnyActionNeeded(prefs)
        nav.removeBadge(R.id.bottom_nav_devices)
        if (needsAction) {
            val badge = nav.getOrCreateBadge(R.id.bottom_nav_settings)
            badge.isVisible = true
            badge.backgroundColor = ContextCompat.getColor(context, R.color.vb_coral)
            badge.clearNumber()
            badge.verticalOffset = dp(context, 4)
            badge.horizontalOffset = dp(context, 4)
        } else {
            nav.removeBadge(R.id.bottom_nav_settings)
        }
    }

    @JvmStatic
    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    @JvmStatic
    fun applySystemTopPadding(view: View, extraTopDp: Int = 8) {
        // Status bar top inset is handled centrally by ControlCenterv2 on swipeLayout
        // so ViewPager2 fragments never overlap the status bar or double-pad.
        val top = dp(view.context, extraTopDp)
        view.setPadding(view.paddingLeft, top, view.paddingRight, view.paddingBottom)
        disableClippingRecursively(view)
    }

    private fun isViewportClipContainer(view: View): Boolean =
        view is androidx.core.widget.NestedScrollView ||
            view is android.widget.ScrollView ||
            view is android.widget.HorizontalScrollView ||
            view is android.widget.AbsListView ||
            view is androidx.recyclerview.widget.RecyclerView ||
            view is androidx.viewpager2.widget.ViewPager2 ||
            view is androidx.coordinatorlayout.widget.CoordinatorLayout ||
            view is DrawerLayout ||
            view.id == com.google.android.material.R.id.design_bottom_sheet

    private fun containsNestedScrollView(view: View): Boolean {
        if (view is NestedScrollView) {
            view.clipChildren = true
            return true
        }
        if (view !is ViewGroup) return false
        var found = false
        for (i in 0 until view.childCount) {
            if (containsNestedScrollView(view.getChildAt(i))) {
                found = true
            }
        }
        return found
    }

    /**
     * Template-level fix for MaterialCardView elevation shadow clipping:
     * disables clipping on non-scrolling card container groups while strictly preserving
     * viewport clipping on scrolling containers (RecyclerView/NestedScrollView/CoordinatorLayout)
     * so scrolled items never bleed over headers or bottom-sheet chrome.
     */
    @JvmStatic
    fun disableClippingRecursively(view: View) {
        if (view is ViewGroup) {
            if (isViewportClipContainer(view)) {
                view.clipChildren = true
            } else {
                view.clipChildren = false
                view.clipToPadding = false
            }
            for (i in 0 until view.childCount) {
                disableClippingRecursively(view.getChildAt(i))
            }
        }
        var p = view.parent
        var hops = 0
        while (p is ViewGroup && hops < 4) {
            if (isViewportClipContainer(p)) break
            p.clipChildren = false
            p.clipToPadding = false
            p = p.parent
            hops++
        }
    }

    /**
     * Applies VitaBridge's rounded top corners and calm paper canvas to any Material BottomSheetDialog
     * while keeping scrolling children strictly clipped inside the sheet viewport.
     */
    @JvmStatic
    fun applyVitaBridgeBottomSheet(dialog: BottomSheetDialog, contentRoot: View) {
        contentRoot.setBackgroundResource(R.drawable.vb_bg_bottom_sheet)
        dialog.setContentView(contentRoot)
        // Scrollable sheets (including XML layouts wrapping a NestedScrollView) use an 86% height cap.
        if ((contentRoot is NestedScrollView || containsNestedScrollView(contentRoot)) && dialog.behavior.maxHeight <= 0) {
            val windowHeight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                dialog.window?.windowManager?.currentWindowMetrics?.bounds?.height()
            } else {
                null
            } ?: dp(dialog.context, dialog.context.resources.configuration.screenHeightDp)
            dialog.behavior.maxHeight = (windowHeight * 0.86f).toInt()
        }
        if (contentRoot.getTag(R.id.vb_sheet_insets_managed) != true) {
            val baseBottom = contentRoot.paddingBottom
            contentRoot.setTag(R.id.vb_sheet_insets_managed, true)
            ViewCompat.setOnApplyWindowInsetsListener(contentRoot) { view, insets ->
                val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                view.setPadding(
                    view.paddingLeft,
                    view.paddingTop,
                    view.paddingRight,
                    baseBottom + maxOf(navBottom, imeBottom),
                )
                insets
            }
        }
        dialog.setOnShowListener {
            dialog.window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
            dialog.findViewById<ViewGroup>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                sheet.clipChildren = true
                sheet.setBackgroundColor(Color.TRANSPARENT)
                sheet.setPadding(sheet.paddingLeft, sheet.paddingTop, sheet.paddingRight, 0)
                BottomSheetBehavior.from(sheet).apply {
                    isFitToContents = true
                    skipCollapsed = true
                    isGestureInsetBottomIgnored = true
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
            ViewCompat.requestApplyInsets(contentRoot)
        }
    }
}

interface VitaBridgeTabHost {
    fun navigateToVitaBridgeTab(tabIndex: Int)
    fun refreshVitaBridgeBadge()
}

interface VitaBridgeScrollableTab {
    fun onVitaBridgeTabReselected()
}
