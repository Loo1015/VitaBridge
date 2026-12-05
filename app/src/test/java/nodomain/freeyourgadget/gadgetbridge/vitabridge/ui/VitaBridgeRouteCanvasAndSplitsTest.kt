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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.units.Length
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackLoadResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSample
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeTrackAnalytics
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Instant

@Config(sdk = [24], application = GBTestApplication::class, qualifiers = "mdpi")
class VitaBridgeRouteCanvasAndSplitsTest : TestBase() {

    @After
    fun restoreLanguage() {
        GBApplication.setLanguage("default")
    }

    @Test
    fun routeCanvasMeasuresLayoutsAndDrawsAcrossAllEdgeCases() {
        val ctx = ContextThemeWrapper(app, R.style.GadgetbridgeTheme)
        val view = VitaBridgeRouteCanvasView(ctx)
        val wSpec = View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(212, View.MeasureSpec.EXACTLY)

        val cases = listOf<TrackSummary?>(
            null,
            TrackSummary(
                rawPointCount = 0,
                validPoints = emptyList(),
                simplifiedPoints = emptyList(),
                totalDistanceMeters = 0.0,
                movingDurationSeconds = 0,
                avgPaceSecPerKm = null,
                bestKmPaceSecPerKm = null,
                elevationGainMeters = 0.0,
                elevationLossMeters = 0.0,
                avgCadenceSpm = null,
                splits = emptyList(),
                minLat = 0.0,
                maxLat = 0.0,
                minLon = 0.0,
                maxLon = 0.0,
            ),
            // Single-point track
            VitaBridgeTrackAnalytics.analyze(
                listOf(TrackSample(lat = 59.9139, lon = 10.7522, elevationMeters = 25.0, timestampMs = 1_700_000_000_000L)),
            ),
            // Track without timestamps (solid vb_teal fallback)
            VitaBridgeTrackAnalytics.analyze(
                listOf(
                    TrackSample(lat = 31.2304, lon = 121.4737),
                    TrackSample(lat = 31.2340, lon = 121.4760),
                    TrackSample(lat = 31.2380, lon = 121.4800),
                ),
            ),
            // Normal multi-km track with pace variations, elevation, HR and km markers
            buildMultiKmTrackSummary(),
        )

        val bitmap = Bitmap.createBitmap(320, 212, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        for (summary in cases) {
            view.setTrackSummary(summary)
            view.measure(wSpec, hSpec)
            assertEquals(320, view.measuredWidth)
            assertEquals(212, view.measuredHeight)
            view.layout(0, 0, 320, 212)
            view.draw(canvas)
        }
        bitmap.recycle()
    }

    @Test
    fun mercatorProjectionAppliesCosMidLatCorrectionAndCleanScaleSteps() {
        val highLatSummary = VitaBridgeTrackAnalytics.analyze(
            listOf(
                TrackSample(lat = 60.000, lon = 10.000),
                TrackSample(lat = 60.010, lon = 10.020),
            ),
        )!!
        val proj = VitaBridgeRouteCanvasView.computeProjection(highLatSummary, 320f, 212f, 20f)
        assertFalse(proj.isDegenerate)
        assertEquals(0.5, proj.cosMid, 0.01)
        val dx = proj.projectX(10.020) - proj.projectX(10.000)
        val dy = proj.projectY(60.000) - proj.projectY(60.010)
        // At 60 deg N, 0.02 deg lon ~= 0.01 deg lat in meters, so dx and dy should match.
        assertEquals(dy, dx, 1.5f)
        assertTrue(proj.metersPerPx.isFinite() && proj.metersPerPx > 0.0)

        val step = VitaBridgeRouteCanvasView.chooseScaleBarStep(proj.metersPerPx, 56.0)
        assertNotNull(step)
        assertTrue(step in listOf(100.0, 200.0, 500.0, 1000.0))
    }

    @Test
    fun detailActivityRendersRouteAndSplitsInEnglishWithMinimum12SpText() {
        GBApplication.setLanguage("en")
        verifyDetailRouteAndSplitsForLocale(
            expectedRouteTitle = "Route",
            expectedSplitsTitle = "Per-km splits",
            expectedCadenceLabel = "Avg cadence",
            expectedBestPaceLabel = "Best pace",
        )
    }

    @Test
    fun detailActivityRendersRouteAndSplitsInSimplifiedChineseWithMinimum12SpText() {
        GBApplication.setLanguage("zh_CN")
        verifyDetailRouteAndSplitsForLocale(
            expectedRouteTitle = "运动轨迹",
            expectedSplitsTitle = "每公里分段配速",
            expectedCadenceLabel = "平均步频",
            expectedBestPaceLabel = "最佳配速",
        )
    }

    @Test
    fun consentRequiredDisplaysPromptAndCapsuleHidesCanvasAndTransitionsOnGrant() {
        GBApplication.setLanguage("en")
        val workout = workoutStub(hcRecordId = "hc-session-123")
        withDetailActivity(workout) { activity ->
            activity.applyTrackLoadResult(workout, TrackLoadResult.ConsentRequired("hc-session-123"))

            val routeCard = activity.findViewById<MaterialCardView>(R.id.vb_detail_route_card)
            val routeCanvas = activity.findViewById<VitaBridgeRouteCanvasView>(R.id.vb_detail_route_canvas)
            val consentBox = activity.findViewById<LinearLayout>(R.id.vb_detail_route_consent_container)
            val btnHost = activity.findViewById<FrameLayout>(R.id.vb_detail_route_consent_btn_host)
            val splitsCard = activity.findViewById<MaterialCardView>(R.id.vb_detail_splits_card)

            assertTrue(routeCard.isVisible)
            assertFalse(routeCanvas.isVisible)
            assertTrue(consentBox.isVisible)
            assertFalse(splitsCard.isVisible)
            assertEquals(1, btnHost.childCount)
            val pillText = VitaBridgeButtons.pillOf(btnHost.getChildAt(0)).text.toString()
            assertEquals(activity.getString(R.string.vb_workout_route_consent_btn), pillText)
            assertAllVisibleTextViewsAtLeast12Sp(activity.window.decorView, activity.resources.displayMetrics.scaledDensity)

            // Denying consent (null route) keeps the consent prompt intact.
            activity.handleConsentedExerciseRoute(null)
            assertTrue(consentBox.isVisible)
            assertFalse(routeCanvas.isVisible)

            // Granting consent transitions in-place to rendered route poster + splits.
            val t0 = Instant.parse("2026-11-28T08:00:00Z")
            val route = ExerciseRoute(
                listOf(
                    ExerciseRoute.Location(time = t0, latitude = 31.230400, longitude = 121.473700, altitude = Length.meters(10.0)),
                    ExerciseRoute.Location(time = t0.plusSeconds(300), latitude = 31.239393, longitude = 121.473700, altitude = Length.meters(22.0)),
                    ExerciseRoute.Location(time = t0.plusSeconds(450), latitude = 31.243890, longitude = 121.473700, altitude = Length.meters(20.0)),
                ),
            )
            activity.handleConsentedExerciseRoute(route)
            Shadows.shadowOf(activity.mainLooper).idle()
            Thread.sleep(100)
            Shadows.shadowOf(activity.mainLooper).idle()

            assertTrue(routeCard.isVisible)
            assertTrue(routeCanvas.isVisible)
            assertFalse(consentBox.isVisible)
            assertTrue(splitsCard.isVisible)
            assertEquals(2, activity.findViewById<LinearLayout>(R.id.vb_detail_splits_rows).childCount / 2 + 1)
        }
    }

    @Test
    fun unavailableTrackKeepsRouteAndSplitsCardsGone() {
        GBApplication.setLanguage("en")
        val workout = workoutStub()
        withDetailActivity(workout) { activity ->
            activity.applyTrackLoadResult(workout, TrackLoadResult.Unavailable)

            val routeCard = activity.findViewById<MaterialCardView>(R.id.vb_detail_route_card)
            val splitsCard = activity.findViewById<MaterialCardView>(R.id.vb_detail_splits_card)
            assertEquals(View.GONE, routeCard.visibility)
            assertEquals(View.GONE, splitsCard.visibility)
        }
    }

    private fun verifyDetailRouteAndSplitsForLocale(
        expectedRouteTitle: String,
        expectedSplitsTitle: String,
        expectedCadenceLabel: String,
        expectedBestPaceLabel: String,
    ) {
        val workout = workoutStub()
        val summary = buildMultiKmTrackSummary()
        withDetailActivity(workout) { activity ->
            activity.applyTrackLoadResult(workout, TrackLoadResult.Loaded(summary))

            val routeCard = activity.findViewById<MaterialCardView>(R.id.vb_detail_route_card)
            val routeTitle = activity.findViewById<TextView>(R.id.vb_detail_route_title)
            val routeElevation = activity.findViewById<TextView>(R.id.vb_detail_route_elevation)
            val routeCanvas = activity.findViewById<VitaBridgeRouteCanvasView>(R.id.vb_detail_route_canvas)
            val consentBox = activity.findViewById<LinearLayout>(R.id.vb_detail_route_consent_container)
            val splitsCard = activity.findViewById<MaterialCardView>(R.id.vb_detail_splits_card)
            val splitsTitle = activity.findViewById<TextView>(R.id.vb_detail_splits_title)
            val splitsRows = activity.findViewById<LinearLayout>(R.id.vb_detail_splits_rows)
            val heroMetrics = activity.findViewById<LinearLayout>(R.id.vb_detail_hero_metrics)

            assertTrue(routeCard.isVisible)
            assertEquals(expectedRouteTitle, routeTitle.text.toString())
            assertTrue(routeElevation.isVisible)
            assertTrue(routeElevation.text.toString().contains("↑"))
            assertTrue(routeCanvas.isVisible)
            assertFalse(consentBox.isVisible)

            assertTrue(splitsCard.isVisible)
            assertEquals(expectedSplitsTitle, splitsTitle.text.toString())
            // 3 splits (1, 2, 0.4 km) + 2 dividers = 5 children
            assertEquals(5, splitsRows.childCount)
            val firstRow = splitsRows.getChildAt(0) as LinearLayout
            assertEquals("1", (firstRow.getChildAt(0) as TextView).text.toString())
            val lastRow = splitsRows.getChildAt(4) as LinearLayout
            assertTrue((lastRow.getChildAt(0) as TextView).text.toString().endsWith("km"))

            val heroTexts = collectTexts(heroMetrics)
            assertTrue("Expected $expectedBestPaceLabel in $heroTexts", heroTexts.any { it.contains(expectedBestPaceLabel) })
            assertTrue("Expected $expectedCadenceLabel in $heroTexts", heroTexts.any { it.contains(expectedCadenceLabel) })

            assertAllVisibleTextViewsAtLeast12Sp(activity.window.decorView, activity.resources.displayMetrics.scaledDensity)
        }
    }

    private fun withDetailActivity(workout: UnifiedWorkout, block: (VitaBridgeWorkoutDetailActivity) -> Unit) {
        val intent = VitaBridgeWorkoutDetailActivity.createIntent(app, workout)
        val controller = Robolectric.buildActivity(VitaBridgeWorkoutDetailActivity::class.java, intent).setup()
        try {
            Shadows.shadowOf(controller.get().mainLooper).idle()
            block(controller.get())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun assertAllVisibleTextViewsAtLeast12Sp(root: View, scaledDensity: Float) {
        if (!root.isVisible) return
        if (root is TextView && root.text.isNotEmpty()) {
            val sp = root.textSize / scaledDensity
            assertTrue(
                "Visible TextView '${root.text}' has textSize=${sp}sp (< 12sp)",
                sp >= 11.99f,
            )
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                assertAllVisibleTextViewsAtLeast12Sp(root.getChildAt(i), scaledDensity)
            }
        }
    }

    private fun collectTexts(root: View): List<String> {
        val out = mutableListOf<String>()
        if (root is TextView && root.isVisible) out += root.text.toString()
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) out += collectTexts(root.getChildAt(i))
        }
        return out
    }

