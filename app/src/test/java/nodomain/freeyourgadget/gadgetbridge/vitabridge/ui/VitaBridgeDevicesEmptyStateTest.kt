package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Robolectric checks for the Devices tab Direction A empty state. The helper renders a teal-tint
 * icon badge, bold title, supporting subtitle and two VitaBridgeButtons.rowCapsule actions when
 * no device is paired, without ever disabling clipping on a scroll container.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeDevicesEmptyStateTest {
    private fun context(): Context =
        ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun build(): LinearLayout = VitaBridgeDevicesEmptyState.build(
        context(),
        onAddDevice = {},
        onSupportedDevices = {},
    ) as LinearLayout

    private fun badgeOf(root: LinearLayout): FrameLayout =
        root.getChildAt(0) as FrameLayout

    private fun titleOf(root: LinearLayout): TextView =
        root.findViewWithTag("vb_devices_empty_title")

    private fun subtitleOf(root: LinearLayout): TextView =
        root.findViewWithTag("vb_devices_empty_subtitle")

    private fun actionsOf(root: LinearLayout): LinearLayout =
        root.getChildAt(root.childCount - 1) as LinearLayout

    @Test
    fun rendersFortyFourDpTealTintCircularBadgeWithTabDevicesIcon() {
        val ctx = context()
        val root = build()
        val badge = badgeOf(root)
        val expected = VitaBridgeUiMode.dp(ctx, VitaBridgeDevicesEmptyState.BADGE_DP)

        assertEquals(LinearLayout.VERTICAL, root.orientation)
        assertEquals(Gravity.CENTER_HORIZONTAL, root.gravity and Gravity.CENTER_HORIZONTAL)
        assertEquals(expected, badge.layoutParams.width)
        assertEquals(expected, badge.layoutParams.height)
        assertTrue("Badge background must be an oval", badge.background is GradientDrawable)
        assertEquals(
            GradientDrawable.OVAL,
            (badge.background as GradientDrawable).shape,
        )
        assertEquals(
            ctx.getColor(R.color.vb_teal_tint),
            (badge.background as GradientDrawable).color!!.defaultColor,
        )

        val icon = badge.getChildAt(0) as ImageView
        val iconSize = VitaBridgeUiMode.dp(ctx, VitaBridgeDevicesEmptyState.ICON_DP)
        assertEquals(iconSize, icon.layoutParams.width)
        assertEquals(iconSize, icon.layoutParams.height)
        assertNotNull("Badge must show ic_vb_tab_devices", icon.drawable)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, icon.importantForAccessibility)
    }

    @Test
    fun titleIsFifteenSpBoldVbInkAndSubtitleIsThirteenSpVbInk3() {
        val ctx = context()
        val root = build()
        val title = titleOf(root)
        val subtitle = subtitleOf(root)
        val density = ctx.resources.displayMetrics.scaledDensity

        assertEquals(ctx.getString(R.string.vb_devices_empty_title), title.text.toString())
        assertEquals(VitaBridgeDevicesEmptyState.TITLE_SP, title.textSize / density, 0.01f)
        assertEquals(Typeface.BOLD, title.typeface.style and Typeface.BOLD)
        assertEquals(ctx.getColor(R.color.vb_ink), title.currentTextColor)
        assertEquals(Gravity.CENTER, title.gravity and Gravity.CENTER)

        assertEquals(ctx.getString(R.string.vb_devices_empty_subtitle), subtitle.text.toString())
        assertEquals(VitaBridgeDevicesEmptyState.SUBTITLE_SP, subtitle.textSize / density, 0.01f)
        assertEquals(ctx.getColor(R.color.vb_ink3), subtitle.currentTextColor)
        assertEquals(Gravity.CENTER, subtitle.gravity and Gravity.CENTER)
    }

    @Test
    fun rendersTwoActionCapsulesThatFireTheirCallbacks() {
        val ctx = context()
        var addClicks = 0
        var supportedClicks = 0
        val root = VitaBridgeDevicesEmptyState.build(
            ctx,
            onAddDevice = { addClicks++ },
            onSupportedDevices = { supportedClicks++ },
        ) as LinearLayout

        val actions = actionsOf(root)
        assertEquals(LinearLayout.HORIZONTAL, actions.orientation)
        assertEquals(2, actions.childCount)

        val add = actions.getChildAt(0)
        val supported = actions.getChildAt(1)
        assertEquals(ctx.getString(R.string.vb_cd_add_device), add.contentDescription.toString())
        assertEquals(ctx.getString(R.string.vb_devices_supported), supported.contentDescription.toString())
        assertEquals(VitaBridgeUiMode.dp(ctx, VitaBridgeButtons.TOUCH_TARGET_DP), add.minimumHeight)
        assertEquals(VitaBridgeUiMode.dp(ctx, VitaBridgeButtons.TOUCH_TARGET_DP), supported.minimumHeight)
        assertTrue(add.isClickable)
        assertTrue(supported.isClickable)

        add.performClick()
        assertEquals(1, addClicks)
        assertEquals(0, supportedClicks)
        supported.performClick()
        assertEquals(1, addClicks)
        assertEquals(1, supportedClicks)
    }

    @Test
    fun secondaryCapsuleIsOffsetAndNoScrollContainerDisablesClipping() {
        val ctx = context()
        val root = build()
        val actions = actionsOf(root)
        val params = actions.getChildAt(1).layoutParams as LinearLayout.LayoutParams
        assertEquals(VitaBridgeUiMode.dp(ctx, 8), params.marginStart)

        // The empty-state helper must not hand-roll a scroll container that disables clipping.
        // Shared button touch targets intentionally disable clipping so their elevation shadow is not cut.
        fun assertClipping(view: View) {
            if (view is ViewGroup) {
                val isScrollContainer = view is ScrollView || view is HorizontalScrollView ||
                    view is NestedScrollView || view is RecyclerView || view is CoordinatorLayout
                if (isScrollContainer) {
                    assertTrue("clipChildren must stay enabled on ${view.javaClass.simpleName}", view.clipChildren)
                }
                for (i in 0 until view.childCount) assertClipping(view.getChildAt(i))
            }
        }
        assertClipping(root)
    }
}
