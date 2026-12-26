package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.view.View
import android.widget.LinearLayout
import com.google.android.material.appbar.AppBarLayout
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@Config(sdk = [24], application = GBTestApplication::class)
class VitaBridgeEnergyDetailActivityTest : TestBase() {

    @Test
    fun energyDetailUsesInlineDateStepperAppBarCalendarAndThreePeriodTabs() {
        val today = LocalDate.now(ZoneId.systemDefault())
        val controller = Robolectric.buildActivity(VitaBridgeEnergyDetailActivity::class.java).setup()
        try {
            val activity = controller.get()
            // Unified 3-segment period control (Week | Month | Year)
            assertEquals(3, activity.periodControl?.segments?.size)
            assertFalse("Next day must be disabled on today", activity.dateStepper.nextButton.isEnabled)
            assertEquals(
                VitaBridgeInlineDateStepper.formatDate(activity, today, today),
                activity.dateStepper.dateLabel.text.toString(),
            )

            // Calendar button lives in the AppBarLayout header (no standalone top date bar)
            val calMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(
                calMatches,
                activity.getString(R.string.vb_cd_show_calendar),
                View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION,
            )
            assertEquals(1, calMatches.size)
            var p = calMatches.single().parent
            var insideAppBar = false
            while (p != null) {
                if (p is AppBarLayout) {
                    insideAppBar = true
                    break
                }
                p = p.parent
            }
            assertTrue("Calendar button must live in the top AppBarLayout", insideAppBar)

            // Layout order: dayContainer is index 0 directly under content, above periodControlView & periodContainer
            val parent = activity.dayContainer.parent as LinearLayout
            assertEquals(0, parent.indexOfChild(activity.dayContainer))
            assertTrue(parent.indexOfChild(activity.dayContainer) < parent.indexOfChild(activity.periodControlView))
            assertTrue(parent.indexOfChild(activity.periodControlView) < parent.indexOfChild(activity.periodContainer))

            // Previous day button steps backward and enables next day
            activity.dateStepper.prevButton.performClick()
            assertTrue("Next day must be enabled after stepping to yesterday", activity.dateStepper.nextButton.isEnabled)
            val yesterday = today.minusDays(1)
            assertEquals(
                VitaBridgeInlineDateStepper.formatDate(activity, yesterday, today),
                activity.dateStepper.dateLabel.text.toString(),
            )
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