    private fun workoutStub(
        hcRecordId: String? = null,
        importedTrackPath: String? = null,
    ) = UnifiedWorkout(
        id = if (importedTrackPath != null) "import_deadbeef01234567" else "w-test-1",
        title = "Morning Run",
        category = WorkoutCategory.RUNNING,
        startTimeMs = 1_732_780_800_000L,
        endTimeMs = 1_732_781_520_000L,
        durationMinutes = 12,
        sourcePackage = "nodomain.freeyourgadget.gadgetbridge",
        sourceLabel = "Band",
        isLocalDb = false,
        localSummaryId = null,
        localDeviceAddress = null,
        mergedSourceCount = 1,
        avgHeartRate = 152,
        maxHeartRate = 171,
        hrSeries = listOf(140f, 152f, 165f),
        hrSourceLabel = null,
        hrLinkedByTimeWindow = false,
        activeCaloriesKcal = 180,
        distanceMeters = 2400.0,
        avgSpeedMps = 3.33,
        elevationGainMeters = 24.0,
        hcRecordId = hcRecordId,
        importedTrackPath = importedTrackPath,
    )

    @Test
    fun deleteImportedButton_visibleOnlyWhenImportedTrackPathPresent() {
        withDetailActivity(workoutStub(importedTrackPath = null)) { activity ->
            val btn = activity.findViewById<View>(R.id.vb_detail_delete_import_btn)
            assertEquals(View.GONE, btn.visibility)
        }
        withDetailActivity(workoutStub(importedTrackPath = "/tmp/nonexistent_import.gpx")) { activity ->
            val btn = activity.findViewById<View>(R.id.vb_detail_delete_import_btn)
            assertEquals(View.VISIBLE, btn.visibility)
        }
    }

