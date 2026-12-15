package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.view.ContextThemeWrapper
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Guardrail tests preventing recurring card stroke/shadow clipping inside scrollable sheets
 * and nested card containers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeCardClippingGuardTest {

    private fun context(): Context =
        ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    @Test
    fun scrollableBottomSheetKeepsViewportClippedAndGivesBodyGuttersForCardStrokes() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "设备", scrollable = true)
        val scroller = sheet.scroller
        assertNotNull("Scrollable sheet must expose NestedScrollView", scroller)
        scroller!!

        // Scroll viewport must always clip children/padding (AGENTS.md red line).
        assertTrue("Scrollable sheet scroller must keep clipChildren=true", scroller.clipChildren)
        assertTrue("Scrollable sheet scroller must keep clipToPadding=true", scroller.clipToPadding)

        // Non-scrolling body column inside the scroller must allow card shadows/strokes and have
        // horizontal + bottom padding so the last card's bottom stroke is never flush with the clip edge.
        assertFalse("Sheet body column should not clip nested card shadows", sheet.body.clipChildren)
        assertFalse("Sheet body column should not clip nested card padding", sheet.body.clipToPadding)
        assertTrue("Sheet body must have left/right gutter >= 16dp", sheet.body.paddingLeft >= VitaBridgeUiMode.dp(ctx, 16))
        assertTrue("Sheet body must have right gutter >= 16dp", sheet.body.paddingRight >= VitaBridgeUiMode.dp(ctx, 16))
        assertTrue(
            "Scrollable sheet body must have bottom padding >= 12dp so bottom card strokes are not clipped",
            sheet.body.paddingBottom >= VitaBridgeUiMode.dp(ctx, 12),
        )
    }

    @Test
    fun nestedSurfaceCardContainerPreservesInnerRowClippingWhileLeavingCardStrokeIntact() {
        val ctx = context()
        val (card, rows) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.NESTED)

        assertTrue("Card must carry at least 1dp stroke or elevation", card.strokeWidth >= 1 || card.cardElevation > 0f)
        assertTrue("Card must clip inner rows to its rounded corners", card.preventCornerOverlap)
        assertTrue("Inner rows container should clip children cleanly", rows.clipChildren)
    }

    @Test
    fun pageScaffoldGivesContentGuttersInsideClippedScrollViewport() {
        val ctx = context()
        val scaffold = VitaBridgePageScaffold.buildRoot(ctx, "T")

        assertTrue("Scroll viewport must keep clipChildren=true", scaffold.scrollView.clipChildren)
        assertTrue("Scroll viewport must keep clipToPadding=true", scaffold.scrollView.clipToPadding)
        assertFalse("Scaffold content must allow card shadows/strokes", scaffold.content.clipChildren)
        assertFalse("Scaffold content must allow card padding shadows", scaffold.content.clipToPadding)
        assertTrue(
            "Scaffold content must have left gutter >= 16dp",
            scaffold.content.paddingLeft >= VitaBridgeUiMode.dp(ctx, 16),
        )
        assertTrue(
            "Scaffold content must have right gutter >= 16dp",
            scaffold.content.paddingRight >= VitaBridgeUiMode.dp(ctx, 16),
        )
        assertTrue(
            "Scaffold content must have bottom gutter >= 16dp",
            scaffold.content.paddingBottom >= VitaBridgeUiMode.dp(ctx, 16),
        )
    }

    @Test
    fun cardColumnSlotAllowsCardShadowsInsideClippedScaffold() {
        val ctx = context()
        val slot = VitaBridgeSurfaces.cardColumn(ctx)
        assertFalse("Intermediate card slot must not clip card shadows", slot.clipChildren)
        assertFalse("Intermediate card slot must not clip card padding", slot.clipToPadding)
    }
}
