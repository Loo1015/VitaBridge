package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeSurfacesTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun dp(ctx: Context, value: Int): Int = VitaBridgeUiMode.dp(ctx, value)

    @Test
    fun surfaceCardHasTwentyDpRadiusAndTwoDpElevation() {
        val ctx = context()
        val card = VitaBridgeSurfaces.card(ctx, VitaBridgeSurfaces.Level.SURFACE)
        assertEquals(dp(ctx, 20).toFloat(), card.radius, 0.01f)
        assertEquals(dp(ctx, 2).toFloat(), card.cardElevation, 0.01f)
        assertEquals(ctx.getColor(R.color.vb_sheet), card.cardBackgroundColor.defaultColor)
    }

    @Test
    fun nestedCardHasTwentyDpRadiusAndOneDpElevation() {
        val ctx = context()
        val card = VitaBridgeSurfaces.card(ctx, VitaBridgeSurfaces.Level.NESTED)
        assertEquals(dp(ctx, 20).toFloat(), card.radius, 0.01f)
        assertEquals(dp(ctx, 1).toFloat(), card.cardElevation, 0.01f)
    }

    @Test
    fun cardAppliesRequestedMargins() {
        val ctx = context()
        val card = VitaBridgeSurfaces.card(ctx, VitaBridgeSurfaces.Level.SURFACE, topMarginDp = 6, bottomMarginDp = 12)
        val params = card.layoutParams as LinearLayout.LayoutParams
        assertEquals(dp(ctx, 6), params.topMargin)
        assertEquals(dp(ctx, 12), params.bottomMargin)
    }

    @Test
    fun cardContainerReturnsACardWithARowsColumn() {
        val ctx = context()
        val (card, rows) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.SURFACE)
        assertEquals(LinearLayout.VERTICAL, rows.orientation)
        assertSame(rows, card.getChildAt(0))
    }

    @Test
    fun sectionHeaderIsThirteenSpBoldInk2AndAHeading() {
        val ctx = context()
        val header = VitaBridgeSurfaces.sectionHeader(ctx, "同步")
        assertEquals(13f, header.textSize / ctx.resources.displayMetrics.scaledDensity, 0.01f)
        assertEquals(Typeface.BOLD and header.typeface.style, Typeface.BOLD)
        assertEquals(ctx.getColor(R.color.vb_ink2), header.currentTextColor)
        assertTrue(ViewCompat.isAccessibilityHeading(header))
        assertEquals(dp(ctx, 2), header.paddingLeft)
    }

    @Test
    fun dividerIsOneDpHighWithSixteenDpInsets() {
        val ctx = context()
        val divider = VitaBridgeSurfaces.divider(ctx)
        val params = divider.layoutParams as LinearLayout.LayoutParams
        assertEquals(dp(ctx, 1), params.height)
        assertEquals(dp(ctx, 16), params.marginStart)
        assertEquals(dp(ctx, 16), params.marginEnd)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, divider.importantForAccessibility)
    }

    @Test
    fun addDividerAttachesTheSharedDivider() {
        val ctx = context()
        val parent = LinearLayout(ctx)
        val added = VitaBridgeSurfaces.addDivider(parent)
        assertEquals(1, parent.childCount)
        assertSame(added, parent.getChildAt(0))
    }

    @Test
    fun noticeBoxUsesSunkFillAndTwelvePointFiveSpInk() {
        val ctx = context()
        val box: TextView = VitaBridgeSurfaces.noticeBox(ctx, "说明")
        assertEquals(VitaBridgeSurfaces.NOTICE_SP, box.textSize / ctx.resources.displayMetrics.scaledDensity, 0.01f)
        assertEquals(ctx.getColor(R.color.vb_ink2), box.currentTextColor)
        assertEquals(dp(ctx, 16), box.paddingLeft)
        assertEquals(dp(ctx, 12), box.paddingTop)
        val margin = (box.layoutParams as LinearLayout.LayoutParams).topMargin
        assertEquals(dp(ctx, 12), margin)
        assertTrue(box.background is GradientDrawable)
    }
}
