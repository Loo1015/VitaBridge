package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.content.Intent
import android.view.View
import android.widget.TextView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.After
import org.junit.Assert.assertEquals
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
}
