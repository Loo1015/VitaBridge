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
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.NumberPicker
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
import org.robolectric.shadows.ShadowLooper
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
            "vb_body_cal_err_neck_vs_waist",
            "vb_body_cal_err_hip",
            "vb_body_cal_saved_toast",
            "vb_body_cal_reset_toast",
            "vb_body_cal_strength_hint",
            "vb_body_cal_status_off",
            "vb_body_cal_status_count_fmt",
            "vb_body_cal_records_empty_summary",
            "vb_body_cal_records_summary_fmt",
            "vb_body_cal_manage_records",
            "vb_body_cal_add_action",
            "vb_body_cal_add_record",
            "vb_body_cal_edit_record",
            "vb_body_cal_history_title",
            "vb_body_cal_history_section_switch",
            "vb_body_cal_history_section_records_fmt",
            "vb_body_cal_history_empty",
            "vb_body_cal_date_label",
            "vb_body_cal_legacy_baseline_label",
            "vb_body_cal_same_day_overwrite_hint",
            "vb_body_cal_delete_record",
            "vb_body_cal_delete_confirm_title",
            "vb_body_cal_delete_confirm_msg",
            "vb_body_cal_deleted_toast",
            "vb_body_cal_item_waist_fmt",
            "vb_body_cal_item_neck_fmt",
            "vb_body_cal_item_hip_fmt",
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
    fun recordEditorRendersDirectionAFieldsDatePickerValidationAndAtomicEditDateSave() {
        PreferenceManager.getDefaultSharedPreferences(app).edit()
            .putInt(ActivityUser.PREF_USER_GENDER, ActivityUser.GENDER_MALE)
            .commit()
        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, 178, 29)
        val existingDay = LocalDate.of(2026, 4, 5)
        val otherDay = LocalDate.of(2026, 4, 1)
        val tsExisting = VitaBridgeBodyCalibration.localDateToEpochMs(existingDay)
        val tsOther = VitaBridgeBodyCalibration.localDateToEpochMs(otherDay)
        VitaBridgeBodyCalibration.upsertRecord(
            context = app,
            localDate = otherDay,
            waistCm = 85f,
            neckCm = 38f,
            hipCm = null,
            weighIns = listOf(VitaBridgeBodyCalibration.TimestampedWeighIn(tsOther, 75f, 490)),
            user = user,
        )
        val targetStored = VitaBridgeBodyCalibration.upsertRecord(
            context = app,
            localDate = existingDay,
            waistCm = 82f,
            neckCm = 38f,
            hipCm = null,
            weighIns = listOf(VitaBridgeBodyCalibration.TimestampedWeighIn(tsExisting, 74f, 485)),
            user = user,
        )
        val editingRecord = targetStored.records.first { it.localDate == existingDay.toString() }

        withWeightActivity { activity ->
            var updatedCalled = false
            VitaBridgeBodyCalibrationDialog.showRecordEditor(
                context = activity,
                scope = activity.lifecycleScope,
                existingRecord = editingRecord,
                initialDate = existingDay,
            ) {
                updatedCalled = true
            }
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(dialog.isShowing)

            val decor = dialog.window!!.decorView
            val expectedSubtitle = VitaBridgeBodyCalibrationDialog.dialogSubtitleForProfile(activity)
            assertTrue(containsTextAnywhere(decor, expectedSubtitle))
            assertTrue(containsTextAnywhere(decor, activity.getString(R.string.vb_body_cal_date_label)))
            assertTrue(containsTextAnywhere(decor, activity.getString(R.string.vb_body_cal_waist_label)))
            assertTrue(containsTextAnywhere(decor, activity.getString(R.string.vb_body_cal_neck_label)))
            assertFalse(containsTextAnywhere(decor, "k ="))
            assertFalse(containsTextAnywhere(decor, "k="))

            // Clicking the date selector opens Direction A VitaBridgeDialogs date picker (NumberPickers)
            val dateTextView = findViewsWithText(decor, existingDay.toString()).first()
            (dateTextView.parent as View).performClick()
            val datePickerDialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(datePickerDialog !== dialog)
            val pickers = findViewsOfType<NumberPicker>(datePickerDialog.window!!.decorView)
            assertEquals("Direction A DatePickerDialog must mount 3 NumberPickers", 3, pickers.size)

            // Pick otherDay (2026-04-01) to trigger same-day overwrite hint, then confirm
            pickers[0].value = otherDay.year
            pickers[1].value = otherDay.monthValue
            pickers[2].value = otherDay.dayOfMonth
            datePickerDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            assertTrue(containsTextAnywhere(decor, activity.getString(R.string.vb_body_cal_same_day_overwrite_hint)))

            // Move to a fresh date 2026-04-08 so atomic edit-date move can be verified cleanly
            val movedDay = LocalDate.of(2026, 4, 8)
            (dateTextView.parent as View).performClick()
            val datePicker2 = ShadowDialog.getLatestDialog() as AlertDialog
            val pickers2 = findViewsOfType<NumberPicker>(datePicker2.window!!.decorView)
            pickers2[0].value = movedDay.year
            pickers2[1].value = movedDay.monthValue
            pickers2[2].value = movedDay.dayOfMonth
            datePicker2.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            assertFalse(containsTextAnywhere(decor, activity.getString(R.string.vb_body_cal_same_day_overwrite_hint)))

            val edits = findViewsOfType<EditText>(decor)
            assertTrue(edits.size >= 2)
            val waistEdit = edits[0]
            val neckEdit = edits[1]
            val doneBtn = dialog.getButton(DialogInterface.BUTTON_POSITIVE)!!

            // Invalid waist (10 cm) shows error and keeps dialog open
            waistEdit.setText("10")
            doneBtn.performClick()
            assertTrue(dialog.isShowing)
            assertTrue(containsTextAnywhere(decor, activity.getString(R.string.vb_body_cal_err_waist)))

            // Male waist <= neck or waist - neck <= 5 shows error and keeps dialog open
            waistEdit.setText("44")
            neckEdit.setText("40")
            doneBtn.performClick()
            assertTrue(dialog.isShowing)
            assertTrue(containsTextAnywhere(decor, activity.getString(R.string.vb_body_cal_err_neck_vs_waist)))

            // Valid edit saves atomically onto movedDay and removes old existingDay
            waistEdit.setText("80.5")
            neckEdit.setText("37.5")
            doneBtn.performClick()
            assertFalse(dialog.isShowing)

            val deadline = System.currentTimeMillis() + 3000L
            while (!updatedCalled && System.currentTimeMillis() < deadline) {
                ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
                Thread.sleep(20)
            }
            assertTrue("Expected onUpdated callback after async save", updatedCalled)
            val after = VitaBridgeBodyCalibration.load(app)
            assertTrue(after.records.none { it.localDate == existingDay.toString() })
            val moved = after.records.firstOrNull { it.localDate == movedDay.toString() }
            assertTrue(moved != null && moved.waistCm == 80.5f && moved.neckCm == 37.5f)
            assertTrue(after.records.any { it.localDate == otherDay.toString() })
        }
    }

    @Test
    fun weightDetailSurfacesCalibrationSwitchCardBelowLatestAndAbovePeriodControls() {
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
            assertEquals(4, root.childCount)
            assertEquals(activity.latestContainer, root.getChildAt(0))
            assertEquals(activity.calibrationContainer, root.getChildAt(1))
            assertEquals(activity.periodControlView, root.getChildAt(2))
            assertEquals(activity.periodContainer, root.getChildAt(3))

            assertEquals(1, activity.latestContainer.childCount)
            val heroCard = activity.latestContainer.getChildAt(0)
            assertTrue(heroCard is VitaBridgeDetailCardView)

            assertEquals(1, activity.calibrationContainer.childCount)
            val calCard = activity.calibrationContainer.getChildAt(0)
            assertTrue(cardContainsText(calCard, activity.getString(R.string.vb_body_cal_title)))
            assertTrue(cardContainsText(calCard, activity.getString(R.string.vb_body_cal_strength_hint)))
            assertFalse(cardContainsText(calCard, activity.getString(R.string.vb_body_cal_manage_records)))

            val period = activity.periodContainer
            assertEquals(2, period.childCount)
            assertTrue(cardContainsText(period.getChildAt(0), activity.getString(R.string.vb_r2_dtl_weight_row_avg)))
            assertTrue(cardContainsText(period.getChildAt(1), activity.getString(R.string.vb_r2_dtl_weight_history_header)))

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
    fun weightDetailShowsCalibrationSwitchCardAndManageSummaryWhenEnabledEvenIfPeriodEmpty() {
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
            activity.setItemsForTest(historicalItems, testEndDate = today, testRange = MetricDetailRange.WEEK)

            assertTrue(activity.hasCalibrationEligibleSample())
            assertEquals(1, activity.latestContainer.childCount)
            assertEquals(1, activity.calibrationContainer.childCount)
            val calCard = activity.calibrationContainer.getChildAt(0)
            assertTrue(cardContainsText(calCard, activity.getString(R.string.vb_body_cal_title)))
            assertTrue(cardContainsText(calCard, activity.getString(R.string.vb_body_cal_history_title)))
            assertTrue(cardContainsText(calCard, "80 cm"))
            assertTrue(cardContainsText(calCard, activity.getString(R.string.vb_body_cal_manage_records)))
            assertEquals(1, activity.periodContainer.childCount)
            assertTrue(cardContainsText(activity.periodContainer.getChildAt(0), activity.getString(R.string.vb_r2_dtl_weight_period_empty)))
        }
    }

    @Test
    fun legacyPrefsMigrateToV2SameDayOverwritesAndToggleOffPreservesRecords() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        prefs.edit()
            .putBoolean("vitabridge_body_cal_enabled", true)
            .putFloat("vitabridge_body_cal_waist_cm", 84f)
            .putFloat("vitabridge_body_cal_neck_cm", 38f)
            .putFloat("vitabridge_body_cal_k", 1.02f)
            .commit()

        val migrated = VitaBridgeBodyCalibration.load(app)
        assertTrue(migrated.enabled)
        assertEquals(1, migrated.records.size)
        assertEquals(0L, migrated.records.single().recordedAtMs)
        assertEquals("", migrated.records.single().localDate)
        assertEquals(84f, migrated.records.single().waistCm, 0.01f)
        assertEquals(1.02f, migrated.records.single().resolvedK!!, 0.001f)
        assertTrue(prefs.contains("vitabridge_body_cal_records_v2"))

        // Repeated load() stays stable and does not drift
        val reloaded = VitaBridgeBodyCalibration.load(app)
        assertEquals(migrated.records.single(), reloaded.records.single())

        // Logging a new measurement on upgrade day (today) does NOT overwrite migrated legacy baseline
        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, 178, 29)
        val today = LocalDate.now()
        val todayTs = VitaBridgeBodyCalibration.localDateToEpochMs(today)
        val afterUpgradeDay = VitaBridgeBodyCalibration.upsertRecord(
            app,
            today,
            78f,
            37f,
            null,
            listOf(VitaBridgeBodyCalibration.TimestampedWeighIn(todayTs, 73f, 480)),
            user,
        )
        assertEquals(2, afterUpgradeDay.records.size)

        // Out-of-range upsertRecord inputs are rejected cleanly without mutating or deleting existing records
        val rejectedWaist = VitaBridgeBodyCalibration.upsertRecord(app, today, 10f, 37f, null, emptyList(), user)
        assertEquals(2, rejectedWaist.records.size)
        assertEquals(78f, rejectedWaist.records.first { it.localDate == today.toString() }.waistCm, 0.01f)
        val rejectedNaN = VitaBridgeBodyCalibration.upsertRecord(app, today, Float.NaN, 37f, null, emptyList(), user)
        assertEquals(2, rejectedNaN.records.size)
        val rejectedNeck = VitaBridgeBodyCalibration.upsertRecord(app, today, 79f, 999f, null, emptyList(), user)
        assertEquals(2, rejectedNeck.records.size)
        assertEquals(78f, rejectedNeck.records.first { it.localDate == today.toString() }.waistCm, 0.01f)

        // Toggle off preserves records
        val disabled = VitaBridgeBodyCalibration.setEnabled(app, false)
        assertFalse(disabled.enabled)
        assertEquals(2, disabled.records.size)

        // Same-day upsert overwrites in place
        val day = LocalDate.of(2026, 4, 10)
        val ts = VitaBridgeBodyCalibration.localDateToEpochMs(day)
        val weighIns = listOf(VitaBridgeBodyCalibration.TimestampedWeighIn(ts - 3_600_000L, 74f, 490))
        VitaBridgeBodyCalibration.upsertRecord(app, day, 82f, 38f, null, weighIns, user)
        val afterOverwrite = VitaBridgeBodyCalibration.upsertRecord(app, day, 80f, 38f, null, weighIns, user)
        val matchingDay = afterOverwrite.records.filter { it.localDate == "2026-04-10" }
        assertEquals(1, matchingDay.size)
        assertEquals(80f, matchingDay.single().waistCm, 0.01f)

        // Delete removes cleanly and deleting the last record NEVER resurrects legacy prefs
        var current = afterOverwrite
        for (rec in current.records) {
            current = VitaBridgeBodyCalibration.deleteRecord(app, rec.id)
        }
        assertTrue(current.records.isEmpty())
        val afterReloadEmpty = VitaBridgeBodyCalibration.load(app)
        assertTrue("Deleting last record must not resurrect legacy prefs", afterReloadEmpty.records.isEmpty())
        assertEquals(null, afterReloadEmpty.waistCm)
    }

    @Test
    fun circumferenceHistoryActivityRendersDirectionADeleteCapsuleAndConfirmDeletes() {
        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, 178, 29)
        val day = LocalDate.of(2026, 4, 12)
        val ts = VitaBridgeBodyCalibration.localDateToEpochMs(day)
        VitaBridgeBodyCalibration.upsertRecord(
            context = app,
            localDate = day,
            waistCm = 81.5f,
            neckCm = 38f,
            hipCm = null,
            weighIns = listOf(VitaBridgeBodyCalibration.TimestampedWeighIn(ts, 73f, 490)),
            user = user,
        )

        val controller = Robolectric.buildActivity(
            VitaBridgeCircumferenceHistoryActivity::class.java,
            VitaBridgeCircumferenceHistoryActivity.createIntent(app),
        ).setup()
        try {
            val activity = controller.get()
            val root = activity.findViewById<FrameLayout>(android.R.id.content)
            assertTrue(containsTextAnywhere(root, "2026-04-12"))
            assertTrue(containsTextAnywhere(root, activity.getString(R.string.vb_body_cal_add_action)))
            val coord = root.getChildAt(0) as CoordinatorLayout
            val scroller = coord.getChildAt(1) as NestedScrollView
            assertTrue(scroller.clipChildren)

            // Delete control must be a VitaBridgeButtons.rowCapsule (holding vb_button_pill)
            val deleteText = findViewsWithText(root, activity.getString(R.string.vb_body_cal_delete_record)).first()
            assertEquals(R.id.vb_button_pill, deleteText.id)
            (deleteText.parent as View).performClick()

            val confirm = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(confirm.isShowing)
            assertTrue(containsTextAnywhere(confirm.window!!.decorView, activity.getString(R.string.vb_body_cal_delete_confirm_title)))
            confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            assertTrue(VitaBridgeBodyCalibration.load(app).records.isEmpty())
        } finally {
            controller.pause().stop().destroy()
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

    private fun findViewsWithText(root: View, needle: String): List<View> {
        val matches = ArrayList<View>()
        root.findViewsWithText(matches, needle, View.FIND_VIEWS_WITH_TEXT)
        return matches.filter { it.visibility == View.VISIBLE }
    }

    private inline fun <reified T : View> findViewsOfType(root: View): List<T> {
        val out = ArrayList<T>()
        val queue = ArrayDeque<View>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            if (v is T) out.add(v)
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) queue.add(v.getChildAt(i))
            }
        }
        return out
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
