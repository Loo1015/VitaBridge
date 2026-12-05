package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeRowsTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun dp(ctx: Context, value: Int): Int = VitaBridgeUiMode.dp(ctx, value)

    private fun sp(ctx: Context, view: TextView): Float = view.textSize / ctx.resources.displayMetrics.scaledDensity

    @Test
    fun chevronIsSixteenDpInk3AndDecorative() {
        val ctx = context()
        val chevron = VitaBridgeRows.chevron(ctx)
        val params = chevron.layoutParams as LinearLayout.LayoutParams
        assertEquals(dp(ctx, 16), params.width)
        assertEquals(dp(ctx, 16), params.height)
        assertEquals(dp(ctx, 8), params.marginStart)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, chevron.importantForAccessibility)
        assertNotNull(chevron.drawable)
    }

    @Test
    fun iconTileIsThirtySixDpWithNineteenDpIcon() {
        val ctx = context()
        val badge = VitaBridgeRows.IconBadge(0, R.color.vb_ink2, R.color.vb_sunk)
        val tile = VitaBridgeRows.iconTile(ctx, badge)
        val params = tile.layoutParams as LinearLayout.LayoutParams
        assertEquals(dp(ctx, 36), params.width)
        assertEquals(dp(ctx, 36), params.height)
        assertEquals(dp(ctx, 12), params.marginEnd)
        assertTrue(tile.background is GradientDrawable)
        val icon = tile.getChildAt(0) as ImageView
        val iconParams = icon.layoutParams as FrameLayout.LayoutParams
        assertEquals(dp(ctx, 19), iconParams.width)
        assertEquals(dp(ctx, 19), iconParams.height)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, icon.importantForAccessibility)
    }

    @Test
    fun rowRendersTokensTitleSubtitleValueAndChevron() {
        val ctx = context()
        val handle = VitaBridgeRows.row(ctx, "标题", subtitle = "说明", value = "值", showChevron = true, onClick = {})
        assertEquals(15f, sp(ctx, handle.titleView), 0.01f)
        assertEquals(ctx.getColor(R.color.vb_ink), handle.titleView.currentTextColor)
        assertEquals(Typeface.BOLD and handle.titleView.typeface.style, Typeface.BOLD)
        val subtitle = assertNotNull(handle.subtitleView).let { handle.subtitleView!! }
        assertEquals(12.5f, sp(ctx, subtitle), 0.01f)
        assertEquals(ctx.getColor(R.color.vb_ink3), subtitle.currentTextColor)
        val value = handle.valueView!!
        assertEquals(13f, sp(ctx, value), 0.01f)
        assertEquals(ctx.getColor(R.color.vb_ink2), value.currentTextColor)
        assertEquals(dp(ctx, 168), value.maxWidth)
        assertEquals(1, chevrons(handle.root).size)
        // Two-line: title + subtitle column, so the 56dp minimum applies.
        assertEquals(dp(ctx, 56), handle.root.minimumHeight)
        assertEquals(dp(ctx, 16), handle.root.paddingLeft)
    }

    @Test
    fun rowTrailingViewSuppressesChevron() {
        val ctx = context()
        val lamp = View(ctx)
        val handle = VitaBridgeRows.row(ctx, "标题", trailing = lamp, onClick = {})
        assertTrue(chevrons(handle.root).isEmpty())
        assertEquals(handle.root.childCount - 1, handle.root.indexOfChild(lamp))
        assertNull(handle.subtitleView)
        assertEquals(dp(ctx, 50), handle.root.minimumHeight)
    }

    @Test
    fun rowClickInvokesCallbackAndDisabledRowHasUniformAlpha() {
        val ctx = context()
        var clicks = 0
        val enabled = VitaBridgeRows.row(ctx, "标题", onClick = { clicks++ })
        assertTrue(enabled.root.isClickable)
        assertTrue(enabled.root.isFocusable)
        assertNotNull(enabled.root.foreground)
        assertEquals("clickable row without trailing view must default to showing chevron", 1, chevrons(enabled.root).size)
        enabled.root.performClick()
        assertEquals(1, clicks)

        val disabled = VitaBridgeRows.row(ctx, "标题", enabled = false, onClick = { clicks++ })
        assertFalse(disabled.root.isEnabled)
        assertFalse(disabled.root.isClickable)
        assertEquals(0.45f, disabled.root.alpha, 0.001f)
        disabled.root.performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun switchRowTogglesOnFullRowClickAndReportsChange() {
        val ctx = context()
        val changes = mutableListOf<Boolean>()
        val handle = VitaBridgeRows.switchRow(ctx, "同步", checked = false, subtitle = "说明", onChanged = { changes += it })
        assertTrue(handle.toggle.parent === handle.root)
        assertEquals("同步, 说明", handle.toggle.contentDescription)
        assertEquals(dp(ctx, 48), handle.toggle.minimumHeight)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, (handle.titleView.parent as View).importantForAccessibility)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, handle.toggle.importantForAccessibility)
        assertFalse(handle.toggle.isClickable)
        assertFalse(handle.toggle.isFocusable)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, handle.root.importantForAccessibility)
        assertTrue(handle.root.isFocusable)
        assertNotNull(handle.root.foreground)
        val nodeInfo = AccessibilityNodeInfoCompat.obtain()
        ViewCompat.onInitializeAccessibilityNodeInfo(handle.root, nodeInfo)
        assertEquals(android.widget.Switch::class.java.name, nodeInfo.className)
        assertTrue(nodeInfo.isCheckable)
        assertTrue(nodeInfo.isEnabled)
        assertTrue(chevrons(handle.root).isEmpty())

        handle.root.performClick()
        assertTrue(handle.toggle.isChecked)
        assertEquals(listOf(true), changes)
    }

    @Test
    fun disabledSwitchRowIsDimmedAndBlocksToggling() {
        val ctx = context()
        val changes = mutableListOf<Boolean>()
        val handle = VitaBridgeRows.switchRow(ctx, "同步", checked = false, enabled = false, onChanged = { changes += it })
        assertEquals(0.45f, handle.root.alpha, 0.001f)
        assertFalse(handle.root.isFocusable)
        val nodeInfo = AccessibilityNodeInfoCompat.obtain()
        ViewCompat.onInitializeAccessibilityNodeInfo(handle.root, nodeInfo)
        assertFalse(nodeInfo.isEnabled)
        handle.root.performClick()
        assertFalse(handle.toggle.isChecked)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun choiceRowShowsEndAlignedValueBeforeChevron() {
        val ctx = context()
        var clicks = 0
        val handle = VitaBridgeRows.choiceRow(ctx, "主题", "深色", onClick = { clicks++ })
        val value = handle.valueView!!
        assertEquals("深色", value.text.toString())
        assertEquals(0x05, value.gravity and 0x07) // horizontal END
        val chevron = chevrons(handle.root).single()
        val valueIndex = (0 until handle.root.childCount).first { handle.root.getChildAt(it) === value }
        val chevronIndex = (0 until handle.root.childCount).first { handle.root.getChildAt(it) === chevron }
        assertEquals(valueIndex + 1, chevronIndex)
        handle.root.performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun actionRowShowsTrailingCapsuleWithoutChevron() {
        val ctx = context()
        var actions = 0
        val handle = VitaBridgeRows.actionRow(ctx, "系统设置", "前往", onAction = { actions++ })
        assertTrue(chevrons(handle.root).isEmpty())
        assertEquals(handle.root.childCount - 1, handle.root.indexOfChild(handle.actionView))
        val pill = handle.actionView.findViewById<TextView>(R.id.vb_button_pill)
        assertNotNull("row capsule must be a VitaBridgeButtons capsule", pill)
        assertEquals("前往", pill!!.text.toString())
        handle.actionView.performClick()
        assertEquals(1, actions)
        // The row itself never owns the click: the capsule is the action.
        handle.root.performClick()
        assertEquals(1, actions)
    }

    @Test
    fun disabledActionRowBlocksCapsuleClicksWithoutDoubleDimming() {
        val ctx = context()
        var actions = 0
        val handle = VitaBridgeRows.actionRow(ctx, "系统设置", "前往", enabled = false, onAction = { actions++ })
        assertEquals(0.45f, handle.root.alpha, 0.001f)
        assertEquals(1f, handle.actionView.alpha, 0.001f)
        assertFalse(handle.actionView.isEnabled)
        assertFalse(handle.actionView.isClickable)
        assertFalse(handle.actionView.isFocusable)
        handle.actionView.performClick()
        handle.root.performClick()
        assertEquals(0, actions)
    }

    @Test
    fun slimSwitchKeepsTheStandardAccessibleGeometry() {
        val ctx = context()
        val toggle: SwitchCompat = VitaBridgeRows.slimSwitch(ctx, "开关", checked = true, onChanged = {})
        assertTrue(toggle.isChecked)
        assertEquals(dp(ctx, 48), toggle.minimumHeight)
        assertEquals("开关", toggle.contentDescription.toString())
    }

    /** Direct-child chevrons only: the icon tile nests its own decorative ImageView one level down. */
    private fun chevrons(root: LinearLayout): List<ImageView> = (0 until root.childCount).mapNotNull { index ->
        root.getChildAt(index) as? ImageView
    }.filter { it.drawable != null }
}
