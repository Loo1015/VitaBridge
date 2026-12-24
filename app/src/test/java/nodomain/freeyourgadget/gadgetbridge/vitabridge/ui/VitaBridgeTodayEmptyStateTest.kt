package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.card.MaterialCardView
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
 * Robolectric verification of the Option A Today-tab centered-icon empty state card.
 * Exercises the shared builder directly for all three states so no Fragment lifecycle is needed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeTodayEmptyStateTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun dp(ctx: Context, value: Int): Int = VitaBridgeUiMode.dp(ctx, value)

    private data class State(
        val title: String,
        val subtitle: String,
        val actions: List<String>,
    )

    private fun states(ctx: Context): List<State> = listOf(
        State(
            ctx.getString(R.string.vb_today_empty_all_hidden_title),
            ctx.getString(R.string.vb_today_empty_all_hidden_subtitle),
            listOf(ctx.getString(R.string.vb_today_empty_manage)),
        ),
        State(
            ctx.getString(R.string.vb_today_empty_no_devices_title),
            ctx.getString(R.string.vb_today_empty_no_devices_subtitle),
            listOf(ctx.getString(R.string.vb_today_empty_add_device), ctx.getString(R.string.vb_today_empty_health_connect)),
        ),
        State(
            ctx.getString(R.string.vb_today_empty_no_data_title),
            ctx.getString(R.string.vb_today_empty_no_data_subtitle),
            listOf(ctx.getString(R.string.vb_today_empty_sync), ctx.getString(R.string.vb_today_empty_manage)),
        ),
    )

    private fun build(ctx: Context, state: State, clicked: MutableList<String>): View =
        VitaBridgeTodayFragment.buildEmptyStateCard(
            ctx,
            R.drawable.ic_vb_tab_today,
            state.title,
            state.subtitle,
            *state.actions.map { label -> label to { clicked += label } }.toTypedArray(),
        )

    private fun content(card: MaterialCardView): LinearLayout {
        assertEquals(1, card.childCount)
        return card.getChildAt(0) as LinearLayout
    }

    @Test
    fun allThreeStatesRenderTheSharedTwentyDpSurfaceCard() {
        val ctx = context()
        states(ctx).forEach { state ->
            val card = build(ctx, state, mutableListOf()) as MaterialCardView
            assertEquals(dp(ctx, 20).toFloat(), card.radius, 0.01f)
            assertEquals(dp(ctx, 2).toFloat(), card.cardElevation, 0.01f)
            assertEquals(ctx.getColor(R.color.vb_sheet), card.cardBackgroundColor.defaultColor)
            val rows = content(card)
            assertEquals(LinearLayout.VERTICAL, rows.orientation)
            assertEquals(Gravity.CENTER_HORIZONTAL, rows.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)
            assertEquals(dp(ctx, 20), rows.paddingLeft)
            assertEquals(dp(ctx, 20), rows.paddingRight)
            assertTrue("Scroll containers must never disable clipping", rows.clipChildren)
            assertTrue(rows.clipToPadding)
        }
    }

    @Test
    fun allThreeStatesRenderTheCenteredTealIconBadge() {
        val ctx = context()
        states(ctx).forEach { state ->
            val rows = content(build(ctx, state, mutableListOf()) as MaterialCardView)
            val badge = rows.getChildAt(0) as FrameLayout
            assertEquals(dp(ctx, 44), badge.layoutParams.width)
            assertEquals(dp(ctx, 44), badge.layoutParams.height)
            val background = badge.background as GradientDrawable
            assertEquals(GradientDrawable.OVAL, background.shape)
            assertEquals(ctx.getColor(R.color.vb_teal_tint), background.color!!.defaultColor)
            assertEquals(1, badge.childCount)
            val icon = badge.getChildAt(0) as ImageView
            assertEquals(dp(ctx, 22), icon.layoutParams.width)
            assertEquals(dp(ctx, 22), icon.layoutParams.height)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, icon.importantForAccessibility)
        }
    }

    @Test
    fun allThreeStatesRenderFifteenSpBoldTitleAndThirteenSpSubtitle() {
        val ctx = context()
        states(ctx).forEach { state ->
            val rows = content(build(ctx, state, mutableListOf()) as MaterialCardView)
            assertEquals(4, rows.childCount)
            val title = rows.getChildAt(1) as TextView
            val subtitle = rows.getChildAt(2) as TextView
            assertEquals(state.title, title.text.toString())
            assertEquals(15f, title.textSize / ctx.resources.displayMetrics.scaledDensity, 0.01f)
            assertEquals(Typeface.BOLD, title.typeface.style and Typeface.BOLD)
            assertEquals(ctx.getColor(R.color.vb_ink), title.currentTextColor)
            assertEquals(Gravity.CENTER_HORIZONTAL, title.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)
            assertEquals(state.subtitle, subtitle.text.toString())
            assertEquals(13f, subtitle.textSize / ctx.resources.displayMetrics.scaledDensity, 0.01f)
            assertEquals(ctx.getColor(R.color.vb_ink3), subtitle.currentTextColor)
            assertEquals(Gravity.CENTER_HORIZONTAL, subtitle.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)
        }
    }

    @Test
    fun allThreeStatesRenderTonalRowCapsulesThatInvokeTheirActions() {
        val ctx = context()
        states(ctx).forEach { state ->
            val clicked = mutableListOf<String>()
            val rows = content(build(ctx, state, clicked) as MaterialCardView)
            val actionRow = rows.getChildAt(3) as LinearLayout
            assertEquals(Gravity.CENTER_HORIZONTAL, actionRow.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)
            assertEquals(state.actions.size, actionRow.childCount)
            for (index in state.actions.indices) {
                val capsule = actionRow.getChildAt(index) as View
                assertNotNull(capsule.contentDescription)
                assertEquals(state.actions[index], capsule.contentDescription.toString())
                assertEquals(dp(ctx, 48), capsule.minimumHeight)
                val pill = VitaBridgeButtons.pillOf(capsule)
                assertEquals(state.actions[index], pill.text.toString())
                assertEquals(ctx.getColor(R.color.vb_button_tonal_ink), pill.currentTextColor)
                assertTrue(pill.background != null)
                capsule.performClick()
            }
            assertEquals(state.actions, clicked)
        }
    }
}
