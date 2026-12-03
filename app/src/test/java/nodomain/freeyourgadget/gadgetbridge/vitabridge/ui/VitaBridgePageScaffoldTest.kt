package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.google.android.material.appbar.AppBarLayout
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgePageScaffoldTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun dp(ctx: Context, value: Int): Int = VitaBridgeUiMode.dp(ctx, value)

    private fun appBarFlags(scaffold: VitaBridgePageScaffold.Scaffold): Int =
        (scaffold.header.layoutParams as AppBarLayout.LayoutParams).scrollFlags

    @Test
    fun headerBackButtonWrapsTheFortyDpCircleInAFortyEightDpTouchTarget() {
        val ctx = context()
        val handle = VitaBridgePageScaffold.buildHeader(ctx, "标题", onBack = {})
        val back = handle.header.getChildAt(0) as FrameLayout

        assertTrue("back wrapper must be clickable", back.isClickable)
        assertTrue(back.isFocusable)
        assertEquals(android.widget.Button::class.java.name, back.accessibilityClassName)
        assertEquals(ctx.getString(R.string.vb_settings_back), back.contentDescription)
        // Transparent wrapper: no padding that would grow the visual circle.
        assertEquals(0, back.paddingLeft)
        assertEquals(0, back.paddingTop)
        assertEquals(1, back.childCount)

        val visual = back.getChildAt(0) as FrameLayout
        val visualParams = visual.layoutParams as FrameLayout.LayoutParams
        assertEquals(dp(ctx, VitaBridgePageScaffold.BACK_VISUAL_DP), visualParams.width)
        assertEquals(dp(ctx, VitaBridgePageScaffold.BACK_VISUAL_DP), visualParams.height)
        assertEquals(1, visual.childCount)
    }

    @Test
    fun headerBackButtonSitsInsideARealFortyEightDpBoxWhenMeasured() {
        val ctx = context()
        val back = VitaBridgePageScaffold.buildBackButton(ctx)
        val exact = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        back.measure(exact, exact)
        assertEquals(dp(ctx, 48), back.measuredWidth)
        assertEquals(dp(ctx, 48), back.measuredHeight)
    }

    @Test
    fun headerBackButtonFiresOnBack() {
        var backClicks = 0
        val back = VitaBridgePageScaffold.buildBackButton(context()) { backClicks++ }
        back.performClick()
        assertEquals(1, backClicks)
    }

    @Test
    fun titleIsTwentySpBoldInkAndAnAccessibilityHeading() {
        val ctx = context()
        val handle = VitaBridgePageScaffold.buildHeader(ctx, "设置", onBack = {})
        val title = handle.titleView
        assertEquals(VitaBridgePageScaffold.TITLE_TEXT_SIZE_SP, title.textSize / ctx.resources.displayMetrics.scaledDensity, 0.01f)
        assertEquals(Typeface.BOLD and title.typeface.style, Typeface.BOLD)
        assertEquals(ctx.getColor(R.color.vb_ink), title.currentTextColor)
        assertTrue("title must be an accessibility heading", ViewCompat.isAccessibilityHeading(title))
        // The handle exposes the TextView actually mounted in the header bar.
        val titleCol = handle.header.getChildAt(1) as LinearLayout
        assertSame(title, titleCol.getChildAt(0))
    }

    @Test
    fun subtitleVisibilityTogglesOnNullAndBlank() {
        val ctx = context()
        val none = VitaBridgePageScaffold.buildHeader(ctx, "T", onBack = {})
        assertEquals(View.GONE, none.subtitleView.visibility)

        val blank = VitaBridgePageScaffold.buildHeader(ctx, "T", subtitle = "   ", onBack = {})
        assertEquals(View.GONE, blank.subtitleView.visibility)

        val shown = VitaBridgePageScaffold.buildHeader(ctx, "T", subtitle = "副标题", onBack = {})
        assertEquals(View.VISIBLE, shown.subtitleView.visibility)
        assertEquals("副标题", shown.subtitleView.text.toString())
        assertEquals(VitaBridgePageScaffold.SUBTITLE_TEXT_SIZE_SP, shown.subtitleView.textSize / ctx.resources.displayMetrics.scaledDensity, 0.01f)
        assertEquals(ctx.getColor(R.color.vb_ink3), shown.subtitleView.currentTextColor)
    }

    @Test
    fun scaffoldSetSubtitleCollapsesAndRestoresTheHeaderSubtitle() {
        val scaffold = VitaBridgePageScaffold.buildRoot(context(), "T", subtitle = "初始")
        assertEquals(View.VISIBLE, scaffold.subtitleView.visibility)
        scaffold.setSubtitle(null)
        assertEquals(View.GONE, scaffold.subtitleView.visibility)
        scaffold.setSubtitle("更新后")
        assertEquals(View.VISIBLE, scaffold.subtitleView.visibility)
        assertEquals("更新后", scaffold.subtitleView.text.toString())
    }

    @Test
    fun scaffoldEnforcesStrictViewportClippingAndNonClippingShadowContainer() {
        val scaffold = VitaBridgePageScaffold.buildRoot(context(), "T")
        assertTrue("coordinator must clip children", scaffold.root.clipChildren)
        assertTrue(scaffold.root.clipToPadding)
        assertTrue("scroll viewport must clip children", scaffold.scrollView.clipChildren)
        assertTrue("scroll viewport must clip to padding", scaffold.scrollView.clipToPadding)
        assertFalse("content must not clip card shadows", scaffold.content.clipChildren)
        assertFalse(scaffold.content.clipToPadding)
        assertEquals(0f, scaffold.appBar.elevation, 0f)
        assertSame(scaffold.content, scaffold.scrollView.getChildAt(0))
    }

    @Test
    fun scaffoldAppBarIsScrollLinkedUnlessCollapsingIsDisabled() {
        val collapsingFlags = appBarFlags(VitaBridgePageScaffold.buildRoot(context(), "T", collapsing = true))
        assertTrue(collapsingFlags and AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL != 0)
        assertTrue(collapsingFlags and AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS != 0)
        assertTrue(collapsingFlags and AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP != 0)

        assertEquals(0, appBarFlags(VitaBridgePageScaffold.buildRoot(context(), "T", collapsing = false)))
    }

    @Test
    fun scaffoldCanReuseACallerProvidedContentColumn() {
        val ctx = context()
        val content = VitaBridgePageScaffold.newContent(ctx)
        val scaffold = VitaBridgePageScaffold.buildRoot(ctx, "T", content = content)
        assertSame(content, scaffold.content)
        assertSame(content, scaffold.scrollView.getChildAt(0))
    }
}
