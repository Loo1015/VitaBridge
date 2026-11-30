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
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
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
    fun isEnabled(): Boolean = BuildConfig.FLAVOR == "vitabridge"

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
        return MaterialColors.getColor(
            context,
            android.R.attr.colorBackground,
            ContextCompat.getColor(context, R.color.vb_paper),
        )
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
    fun applyRippleForeground(view: View, cornerRadiusDp: Int = 0) {
        val ctx = view.context
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            if (cornerRadiusDp > 0) {
                cornerRadius = dp(ctx, cornerRadiusDp).toFloat()
            }
        }
        view.foreground = RippleDrawable(
            ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.vb_hair)),
            null,
            mask
        )
    }

    @JvmStatic
    fun formatIntervalMinutes(minutes: Int): String = when {
        minutes >= 60 && minutes % 60 == 0 -> "${minutes / 60} 小时"
        else -> "$minutes 分钟"
    }

    @JvmStatic
    fun formatSinkErrorKind(kind: SinkErrorKind?): String = when (kind) {
        SinkErrorKind.AUTH -> "鉴权失败，请检查令牌或密钥"
        SinkErrorKind.CONFIG -> "配置无效，请检查地址或目录"
        SinkErrorKind.HC_PERMISSION -> "缺少 Health Connect 读取权限"
        SinkErrorKind.SAF_URI -> "导出目录权限已失效，请重新选择"
        SinkErrorKind.NETWORK -> "网络连接失败，请稍后重试"
        SinkErrorKind.SERVER -> "服务端返回异常，稍后将重试"
        SinkErrorKind.NONE, SinkErrorKind.UNKNOWN, null -> "同步遇到问题，请点击查看"
    }

    /**
     * Matches system bars and the DrawerLayout status bar background to the activity canvas,
     * including the AMOLED black theme.
     */
    @JvmStatic
    @Suppress("DEPRECATION")
    fun syncSystemBars(activity: Activity) {
        if (!isEnabled()) return
        val paper = canvasColor(activity)
        val isDark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val window = activity.window ?: return
        window.statusBarColor = paper
        window.navigationBarColor = paper
        val decor = window.decorView
        val controller = WindowInsetsControllerCompat(window, decor)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark

        // DrawerLayout with fitsSystemWindows draws colorPrimaryDark behind the status bar unless overridden.
        activity.findViewById<DrawerLayout?>(R.id.drawer_layout)?.let { drawer ->
            drawer.setStatusBarBackgroundColor(paper)
        }
    }

    @JvmStatic
    fun styleBottomNav(context: Context, nav: BottomNavigationView) {
        nav.setBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
        nav.foreground = ContextCompat.getDrawable(context, R.drawable.vb_bg_nav_divider)
        nav.itemIconTintList = ContextCompat.getColorStateList(context, R.color.vb_bottom_nav_icon_color)
        nav.itemTextColor = ContextCompat.getColorStateList(context, R.color.vb_bottom_nav_text_color)
        nav.itemActiveIndicatorColor = ContextCompat.getColorStateList(context, R.color.vb_teal_tint)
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
        if (needsAction) {
            val badge = nav.getOrCreateBadge(R.id.bottom_nav_devices)
            badge.isVisible = true
            badge.backgroundColor = ContextCompat.getColor(context, R.color.vb_amber)
            badge.clearNumber()
            badge.verticalOffset = dp(context, 4)
            badge.horizontalOffset = dp(context, 4)
        } else {
            nav.removeBadge(R.id.bottom_nav_devices)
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

    /**
     * Template-level fix for MaterialCardView elevation shadow clipping:
     * recursively sets clipChildren=false and clipToPadding=false down the tree,
     * and disables clipping on immediate ancestor containers so bottom cards never clip.
     */
    @JvmStatic
    fun disableClippingRecursively(view: View) {
        if (view is ViewGroup) {
            view.clipChildren = false
            view.clipToPadding = false
            for (i in 0 until view.childCount) {
                disableClippingRecursively(view.getChildAt(i))
            }
        }
        var p = view.parent
        var hops = 0
        while (p is ViewGroup && hops < 4) {
            p.clipChildren = false
            p.clipToPadding = false
            p = p.parent
            hops++
        }
    }

    /**
     * Applies VitaBridge's rounded top corners, calm paper canvas, and unclipped shadows
     * to any Material BottomSheetDialog.
     */
    @JvmStatic
    fun applyVitaBridgeBottomSheet(dialog: BottomSheetDialog, contentRoot: View) {
        contentRoot.setBackgroundResource(R.drawable.vb_bg_bottom_sheet)
        disableClippingRecursively(contentRoot)
        dialog.setContentView(contentRoot)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<ViewGroup>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.setBackgroundColor(Color.TRANSPARENT)
            if (sheet != null) {
                disableClippingRecursively(sheet)
            }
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
