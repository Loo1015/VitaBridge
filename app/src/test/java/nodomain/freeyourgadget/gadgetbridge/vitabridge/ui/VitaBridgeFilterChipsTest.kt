package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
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
class VitaBridgeFilterChipsTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun measureAndLayout(view: View) {
        val width = View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.AT_MOST)
        val height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view.measure(width, height)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    @Test
    fun selectedChipPaintsOnAccentInkOverSolidTeal() {
        val ctx = context()
        val chips = VitaBridgeFilterChips.build(ctx, listOf("全部 12", "手表 3"), selectedIndex = 0) {}
        val selected = chips.chips[0]
        assertTrue(selected.isSelected)
        assertEquals(ctx.getColor(R.color.vb_button_primary_ink), chips.labels[0].currentTextColor)
        assertNull("48dp touch wrapper must stay transparent", selected.background)
        assertNotNull("32dp visual pill must carry the solid teal pill", chips.labels[0].background)
        assertEquals(Typeface.BOLD and chips.labels[0].typeface.style, Typeface.BOLD)
    }

    @Test
    fun unselectedChipUsesInk2NotWhite() {
        val ctx = context()
        val chips = VitaBridgeFilterChips.build(ctx, listOf("全部 12", "手表 3"), selectedIndex = 0) {}
        val unselected = chips.chips[1]
        assertFalse(unselected.isSelected)
        assertEquals(ctx.getColor(R.color.vb_ink2), chips.labels[1].currentTextColor)
        assertTrue(chips.labels[1].currentTextColor != ctx.getColor(android.R.color.white))
        assertNull("48dp touch wrapper must stay transparent", unselected.background)
        assertEquals(ctx.resources.getDimension(R.dimen.vb_button_secondary_elevation), chips.labels[1].elevation, 0f)
    }

    @Test
    fun eachChipIsAThirtyTwoDpPillInsideAFortyEightDpTouchWrapper() {
        val ctx = context()
        val chips = VitaBridgeFilterChips.build(ctx, listOf("全部", "手表"), selectedIndex = 0) {}
        measureAndLayout(chips.root)
        val chip = chips.chips[0]
        assertEquals(48, chip.measuredHeight)
        assertEquals(VitaBridgeUiMode.dp(ctx, 48), chip.minimumHeight)
        val pill = VitaBridgeFilterChips.pillOf(chip)
        assertEquals(VitaBridgeUiMode.dp(ctx, 32), pill.minimumHeight)
        assertEquals(
            ctx.resources.getDimension(R.dimen.vb_button_capsule_text),
            pill.textSize,
            0.01f,
        )
        assertEquals(VitaBridgeUiMode.dp(ctx, 14), pill.paddingLeft)
        assertEquals(VitaBridgeUiMode.dp(ctx, 14), pill.paddingRight)
        // The wrapper owns the click/accessibility; the visual pill is decorative.
        assertTrue(chip.isClickable)
        assertTrue(chip.isFocusable)
        assertFalse(pill.isClickable)
        assertEquals(android.widget.Button::class.java.name, chip.accessibilityClassName)
    }

    @Test
    fun chipsAreSeparatedByEightDp() {
        val ctx = context()
        val chips = VitaBridgeFilterChips.build(ctx, listOf("全部", "手表", "手环"), selectedIndex = 0) {}
        assertEquals(0, (chips.chips[0].layoutParams as android.widget.LinearLayout.LayoutParams).marginStart)
        assertEquals(8, (chips.chips[1].layoutParams as android.widget.LinearLayout.LayoutParams).marginStart)
        assertEquals(8, (chips.chips[2].layoutParams as android.widget.LinearLayout.LayoutParams).marginStart)
    }

    @Test
    fun clickFiresOnSelectedAndMovesTheSelection() {
        val ctx = context()
        val picks = mutableListOf<Int>()
        val chips = VitaBridgeFilterChips.build(ctx, listOf("全部", "手表", "手环"), 0) { picks += it }
        chips.chips[2].performClick()
        assertEquals(listOf(2), picks)
        assertEquals(ctx.getColor(R.color.vb_button_primary_ink), chips.labels[2].currentTextColor)
        assertEquals(ctx.getColor(R.color.vb_ink2), chips.labels[0].currentTextColor)
    }

    @Test
    fun setSelectedIndexRestylesWithoutEchoingOnSelected() {
        val ctx = context()
        var calls = 0
        val handle = VitaBridgeFilterChips.build(ctx, listOf("全部", "手表"), 0) { calls++ }
        handle.setSelectedIndex(1)
        assertEquals(0, calls)
        assertEquals(ctx.getColor(R.color.vb_button_primary_ink), handle.labels[1].currentTextColor)
        assertEquals(ctx.getColor(R.color.vb_ink2), handle.labels[0].currentTextColor)
    }

    @Test
    fun stripNeverClipsTheTouchWrapperOrRipple() {
        val ctx = context()
        val chips = VitaBridgeFilterChips.build(ctx, listOf("全部", "手表"), 0) {}
        assertFalse(chips.root.clipChildren)
        assertFalse(chips.root.clipToPadding)
        assertTrue(chips.chips.all { it is FrameLayout })
    }

    @Test
    fun outOfRangeSelectionLeavesEveryChipUnselected() {
        val ctx = context()
        val chips = VitaBridgeFilterChips.build(ctx, listOf("全部", "手表"), selectedIndex = -1) {}
        assertTrue(chips.chips.none { it.isSelected })
        assertTrue(chips.labels.all { it.currentTextColor == ctx.getColor(R.color.vb_ink2) })
    }

    @Test
    fun labelsKeepTheirText() {
        val ctx = context()
        val chips = VitaBridgeFilterChips.build(ctx, listOf("全部 12", "手表 3"), 0) {}
        val labels: List<TextView> = chips.labels
        assertEquals(listOf("全部 12", "手表 3"), labels.map { it.text.toString() })
    }
}
