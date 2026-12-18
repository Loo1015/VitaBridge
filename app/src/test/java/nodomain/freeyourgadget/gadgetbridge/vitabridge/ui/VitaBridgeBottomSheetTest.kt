package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.bottomsheet.BottomSheetDialog
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeBottomSheetTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    @Test
    fun dragHandleIsThirtyEightByFourWithFourteenDpBottomMargin() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "标题")
        val handle = sheet.root.getChildAt(0)
        val params = handle.layoutParams as LinearLayout.LayoutParams
        assertEquals(VitaBridgeUiMode.dp(ctx, 38), params.width)
        assertEquals(VitaBridgeUiMode.dp(ctx, 4), params.height)
        assertEquals(VitaBridgeUiMode.dp(ctx, 14), params.bottomMargin)
        assertEquals(android.view.Gravity.CENTER_HORIZONTAL, params.gravity)
        assertNotNull(handle.background)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, handle.importantForAccessibility)
    }

    @Test
    fun titleIsTwentySpBoldInkAndAnAccessibilityHeading() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "同步记录")
        val title = requireNotNull(sheet.titleView)
        assertEquals(
            VitaBridgeBottomSheet.TITLE_SP,
            title.textSize / ctx.resources.displayMetrics.scaledDensity,
            0.01f,
        )
        assertEquals(Typeface.BOLD and title.typeface.style, Typeface.BOLD)
        assertEquals(ctx.getColor(R.color.vb_ink), title.currentTextColor)
        assertTrue(ViewCompat.isAccessibilityHeading(title))
        assertEquals("同步记录", title.text.toString())
    }

    @Test
    fun subtitleIsTwelvePointFiveSpInk3WithAFourDpGap() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "标题", subtitle = "副标题")
        val subtitle = sheet.subtitleView!!
        assertEquals(
            VitaBridgeBottomSheet.SUBTITLE_SP,
            subtitle.textSize / ctx.resources.displayMetrics.scaledDensity,
            0.01f,
        )
        assertEquals(ctx.getColor(R.color.vb_ink3), subtitle.currentTextColor)
        assertEquals(VitaBridgeUiMode.dp(ctx, 4), subtitle.paddingTop)
        assertEquals("副标题", subtitle.text.toString())
    }

    @Test
    fun headerTrailingIsAlignedToTheEndOfTheTitleRow() {
        val ctx = context()
        val trailing = TextView(ctx).apply { text = "回到今天" }
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "选择日期", headerTrailing = trailing)
        val header = sheet.header!!
        val titleRow = header.getChildAt(0) as LinearLayout
        // The title takes the free space so the action lands on the right edge, vertically centered.
        // (LinearLayout.setGravity folds in START when no horizontal gravity is given.)
        assertEquals(
            android.view.Gravity.CENTER_VERTICAL,
            titleRow.gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK,
        )
        assertSame(trailing, titleRow.getChildAt(titleRow.childCount - 1))
        val titleView = titleRow.getChildAt(0)
        assertEquals(1f, (titleView.layoutParams as LinearLayout.LayoutParams).weight, 0.01f)
        val trailingParams = trailing.layoutParams as LinearLayout.LayoutParams
        assertEquals(VitaBridgeUiMode.dp(ctx, 8), trailingParams.marginStart)
        assertEquals(android.view.Gravity.CENTER_VERTICAL, trailingParams.gravity)
    }

    @Test
    fun bodyUsesTheRequestedHorizontalGutterAndNoHeaderWhenUntitled() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, horizontalPaddingDp = 16)
        assertNull(sheet.header)
        assertEquals(VitaBridgeUiMode.dp(ctx, 16), sheet.body.paddingLeft)
        assertEquals(VitaBridgeUiMode.dp(ctx, 16), sheet.body.paddingRight)
        // A shadow-rendering body must never clip nested card elevation.
        assertFalse(sheet.body.clipChildren)
        assertFalse(sheet.body.clipToPadding)
    }

    @Test
    fun nonScrollingRootAppliesCanonicalPaddingAndPreservesShadows() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx)
        assertEquals(VitaBridgeUiMode.dp(ctx, VitaBridgeBottomSheet.ROOT_TOP_PADDING_DP), sheet.root.paddingTop)
        assertEquals(VitaBridgeUiMode.dp(ctx, VitaBridgeBottomSheet.ROOT_BOTTOM_PADDING_DP), sheet.root.paddingBottom)
        assertFalse(sheet.root.clipChildren)
        assertFalse(sheet.root.clipToPadding)
        assertNotNull(sheet.root.background)
    }

    @Test
    fun scrollableModeClipsTheViewportButNotTheInnerBody() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "选择主题强调色", scrollable = true)
        val scroller = requireNotNull(sheet.scroller)
        assertTrue("The shell must keep scrolled content below the pinned header", sheet.root.clipChildren)
        assertTrue("Scroll viewport must be a NestedScrollView", scroller is NestedScrollView)
        assertTrue("A scroll viewport always clips", scroller.clipChildren)
        assertTrue(scroller.clipToPadding)
        assertFalse("Inner body must let nested card shadows render", sheet.body.clipChildren)
        assertFalse(sheet.body.clipToPadding)
        assertSame(sheet.body, scroller.getChildAt(0))
    }

    @Test
    fun nonScrollableModeHasNoScrollerAndMountsBodyDirectly() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "同步记录")
        assertNull(sheet.scroller)
        assertSame(sheet.body, sheet.root.getChildAt(sheet.root.childCount - 1))
    }

    @Test
    @Config(sdk = [35])
    fun rootAppliesNavigationAndImeBottomInsetsOnTopOfBasePadding() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx)
        val baseBottom = VitaBridgeUiMode.dp(ctx, VitaBridgeBottomSheet.ROOT_BOTTOM_PADDING_DP)
        assertEquals(baseBottom, sheet.root.paddingBottom)

        val navInsets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
            .build()
        ViewCompat.dispatchApplyWindowInsets(sheet.root, navInsets)
        assertEquals(baseBottom + 48, sheet.root.paddingBottom)

        val imeInsets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 320))
            .build()
        ViewCompat.dispatchApplyWindowInsets(sheet.root, imeInsets)
        assertEquals(baseBottom + 320, sheet.root.paddingBottom)
    }

    @Test
    fun showReturnsTheDialogItShows() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "标题")
        val shown = sheet.show()
        assertSame(sheet.dialog, shown)
        assertTrue(shown.isShowing)
        shown.dismiss()
    }

    @Test
    fun materialHostLeavesBottomInsetsToSheetContent() {
        for (intercept in listOf<(() -> Boolean)?>(null, { false })) {
            val sheet = VitaBridgeBottomSheet.create(context(), scrollable = true, onCancelIntercept = intercept)
            val style = sheet.dialog.context.obtainStyledAttributes(
                null, intArrayOf(com.google.android.material.R.attr.paddingBottomSystemWindowInsets),
                com.google.android.material.R.attr.bottomSheetStyle, 0,
            )
            try {
                assertFalse("Material must not reserve the IME a second time", style.getBoolean(0, true))
            } finally {
                style.recycle()
            }
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "mdpi")
    fun scrollableEditorKeepsHeaderAndFocusedFieldAboveKeyboard() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "New alarm", subtitle = "Tomorrow", scrollable = true)
        val viewport = requireNotNull(sheet.scroller)
        sheet.body.addView(View(ctx), 280, 400)
        val edit = EditText(ctx)
        sheet.body.addView(edit, 280, 48)
        val root = sheet.root
        val modal = requireNotNull(sheet.dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet))
        fun layout(ime: Int) {
            ViewCompat.dispatchApplyWindowInsets(modal, WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, ime))
                .build())
            modal.measure(
                View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(688, View.MeasureSpec.AT_MOST),
            )
            modal.layout(0, 0, modal.measuredWidth, modal.measuredHeight)
        }
        layout(0)
        assertTrue(edit.requestFocus())
        val initialHeight = viewport.height
        layout(317)
        assertEquals(0, modal.paddingBottom)
        assertEquals(317 + VitaBridgeBottomSheet.ROOT_BOTTOM_PADDING_DP, root.paddingBottom)
        assertTrue(requireNotNull(sheet.header).height > 0)
        assertTrue(root.clipChildren)
        assertTrue(viewport.top >= requireNotNull(sheet.header).bottom)
        assertTrue(viewport.height in edit.height until initialHeight)
        assertTrue(viewport.bottom <= root.height - 317)
        assertTrue(edit.top >= viewport.scrollY)
        assertTrue(edit.bottom <= viewport.scrollY + viewport.height)
        layout(0)
        assertEquals(initialHeight, viewport.height)
        assertEquals(0, viewport.scrollY)
    }

    @Test
    @Config(sdk = [35])
    fun applyVitaBridgeBottomSheetCapsNestedScrollViewChildAndAvoidsDoublePadding() {
        val ctx = context()
        val dialog = BottomSheetDialog(ctx)
        val xmlRoot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 12, 0, 20)
        }
        val childScroller = NestedScrollView(ctx).apply {
            clipChildren = false
        }
        xmlRoot.addView(childScroller)

        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, xmlRoot)

        assertTrue("Nested ScrollView inside LinearLayout must cap maxHeight", dialog.behavior.maxHeight > 0)
        assertTrue("NestedScrollView child must enforce clipChildren = true", childScroller.clipChildren)
        assertEquals(true, xmlRoot.getTag(R.id.vb_sheet_insets_managed))

        val navInsets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
            .build()
        ViewCompat.dispatchApplyWindowInsets(xmlRoot, navInsets)
        assertEquals(20 + 48, xmlRoot.paddingBottom)

        val imeInsets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 200))
            .build()
        ViewCompat.dispatchApplyWindowInsets(xmlRoot, imeInsets)
        assertEquals(20 + 200, xmlRoot.paddingBottom)

        // VitaBridgeBottomSheet.create already manages insets and must not double-pad.
        val managed = VitaBridgeBottomSheet.create(ctx, title = "滚动弹窗", scrollable = true)
        val baseBottom = VitaBridgeUiMode.dp(ctx, VitaBridgeBottomSheet.ROOT_BOTTOM_PADDING_DP)
        assertTrue(managed.dialog.behavior.maxHeight > 0)
        assertEquals(true, managed.root.getTag(R.id.vb_sheet_insets_managed))
        ViewCompat.dispatchApplyWindowInsets(managed.root, navInsets)
        assertEquals(baseBottom + 48, managed.root.paddingBottom)
        VitaBridgeUiMode.applyVitaBridgeBottomSheet(managed.dialog, managed.root)
        ViewCompat.dispatchApplyWindowInsets(managed.root, navInsets)
        assertEquals(baseBottom + 48, managed.root.paddingBottom)
    }

    @Test
    fun disableClippingRecursivelyPreservesViewportClipOnListViewAndViewPager2() {
        val ctx = context()
        val container = LinearLayout(ctx).apply {
            clipChildren = true
            clipToPadding = true
        }
        val listView = ListView(ctx).apply {
            clipChildren = false
        }
        val viewPager = ViewPager2(ctx).apply {
            clipChildren = false
        }
        container.addView(listView)
        container.addView(viewPager)

        VitaBridgeUiMode.disableClippingRecursively(container)

        assertFalse(container.clipChildren)
        assertFalse(container.clipToPadding)
        assertTrue("ListView must preserve clipChildren = true", listView.clipChildren)
        assertTrue("ViewPager2 must preserve clipChildren = true", viewPager.clipChildren)
    }

    @Test
    fun cancelInterceptBlocksOutsideDismissUntilAllowed() {
        val ctx = context()
        var blockCancel = true
        var interceptCalls = 0
        val sheet = VitaBridgeBottomSheet.create(
            ctx,
            title = "管理指标",
            onCancelIntercept = {
                interceptCalls++
                blockCancel
            },
        )
        sheet.show()
        assertTrue(sheet.dialog.isShowing)

        sheet.dialog.cancel()
        assertEquals(1, interceptCalls)
        assertTrue("Intercepted cancel must keep sheet open", sheet.dialog.isShowing)

        blockCancel = false
        sheet.dialog.cancel()
        assertEquals(2, interceptCalls)
        assertFalse("Allowed cancel must dismiss sheet", sheet.dialog.isShowing)
    }
}
