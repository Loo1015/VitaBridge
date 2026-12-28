package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.widget.NestedScrollView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@Config(sdk = [24], application = GBTestApplication::class)
class VitaBridgeDiagnosticsActivityTest : TestBase() {

    @After
    fun tearDownDiagnostics() {
        VitaBridgeDiagnostics.resetForTesting(app)
    }

    private fun findClickableByText(root: View, text: String): View {
        val matches = ArrayList<View>()
        root.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT)
        assertTrue("Expected view with text '$text'", matches.isNotEmpty())
        matches.filterIsInstance<android.widget.Button>().firstOrNull()?.let { return it }
        matches.filterIsInstance<TextView>().firstOrNull { it.text.toString() == text }?.let { exact ->
            var candidate: View? = exact
            while (candidate != null) {
                if (candidate.isClickable) return candidate
                candidate = candidate.parent as? View
            }
            return exact
        }
        return matches.first()
    }

    private fun findEditTexts(root: View): List<EditText> {
        val result = ArrayList<EditText>()
        fun walk(v: View) {
            if (v is EditText) {
                result.add(v)
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
        return result
    }

    private fun isDescendantOf(view: View, ancestor: View): Boolean {
        var node: View? = view
        while (node != null) {
            if (node === ancestor) return true
            node = node.parent as? View
        }
        return false
    }

    private fun openEditScreen(controller: org.robolectric.android.controller.ActivityController<VitaBridgeDiagnosticsActivity>) {
        val activity = controller.get()
        val describeBtn = findClickableByText(activity.window.decorView, activity.getString(R.string.vb_diagnostics_describe))
        describeBtn.performClick()
    }

    @Test
    fun openingWithoutTargetShowsBothStartRecordingAndDescribeOptions() {
        val intent = Intent(app, VitaBridgeDiagnosticsActivity::class.java).apply {
            putExtra("pairing", false)
        }
        val controller = Robolectric.buildActivity(VitaBridgeDiagnosticsActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val startMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(
                startMatches,
                activity.getString(R.string.vb_diagnostics_start),
                View.FIND_VIEWS_WITH_TEXT,
            )
            assertTrue("Expected 'Start recording' button even when opened without a target device", startMatches.isNotEmpty())

            val describeMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(
                describeMatches,
                activity.getString(R.string.vb_diagnostics_describe),
                View.FIND_VIEWS_WITH_TEXT,
            )
            assertTrue("Expected 'Describe issue' button", describeMatches.isNotEmpty())

            val targetMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(
                targetMatches,
                activity.getString(R.string.vb_diagnostics_recording_target),
                View.FIND_VIEWS_WITH_TEXT,
            )
            assertTrue("Expected recording target picker row", targetMatches.isNotEmpty())

            // Clicking the start recording button starts a RECORDING session in pairing mode (no paired devices)
            val startBtn = startMatches.filterIsInstance<android.widget.Button>().first()
            startBtn.performClick()
            val snap = VitaBridgeDiagnostics.snapshot(app)
            assertEquals(VitaBridgeDiagnostics.Phase.RECORDING, snap.phase)
            assertTrue("Expected pairing target when no devices are paired", snap.pairing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun editScreenDocksPreviewButtonInStickyFooterOutsideScrollView() {
        val controller = Robolectric.buildActivity(VitaBridgeDiagnosticsActivity::class.java).setup()
        try {
            val activity = controller.get()
            openEditScreen(controller)

            val contentFrame = activity.findViewById<FrameLayout>(android.R.id.content)
            val coordinator = contentFrame.getChildAt(0) as CoordinatorLayout
            val scrollView = coordinator.getChildAt(1) as NestedScrollView
            val footerBar = coordinator.getChildAt(coordinator.childCount - 1)
            assertEquals(View.VISIBLE, footerBar.visibility)

            val previewBtn = findClickableByText(
                activity.window.decorView,
                activity.getString(R.string.vb_diagnostics_preview),
            )
            assertTrue("Preview button must live in sticky footer", isDescendantOf(previewBtn, footerBar))
            assertFalse("Preview button must not be buried inside NestedScrollView", isDescendantOf(previewBtn, scrollView))

            footerBar.layout(0, 0, 1080, 144)
            val lp = scrollView.layoutParams as ViewGroup.MarginLayoutParams
            assertEquals(144, lp.bottomMargin)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun editScreenEmptyDescriptionShowsInlineErrorFocusesAndClearsOnInput() {
        val controller = Robolectric.buildActivity(VitaBridgeDiagnosticsActivity::class.java).setup()
        try {
            val activity = controller.get()
            openEditScreen(controller)

            val fields = findEditTexts(activity.window.decorView)
            assertTrue("Expected model, description, email fields", fields.size >= 3)
            val descriptionField = fields[1]

            val previewBtn = findClickableByText(
                activity.window.decorView,
                activity.getString(R.string.vb_diagnostics_preview),
            )
            previewBtn.performClick()

            val errorMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(
                errorMatches,
                activity.getString(R.string.vb_diagnostics_description_required),
                View.FIND_VIEWS_WITH_TEXT,
            )
            val errorView = errorMatches.filterIsInstance<TextView>().firstOrNull()
            assertNotNull("Expected inline description error view", errorView)
            assertEquals(View.VISIBLE, errorView!!.visibility)
            assertTrue("Description field must receive focus on validation error", descriptionField.hasFocus())

            val sendMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(
                sendMatches,
                activity.getString(R.string.vb_diagnostics_send),
                View.FIND_VIEWS_WITH_TEXT,
            )
            assertTrue("Must remain on edit screen when description is blank", sendMatches.isEmpty())

            descriptionField.setText("Band disconnected during sync")
            assertEquals(View.GONE, errorView.visibility)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun editScreenInvalidEmailShowsInlineErrorAndValidFormAdvancesToPreview() {
        val controller = Robolectric.buildActivity(VitaBridgeDiagnosticsActivity::class.java).setup()
        try {
            val activity = controller.get()
            openEditScreen(controller)

            val fields = findEditTexts(activity.window.decorView)
            val descriptionField = fields[1]
            val emailField = fields[2]
            descriptionField.setText("Alarms failed to sync after upgrade")
            emailField.setText("invalid-email")

            val previewBtn = findClickableByText(
                activity.window.decorView,
                activity.getString(R.string.vb_diagnostics_preview),
            )
            previewBtn.performClick()

            val errorMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(
                errorMatches,
                activity.getString(R.string.vb_diagnostics_email_invalid),
                View.FIND_VIEWS_WITH_TEXT,
            )
            val errorView = errorMatches.filterIsInstance<TextView>().firstOrNull()
            assertNotNull("Expected inline email error view", errorView)
            assertEquals(View.VISIBLE, errorView!!.visibility)
            assertTrue("Email field must receive focus on validation error", emailField.hasFocus())

            emailField.setText("user@example.com")
            assertEquals(View.GONE, errorView.visibility)
            previewBtn.performClick()

            val sendMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(
                sendMatches,
                activity.getString(R.string.vb_diagnostics_send),
                View.FIND_VIEWS_WITH_TEXT,
            )
            assertTrue("Expected preview screen with Send button after valid submission", sendMatches.isNotEmpty())

            val contentFrame = activity.findViewById<FrameLayout>(android.R.id.content)
            val coordinator = contentFrame.getChildAt(0) as CoordinatorLayout
            val scrollView = coordinator.getChildAt(1) as NestedScrollView
            val footerBar = coordinator.getChildAt(coordinator.childCount - 1)
            assertEquals(View.GONE, footerBar.visibility)
            assertEquals(0, (scrollView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
