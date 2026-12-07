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

import android.content.res.Configuration
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator.BodyComposition
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

@Config(sdk = [24], application = GBTestApplication::class)
class VitaBridgeBodyCalibrationUiTest : TestBase() {

    @After
    fun resetCalibrationPrefs() {
        VitaBridgeBodyCalibration.reset(app)
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
    }

    @Test
    fun bilingualCalibrationStringsArePresentNonEmptyAndPreservePlaceholders() {
        val repoRoot = locateRepoRoot()
        val enXml = File(repoRoot, "app/src/main/res/values/vitabridge_strings_methodology.xml")
        val zhXml = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_strings_methodology.xml")
        assertTrue(enXml.isFile)
        assertTrue(zhXml.isFile)

        val enStrings = readStrings(enXml)
        val zhStrings = readStrings(zhXml)
        val requiredKeys = listOf(
            "vb_body_cal_title",
            "vb_body_cal_subtitle",
            "vb_body_cal_subtitle_female",
            "vb_body_cal_dialog_subtitle",
            "vb_body_cal_dialog_subtitle_female",
            "vb_body_cal_status_active",
            "vb_body_cal_waist_label",
            "vb_body_cal_waist_hint",
            "vb_body_cal_neck_label",
            "vb_body_cal_neck_hint",
            "vb_body_cal_hip_label",
            "vb_body_cal_hip_hint",
            "vb_body_cal_done",
            "vb_body_cal_reset",
            "vb_body_cal_err_waist",
            "vb_body_cal_err_neck",
            "vb_body_cal_err_hip",
            "vb_body_cal_saved_toast",
            "vb_body_cal_reset_toast",
        )
        val formatRegex = Regex("""%(?:(\d+)\$)?[+#0,(]*(?:\d+)?(?:\.\d+)?([sdfboxXeEgGaAcChH])""")
        val hanRegex = Regex("""\p{IsHan}""")

        for (key in requiredKeys) {
            val enVal = enStrings[key].orEmpty()
            val zhVal = zhStrings[key].orEmpty()
            assertTrue("Missing or blank EN string: $key", enVal.isNotBlank())
            assertTrue("Missing or blank ZH string: $key", zhVal.isNotBlank())
            assertFalse("EN string $key must not contain Han characters", hanRegex.containsMatchIn(enVal))
            assertEquals(
                "Placeholder mismatch for $key",
                formatRegex.findAll(enVal).map { it.value }.toList(),
                formatRegex.findAll(zhVal).map { it.value }.toList(),
            )
        }
    }

    @Test
    fun cardSubtitleStaysConciseWhileDialogSubtitleCarriesMeasurementAndRfmGuidance() {
        val enCtx = localizedContext(Locale.US)
        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)

        for (ctx in listOf(enCtx, zhCtx)) {
            val cardMale = VitaBridgeBodyCalibrationDialog.subtitleForProfile(ctx, isFemale = false)
            val cardFemale = VitaBridgeBodyCalibrationDialog.subtitleForProfile(ctx, isFemale = true)
            val dlgMale = VitaBridgeBodyCalibrationDialog.dialogSubtitleForProfile(ctx, isFemale = false)
            val dlgFemale = VitaBridgeBodyCalibrationDialog.dialogSubtitleForProfile(ctx, isFemale = true)

            assertTrue(cardMale.isNotBlank() && cardFemale.isNotBlank())
            assertTrue(dlgMale.length > cardMale.length)
            assertTrue(dlgFemale.length > cardFemale.length)
            assertTrue("Male dialog guidance should mention RFM fallback", dlgMale.contains("RFM"))
            assertTrue("Female dialog guidance should mention RFM fallback", dlgFemale.contains("RFM"))
        }

