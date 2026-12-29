package nodomain.freeyourgadget.gadgetbridge.util.calendar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.provider.CalendarContract;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.devices.evenrealities.G1DeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.moyoung.AbstractMoyoungDeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;

import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

public class CalendarManagerSyncPrefsTest extends TestBase {
    private static final String TEST_DEVICE_ADDRESS = "00:11:22:33:44:55";

    @Test
    public void isCalendarSyncPreferenceMatchesAllTwelveGenericKeys() {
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
        assertTrue(CalendarManager.isCalendarSyncPreference(DeviceSettingsPreferenceConst.PREF_CALENDAR_STRIP_EMOJIS));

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

    @Test
    public void buildEventSelectionKeepsNullColumnsWhileFilteringCanceledDeclinedAndAllDay() {
        final SQLiteDatabase db = SQLiteDatabase.create(null);
        try {
            db.execSQL("CREATE TABLE instances (title TEXT, "
                    + CalendarContract.Instances.STATUS + " INTEGER, "
                    + CalendarContract.Instances.SELF_ATTENDEE_STATUS + " INTEGER, "
                    + CalendarContract.Instances.ALL_DAY + " INTEGER)");

            insertInstanceRow(db, "personal_null_status", null, null, null);
            insertInstanceRow(db, "confirmed_ok", CalendarContract.Instances.STATUS_CONFIRMED, CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED, 0);
            insertInstanceRow(db, "canceled_row", CalendarContract.Instances.STATUS_CANCELED, CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED, 0);
            insertInstanceRow(db, "declined_row", CalendarContract.Instances.STATUS_CONFIRMED, CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED, 0);
            insertInstanceRow(db, "all_day_row", null, 0, 1);

            final CalendarManager.SelectionQuery filterAll = CalendarManager.buildEventSelection(
                    new CalendarManager.EventFilterSettings(true, true, true, true, true));
            assertEquals(List.of("personal_null_status", "confirmed_ok"), queryTitles(db, filterAll));

            final CalendarManager.SelectionQuery keepAllDay = CalendarManager.buildEventSelection(
                    new CalendarManager.EventFilterSettings(true, true, false, true, true));
            assertEquals(List.of("personal_null_status", "confirmed_ok", "all_day_row"), queryTitles(db, keepAllDay));
        } finally {
            db.close();
        }
    }

    @Test
    public void resolveEventEndMillisHandlesExplicitEndRfc5545DurationsAndInvalidValues() {
        final long start = 1_800_000_000_000L;
        final long explicitEnd = start + 5_400_000L;

        assertEquals(explicitEnd, CalendarManager.resolveEventEndMillis(start, explicitEnd, "PT1H"));
        assertEquals(start + 3_600_000L, CalendarManager.resolveEventEndMillis(start, 0L, "P3600S"));
        assertEquals(start + 5_400_000L, CalendarManager.resolveEventEndMillis(start, 0L, "PT1H30M"));
        assertEquals(start + 86_400_000L, CalendarManager.resolveEventEndMillis(start, 0L, "P1D"));
        assertEquals(start + 604_800_000L, CalendarManager.resolveEventEndMillis(start, 0L, "P1W"));
        assertEquals(start + 2 * 86_400_000L + 1_800_000L, CalendarManager.resolveEventEndMillis(start, 0L, "+P2DT30M"));
        assertEquals(start, CalendarManager.resolveEventEndMillis(start, 0L, null));
        assertEquals(start, CalendarManager.resolveEventEndMillis(start, 0L, ""));
        assertEquals(start, CalendarManager.resolveEventEndMillis(start, 0L, "invalid"));
    }

    @Test
    public void isExtendedPropertyTypeBlacklistedHandlesNullAndFilterFlags() {
        assertFalse(CalendarManager.isExtendedPropertyTypeBlacklisted(null, true, true));
        assertTrue(CalendarManager.isExtendedPropertyTypeBlacklisted("USER_STATUS_FOCUS_TIME", true, false));
        assertFalse(CalendarManager.isExtendedPropertyTypeBlacklisted("USER_STATUS_FOCUS_TIME", false, true));
        assertTrue(CalendarManager.isExtendedPropertyTypeBlacklisted("WORKING_LOCATION", false, true));
        assertFalse(CalendarManager.isExtendedPropertyTypeBlacklisted("WORKING_LOCATION", true, false));
        assertFalse(CalendarManager.isExtendedPropertyTypeBlacklisted("DEFAULT", true, true));
    }

    @Test
    public void stripEmojisRemovesSymbolsWhilePreservingNormalTextAndFallback() {
        assertEquals("Gym — Leg Day", CalendarManager.stripEmojis("🏋️ Gym — Leg Day 💪", true));
        assertEquals("开会 10:00 (2楼)", CalendarManager.stripEmojis("开会 📅 10:00 (2楼)", true));
        assertEquals("First #2 *Note*", CalendarManager.stripEmojis("1️⃣ First #2 *Note*", true));
        assertEquals("Team Sync", CalendarManager.stripEmojis("Team 🇺🇸 Sync 👨‍👩‍👧‍👦", true));
        assertEquals("Line 1\nLine 2", CalendarManager.stripEmojis("Line 1 🎉\r\n  🔥 Line 2  ", false));
        assertEquals("🎉🎂", CalendarManager.stripEmojis("🎉🎂", true));
        assertEquals("", CalendarManager.stripEmojis("🎉🎂", false));
        assertEquals(null, CalendarManager.stripEmojis(null, true));
        assertEquals("", CalendarManager.stripEmojis("", true));
    }

    @Test
    public void coordinatorsWithFixedCalendarCapsExposeTheirLimits() {
        final GBDevice device = mock(GBDevice.class);
        assertEquals(8, new G1DeviceCoordinator().getMaxCalendarEvents(device));
        final AbstractMoyoungDeviceCoordinator moyoung = mock(AbstractMoyoungDeviceCoordinator.class, CALLS_REAL_METHODS);
        assertEquals(12, moyoung.getMaxCalendarEvents(device));
    }

    private static void insertInstanceRow(
            final SQLiteDatabase db,
            final String title,
            final Integer status,
            final Integer selfAttendeeStatus,
            final Integer allDay
    ) {
        final ContentValues values = new ContentValues();
        values.put("title", title);
        if (status == null) {
            values.putNull(CalendarContract.Instances.STATUS);
        } else {
            values.put(CalendarContract.Instances.STATUS, status);
        }
        if (selfAttendeeStatus == null) {
            values.putNull(CalendarContract.Instances.SELF_ATTENDEE_STATUS);
        } else {
            values.put(CalendarContract.Instances.SELF_ATTENDEE_STATUS, selfAttendeeStatus);
        }
        if (allDay == null) {
            values.putNull(CalendarContract.Instances.ALL_DAY);
        } else {
            values.put(CalendarContract.Instances.ALL_DAY, allDay);
        }
        db.insert("instances", null, values);
    }

    private static List<String> queryTitles(final SQLiteDatabase db, final CalendarManager.SelectionQuery query) {
        final List<String> titles = new ArrayList<>();
        try (Cursor cursor = db.query("instances", new String[]{"title"}, query.selection(), query.selectionArgs(), null, null, null)) {
            while (cursor.moveToNext()) {
                titles.add(cursor.getString(0));
            }
        }
        return titles;
    }
}
