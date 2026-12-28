package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.children
import androidx.fragment.app.FragmentActivity
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AlarmSlots
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.Alarm as AlarmModel
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger

/** Unit tests for the Direction A alarm editor sheet helpers and save/cancel/delete flows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], qualifiers = "mdpi")
class VitaBridgeAlarmEditorSheetTest : TestBase() {
    private lateinit var ctx: Context
    private lateinit var activity: FragmentActivity

    @Before
    override fun setUp() {
        super.setUp()
        ctx = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)
        activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
    }

    private fun context(): Context = ctx

    // ---------------------------------------------------------------------------------------
    // computeNextRingDelayMinutes
    // ---------------------------------------------------------------------------------------

    private fun now(hour: Int, minute: Int, day: java.time.DayOfWeek): ZonedDateTime =
        ZonedDateTime.of(2026, 12, 14, hour, minute, 30, 0, ZoneId.systemDefault())
            .with(java.time.temporal.TemporalAdjusters.nextOrSame(day))

    @Test
    fun onceTodayLater() {
        // Monday 09:00, target 09:30 -> 30 min
        val now = now(9, 0, java.time.DayOfWeek.MONDAY)
        assertEquals(30L, VitaBridgeAlarmEditorSheet.computeNextRingDelayMinutes(now, 9, 30, AlarmModel.ALARM_ONCE.toInt()))
    }

    @Test
    fun onceTomorrowEarlier() {
        // Monday 10:00, target 09:30 -> tomorrow, 23h30m = 1410 min
        val now = now(10, 0, java.time.DayOfWeek.MONDAY)
        assertEquals(1410L, VitaBridgeAlarmEditorSheet.computeNextRingDelayMinutes(now, 9, 30, AlarmModel.ALARM_ONCE.toInt()))
    }

    @Test
    fun weekdaysAcrossWeekend() {
        // Friday 10:00, target 09:00 on weekdays -> next Monday, 3 days minus 1h = 4259 min
        val now = now(10, 0, java.time.DayOfWeek.FRIDAY)
        val weekdays = AlarmModel.ALARM_MON.toInt() or AlarmModel.ALARM_TUE.toInt() or
            AlarmModel.ALARM_WED.toInt() or AlarmModel.ALARM_THU.toInt() or AlarmModel.ALARM_FRI.toInt()
        val delay = VitaBridgeAlarmEditorSheet.computeNextRingDelayMinutes(now, 9, 0, weekdays)
        // Fri 10:00 -> Mon 09:00 = 3 days - 1h = 4320 - 60 = 4260
        assertEquals(4260L, delay)
    }

    @Test
    fun dailyRepeatsTodayOrTomorrow() {
        val now = now(9, 0, java.time.DayOfWeek.WEDNESDAY)
        assertEquals(30L, VitaBridgeAlarmEditorSheet.computeNextRingDelayMinutes(now, 9, 30, AlarmModel.ALARM_DAILY.toInt()))
        val late = now(23, 0, java.time.DayOfWeek.WEDNESDAY)
        assertEquals(630L, VitaBridgeAlarmEditorSheet.computeNextRingDelayMinutes(late, 9, 30, AlarmModel.ALARM_DAILY.toInt()))
    }

    @Test
    fun exactMinuteBoundaryFloorsToOne() {
        // Same minute (truncated) with a one-shot alarm falls to tomorrow; exactly 1 min ahead stays 1.
        val now = now(9, 29, java.time.DayOfWeek.MONDAY)
        assertEquals(1L, VitaBridgeAlarmEditorSheet.computeNextRingDelayMinutes(now, 9, 30, AlarmModel.ALARM_ONCE.toInt()))
    }

    // ---------------------------------------------------------------------------------------
    // formatNextRingCountdown
    // ---------------------------------------------------------------------------------------

    @Test
    fun countdownSoon() {
        assertEquals(
            context().getString(R.string.vb_alarms_countdown_soon),
            VitaBridgeAlarmEditorSheet.formatNextRingCountdown(context(), 0L),
        )
    }

    @Test
    fun countdownMinutes() {
        assertEquals(
            context().getString(R.string.vb_alarms_countdown_minutes, 45L),
            VitaBridgeAlarmEditorSheet.formatNextRingCountdown(context(), 45L),
        )
    }

    @Test
    fun countdownExactHours() {
        assertEquals(
            context().getString(R.string.vb_alarms_countdown_hours, 3L),
            VitaBridgeAlarmEditorSheet.formatNextRingCountdown(context(), 180L),
        )
    }

    @Test
    fun countdownHoursAndMinutes() {
        assertEquals(
            context().getString(R.string.vb_alarms_countdown_hours_minutes, 17L, 42L),
            VitaBridgeAlarmEditorSheet.formatNextRingCountdown(context(), 1062L),
        )
    }

    @Test
    fun countdownDaysAndHours() {
        assertEquals(
            context().getString(R.string.vb_alarms_countdown_days_hours, 2L, 3L),
            VitaBridgeAlarmEditorSheet.formatNextRingCountdown(context(), 2L * 1440L + 3L * 60L),
        )
    }

    // ---------------------------------------------------------------------------------------
    // Sheet flows
    // ---------------------------------------------------------------------------------------

    private fun dummyDevice(type: DeviceType, address: String): GBDevice =
        GBDevice(address, "Test", null, null, type).apply {
            setState(GBDevice.State.INITIALIZED)
            DBHelper.getDevice(this, daoSession)
        }


    private fun newAlarm(): Alarm = Alarm(
        1L, 1L, 1, false, false, null, false, AlarmModel.ALARM_ONCE.toInt(),
        9, 30, true, "", "", 0, false,
    )

    private fun openSheet(
        device: GBDevice,
        alarm: Alarm,
        isNew: Boolean,
        saved: AtomicInteger,
        deleted: AtomicInteger,
        cancelled: AtomicInteger,
    ) = VitaBridgeAlarmEditorSheet.show(
        activity, device, alarm, isNew,
        Runnable { saved.incrementAndGet() },
        Runnable { deleted.incrementAndGet() },
        Runnable { cancelled.incrementAndGet() },
    )

    private fun dedicatedDevice(suffix: String, commands: String = "0102"): GBDevice {
        val address = "AA:BB:CC:DD:EE:$suffix"
        ctx.getSharedPreferences(HuaweiState.getCapabilitiesSharedPreferencesName(address), Context.MODE_PRIVATE)
            .edit().putString("8", commands).commit()
        return dummyDevice(DeviceType.HONORBAND10, address)
    }

    @Test
    fun dedicatedSlotIsOptInAndToggleDoesNotWriteUntilSave() {
        val device = dedicatedDevice("51")
        val slots = DBHelper.getAlarmsWithDefaults(device)
        assertEquals(1, slots.size)
        assertEquals(0, slots[0].position)
        val regular = AlarmSlots.firstFree(device, slots)!!
        assertEquals(1, regular.position)
        fun open() = VitaBridgeAlarmEditorSheet.show(activity, device, regular, true, {}, {}, {}, slots)
        val cancelled = open()
        val advance = cancelled.findViewById<View>(R.id.vb_alarm_advance)!!
        assertEquals(View.GONE, (advance.parent as View).visibility)
        assertTrue(cancelled.findViewById<View>(R.id.vb_alarm_smart)!!.performClick())
        assertEquals(View.VISIBLE, (advance.parent as View).visibility)
        assertEquals(activity.getString(R.string.alarm_smart_wakeup),
            cancelled.findViewById<EditText>(R.id.vb_alarm_label)!!.hint.toString())
        cancelled.dismiss()
        assertTrue(DBHelper.getAlarms(device).all { it.unused })

        val editor = open()
        editor.findViewById<View>(R.id.vb_alarm_smart)!!.performClick()
        editor.findViewById<View>(R.id.vb_alarm_save)!!.performClick()
        val saved = DBHelper.getAlarms(device).single { !it.unused }
        assertEquals(0, saved.position)
        assertEquals(5, saved.smartWakeupInterval)
        assertTrue(saved.enabled && saved.smartWakeup)
    }

    @Test
    fun disablingDedicatedWakeupMovesToFreeRegularSlotAndKeepsUserFields() {
        val device = dedicatedDevice("52")
        val slots = DBHelper.getAlarmsWithDefaults(device)
        val smart = slots[0].apply {
            unused = false
            enabled = true
            smartWakeup = true
            smartWakeupInterval = 15
            title = "Train"
            repetition = AlarmModel.ALARM_MON.toInt()
            hour = 7
            minute = 35
        }
        val occupied = AlarmSlots.firstFree(device, listOf(smart))!!.apply {
            unused = false
            title = "Unrelated"
        }
        DBHelper.store(smart)
        DBHelper.store(occupied)
        val editor = VitaBridgeAlarmEditorSheet.show(activity, device, smart, false, {}, {}, {}, listOf(smart, occupied))
        assertTrue(editor.findViewById<View>(R.id.vb_alarm_smart)!!.performClick())
        editor.findViewById<View>(R.id.vb_alarm_save)!!.performClick()
        val updated = DBHelper.getAlarmsWithDefaults(device)
        assertTrue(updated[0].unused && !updated[0].enabled)
        assertEquals("Unrelated", updated.single { it.position == 1 }.title)
        val regular = updated.single { it.position == 2 }
        assertTrue(regular.enabled && !regular.unused && !regular.smartWakeup)
        assertEquals(null, regular.smartWakeupInterval)
        assertEquals("Train", regular.title)
        assertEquals(7, regular.hour)
        assertEquals(35, regular.minute)
        assertEquals(AlarmModel.ALARM_MON.toInt(), regular.repetition)
    }

    @Test
    fun occupiedDestinationsAndConcurrentRefreshCannotReplaceAnotherAlarm() {
        val device = dedicatedDevice("53")
        val slots = DBHelper.getAlarmsWithDefaults(device)
        val smart = slots[0].apply { unused = false; smartWakeup = true }
        DBHelper.store(smart)
        val regular1 = AlarmSlots.firstFree(device, listOf(smart))!!
        assertEquals(null, AlarmSlots(device, regular1, listOf(smart, regular1)).smart)
        val editor = VitaBridgeAlarmEditorSheet.show(activity, device, smart, false, {}, {}, {}, listOf(smart))
        editor.findViewById<View>(R.id.vb_alarm_smart)!!.performClick()
        DBHelper.store(Alarm(smart.deviceId, smart.userId, 1, false, false, null, false,
            AlarmModel.ALARM_ONCE.toInt(), 7, 0, false, "From watch", "", 0, true))
        editor.findViewById<View>(R.id.vb_alarm_save)!!.performClick()
        assertTrue(editor.isShowing)
        assertEquals("From watch", DBHelper.getAlarmsWithDefaults(device).single { it.position == 1 }.title)
        assertFalse(DBHelper.getAlarmsWithDefaults(device).single { it.position == 0 }.unused)
        editor.dismiss()
        // Dynamic-slot device always provides a new regular destination on demand.
        assertNotNull(AlarmSlots(device, smart, listOf(smart)).regular)
    }

    @Test
    fun missingSmartCommandLeavesFirstPositionRegularAndHidesControl() {
        val device = dedicatedDevice("54", "01")
        val slots = DBHelper.getAlarmsWithDefaults(device)
        assertEquals(0, slots.size)
        val first = AlarmSlots.firstFree(device, slots)!!
        assertEquals(0, first.position)
        val editor = VitaBridgeAlarmEditorSheet.show(activity, device, first, true, {}, {}, {}, slots)
        assertEquals(null, editor.findViewById<View>(R.id.vb_alarm_smart))
        editor.dismiss()
    }

    @Test
    fun smartWindowHandlesMidnight() {
        assertEquals(ctx.getString(R.string.vb_alarm_window, "06:45", "07:00"),
            VitaBridgeAlarmEditorSheet.wakeWindow(ctx, 7, 0, 15))
        assertEquals(ctx.getString(R.string.vb_alarm_window_previous_day, "23:55", "00:10"),
            VitaBridgeAlarmEditorSheet.wakeWindow(ctx, 0, 10, 15))
    }

    @Test
    fun saveCommitsAlarmAndCallsOnSaved() {
        val device = dummyDevice(DeviceType.TEST, "AA:BB:CC:DD:EE:31")
        val alarm = newAlarm()
        val saved = AtomicInteger()
        val deleted = AtomicInteger()
        val cancelled = AtomicInteger()
        val dialog = openSheet(device, alarm, true, saved, deleted, cancelled)

        assertNotNull(dialog.findViewById<View>(R.id.vb_alarm_save))
        dialog.findViewById<View>(R.id.vb_alarm_save)!!.performClick()

        assertFalse("new slot must become used", alarm.unused)
        assertTrue("new slot must be enabled", alarm.enabled)
        assertEquals(1, saved.get())
        assertEquals(0, deleted.get())
        assertEquals(0, cancelled.get())
        assertTrue("DB must contain the alarm", DBHelper.getAlarms(device).any { it.title == alarm.title })
        dialog.dismiss()
    }

    @Test
    fun cancelDismissDoesNotWriteDbAndCallsOnCancelled() {
        val device = dummyDevice(DeviceType.TEST, "AA:BB:CC:DD:EE:32")
        val alarm = newAlarm().apply { unused = true; enabled = false }
        val saved = AtomicInteger()
        val deleted = AtomicInteger()
        val cancelled = AtomicInteger()
        val before = DBHelper.getAlarms(device).size
        val dialog = openSheet(device, alarm, true, saved, deleted, cancelled)

        assertTrue("dialog should be showing", dialog.isShowing)
        dialog.dismiss()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue(alarm.unused)
        assertFalse(alarm.enabled)
        assertEquals(0, saved.get())
        assertEquals(0, deleted.get())
        assertEquals(1, cancelled.get())
        assertEquals("cancel must not write", before, DBHelper.getAlarms(device).size)
    }

    @Test
    fun editModeDeleteMarksUnusedWritesDbAndCallsOnDeleted() {
        val device = dummyDevice(DeviceType.TEST, "AA:BB:CC:DD:EE:33")
        val alarm = newAlarm().apply { unused = false; enabled = true; title = "Morning" }
        val saved = AtomicInteger()
        val deleted = AtomicInteger()
        val cancelled = AtomicInteger()
        val dialog = openSheet(device, alarm, false, saved, deleted, cancelled)

        assertNotNull("edit mode must show delete", dialog.findViewById<View>(R.id.vb_alarm_delete))
        dialog.findViewById<View>(R.id.vb_alarm_delete)!!.performClick()

        assertTrue(alarm.unused)
        assertFalse(alarm.enabled)
        assertEquals(1, deleted.get())
        assertEquals(0, saved.get())
        assertEquals(0, cancelled.get())
        dialog.dismiss()
    }

    @Test
    fun presetChipsUpdateWeekdayMaskAndSummaryLive() {
        val device = dummyDevice(DeviceType.TEST, "AA:BB:CC:DD:EE:34")
        val alarm = newAlarm()
        val dialog = openSheet(device, alarm, true, AtomicInteger(), AtomicInteger(), AtomicInteger())

        val weekdays = AlarmModel.ALARM_MON.toInt() or AlarmModel.ALARM_TUE.toInt() or
            AlarmModel.ALARM_WED.toInt() or AlarmModel.ALARM_THU.toInt() or AlarmModel.ALARM_FRI.toInt()
        val expectedSize = VitaBridgeUiMode.dp(activity, 36)
        val circles = dialog.findViewById<ViewGroup>(R.id.vb_alarm_weekdays)!!.children
            .map { (it as ViewGroup).getChildAt(0) }.toList()
        val presets = dialog.findViewById<ViewGroup>(R.id.vb_alarm_presets)!!.children.toList()
        val summary = dialog.findViewById<TextView>(R.id.vb_alarm_repeat_summary)!!
        assertEquals(7, circles.size)
        for (circle in circles) {
            assertEquals("weekday button must be a perfect circle (width)", expectedSize, circle.layoutParams.width)
            assertEquals("weekday button must be a perfect circle (height)", expectedSize, circle.layoutParams.height)
        }
        assertEquals(3, presets.size)
        // Weekdays pill
        presets[1].performClick()
        assertTrue(presets[1].isSelected)
        assertEquals(0f, VitaBridgeButtons.pillOf(presets[1]).elevation, 0f)
        assertTrue(VitaBridgeButtons.pillOf(presets[0]).elevation > 0f)
        for (visual in circles + presets.map { VitaBridgeButtons.pillOf(it) }) {
            val wrapper = visual.parent as ViewGroup
            assertFalse("Wrapper must leave room for the shadow", wrapper.clipChildren)
            assertFalse("Row must leave room for the shadow", (wrapper.parent as ViewGroup).clipChildren)
        }
        assertEquals(5, circles.count { it.isSelected })
        val selectedText = ctx.getColor(R.color.vb_on_teal_deep)
        assertEquals(selectedText, VitaBridgeButtons.pillOf(presets[1]).currentTextColor)
        circles.filter { it.isSelected }.forEach { assertEquals(selectedText, (it as TextView).currentTextColor) }
        assertTrue(circles.all { it.isSelected == (it.elevation == 0f) })
        assertEquals(
            context().getString(R.string.vb_alarms_repeat_weekdays),
            summary.text.toString(),
        )
        // Every day pill -> save -> check mask
        presets[2].performClick()
        assertEquals(
            context().getString(R.string.vb_alarms_repeat_daily),
            summary.text.toString(),
        )
        dialog.findViewById<View>(R.id.vb_alarm_save)!!.performClick()
        assertEquals(AlarmModel.ALARM_DAILY.toInt(), alarm.repetition)
        assertEquals(weekdays or AlarmModel.ALARM_SAT.toInt() or AlarmModel.ALARM_SUN.toInt(), alarm.repetition)
        dialog.dismiss()
    }

    private fun cardCount(dialog: android.app.Dialog): Int {
        var count = 0
        fun collect(view: android.view.View) {
            if (view is com.google.android.material.card.MaterialCardView) count++
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) collect(view.getChildAt(i))
            }
        }
        collect(dialog.window!!.decorView)
        return count
    }

    @Test
    fun sheetMountsTimeAndRepeatCardsAndOptionsOnlyWhenSupported() {
        val xiaomi = dummyDevice(DeviceType.XIAOMI_WATCH_S1_ACTIVE, "AA:BB:CC:DD:EE:35")
        nodomain.freeyourgadget.gadgetbridge.GBApplication.getDeviceSpecificSharedPrefs(xiaomi.address)
            .edit().clear().commit()
        val xiaomiDialog = openSheet(xiaomi, newAlarm(), true, AtomicInteger(), AtomicInteger(), AtomicInteger())
        assertTrue("Xiaomi sheet must mount timeCard + repeatCard (>=2), found ${cardCount(xiaomiDialog)}",
            cardCount(xiaomiDialog) >= 2)
        xiaomiDialog.dismiss()

        val honor = dummyDevice(DeviceType.HONORBAND10, "AA:BB:CC:DD:EE:37")
        val honorDialog = openSheet(honor, newAlarm(), true, AtomicInteger(), AtomicInteger(), AtomicInteger())
        assertTrue("Honor sheet must mount timeCard + repeatCard + optionsCard (>=3), found ${cardCount(honorDialog)}",
            cardCount(honorDialog) >= 3)
        honorDialog.dismiss()
    }

    @Test
    fun labelRowHidesOnXiaomiAndShowsOnCapableDevice() {
        val xiaomi = dummyDevice(DeviceType.XIAOMI_WATCH_S1_ACTIVE, "AA:BB:CC:DD:EE:35")
        nodomain.freeyourgadget.gadgetbridge.GBApplication.getDeviceSpecificSharedPrefs(xiaomi.address)
            .edit().clear().commit()
        val xiaomiDialog = openSheet(xiaomi, newAlarm(), true, AtomicInteger(), AtomicInteger(), AtomicInteger())
        assertFalse("Xiaomi (no title support) must hide label row", xiaomiDialog.findViewById<View>(R.id.vb_alarm_label) != null)
        xiaomiDialog.dismiss()

        val honor = dummyDevice(DeviceType.HONORBAND10, "AA:BB:CC:DD:EE:37")
        val honorDialog = openSheet(honor, newAlarm(), true, AtomicInteger(), AtomicInteger(), AtomicInteger())
        val edit = honorDialog.findViewById<EditText>(R.id.vb_alarm_label)
        assertNotNull("Honor (title-capable) must show label row", edit)
        assertTrue(edit!!.background.isStateful)
        assertEquals(context().getString(R.string.menuitem_alarm), edit.hint.toString())
        assertTrue(edit.text.isNullOrEmpty())
        assertTrue((edit.parent as View).performClick())
        assertTrue(edit.hasFocus())
        assertTrue(edit.hint.isNullOrEmpty())
        edit.setText("Train")
        edit.clearFocus()
        edit.requestFocus()
        assertEquals("Train", edit.text.toString())
        honorDialog.dismiss()
    }

    @Test
    fun editingStoredDefaultStartsEmptyAndBlankSaveRestoresDefault() {
        val device = dummyDevice(DeviceType.HONORBAND10, "AA:BB:CC:DD:EE:39")
        val title = context().getString(R.string.menuitem_alarm)
        val alarm = newAlarm().apply { this.title = title }
        val dialog = openSheet(device, alarm, false, AtomicInteger(), AtomicInteger(), AtomicInteger())
        val edit = dialog.findViewById<EditText>(R.id.vb_alarm_label)!!
        edit.requestFocus()
        assertTrue(edit.text.isNullOrEmpty())
        assertTrue(edit.hint.isNullOrEmpty())
        dialog.findViewById<View>(R.id.vb_alarm_save)!!.performClick()
        assertEquals(title, alarm.title)
    }

    @Test
    fun customTitleIsPreservedOnSave() {
        val device = dummyDevice(DeviceType.TEST, "AA:BB:CC:DD:EE:36")
        val alarm = newAlarm().apply { title = "Custom" }
        val saved = AtomicInteger()
        val dialog = openSheet(device, alarm, true, saved, AtomicInteger(), AtomicInteger())
        dialog.findViewById<View>(R.id.vb_alarm_save)!!.performClick()
        assertEquals("Custom", alarm.title)
        assertEquals(1, saved.get())
        dialog.dismiss()
    }
}