        val zhMaleDlg = VitaBridgeBodyCalibrationDialog.dialogSubtitleForProfile(zhCtx, isFemale = false)
        val zhFemaleDlg = VitaBridgeBodyCalibrationDialog.dialogSubtitleForProfile(zhCtx, isFemale = true)
        assertTrue(zhMaleDlg.contains("腰围 − 颈围"))
        assertTrue(zhMaleDlg.contains("2 cm"))
        assertTrue(zhFemaleDlg.contains("腰围 + 臀围 − 颈围"))
        assertTrue(zhFemaleDlg.contains("任一留空"))
    }

    @Test
    fun calibrationDialogRendersGuidanceSubtitleAndMinimalFieldsWithoutPreviewOrK() {
        withWeightActivity { activity ->
            VitaBridgeBodyCalibrationDialog.show(activity, activity.lifecycleScope)
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(dialog.isShowing)

            val decor = dialog.window!!.decorView
            val expectedSubtitle = VitaBridgeBodyCalibrationDialog.dialogSubtitleForProfile(activity)
            assertTrue(containsTextAnywhere(decor, expectedSubtitle))
            assertTrue(containsTextAnywhere(decor, activity.getString(R.string.vb_body_cal_waist_label)))
            assertTrue(containsTextAnywhere(decor, activity.getString(R.string.vb_body_cal_neck_label)))
            assertFalse(containsTextAnywhere(decor, "k ="))
            assertFalse(containsTextAnywhere(decor, "k="))
            dialog.dismiss()
        }
    }

    @Test
    fun weightDetailSurfacesCalibrationCardBetweenTrendAndHistoryList() {
        val today = LocalDate.of(2026, 12, 6)
        val zone = ZoneId.systemDefault()
        val nowMs = today.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val prevMs = today.minusDays(2).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

        val scale = GBDevice("AA:BB:CC:DD:EE:01", "Mi Scale 2", null, null, DeviceType.MICOMPOSITIONSCALE)
        val items = listOf(
            VitaBridgeWeightDetailActivity.WeightItem(
                device = scale,
                sample = sample(nowMs, 72.4f, 490),
                composition = BodyComposition(18.2f, 56.0f, 55.1f, 3.1f, 1680),
            ),
            VitaBridgeWeightDetailActivity.WeightItem(
                device = scale,
                sample = sample(prevMs, 72.8f, 495),
                composition = BodyComposition(18.5f, 55.8f, 55.0f, 3.1f, 1680),
            ),
        )

        withWeightActivity { activity ->
            activity.setItemsForTest(items, testEndDate = today, testRange = MetricDetailRange.MONTH)

            assertTrue(activity.hasCalibrationEligibleSample())
            val root = activity.contentRoot
            assertEquals(3, root.childCount)
            assertEquals(activity.latestContainer, root.getChildAt(0))
            assertEquals(activity.periodControlView, root.getChildAt(1))
            assertEquals(activity.periodContainer, root.getChildAt(2))

            assertEquals(1, activity.latestContainer.childCount)
            val heroCard = activity.latestContainer.getChildAt(0)
            assertTrue(heroCard is VitaBridgeDetailCardView)

            val period = activity.periodContainer
            assertEquals(3, period.childCount)
            assertTrue(cardContainsText(period.getChildAt(0), activity.getString(R.string.vb_r2_dtl_weight_row_avg)))
            assertTrue(cardContainsText(period.getChildAt(1), activity.getString(R.string.vb_body_cal_title)))
            assertFalse(cardContainsText(period.getChildAt(1), activity.getString(R.string.vb_body_cal_status_active)))
            assertTrue(cardContainsText(period.getChildAt(2), activity.getString(R.string.vb_r2_dtl_weight_history_header)))

            // Switching period range MUST NOT rebuild the pinned top latest-measurement card.
            activity.selectRangeForTest(MetricDetailRange.YEAR)
            org.junit.Assert.assertSame(heroCard, activity.latestContainer.getChildAt(0))
            activity.selectRangeForTest(MetricDetailRange.WEEK)
            org.junit.Assert.assertSame(heroCard, activity.latestContainer.getChildAt(0))

            // Direction A red line: NestedScrollView keeps clipChildren = true.
            val coord = activity.findViewById<FrameLayout>(android.R.id.content).getChildAt(0) as CoordinatorLayout
            val scroller = coord.getChildAt(1) as NestedScrollView
            assertTrue(scroller.clipChildren)
        }
    }

    @Test
    fun weightDetailShowsCalibrationCardEvenWhenCurrentPeriodIsEmptyAndReflectsActiveBadge() {
        val today = LocalDate.of(2026, 12, 6)
        val zone = ZoneId.systemDefault()
        val twentyDaysAgoMs = today.minusDays(20).atTime(8, 30).atZone(zone).toInstant().toEpochMilli()

        val scale = GBDevice("AA:BB:CC:DD:EE:02", "Mi Scale 2", null, null, DeviceType.MICOMPOSITIONSCALE)
        val historicalItems = listOf(
            VitaBridgeWeightDetailActivity.WeightItem(
                device = scale,
                sample = sample(twentyDaysAgoMs, 71.0f, 502),
                composition = BodyComposition(17.9f, 56.2f, 54.4f, 3.0f, 1650),
            ),
        )

        VitaBridgeBodyCalibration.saveAndAnchor(
            context = app,
            waistCm = 80f,
            neckCm = null,
            hipCm = null,
            recentPoints = listOf(VitaBridgeBodyCalibration.WeighInPoint(71.0f, 502)),
            user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, 176, 30),
        )

        withWeightActivity { activity ->
            // WEEK window has no records, while historical items within 365 days contain a supported 50 kHz sample.
            activity.setItemsForTest(historicalItems, testEndDate = today, testRange = MetricDetailRange.WEEK)

            assertTrue(activity.hasCalibrationEligibleSample())
            assertEquals(1, activity.latestContainer.childCount)
            assertTrue(activity.latestContainer.getChildAt(0) is VitaBridgeDetailCardView)
            val period = activity.periodContainer
            assertEquals(2, period.childCount)
            assertTrue(cardContainsText(period.getChildAt(0), activity.getString(R.string.vb_r2_dtl_weight_period_empty)))
            assertTrue(cardContainsText(period.getChildAt(1), activity.getString(R.string.vb_body_cal_title)))
            assertTrue(cardContainsText(period.getChildAt(1), activity.getString(R.string.vb_body_cal_status_active)))
        }
    }

    @Test
    fun weightDetailHidesCalibrationCardWhenNoSupportedImpedanceSampleExists() {
        val today = LocalDate.of(2026, 12, 6)
        val zone = ZoneId.systemDefault()
        val twentyDaysAgoMs = today.minusDays(20).atTime(8, 30).atZone(zone).toInstant().toEpochMilli()

        val supportedNoOhm = GBDevice("AA:BB:CC:DD:EE:03", "Mi Scale 2", null, null, DeviceType.MICOMPOSITIONSCALE)
        val unsupportedScale = GBDevice("AA:BB:CC:DD:EE:04", "Generic Scale", null, null, DeviceType.UNKNOWN)
        val items = listOf(
            VitaBridgeWeightDetailActivity.WeightItem(
                device = supportedNoOhm,
                sample = sample(twentyDaysAgoMs, 70.5f, null),
                composition = null,
            ),
            VitaBridgeWeightDetailActivity.WeightItem(
                device = unsupportedScale,
                sample = sample(twentyDaysAgoMs - 60_000L, 70.6f, 480),
                composition = null,
            ),
        )

        withWeightActivity { activity ->
            activity.setItemsForTest(items, testEndDate = today, testRange = MetricDetailRange.WEEK)
            assertFalse(activity.hasCalibrationEligibleSample())
            assertEquals(1, activity.latestContainer.childCount)
            assertEquals(1, activity.periodContainer.childCount)
            assertFalse(containsTextAnywhere(activity.contentRoot, activity.getString(R.string.vb_body_cal_title)))

            activity.setItemsForTest(items, testEndDate = today, testRange = MetricDetailRange.MONTH)
            assertEquals(1, activity.latestContainer.childCount)
            assertEquals(2, activity.periodContainer.childCount)
            assertFalse(containsTextAnywhere(activity.contentRoot, activity.getString(R.string.vb_body_cal_title)))
        }
    }

    private fun withWeightActivity(check: (VitaBridgeWeightDetailActivity) -> Unit) {
        val intent = VitaBridgeWeightDetailActivity.createIntent(app)
        val controller = Robolectric.buildActivity(VitaBridgeWeightDetailActivity::class.java, intent).setup()
        try {
            check(controller.get())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun sample(tsMs: Long, weightKg: Float, impedanceOhm: Int?): WeightSample = object : WeightSample {
        override fun getTimestamp(): Long = tsMs
        override fun getWeightKg(): Float = weightKg
        override fun getImpedanceOhm(): Int? = impedanceOhm
    }

    private fun cardContainsText(view: View, needle: String): Boolean {
        if (view !is MaterialCardView) return false
        return containsTextAnywhere(view, needle)
    }

    private fun containsTextAnywhere(root: View, needle: String): Boolean {
        val matches = ArrayList<View>()
        root.findViewsWithText(matches, needle, View.FIND_VIEWS_WITH_TEXT)
        return matches.any { it is TextView && it.visibility == View.VISIBLE }
    }

    private fun localizedContext(locale: Locale) =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(locale) })

    private fun locateRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repository root from ${System.getProperty("user.dir")}")
    }

    private fun readStrings(xmlFile: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val nodes = doc.getElementsByTagName("string")
        val map = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            map[el.getAttribute("name")] = el.textContent
        }
        return map
    }
}