    private fun buildMultiKmTrackSummary(): TrackSummary {
        val t0 = 1_732_780_800_000L
        // ~111.195 m per 0.001 deg lat; 0.009 deg ~= 1.0 km
        val samples = listOf(
            TrackSample(lat = 31.2300, lon = 121.4700, elevationMeters = 10.0, timestampMs = t0, heartRateBpm = 138, cadenceSpm = 170),
            TrackSample(lat = 31.2345, lon = 121.4720, elevationMeters = 22.0, timestampMs = t0 + 150_000L, heartRateBpm = 148, cadenceSpm = 172),
            TrackSample(lat = 31.2390, lon = 121.4730, elevationMeters = 28.0, timestampMs = t0 + 290_000L, heartRateBpm = 156, cadenceSpm = 174),
            TrackSample(lat = 31.2435, lon = 121.4750, elevationMeters = 20.0, timestampMs = t0 + 445_000L, heartRateBpm = 160, cadenceSpm = 176),
            TrackSample(lat = 31.2480, lon = 121.4770, elevationMeters = 18.0, timestampMs = t0 + 610_000L, heartRateBpm = 164, cadenceSpm = 178),
            TrackSample(lat = 31.2516, lon = 121.4785, elevationMeters = 24.0, timestampMs = t0 + 730_000L, heartRateBpm = 168, cadenceSpm = 180),
        )
        return VitaBridgeTrackAnalytics.analyze(samples, WorkoutCategory.RUNNING)!!
    }
}
