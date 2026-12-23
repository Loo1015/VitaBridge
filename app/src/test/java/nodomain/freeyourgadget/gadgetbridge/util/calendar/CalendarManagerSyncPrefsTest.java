package nodomain.freeyourgadget.gadgetbridge.util.calendar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;

public class CalendarManagerSyncPrefsTest extends TestBase {
    private static final String TEST_DEVICE_ADDRESS = "00:11:22:33:44:55";

    @Test
    public void isCalendarSyncPreferenceMatchesAllElevenGenericKeys() {
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR));
        assertTrue(CalendarManager.isCalendarSyncPreference(GBPrefs.CALENDAR_BLACKLIST));
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_COLOR_BLACKLIST));
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_LOOKAHEAD_DAYS));
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_SYNC_BIRTHDAYS));
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED));
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED));
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_FOCUS_TIME));
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_ALL_DAY));
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_WORKING_LOCATION));
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_EVENT_REMINDERS));

        assertFalse(CalendarManager.isCalendarSyncPreference(null));
        assertFalse(CalendarManager.isCalendarSyncPreference(""));
        assertFalse(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_TIMEFORMAT));
        assertFalse(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_EVENTS_AMOUNT));
        assertFalse(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_MAX_TITLE_LENGTH));
        assertFalse(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_TARGET_APP));
    }

    @Test
    public void loadCalendarsBlackListCopiesStoredSetWithoutMutatingIt() {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(TEST_DEVICE_ADDRESS);
        final Set<String> original = new HashSet<>();
        original.add("acc/work");
        prefs.edit().putStringSet(GBPrefs.CALENDAR_BLACKLIST, Collections.unmodifiableSet(original)).commit();

        final CalendarManager manager = new CalendarManager(getContext(), TEST_DEVICE_ADDRESS);
        assertTrue(manager.isCalendarBlacklisted("acc/work"));

        manager.addCalendarToBlacklist("acc/personal");
        assertTrue(manager.isCalendarBlacklisted("acc/personal"));
        assertEquals(Collections.singleton("acc/work"), original);

        final CalendarManager reloaded = new CalendarManager(getContext(), TEST_DEVICE_ADDRESS);
        assertTrue(reloaded.isCalendarBlacklisted("acc/work"));
        assertTrue(reloaded.isCalendarBlacklisted("acc/personal"));

        reloaded.removeFromCalendarBlacklist("acc/work");
        assertFalse(reloaded.isCalendarBlacklisted("acc/work"));
        assertTrue(reloaded.isCalendarBlacklisted("acc/personal"));
    }

    @Test
    public void masterSwitchOffSuppressesBirthdaysEvenWhenBirthdayPrefEnabled() {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(TEST_DEVICE_ADDRESS);
        prefs.edit()
                .putBoolean(DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR, false)
                .putBoolean(DeviceSettingsPreferenceConst.PREF_SYNC_BIRTHDAYS, true)
                .commit();

        final CalendarManager manager = new CalendarManager(getContext(), TEST_DEVICE_ADDRESS);
        final List<CalendarEvent> events = manager.getCalendarEventList(7);
        assertTrue(events.isEmpty());
    }
}
