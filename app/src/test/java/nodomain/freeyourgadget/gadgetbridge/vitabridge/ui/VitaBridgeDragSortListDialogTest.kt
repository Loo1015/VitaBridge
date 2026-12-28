/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewParent
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.mobeta.android.dslv.DragSortListPreference
import com.mobeta.android.dslv.DragSortListPreferenceFragment
import com.mobeta.android.dslv.DragSortListView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.dialogs.MaterialListPreferenceDialogFragment
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeDragSortListDialogTest : TestBase() {

    private val repoRoot: File = locateRepoRoot()

    class HostActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.GadgetbridgeTheme)
            super.onCreate(savedInstanceState)
        }
    }

    class TestPrefFragment : PreferenceFragmentCompat() {
        lateinit var dragSortPref: DragSortListPreference
        lateinit var listPref: ListPreference

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            val context = preferenceManager.context
            val screen = preferenceManager.createPreferenceScreen(context)

            dragSortPref = DragSortListPreference(context, null).apply {
                key = KEY_DISPLAY_ITEMS
                title = "Display items"
                dialogTitle = "Display items"
                entries = arrayOf("Workout", "Stats", "Calendar", "Heart rate")
                entryValues = arrayOf("workout", "stats", "calendar", "hr")
                value = "calendar,workout"
            }
            screen.addPreference(dragSortPref)

            listPref = ListPreference(context).apply {
                key = KEY_SINGLE_CHOICE
                title = "Language"
                dialogTitle = "Language"
                entries = arrayOf("English", "Chinese")
                entryValues = arrayOf("en", "zh")
                value = "en"
            }
            screen.addPreference(listPref)

            preferenceScreen = screen
        }

        override fun onDisplayPreferenceDialog(preference: Preference) {
            val dialogFragment: DialogFragment = when (preference) {
                is DragSortListPreference -> DragSortListPreferenceFragment()
                is ListPreference -> MaterialListPreferenceDialogFragment.newInstance(preference.key)
                else -> {
                    super.onDisplayPreferenceDialog(preference)
                    return
                }
            }
            dialogFragment.arguments = Bundle(1).apply { putString("key", preference.key) }
            @Suppress("DEPRECATION")
            dialogFragment.setTargetFragment(this, 0)
            dialogFragment.show(parentFragmentManager, "androidx.preference.PreferenceFragment.DIALOG")
        }
    }

    private fun setupHost(initialDragSortValue: String? = "calendar,workout"): Pair<HostActivity, TestPrefFragment> {
        val activity = Robolectric.buildActivity(HostActivity::class.java).setup().get()
        val prefFragment = TestPrefFragment()
        activity.supportFragmentManager.beginTransaction()
            .add(android.R.id.content, prefFragment, "prefs")
            .commitNow()
        prefFragment.dragSortPref.value = initialDragSortValue
        return activity to prefFragment
    }

    private fun showDialog(activity: HostActivity, prefFragment: TestPrefFragment, pref: Preference): Pair<DialogFragment, AlertDialog> {
        prefFragment.onDisplayPreferenceDialog(pref)
        activity.supportFragmentManager.executePendingTransactions()
        shadowOf(Looper.getMainLooper()).idle()
        val df = activity.supportFragmentManager.findFragmentByTag("androidx.preference.PreferenceFragment.DIALOG") as DialogFragment
        val dialog = df.dialog as AlertDialog
        assertNotNull(dialog)
        return df to dialog
    }

    @Test
    fun dragSortDialogRestoresCheckedItemsTogglesReordersAndSaves() {
        val (activity, prefFragment) = setupHost("calendar,workout")
        var listenerValue: Array<CharSequence>? = null
        @Suppress("UNCHECKED_CAST")
        prefFragment.dragSortPref.setOnPreferenceChangeListener { _, newValue ->
            listenerValue = newValue as Array<CharSequence>
            true
        }

        val (df, dialog) = showDialog(activity, prefFragment, prefFragment.dragSortPref)
        assertTrue(df is DragSortListPreferenceFragment)

        val listView = requireNotNull(dialog.findViewById<DragSortListView>(android.R.id.list)) {
            "DragSortListView must be inflated"
        }
        assertNotNull(dialog.getButton(DialogInterface.BUTTON_POSITIVE))
        assertNotNull(dialog.getButton(DialogInterface.BUTTON_NEGATIVE))

        if (VitaBridgeUiMode.isEnabled()) {
            assertTrue("DragSortListView must clip ripple to rounded outline", listView.clipToOutline)
            assertEquals(ViewOutlineProvider.BACKGROUND, listView.outlineProvider)
            val borderContainer = listView.parent as View
            assertTrue("Outer border container must clip to rounded outline", borderContainer.clipToOutline)
            assertEquals(ViewOutlineProvider.BACKGROUND, borderContainer.outlineProvider)
        }

        var ancestor: ViewParent? = listView.parent
        while (ancestor != null) {
            assertFalse("DragSortListView must not be wrapped inside ScrollView", ancestor is ScrollView)
            ancestor = ancestor.parent
        }

        assertEquals(4, listView.adapter.count)
        assertEquals("Calendar", listView.adapter.getItem(0))
        assertEquals("Workout", listView.adapter.getItem(1))
        assertEquals("Stats", listView.adapter.getItem(2))
        assertEquals("Heart rate", listView.adapter.getItem(3))
        assertTrue(listView.isItemChecked(0))
        assertTrue(listView.isItemChecked(1))
        assertFalse(listView.isItemChecked(2))
        assertFalse(listView.isItemChecked(3))

        // Uncheck Workout (1) and check Stats (2), then simulate drag of Stats (2) -> top (0)
        listView.setItemChecked(1, false)
        listView.setItemChecked(2, true)
        val dropListener = DragSortListView::class.java.getDeclaredField("mDropListener").apply {
            isAccessible = true
        }.get(listView) as DragSortListView.DropListener
        dropListener.drop(2, 0)

        dialog.getButton(DialogInterface.BUTTON_POSITIVE)!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("stats,calendar", prefFragment.dragSortPref.value)
        assertNotNull(listenerValue)
        assertArrayEquals(arrayOf<CharSequence>("stats", "calendar"), listenerValue)
    }

    @Test
    fun dragSortDialogCancelLeavesValueUnchangedAndSkipsListener() {
        val (activity, prefFragment) = setupHost("calendar,workout")
        var listenerCalls = 0
        prefFragment.dragSortPref.setOnPreferenceChangeListener { _, _ ->
            listenerCalls++
            true
        }

        val (_, dialog) = showDialog(activity, prefFragment, prefFragment.dragSortPref)
        val listView = dialog.findViewById<DragSortListView>(android.R.id.list)!!
        listView.setItemChecked(0, false)
        listView.setItemChecked(3, true)

        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("calendar,workout", prefFragment.dragSortPref.value)
        assertEquals(0, listenerCalls)
    }

    @Test
    fun dragSortDialogHandlesNullInitialValueWithoutCrashing() {
        val (activity, prefFragment) = setupHost(null)
        val (_, dialog) = showDialog(activity, prefFragment, prefFragment.dragSortPref)
        val listView = dialog.findViewById<DragSortListView>(android.R.id.list)!!
        assertEquals(4, listView.adapter.count)
        for (i in 0 until 4) {
            assertFalse(listView.isItemChecked(i))
        }

        listView.setItemChecked(2, true) // Calendar
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("calendar", prefFragment.dragSortPref.value)
    }

    @Test
    fun regularListPreferenceStillUsesVitaBridgeSingleChoiceDialog() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val (activity, prefFragment) = setupHost()
        val (df, dialog) = showDialog(activity, prefFragment, prefFragment.listPref)
        assertTrue(df is MaterialListPreferenceDialogFragment)
        assertFalse(df is DragSortListPreferenceFragment)
        assertNull("Single-choice dialog must not inflate DragSortListView", dialog.findViewById<View>(android.R.id.list))

        val chineseRow = findClickableRowByText(dialog.window!!.decorView, "Chinese")
        assertNotNull("Expected Chinese option row in VitaBridge single-choice dialog", chineseRow)
        chineseRow!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("zh", prefFragment.listPref.value)
    }

    class StyledTestPrefFragment : AbstractPreferenceFragment() {
        lateinit var dragSortPref: DragSortListPreference

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            val context = preferenceManager.context
            val screen = preferenceManager.createPreferenceScreen(context)
            val category = PreferenceCategory(context).apply {
                key = "vb_test_cat"
                title = "Display"
            }
            screen.addPreference(category)

            dragSortPref = DragSortListPreference(context, null).apply {
                key = KEY_DISPLAY_ITEMS
                title = "Display items"
                dialogTitle = "Display items"
                summary = "Choose items"
                entries = arrayOf("Workout", "Stats", "Calendar", "Heart rate")
                entryValues = arrayOf("workout", "stats", "calendar", "hr")
                value = "calendar,workout"
            }
            category.addPreference(dragSortPref)

            category.addPreference(
                Preference(context).apply {
                    key = "sibling_pref"
                    title = "Shortcuts"
                    summary = "Manage shortcuts"
                },
            )

            preferenceScreen = screen
        }
    }

    @Test
    fun confirmingDragSortPreferencePreservesStyledRowBackgroundAndOutline() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val activity = Robolectric.buildActivity(HostActivity::class.java).setup().get()
        val prefFragment = StyledTestPrefFragment()
        activity.supportFragmentManager.beginTransaction()
            .add(android.R.id.content, prefFragment, "styled_prefs")
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val rv = prefFragment.listView
        rv.measure(
            MeasureSpec.makeMeasureSpec(360, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(720, MeasureSpec.EXACTLY),
        )
        rv.layout(0, 0, 360, 720)

        fun assertDisplayItemsRowStyled() {
            val row = findRowByTitle(rv, "Display items")
            assertNotNull("Expected 'Display items' row in RecyclerView", row)
            assertEquals(View.VISIBLE, row!!.visibility)
            assertEquals(1f, row.alpha, 0.001f)
            assertTrue(
                "Row background must stay GradientDrawable after rebind, was ${row.background?.javaClass?.simpleName}",
                row.background is GradientDrawable,
            )
            assertTrue("Row must keep clipToOutline enabled", row.clipToOutline)
            val outline = Outline()
            row.background.getOutline(outline)
            assertFalse("Row outline must not be empty (otherwise HWUI clips row invisible)", outline.isEmpty)
            val title = row.findViewById<TextView>(android.R.id.title)
            assertNotNull(title)
            assertEquals(ContextCompat.getColor(row.context, R.color.vb_ink), title.currentTextColor)
        }

        assertDisplayItemsRowStyled()

        // Open dialog, toggle selection, confirm, and force a RecyclerView rebind + layout pass.
        prefFragment.onDisplayPreferenceDialog(prefFragment.dragSortPref)
        activity.supportFragmentManager.executePendingTransactions()
        shadowOf(Looper.getMainLooper()).idle()
        val df = activity.supportFragmentManager.findFragmentByTag("androidx.preference.PreferenceFragment.DIALOG") as DialogFragment
        val dialog = df.dialog as AlertDialog
        val listView = dialog.findViewById<DragSortListView>(android.R.id.list)!!
        listView.setItemChecked(0, false)
        listView.setItemChecked(2, true)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        rv.measure(
            MeasureSpec.makeMeasureSpec(360, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(720, MeasureSpec.EXACTLY),
        )
        rv.layout(0, 0, 360, 720)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("workout,stats", prefFragment.dragSortPref.value)
        assertDisplayItemsRowStyled()
    }

    class HealthCardTestPrefFragment : AbstractPreferenceFragment() {
        lateinit var autoHrSwitch: SwitchPreferenceCompat
        lateinit var continuousHrSwitch: SwitchPreferenceCompat
        lateinit var highAlertPref: ListPreference
        lateinit var lowAlertPref: ListPreference

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            val context = preferenceManager.context
            val screen = preferenceManager.createPreferenceScreen(context)
            val category = PreferenceCategory(context).apply {
                key = "vb_hr_cat"
                title = "Heart rate monitoring"
            }
            screen.addPreference(category)

            autoHrSwitch = SwitchPreferenceCompat(context).apply {
                key = "heartrate_automatic_enable"
                title = "Auto HR"
                isChecked = true
            }
            category.addPreference(autoHrSwitch)

            continuousHrSwitch = SwitchPreferenceCompat(context).apply {
                key = "heartrate_continuous_enable"
                title = "Continuous HR"
                isChecked = false
            }
            category.addPreference(continuousHrSwitch)

            highAlertPref = ListPreference(context).apply {
                key = "pref_huawei_heart_rate_high_alert"
                title = "High HR alert"
                entries = arrayOf("Off", "100 bpm", "120 bpm")
                entryValues = arrayOf("0", "100", "120")
                value = "0"
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
            }
            category.addPreference(highAlertPref)

            lowAlertPref = ListPreference(context).apply {
                key = "pref_huawei_heart_rate_low_alert"
                title = "Low HR alert"
                entries = arrayOf("Off", "40 bpm", "50 bpm")
                entryValues = arrayOf("0", "40", "50")
                value = "0"
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
            }
            category.addPreference(lowAlertPref)

            preferenceScreen = screen
            continuousHrSwitch.dependency = "heartrate_automatic_enable"
            highAlertPref.dependency = "heartrate_automatic_enable"
            lowAlertPref.dependency = "heartrate_automatic_enable"
        }
    }

    @Test
    fun healthCardInPlaceRebindsAndOutlineFallbackNeverClipRowsInvisible() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val activity = Robolectric.buildActivity(HostActivity::class.java).setup().get()
        val prefFragment = HealthCardTestPrefFragment()
        activity.supportFragmentManager.beginTransaction()
            .add(android.R.id.content, prefFragment, "health_prefs")
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val rv = prefFragment.listView
        fun measureAndLayout() {
            rv.measure(
                MeasureSpec.makeMeasureSpec(360, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(720, MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 360, 720)
            shadowOf(Looper.getMainLooper()).idle()
        }
        measureAndLayout()

        fun assertAllRowsVisibleAndNonEmptyOutline(expectedMiddleClipToOutline: Boolean) {
            val titles = listOf("Auto HR", "Continuous HR", "High HR alert", "Low HR alert")
            titles.forEachIndexed { idx, title ->
                val row = findRowByTitle(rv, title)
                assertNotNull("Missing row '$title'", row)
                row!!
                assertEquals("Row '$title' must stay VISIBLE", View.VISIBLE, row.visibility)
                assertEquals("Row '$title' must stay opaque", 1f, row.alpha, 0.001f)
                assertTrue(
                    "Row '$title' background must be GradientDrawable, was ${row.background?.javaClass?.simpleName}",
                    row.background is GradientDrawable,
                )
                val isMiddle = idx == 1 || idx == 2
                if (isMiddle) {
                    assertEquals(
                        "Middle row '$title' clipToOutline mismatch",
                        expectedMiddleClipToOutline,
                        row.clipToOutline,
                    )
                } else {
                    assertTrue("Edge row '$title' should clip rounded corners", row.clipToOutline)
                }
                val outline = Outline()
                row.outlineProvider.getOutline(row, outline)
                assertFalse("Row '$title' outline must never be empty", outline.isEmpty)
            }
        }

        assertAllRowsVisibleAndNonEmptyOutline(expectedMiddleClipToOutline = false)

        // Simulate changing the middle ListPreference value (Issue #15 trigger).
        prefFragment.highAlertPref.value = "120"
        measureAndLayout()
        assertAllRowsVisibleAndNonEmptyOutline(expectedMiddleClipToOutline = false)

        // Simulate toggling the controlling SwitchPreferenceCompat (dependency in-place rebind).
        prefFragment.autoHrSwitch.isChecked = false
        measureAndLayout()
        assertEquals(0.42f, findRowByTitle(rv, "High HR alert")!!.alpha, 0.001f)
        prefFragment.autoHrSwitch.isChecked = true
        measureAndLayout()
        assertAllRowsVisibleAndNonEmptyOutline(expectedMiddleClipToOutline = false)

        // Defense-in-depth: even if a rounded row's background is forcibly replaced with a
        // mask-only RippleDrawable or null, SafeRoundedRowOutlineProvider never emits an empty outline.
        val firstRow = findRowByTitle(rv, "Auto HR")!!
        assertTrue(firstRow.clipToOutline)
        val maskOnlyRipple = RippleDrawable(
            ColorStateList.valueOf(Color.LTGRAY),
            null,
            GradientDrawable().apply { setColor(Color.WHITE) },
        )
        firstRow.background = maskOnlyRipple
        val rippleOutline = Outline()
        firstRow.outlineProvider.getOutline(firstRow, rippleOutline)
        assertFalse("Fallback outline must stay non-empty with mask-only RippleDrawable", rippleOutline.isEmpty)

        firstRow.background = null
        val nullBgOutline = Outline()
        firstRow.outlineProvider.getOutline(firstRow, nullBgOutline)
        assertFalse("Fallback outline must stay non-empty with null background", nullBgOutline.isEmpty)
    }

    @Test
    fun adapterReplacementKeepsSiblingCornerRestylingAndHighlightRestoresRoundedSheet() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val activity = Robolectric.buildActivity(HostActivity::class.java).setup().get()
        val prefFragment = HealthCardTestPrefFragment()
        activity.supportFragmentManager.beginTransaction()
            .add(android.R.id.content, prefFragment, "replace_prefs")
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val rv = prefFragment.listView
        fun measureAndLayout() {
            rv.measure(
                MeasureSpec.makeMeasureSpec(360, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(720, MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 360, 720)
            shadowOf(Looper.getMainLooper()).idle()
        }

        // Replace PreferenceScreen after onViewCreated() so a new adapter instance is attached.
        val replacementCtx = prefFragment.preferenceManager.context
        val newScreen = prefFragment.preferenceManager.createPreferenceScreen(replacementCtx)
        val cat = PreferenceCategory(replacementCtx).apply {
            key = "new_cat"
            title = "Group"
        }
        val first = Preference(replacementCtx).apply {
            key = "p_first"
            title = "First"
        }
        val second = Preference(replacementCtx).apply {
            key = "p_second"
            title = "Second"
        }
        newScreen.addPreference(cat)
        cat.addPreference(first)
        cat.addPreference(second)
        prefFragment.preferenceScreen = newScreen
        measureAndLayout()

        val firstRowBefore = findRowByTitle(rv, "First")!!
        assertTrue(firstRowBefore.clipToOutline)
        val secondRowBefore = findRowByTitle(rv, "Second")!!
        assertTrue(secondRowBefore.clipToOutline)

        // Hide the last row; the first row becomes single-row card with rounded bottom corners.
        second.isVisible = false
        measureAndLayout()
        val firstBg = findRowByTitle(rv, "First")!!.background as GradientDrawable
        assertTrue("Single remaining row should have rounded bottom corners", firstBg.cornerRadii!![4] > 0f)

        // Highlight row via VitaBridgePreferenceStyler.highlightRow and confirm safe restoration.
        val firstPos = rv.getChildAdapterPosition(findRowByTitle(rv, "First")!!)
        assertTrue(VitaBridgePreferenceStyler.highlightRow(prefFragment, firstPos))
        val highlightedBg = findRowByTitle(rv, "First")!!.background
        assertTrue("Highlighted row must keep GradientDrawable background", highlightedBg is GradientDrawable)

        shadowOf(Looper.getMainLooper()).idleFor(1100L, java.util.concurrent.TimeUnit.MILLISECONDS)
        measureAndLayout()
        val restoredBg = findRowByTitle(rv, "First")!!.background as GradientDrawable
        assertEquals(
            ContextCompat.getColor(rv.context, R.color.vb_sheet),
            restoredBg.color!!.defaultColor,
        )
    }

    @Test
    fun groupedCardDecorationSyncsDividerAlphaTranslationAndGap() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val activity = Robolectric.buildActivity(HostActivity::class.java).setup().get()
        val prefFragment = HealthCardTestPrefFragment()
        activity.supportFragmentManager.beginTransaction()
            .add(android.R.id.content, prefFragment, "divider_prefs")
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()

        val rv = prefFragment.listView
        rv.measure(
            MeasureSpec.makeMeasureSpec(360, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(720, MeasureSpec.EXACTLY),
        )
        rv.layout(0, 0, 360, 720)
        shadowOf(Looper.getMainLooper()).idle()

        val animator = rv.itemAnimator as SimpleItemAnimator
        assertFalse(animator.supportsChangeAnimations)
        assertEquals(160L, animator.moveDuration)
        assertEquals(140L, animator.addDuration)
        assertEquals(120L, animator.removeDuration)

        val row0 = findRowByTitle(rv, "Auto HR")!!
        val row1 = findRowByTitle(rv, "Continuous HR")!!
        val decoration = (0 until rv.itemDecorationCount)
            .map { rv.getItemDecorationAt(it) }
            .first { it.javaClass.simpleName == "GroupedCardDecoration" }
        val baseAlpha = Color.alpha(ContextCompat.getColor(rv.context, R.color.vb_hair))

        fun captureDividers(): List<Triple<Float, Float, Int>> {
            val drawn = mutableListOf<Triple<Float, Float, Int>>()
            val canvas = object : Canvas() {
                override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
                    drawn += Triple(top, bottom, paint.alpha)
                }
            }
            decoration.onDrawOver(canvas, rv, RecyclerView.State())
            return drawn
        }

        // 1. Steady state
        row0.alpha = 1f
        row1.alpha = 1f
        row0.translationY = 0f
        row1.translationY = 0f
        val steady = captureDividers().find { kotlin.math.abs(it.second - row0.bottom.toFloat()) <= 1f }
        assertNotNull("Expected divider below row0 in steady state", steady)
        assertEquals(baseAlpha, steady!!.third)

        // 2. Expanding hidden row (row1.alpha = 0f): no divider drawn for row0
        row1.alpha = 0f
        val hidden = captureDividers().find { kotlin.math.abs(it.second - row0.bottom.toFloat()) <= 1f }
        assertNull("Must not draw divider while next row alpha is 0", hidden)

        // 3. Half-faded expanding row (row1.alpha = 0.5f): divider alpha scaled
        row1.alpha = 0.5f
        val half = captureDividers().find { kotlin.math.abs(it.second - row0.bottom.toFloat()) <= 1f }
        assertNotNull("Expected divider below row0 when next row alpha is 0.5", half)
        val expectedHalf = (baseAlpha * 0.5f).toInt()
        assertTrue(
            "Expected divider alpha near $expectedHalf, got ${half!!.third}",
            kotlin.math.abs(half.third - expectedHalf) <= 1,
        )

        // 4. Translated sliding card
        row0.alpha = 1f
        row1.alpha = 1f
        row0.translationY = 24f
        row1.translationY = 24f
        val translated = captureDividers().find { kotlin.math.abs(it.second - (row0.bottom + 24f)) <= 1f }
        assertNotNull("Expected divider to follow row0 translationY", translated)

        // 5. Collapsing gap
        row0.translationY = 0f
        row1.translationY = 48f
        val gapped = captureDividers().find { kotlin.math.abs(it.second - row0.bottom.toFloat()) <= 1f }
        assertNull("Must not draw orphan divider when rows are separated", gapped)
    }

    @Test
    fun dragSortLayoutOverridesPreserveIdsAndRespectDesignSystemGuards() {
        val checks = mapOf(
            "sort_list_array_dialog_preference.xml" to setOf("list"),
            "list_item_checkable.xml" to setOf("text", "drag_handle"),
        )
        for ((name, requiredIds) in checks) {
            val file = File(repoRoot, "app/src/vitabridge/res/layout/$name")
            assertTrue("Missing override layout: $file", file.isFile)
            val text = file.readText()
            assertFalse("$name must not contain @color/vb_teal", Regex("""@color/vb_teal\b""").containsMatchIn(text))
            assertFalse("$name must not contain ?attr/accent_color", text.contains("?attr/accent_color"))
            assertFalse("$name must not set clipChildren=\"false\"", text.contains("clipChildren=\"false\""))

            val doc = DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(file)
                .apply { documentElement.normalize() }
            val ids = collectIds(doc.documentElement)
            val missing = requiredIds - ids
            assertTrue("$name missing IDs: $missing", missing.isEmpty())
        }

        val listLayout = File(repoRoot, "app/src/vitabridge/res/layout/sort_list_array_dialog_preference.xml").readText()
        assertTrue(listLayout.contains("@drawable/vb_bg_dialog_options_inner"))
        assertTrue(listLayout.contains("@drawable/vb_drag_sort_list_selector"))

        val itemLayout = File(repoRoot, "app/src/vitabridge/res/layout/list_item_checkable.xml").readText()
        assertTrue(itemLayout.contains("@drawable/vb_checkbox_drag_sort"))
        assertFalse(itemLayout.contains("listChoiceIndicatorMultiple"))

        val newDrawables = listOf(
            "vb_bg_dialog_options_inner.xml",
            "vb_drag_sort_list_selector.xml",
            "vb_checkbox_drag_sort.xml",
            "vb_checkbox_drag_sort_checked.xml",
            "vb_checkbox_drag_sort_unchecked.xml",
        )
        for (name in newDrawables) {
            val drawableFile = File(repoRoot, "app/src/vitabridge/res/drawable/$name")
            assertTrue("Missing drawable: $drawableFile", drawableFile.isFile)
            val text = drawableFile.readText()
            assertFalse("$name must not contain @color/vb_teal", Regex("""@color/vb_teal\b""").containsMatchIn(text))
            assertFalse("$name must not contain ?attr/accent_color", text.contains("?attr/accent_color"))
        }
    }

    private fun findRowByTitle(root: View, titleText: String): View? {
        if (root is ViewGroup) {
            val title = root.findViewById<TextView>(android.R.id.title)
            if (title != null && title.text?.toString() == titleText) {
                return root
            }
            for (i in 0 until root.childCount) {
                findRowByTitle(root.getChildAt(i), titleText)?.let { return it }
            }
        }
        return null
    }

    private fun findClickableRowByText(root: View, text: String): View? {
        if (root.isClickable && root.createAccessibilityNodeInfo().text?.toString() == text) {
            return root
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findClickableRowByText(root.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }

    private fun collectIds(element: Element, out: MutableSet<String> = linkedSetOf()): Set<String> {
        val raw = element.getAttributeNS("http://schemas.android.com/apk/res/android", "id")
        if (raw.startsWith("@+id/") || raw.startsWith("@id/") || raw.startsWith("@android:id/")) {
            out += raw.substringAfter('/')
        }
        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) collectIds(child, out)
        }
        return out
    }

    private companion object {
        const val KEY_DISPLAY_ITEMS = "display_items_sortable"
        const val KEY_SINGLE_CHOICE = "language"

        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            throw IllegalStateException("Could not locate VitaBridge repo root from ${System.getProperty("user.dir")}")
        }
    }
}
