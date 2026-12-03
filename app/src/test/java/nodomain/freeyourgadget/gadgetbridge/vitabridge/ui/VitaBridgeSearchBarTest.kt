package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeSearchBarTest {
    private val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    @Test
    fun usesCanonicalPillAndInputGeometry() {
        val search = VitaBridgeSearchBar.create(context, "Search")
        val row = search.card.getChildAt(0) as LinearLayout
        val icon = row.getChildAt(0)

        assertEquals(48, search.card.layoutParams.height)
        assertEquals(24f, search.card.radius, 0.01f)
        assertEquals(2f, search.card.cardElevation, 0.01f)
        assertEquals(context.getColor(R.color.vb_sheet), search.card.cardBackgroundColor.defaultColor)
        assertEquals(16, row.paddingStart)
        assertEquals(8, row.paddingEnd)
        assertEquals(18, icon.layoutParams.width)
        assertEquals(18, icon.layoutParams.height)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, icon.importantForAccessibility)
        assertEquals(14f, search.input.textSize, 0.01f)
        assertEquals(48, search.input.minHeight)
        assertEquals(10, (search.input.layoutParams as LinearLayout.LayoutParams).marginStart)
        assertEquals(EditorInfo.IME_ACTION_SEARCH, search.input.imeOptions)
        assertNull(search.input.background)
    }

    @Test
    fun clearingTheQueryHidesTheButtonAndNotifiesListeners() {
        val search = VitaBridgeSearchBar.create(context, "Search")
        val changes = mutableListOf<String>()
        search.onQueryChanged { changes += it }

        assertEquals(View.GONE, search.clearButton.visibility)
        assertEquals(48, search.clearButton.layoutParams.width)
        assertEquals(48, search.clearButton.layoutParams.height)
        assertEquals(context.getText(R.string.vb_dialog_clear_input), search.clearButton.contentDescription)

        search.input.setText("Watch")
        assertEquals(View.VISIBLE, search.clearButton.visibility)
        search.card.measure(
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(48, View.MeasureSpec.EXACTLY),
        )
        assertEquals(48, search.clearButton.measuredHeight)

        assertTrue(search.clearButton.performClick())
        assertEquals("", search.input.text.toString())
        assertEquals(View.GONE, search.clearButton.visibility)
        assertEquals(listOf("Watch", ""), changes)
    }
}
