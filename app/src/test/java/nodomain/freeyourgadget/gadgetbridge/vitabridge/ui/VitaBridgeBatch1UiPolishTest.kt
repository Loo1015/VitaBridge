package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.preference.ListPreference
import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbWorkoutsBinding
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WeeklyWorkoutStats
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.time.LocalDate
import java.util.Locale

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeBatch1UiPolishTest : TestBase() {

    @Test
    fun weightStartsOnWeekAndRestoresMonthAfterRecreation() {
        GBApplication.setLanguage("en")
        val controller = Robolectric.buildActivity(VitaBridgeWeightDetailActivity::class.java).setup()
        try {
            val choices = controller.get().periodControlView.descendants().filterIsInstance<TextView>().toList()
            assertTrue(choices[0].isSelected)
            choices[1].performClick()
            assertTrue(choices[1].isSelected)
            controller.recreate()
            val restored = controller.get().periodControlView.descendants().filterIsInstance<TextView>().toList()
            assertFalse(restored[0].isSelected)
            assertTrue(restored[1].isSelected)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun weeklyCaloriesAndUnitFitTogetherOn360DpAndFourthCellFallsBackToHeartRate() {
        val ctx = themedContext(Locale.US)
        val binding = FragmentVbWorkoutsBinding.inflate(LayoutInflater.from(ctx))
        val monday = LocalDate.of(2026, 12, 7)
        val stats = WeeklyWorkoutStats(monday, monday.plusDays(6), 12, 305, 9_999, 14.1, emptyList(), 118)
        binding.renderWeeklyWorkoutTotals(stats)
        binding.root.measure(
            View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
        )
        binding.root.layout(0, 0, 360, 720)

        assertEquals(listOf(0.72f, 0.9f, 1.38f, 1f), listOf(
            binding.vbWkStatCountCell, binding.vbWkStatDurationCell, binding.vbWkStatKcalCell, binding.vbWkStatDistCell,
        ).map { (it.layoutParams as LinearLayout.LayoutParams).weight })
        for (view in listOf(binding.vbWkStatCount, binding.vbWkStatDuration, binding.vbWkStatKcal, binding.vbWkStatDist)) {
            assertEquals(1, view.maxLines)
            assertEquals(TextUtils.TruncateAt.END, view.ellipsize)
        }
        assertEquals("9,999\u00A0kcal", binding.vbWkStatKcal.text.toString())
        assertEquals(1, binding.vbWkStatKcal.lineCount)
        assertEquals(0, binding.vbWkStatKcal.layout.getEllipsisCount(0))
        assertEquals("14.1\u00A0km", binding.vbWkStatDist.text.toString())
        binding.renderWeeklyWorkoutTotals(stats.copy(totalDistanceKm = 0.0))
        assertEquals("118\u00A0bpm", binding.vbWkStatDist.text.toString())
        binding.renderWeeklyWorkoutTotals(stats.copy(totalDistanceKm = 0.0, avgHeartRateBpm = null))
        assertFalse(binding.vbWkStatDistCell.isVisible)
    }

    @Test
    fun filterShowsRoundedCardAndDispatchesAllAndCategorySelections() {
        val ctx = themedContext(Locale.US)
        val selected = mutableListOf<WorkoutCategory?>()
        val panel = buildWorkoutFilterPanel(ctx, WorkoutCategory.RUNNING, { it?.name ?: "All" }, selected::add)
        val rows = panel.descendants().filterIsInstance<LinearLayout>().filter { it.isClickable }.toList()
        assertEquals(20f, panel.radius, 0f)
        assertEquals(8f, panel.cardElevation, 0f)
        assertEquals(1, panel.strokeWidth)
        assertEquals(ContextCompat.getColor(ctx, R.color.vb_sheet), panel.cardBackgroundColor.defaultColor)
        assertTrue(panel.clipChildren)
        assertEquals(listOf("All") + WorkoutCategory.entries.map { it.name }, rows.map {
            (it.getChildAt(0) as TextView).text.toString()
        })
        val running = rows.single { it.isSelected }
        assertEquals(2, running.childCount)
        assertEquals(ContextCompat.getColor(ctx, R.color.vb_teal_ink), (running.getChildAt(0) as TextView).currentTextColor)
        rows.first().performClick()
        rows.last().performClick()
        assertEquals(listOf(null, WorkoutCategory.OTHER), selected)
    }

    @Test
    fun drawerRoutesRenameAndDetailsSeparatelyAndDropsAppInstallation() {
        val fragment = uiSource("VitaBridgeDevicesFragment.kt")
        val wearableFunctions = fragment.substringAfter("private fun addWearableFunctions").substringBefore("private fun addHardwareSettings")
        assertFalse(wearableFunctions.contains("supportsAppsManagement"))
        assertFalse(wearableFunctions.contains("AppManagerActivity"))
        assertTrue(fragment.contains("showDeviceRenameDialog(ctx, current)"))
        assertTrue(fragment.contains("showDeviceDetailsDialog(ctx, device)"))
        assertTrue(fragment.contains("contentDescription = getString(R.string.vb_devices_rename)"))
    }

    @Test
    fun deviceDetailsCopySingleValueOrLocalizedSummaryAndKeepDialogOpen() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val ctx = ContextThemeWrapper(activity.get(), R.style.GadgetbridgeTheme)
        val device = createDummyGDevice("20:00:00:00:00:01").apply { setBatteryLevel(78, 0) }
        try {
            VitaBridgeDevicesFragment().showDeviceDetailsDialog(ctx, device)
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val clipboard = ctx.getSystemService(ClipboardManager::class.java)!!
            val mac = dialog.window!!.decorView.descendants().filterIsInstance<TextView>()
                .single { it.text.toString() == device.address }
            (mac.parent.parent as View).performClick()
            assertEquals(device.address, clipboard.primaryClip!!.getItemAt(0).text.toString())
            assertEquals(ctx.getString(R.string.vb_devices_detail_copied, "MAC address"), ShadowToast.getTextOfLatestToast())
            assertTrue(dialog.isShowing)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            assertEquals(
                "Original name: Testie\nMAC address: 20:00:00:00:00:01\nFirmware version: 1.2.3\nHardware model: 4.0\nBattery: 78%",
                clipboard.primaryClip!!.getItemAt(0).text.toString(),
            )
            assertEquals("Copied device details", ShadowToast.getTextOfLatestToast())
            assertTrue(dialog.isShowing)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            assertFalse(dialog.isShowing)
        } finally {
            activity.pause().stop().destroy()
        }
        val zh = themedContext(Locale.SIMPLIFIED_CHINESE)
        val missing = buildDeviceDetailItems("Watch", "20:00:00:00:00:01", "", null, -1, zh::getString)
        assertEquals(4, missing.size)
        assertEquals(zh.getString(R.string.unknown), missing.last().value)
        assertTrue(missing.deviceDetailsClipboardText { label, value ->
            zh.getString(R.string.vb_devices_detail_line, label, value)
        }.startsWith("原始名称：Watch\n"))
    }

    @Test
    fun dataOutletTabsAndSectionTitlesUseUnnumberedLabelsInBothLanguages() {
        val en = themedContext(Locale.US)
        val zh = themedContext(Locale.SIMPLIFIED_CHINESE)
        val ids = listOf(
            R.string.vb_outlet_setup, R.string.vb_outlet_file, R.string.vb_outlet_webhook,
            R.string.vb_ui_s_7f6a75bc, R.string.vb_ui_s_a2e8d1cf,
        )
        assertEquals(listOf("One-tap setup", "Local export", "Webhook push", "Local export", "Webhook push (advanced)"),
            ids.map(en::getString))
        assertEquals(listOf("一键配置", "本地导出", "Webhook 推送", "本地导出", "Webhook 推送（进阶自托管）"),
            ids.map(zh::getString))
    }

    @Test
    fun backfillStringsPreserveFormatArgumentsAndRemindUsersToBackUpInBothLanguages() {
        for (locale in listOf(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            val ctx = themedContext(locale)
            val backup = if (locale.language == "zh") "备份" else "back up"
            val notice = ctx.getString(R.string.vb_cloud_backfill_notice, 7)
            val confirm = ctx.getString(R.string.vb_cloud_backfill_confirm_message, "Jan 1", 7)
            val done = ctx.getString(R.string.vb_cloud_backfill_done, 12, 13, "Jan 1")
            assertTrue(notice.contains("7"))
            assertTrue(notice.contains(ctx.getString(R.string.vb_outlet_file)))
            assertTrue(confirm.contains("Jan 1") && confirm.contains("7"))
            assertTrue(done.contains("12 / 13") && done.contains("Jan 1"))
            for (text in listOf(notice, confirm, done)) {
                assertTrue(text.contains("Agent") && text.contains(backup))
            }
        }
    }

    @Test
    fun languagePickerKeepsTwoChoicesAndResolvesLegacyValuesWithoutWritingOnOpen() {
        val options = VitaBridgeLanguageOptions.Option.entries
        assertEquals(listOf("en" to "English", "zh_CN" to "简体中文"), options.map { it.code to it.label })
        for (legacy in listOf(null, "default", "de", "zh_TW")) {
            assertEquals("zh_CN", VitaBridgeLanguageOptions.resolve(legacy, Locale.TAIWAN).code)
            assertEquals("en", VitaBridgeLanguageOptions.resolve(legacy, Locale.GERMAN).code)
        }
        assertEquals("en", VitaBridgeLanguageOptions.resolve("en", Locale.CHINA).code)
        assertEquals("zh_CN", VitaBridgeLanguageOptions.resolve("zh_CN", Locale.US).code)

        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
        prefs.edit { putString(SettingsActivity.PREF_LANGUAGE, "de") }
        try {
            val preference = ListPreference(ContextThemeWrapper(activity, R.style.GadgetbridgeTheme))
            VitaBridgeLanguageOptions.configurePreference(activity, preference)
            assertEquals(listOf("en", "zh_CN"), preference.entryValues.toList())
            assertEquals(VitaBridgeLanguageOptions.resolve("de").label, preference.summary.toString())
            assertEquals("de", prefs.getString(SettingsActivity.PREF_LANGUAGE, null))
            assertTrue(activity.resources.getStringArray(R.array.pref_language_values).size > 2)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun heartRateSeparatesAverageAndPeakAndDeltaUsesThousandsSeparator() {
        val en = themedContext(Locale.US)
        val zh = themedContext(Locale.SIMPLIFIED_CHINESE)
        val marked = formatWorkoutHeartRateSummary(en, 118, 134, highlightValues = true) as Spanned
        assertEquals("Avg 118 · Max 134 bpm", marked.toString())
        assertEquals(listOf("118", "134"), marked.getSpans(0, marked.length, ForegroundColorSpan::class.java)
            .map { marked.subSequence(marked.getSpanStart(it), marked.getSpanEnd(it)).toString() })
        assertEquals("Max 134 bpm", formatWorkoutHeartRateSummary(en, null, 134).toString())
        assertEquals("Avg 118 bpm", formatWorkoutHeartRateSummary(en, 118, null).toString())
        assertEquals("", formatWorkoutHeartRateSummary(en, null, null).toString())
        assertEquals("平均 118 · 最高 134 bpm", formatWorkoutHeartRateSummary(zh, 118, 134).toString())
        val fragment = VitaBridgeWorkoutsFragment()
        assertEquals("+1,695", fragment.signed(1695))
        assertEquals("-1,695", fragment.signed(-1695))
        assertEquals("0", fragment.signed(0))
    }

    @Test
    fun statColumnsRespectWeightsAndEllipsizeLongLabelsAndValues() {
        val card = VitaBridgeDetailCardView(themedContext(Locale.US))
        card.setContent("Weight", heroValue = "75", stats = listOf(
            VitaBridgeDetailCardView.Stat("22.1", "BMI"),
            VitaBridgeDetailCardView.Stat("17.5%", "7d avg body fat", weight = 1.44f),
        ))
        val labels = card.descendants().filterIsInstance<TextView>().toList()
        val bmi = labels.single { it.text == "BMI" }
        val bodyFat = labels.single { it.text == "7d avg body fat" }
        val columns = listOf(bmi, bodyFat).map { (it.parent as View).layoutParams as LinearLayout.LayoutParams }
        assertEquals(listOf(1f, 1.44f), columns.map { it.weight })
        assertEquals(8, columns[1].marginStart)
        for (label in labels.filter { it.text.toString() in listOf("22.1", "BMI", "17.5%", "7d avg body fat") }) {
            assertEquals(TextUtils.TruncateAt.END, label.ellipsize)
        }
    }

    @Test
    fun todayOutletsOffCopyUsesLiveConnectivityRatherThanPairing() {
        val en = themedContext(Locale.US)
        val zh = themedContext(Locale.SIMPLIFIED_CHINESE)
        assertEquals("Device connected · data outlets off", en.getString(R.string.vb_lamp_outlets_off_detail))
        assertEquals("Device paired · data outlets off", en.getString(R.string.vb_lamp_outlets_off_paired_detail))
        assertEquals("设备已配对 · 数据出口未开启", zh.getString(R.string.vb_lamp_outlets_off_paired_detail))
        val bridgeStatus = uiSource("VitaBridgeTodayFragment.kt").substringAfter("private fun renderBridgeStatus()")
        assertTrue(Regex("""if \(devices\.any \{ it\.isConnected }\) R\.string\.vb_lamp_outlets_off_detail\s+else R\.string\.vb_lamp_outlets_off_paired_detail""")
            .containsMatchIn(bridgeStatus))
    }

    @Test
    fun emptyWatchfaceLibraryRendersOneSavedSectionWithTheStateCard() {
        GBApplication.setLanguage("en")
        val controller = Robolectric.buildActivity(
            VitaBridgeWatchfaceActivity::class.java, VitaBridgeWatchfaceActivity.intent(app),
        ).setup()
        try {
            val activity = controller.get()
            val texts = activity.window.decorView.descendants().filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertEquals(1, texts.count { it == activity.getString(R.string.vb_r2_dev_wf_saved_section) })
            assertFalse(texts.contains(activity.getString(R.string.vb_r2_dev_wf_library_section)))
            assertTrue(texts.contains(WatchfaceCenterState.Disconnected.subtitle(activity)))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun themedContext(locale: Locale): Context {
        val configuration = Configuration(app.resources.configuration).apply { setLocale(locale) }
        return ContextThemeWrapper(app.createConfigurationContext(configuration), R.style.GadgetbridgeTheme)
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) children.forEach { yieldAll(it.descendants()) }
    }

    private fun uiSource(file: String): String =
        File("src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui", file).readText()
}
