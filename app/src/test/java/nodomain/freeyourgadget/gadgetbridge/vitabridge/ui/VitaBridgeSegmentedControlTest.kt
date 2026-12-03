package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.widget.AppCompatRadioButton
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeSegmentedControlTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    /** A themed context whose font scale matches [fontScale] (no shared-config mutation). */
    private fun largeFontContext(fontScale: Float): Context {
        val base = RuntimeEnvironment.getApplication()
        val config = android.content.res.Configuration(base.resources.configuration).apply {
            this.fontScale = fontScale
        }
        return ContextThemeWrapper(base.createConfigurationContext(config), R.style.GadgetbridgeTheme)
    }

    private fun labels(vararg values: String): List<CharSequence> = values.toList()

    // ------------------------------------------------------------------ build()

    @Test
    fun buildUsesTheSunkFourteenDpTrackWithFourDpInset() {
        val ctx = context()
        val handle = VitaBridgeSegmentedControl.build(ctx, labels("A", "B"), selectedIndex = 0) {}
        assertTrue(handle.root.background is GradientDrawable)
        assertEquals(VitaBridgeUiMode.dp(ctx, VitaBridgeSegmentedControl.TRACK_PADDING_DP), handle.root.paddingLeft)
        assertEquals(VitaBridgeUiMode.dp(ctx, VitaBridgeSegmentedControl.TRACK_PADDING_DP), handle.root.paddingTop)
        // Thumb elevation must never be clipped by the track.
        assertFalse(handle.root.clipChildren)
        assertFalse(handle.root.clipToPadding)
        assertEquals(LinearLayout.HORIZONTAL, handle.root.orientation)
    }

    @Test
    fun buildStylesTheActiveThumbAndInactiveSegmentsFromSemanticTokens() {
        val ctx = context()
        val handle = VitaBridgeSegmentedControl.build(ctx, labels("A", "B", "C"), selectedIndex = 1) {}

        val selected = handle.segments[1]
        assertEquals(ctx.getColor(R.color.vb_teal_ink), selected.currentTextColor)
        assertEquals(VitaBridgeUiMode.dp(ctx, 1).toFloat(), selected.elevation, 0.01f)
        assertTrue(selected.isSelected)
        assertTrue("Active thumb must be a rounded vb_sheet fill", selected.background is GradientDrawable)
        assertEquals(Typeface.BOLD and selected.typeface.style, Typeface.BOLD)

        for (inactive in listOf(handle.segments[0], handle.segments[2])) {
            assertEquals(ctx.getColor(R.color.vb_ink2), inactive.currentTextColor)
            assertEquals(0f, inactive.elevation, 0.01f)
            assertFalse(inactive.isSelected)
            assertNull(inactive.background)
            assertEquals(Typeface.BOLD and inactive.typeface.style, Typeface.BOLD)
        }
    }

    @Test
    fun buildUsesThirteenSpBoldTextAndRespectsTheRequestedMinHeight() {
        val ctx = context()
        val handle = VitaBridgeSegmentedControl.build(ctx, labels("A", "B"), selectedIndex = 0) {}
        val segment = handle.segments.first()
        assertEquals(
            VitaBridgeSegmentedControl.SEGMENT_TEXT_SP,
            segment.textSize / ctx.resources.displayMetrics.scaledDensity,
            0.01f,
        )
        assertEquals(VitaBridgeUiMode.dp(ctx, VitaBridgeSegmentedControl.DEFAULT_SEGMENT_MIN_HEIGHT_DP), segment.minimumHeight)
        assertTrue(segment.isClickable)

        val tall = VitaBridgeSegmentedControl.build(ctx, labels("A", "B"), 0, minSegmentHeightDp = 48) {}
        assertEquals(VitaBridgeUiMode.dp(ctx, 48), tall.segments.first().minimumHeight)
    }

    @Test
    fun buildClickMovesTheThumbAndFiresOnSelectedOnce() {
        val ctx = context()
        val picks = mutableListOf<Int>()
        val handle = VitaBridgeSegmentedControl.build(ctx, labels("A", "B", "C"), selectedIndex = 0) { picks += it }
        handle.segments[2].performClick()
        assertEquals(listOf(2), picks)
        assertEquals(ctx.getColor(R.color.vb_teal_ink), handle.segments[2].currentTextColor)
        assertEquals(ctx.getColor(R.color.vb_ink2), handle.segments[0].currentTextColor)
    }

    @Test
    fun setSelectedIndexMovesTheThumbWithoutFiringOnSelected() {
        val ctx = context()
        var calls = 0
        val handle = VitaBridgeSegmentedControl.build(ctx, labels("A", "B"), selectedIndex = 0) { calls++ }
        handle.setSelectedIndex(1)
        assertEquals(0, calls)
        assertEquals(ctx.getColor(R.color.vb_teal_ink), handle.segments[1].currentTextColor)
        assertEquals(ctx.getColor(R.color.vb_ink2), handle.segments[0].currentTextColor)
    }

    @Test
    fun buildWithoutAMatchingSelectionLeavesEverySegmentInactive() {
        val ctx = context()
        val handle = VitaBridgeSegmentedControl.build(ctx, labels("A", "B"), selectedIndex = -1) {}
        assertTrue(handle.segments.none { it.isSelected })
        // Still selectable afterwards.
        handle.segments[0].performClick()
        assertTrue(handle.segments[0].isSelected)
    }

    @Test
    fun buildStacksVerticallyForLargeFontsWhenAllowed() {
        val large = largeFontContext(1.6f)
        val stacked = VitaBridgeSegmentedControl.build(
            large,
            labels("A", "B"),
            selectedIndex = 0,
            allowVerticalOnLargeFont = true,
        ) {}
        assertEquals(LinearLayout.VERTICAL, stacked.root.orientation)
        stacked.segments.forEach {
            assertEquals(LinearLayout.LayoutParams.MATCH_PARENT, it.layoutParams.width)
        }

        // Same large font, but the caller did not opt in: stay horizontal.
        val horizontal = VitaBridgeSegmentedControl.build(large, labels("A", "B"), selectedIndex = 0) {}
        assertEquals(LinearLayout.HORIZONTAL, horizontal.root.orientation)

        // Normal font never stacks.
        val normal = VitaBridgeSegmentedControl.build(
            context(),
            labels("A", "B"),
            selectedIndex = 0,
            allowVerticalOnLargeFont = true,
        ) {}
        assertEquals(LinearLayout.HORIZONTAL, normal.root.orientation)
    }

    // --------------------------------------------------------- buildRadioGroup()

    @Test
    fun buildRadioGroupUsesRadioSemanticsAndTheSharedThumb() {
        val ctx = context()
        val handle = VitaBridgeSegmentedControl.buildRadioGroup(ctx, labels("系统", "浅色", "深色"), 0) {}
        assertEquals(3, handle.root.childCount)
        assertEquals(handle.segmentIds[0], handle.root.checkedRadioButtonId)
        assertTrue(handle.root.background is GradientDrawable)
        val checked = handle.root.getChildAt(0) as AppCompatRadioButton
        assertEquals("系统", checked.text.toString())
        assertNull("The shared track draws the thumb", checked.buttonDrawable)
        assertFalse(checked.isSaveEnabled)
        assertEquals(ctx.getColor(R.color.vb_teal_ink), checked.currentTextColor)
        assertEquals(
            VitaBridgeUiMode.dp(ctx, VitaBridgeSegmentedControl.RADIO_SEGMENT_MIN_HEIGHT_DP),
            checked.minimumHeight,
        )
    }

    @Test
    fun selectSilentlyReflectsWithoutEchoingOnSelected() {
        val ctx = context()
        val picks = mutableListOf<Int>()
        val handle = VitaBridgeSegmentedControl.buildRadioGroup(ctx, labels("A", "B", "C"), 0) { picks += it }
        handle.selectSilently(2)
        assertEquals(emptyList<Int>(), picks)
        assertEquals(handle.segmentIds[2], handle.root.checkedRadioButtonId)
        assertEquals(ctx.getColor(R.color.vb_teal_ink), (handle.root.getChildAt(2) as TextView).currentTextColor)
        assertEquals(ctx.getColor(R.color.vb_ink2), (handle.root.getChildAt(0) as TextView).currentTextColor)
    }

    @Test
    fun selectSilentlyIgnoresOutOfRangeIndexes() {
        val ctx = context()
        val handle = VitaBridgeSegmentedControl.buildRadioGroup(ctx, labels("A", "B"), 1) {}
        handle.selectSilently(-1)
        assertEquals(handle.segmentIds[1], handle.root.checkedRadioButtonId)
        handle.selectSilently(7)
        assertEquals(handle.segmentIds[1], handle.root.checkedRadioButtonId)
    }

    @Test
    fun userClickOnARadioSegmentFiresOnSelected() {
        val ctx = context()
        val picks = mutableListOf<Int>()
        val handle = VitaBridgeSegmentedControl.buildRadioGroup(ctx, labels("A", "B", "C"), 0) { picks += it }
        (handle.root.getChildAt(2) as AppCompatRadioButton).performClick()
        assertEquals(listOf(2), picks)
        assertEquals(handle.segmentIds[2], handle.root.checkedRadioButtonId)
    }

    @Test
    fun buildRadioGroupStacksVerticallyForLargeFontsByDefault() {
        val large = largeFontContext(1.6f)
        val stacked = VitaBridgeSegmentedControl.buildRadioGroup(large, labels("A", "B"), 0) {}
        assertEquals(RadioGroup.VERTICAL, stacked.root.orientation)

        val horizontal = VitaBridgeSegmentedControl.buildRadioGroup(context(), labels("A", "B"), 0) {}
        assertEquals(RadioGroup.HORIZONTAL, horizontal.root.orientation)
    }

    @Test
    fun radioSegmentsSpreadEvenlyAcrossAHorizontalTrack() {
        val ctx = context()
        val handle = VitaBridgeSegmentedControl.buildRadioGroup(ctx, labels("A", "B", "C"), 0) {}
        handle.root.measure(
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        handle.root.layout(0, 0, handle.root.measuredWidth, handle.root.measuredHeight)
        val widths = (0 until handle.root.childCount).map { handle.root.getChildAt(it).width }
        assertEquals(widths[0], widths[1])
        assertEquals(widths[1], widths[2])
        assertTrue(widths[0] > 0)
    }
}
