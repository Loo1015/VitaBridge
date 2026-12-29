/*  Copyright (C) 2022-2024 José Rebelo

    This file is part of Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.util.calendar;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Instances;
import android.provider.ContactsContract;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;

public class CalendarManager {
    private static final Logger LOG = LoggerFactory.getLogger(CalendarManager.class);

    private static final Pattern RFC5545_DURATION_PATTERN = Pattern.compile(
            "^\\+?P(?:(\\d+)W)?(?:(\\d+)D)?(?:T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?$"
    );

    @VisibleForTesting
    static long resolveEventEndMillis(final long start, final long end, @Nullable final String durationStr) {
        if (end > 0) {
            return end;
        }
        if (durationStr == null) {
            return start;
        }
        final String trimmed = durationStr.trim();
        if (trimmed.isEmpty()) {
            return start;
        }
        final Matcher matcher = RFC5545_DURATION_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            LOG.warn("Could not parse calendar duration '{}', falling back to start time", durationStr);
            return start;
        }
        final String weeksStr = matcher.group(1);
        final String daysStr = matcher.group(2);
        final String hoursStr = matcher.group(3);
        final String minutesStr = matcher.group(4);
        final String secondsStr = matcher.group(5);
        if (weeksStr == null && daysStr == null && hoursStr == null && minutesStr == null && secondsStr == null) {
            LOG.warn("Could not parse calendar duration '{}', falling back to start time", durationStr);
            return start;
        }
        try {
            final long weeks = weeksStr != null ? Long.parseLong(weeksStr) : 0L;
            final long days = daysStr != null ? Long.parseLong(daysStr) : 0L;
            final long hours = hoursStr != null ? Long.parseLong(hoursStr) : 0L;
            final long minutes = minutesStr != null ? Long.parseLong(minutesStr) : 0L;
            final long seconds = secondsStr != null ? Long.parseLong(secondsStr) : 0L;
            final long totalSeconds = Math.addExact(
                    Math.addExact(
                            Math.addExact(Math.multiplyExact(weeks, 604800L), Math.multiplyExact(days, 86400L)),
                            Math.multiplyExact(hours, 3600L)
                    ),
                    Math.addExact(Math.multiplyExact(minutes, 60L), seconds)
            );
            return Math.addExact(start, Math.multiplyExact(totalSeconds, 1000L));
        } catch (final NumberFormatException | ArithmeticException e) {
            LOG.warn("Could not parse calendar duration '{}', falling back to start time", durationStr);
            return start;
        }
    }

    @VisibleForTesting
    static boolean isExtendedPropertyTypeBlacklisted(
            @Nullable final String propValue,
            final boolean filterFocusTime,
            final boolean filterWorkingLocations
    ) {
        return (filterFocusTime && "USER_STATUS_FOCUS_TIME".equals(propValue))
                || (filterWorkingLocations && "WORKING_LOCATION".equals(propValue));
    }

    // needed for pebble: time, duration, layout, reminders, actions
    // layout: type, title, subtitle, body (max 512), tinyIcon, smallIcon, largeIcon
    //further: primaryColor, secondaryColor, backgroundColor, headings, paragraphs, lastUpdated
    // taken from: https://developer.getpebble.com/guides/timeline/pin-structure/

    // needed for MiBand:
    // time

    private final String deviceAddress;
    private final Context mContext;
    private HashSet<String> calendarBlacklist = null;
    private Map<String, HashSet<Integer>> colorBlacklist = null;

    public record CalendarEntry(String displayName, String accountName, int color, Set<Integer> eventColors) {
        public String getUniqueString() {
            return accountName + '/' + displayName;
        }
    }

    record EventFilterSettings(
            boolean filterCanceled,
            boolean filterDeclined,
            boolean filterAllDay,
            boolean filterFocusTime,
            boolean filterWorkingLocations
    ) {
    }

    @VisibleForTesting
    record SelectionQuery(String selection, String[] selectionArgs) {
    }

    @VisibleForTesting
    static SelectionQuery buildEventSelection(final EventFilterSettings filters) {
        final ArrayList<String> selectionArgsList = new ArrayList<>();
        final StringJoiner selection = new StringJoiner(" AND ");
        if (filters.filterCanceled()) {
            // SQLite evaluates NULL != 2 as UNKNOWN (dropped), so keep rows with unset eventStatus.
            selection.add("(" + Instances.STATUS + " IS NULL OR " + Instances.STATUS + " != ?)");
            selectionArgsList.add(String.valueOf(CalendarContract.Instances.STATUS_CANCELED));
        }

        if (filters.filterDeclined()) {
            selection.add("(" + Instances.SELF_ATTENDEE_STATUS + " IS NULL OR " + Instances.SELF_ATTENDEE_STATUS + " != ?)");
            selectionArgsList.add(String.valueOf(CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED));
        }

        if (filters.filterAllDay()) {
            selection.add("(" + Instances.ALL_DAY + " IS NULL OR " + Instances.ALL_DAY + " != ?)");
            selectionArgsList.add("1");
        }

        return new SelectionQuery(selection.toString(), selectionArgsList.toArray(new String[0]));
    }

    private static final Pattern KEYCAP_EMOJI_PATTERN = Pattern.compile("[0-9#*]\\uFE0F?\\u20E3");
    private static final Pattern EMOJI_TAG_PATTERN = Pattern.compile("\\uDB40[\\uDC20-\\uDC7F]");

    @VisibleForTesting
    @Nullable
    static String stripEmojis(@Nullable final String text, final boolean preserveNonBlankFallback) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String withoutSequences = KEYCAP_EMOJI_PATTERN.matcher(text).replaceAll("");
        withoutSequences = EMOJI_TAG_PATTERN.matcher(withoutSequences).replaceAll("");

        final StringBuilder sb = new StringBuilder(withoutSequences.length());
        for (int i = 0; i < withoutSequences.length(); ) {
            final int cp = withoutSequences.codePointAt(i);
            final int charCount = Character.charCount(cp);
            if (!isEmojiCodePoint(cp)) {
                sb.appendCodePoint(cp);
            }
            i += charCount;
        }

        final String[] lines = sb.toString().replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        final StringBuilder normalized = new StringBuilder(sb.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                normalized.append('\n');
            }
            normalized.append(lines[i].replaceAll("[ \\t]{2,}", " ").replaceAll("^[ \\t]+|[ \\t]+$", ""));
        }
        final String cleaned = normalized.toString().trim();
        if (preserveNonBlankFallback && cleaned.isEmpty() && !text.trim().isEmpty()) {
            return text.trim();
        }
        return cleaned;
    }

    private static boolean isEmojiCodePoint(final int cp) {
        return (cp >= 0x1F000 && cp <= 0x1FAFF)
                || (cp >= 0x2600 && cp <= 0x27BF)
                || cp == 0x231A
                || cp == 0x231B
                || (cp >= 0x23E9 && cp <= 0x23FA)
                || cp == 0x200D
                || cp == 0xFE0F
                || cp == 0xFE0E
                || cp == 0x20E3
                || cp == 0x203C
                || cp == 0x2049
                || cp == 0x2B50
                || cp == 0x2B55;
    }

    public static boolean isCalendarSyncPreference(@Nullable final String config) {
        if (config == null) {
            return false;
        }
        return switch (config) {
            case DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR,
                 GBPrefs.CALENDAR_BLACKLIST,
                 DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_COLOR_BLACKLIST,
                 DeviceSettingsPreferenceConst.PREF_CALENDAR_LOOKAHEAD_DAYS,
                 DeviceSettingsPreferenceConst.PREF_SYNC_BIRTHDAYS,
                 DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED,
                 DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED,
                 DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_FOCUS_TIME,
                 DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_ALL_DAY,
                 DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_WORKING_LOCATION,
                 DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_EVENT_REMINDERS,
                 DeviceSettingsPreferenceConst.PREF_CALENDAR_STRIP_EMOJIS -> true;
            default -> false;
        };
    }

    @VisibleForTesting
    static boolean isCalendarSyncEnabled(final Prefs prefs) {
        return prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR, false);
    }

    @VisibleForTesting
    static EventFilterSettings resolveEventFilterSettings(final Prefs prefs) {
        return new EventFilterSettings(
                !prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED, false),
                !prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED, false),
                !prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_ALL_DAY, true),
                !prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_FOCUS_TIME, true),
                !prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_WORKING_LOCATION, true)
        );
    }

    public CalendarManager(final Context context, final String deviceAddress) {
        this.mContext = context;
        this.deviceAddress = deviceAddress;
        loadCalendarsBlackList();
        loadColorBlackList();
    }

    public List<CalendarEvent> getCalendarEventList() {
        final Prefs prefs = new Prefs(GBApplication.getDeviceSpecificSharedPrefs(deviceAddress));
        final int lookaheadDays = Math.max(1, prefs.getInt(DeviceSettingsPreferenceConst.PREF_CALENDAR_LOOKAHEAD_DAYS, 7));
        return getCalendarEventList(lookaheadDays);
    }

    public List<CalendarEvent> getCalendarEventList(final int lookaheadDays) {
        loadCalendarsBlackList();
        loadColorBlackList();

        final Prefs prefs = new Prefs(GBApplication.getDeviceSpecificSharedPrefs(deviceAddress));

        final List<CalendarEvent> calendarEventList = new ArrayList<>();

        // Calendar events and birthdays both depend on the master calendar sync switch.
        if (isCalendarSyncEnabled(prefs)) {
            if (mContext.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
                calendarEventList.addAll(getCalendarEvents(lookaheadDays));
            } else {
                LOG.warn("Calendar sync is enabled, but calendar access is not granted");
            }

            if (prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_SYNC_BIRTHDAYS, false)) {
                if (mContext.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                    calendarEventList.addAll(getBirthdays(lookaheadDays));
                    calendarEventList.sort(Comparator.comparingInt(CalendarEvent::getBeginSeconds));
                } else {
                    LOG.warn("Birthday sync is enabled, but contact access is not granted");
                }
            }
        }

        return calendarEventList;
    }

    static boolean isLocalReminder(final int method, final int minutes) {
        // METHOD_DEFAULT may carry an explicit lead time. MINUTES_DEFAULT has no usable offset.
        return (method == CalendarContract.Reminders.METHOD_ALERT ||
                method == CalendarContract.Reminders.METHOD_DEFAULT) &&
                minutes != CalendarContract.Reminders.MINUTES_DEFAULT;
    }

    private List<CalendarEvent> getCalendarEvents(final int lookaheadDays) {
        final List<CalendarEvent> calendarEventList = new ArrayList<>();

        Calendar cal = GregorianCalendar.getInstance();
        long dtStart = cal.getTimeInMillis();
        cal.add(Calendar.DATE, lookaheadDays);
        long dtEnd = cal.getTimeInMillis();

        Uri.Builder eventsUriBuilder = Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(eventsUriBuilder, dtStart);
        ContentUris.appendId(eventsUriBuilder, dtEnd);
        Uri eventsUri = eventsUriBuilder.build();

        final String[] EVENT_INSTANCE_PROJECTION = new String[]{
                Instances._ID,
                Instances.BEGIN,
                Instances.END,
                Instances.DURATION,
                Instances.TITLE,
                Instances.DESCRIPTION,
                Instances.EVENT_LOCATION,
                Instances.ORGANIZER,
                Instances.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME,
                Instances.CALENDAR_COLOR,
                Instances.EVENT_COLOR,
                Instances.ALL_DAY,
                Instances.EVENT_ID, //needed for reminders
                CalendarContract.Calendars.ACCOUNT_TYPE,
                Instances.CALENDAR_ID,
                Instances.RRULE,
                Instances.STATUS,
                Instances.SELF_ATTENDEE_STATUS,
                Instances.HAS_EXTENDED_PROPERTIES
        };

        final Prefs prefs = new Prefs(GBApplication.getDeviceSpecificSharedPrefs(deviceAddress));
        final boolean stripEmojis = prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_STRIP_EMOJIS, false);
        final EventFilterSettings filters = resolveEventFilterSettings(prefs);
        final SelectionQuery query = buildEventSelection(filters);

        try (Cursor evtCursor = mContext.getContentResolver().query(eventsUri, EVENT_INSTANCE_PROJECTION, query.selection(), query.selectionArgs(), Instances.BEGIN + " ASC")) {
            if (evtCursor == null || evtCursor.getCount() == 0) {
                LOG.debug("Queried calendar events: lookaheadDays={}, rawRows=0, kept=0", lookaheadDays);
                return calendarEventList;
            }
            final int rawRows = evtCursor.getCount();
            while (evtCursor.moveToNext()) {
                try {
                    long start = evtCursor.getLong(evtCursor.getColumnIndexOrThrow(Instances.BEGIN));
                    long end = resolveEventEndMillis(
                            start,
                            evtCursor.getLong(evtCursor.getColumnIndexOrThrow(Instances.END)),
                            evtCursor.getString(evtCursor.getColumnIndexOrThrow(Instances.DURATION))
                    );

                    final String rawTitle = evtCursor.getString(evtCursor.getColumnIndexOrThrow(Instances.TITLE));
                    final String rawDescription = evtCursor.getString(evtCursor.getColumnIndexOrThrow(Instances.DESCRIPTION));
                    final String rawLocation = evtCursor.getString(evtCursor.getColumnIndexOrThrow(Instances.EVENT_LOCATION));
                    CalendarEvent calEvent = new CalendarEvent(
                            start,
                            end,
                            evtCursor.getLong(evtCursor.getColumnIndexOrThrow(Instances._ID)),
                            evtCursor.getLong(evtCursor.getColumnIndexOrThrow(Instances.EVENT_ID)),
                            stripEmojis ? stripEmojis(rawTitle, true) : rawTitle,
                            stripEmojis ? stripEmojis(rawDescription, false) : rawDescription,
                            stripEmojis ? stripEmojis(rawLocation, false) : rawLocation,
                            evtCursor.getString(evtCursor.getColumnIndexOrThrow(Instances.CALENDAR_DISPLAY_NAME)),
                            evtCursor.getString(evtCursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_NAME)),
                            evtCursor.getInt(evtCursor.getColumnIndexOrThrow(Instances.CALENDAR_COLOR)),
                            evtCursor.getInt(evtCursor.getColumnIndexOrThrow(Instances.EVENT_COLOR)),
                            evtCursor.getInt(evtCursor.getColumnIndexOrThrow(Instances.ALL_DAY)) != 0,
                            evtCursor.getString(evtCursor.getColumnIndexOrThrow(Instances.ORGANIZER)),
                            evtCursor.getString(evtCursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_TYPE)),
                            evtCursor.getString(evtCursor.getColumnIndexOrThrow(Instances.CALENDAR_ID)),
                            evtCursor.getString(evtCursor.getColumnIndexOrThrow(Instances.RRULE)),
                            evtCursor.getInt(evtCursor.getColumnIndexOrThrow(Instances.STATUS)),
                            evtCursor.getInt(evtCursor.getColumnIndexOrThrow(Instances.SELF_ATTENDEE_STATUS))
                    );


                    // Filter now to avoid any reminder looking up the reminders.
                    boolean hasExtendedProperties = evtCursor.getInt(evtCursor.getColumnIndexOrThrow(Instances.HAS_EXTENDED_PROPERTIES)) != 0;
                    if (isCalendarBlacklisted(calEvent.getUniqueCalName()) ||
                        isColorBlacklistedForCalendar(calEvent.getUniqueCalName(), calEvent.getColor()) ||
                        (hasExtendedProperties && isExtendedPropertyBlacklisted(calEvent.getEventId()))) {
                        LOG.debug("event {} - {} skipped because it's blacklisted or filtered", calEvent.getUniqueCalName(), calEvent.getTitle());
                        continue;
                    }

                    // Query reminders for this event
                    try (Cursor reminderCursor = mContext.getContentResolver().query(
                            CalendarContract.Reminders.CONTENT_URI,
                            null,
                            CalendarContract.Reminders.EVENT_ID + " = ?",
                            new String[]{String.valueOf(calEvent.getEventId())},
                            null
                    )) {
                        if (reminderCursor != null && reminderCursor.getCount() > 0) {
                            final List<Long> reminders = new ArrayList<>();
                            final int minutesColumn = reminderCursor.getColumnIndexOrThrow(CalendarContract.Reminders.MINUTES);
                            final int methodColumn = reminderCursor.getColumnIndexOrThrow(CalendarContract.Reminders.METHOD);
                            while (reminderCursor.moveToNext()) {
                                if (reminderCursor.isNull(minutesColumn) || reminderCursor.isNull(methodColumn)) {
                                    continue;
                                }
                                final int minutes = reminderCursor.getInt(minutesColumn);
                                final int method = reminderCursor.getInt(methodColumn);
                                if (isLocalReminder(method, minutes)) {
                                    reminders.add(calEvent.getBegin() - minutes * 60_000L);
                                }
                            }

                            calEvent.setRemindersAbsoluteTs(reminders);
                        }
                    } catch (final Exception e) {
                        LOG.warn("failed to get reminder for event", e);
                    }

                    calendarEventList.add(calEvent);
                } catch (final Exception e) {
                    LOG.warn("Skipping malformed calendar event row", e);
                }
            }
            LOG.debug("Queried calendar events: lookaheadDays={}, rawRows={}, kept={}", lookaheadDays, rawRows, calendarEventList.size());
            return calendarEventList;
        } catch (final Exception e) {
            LOG.error("could not query calendar, permission denied?", e);
            return calendarEventList;
        }
    }

    public List<CalendarEvent> getBirthdays(final int lookaheadDays) {
        final String[] projection = new String[]{
                ContactsContract.CommonDataKinds.Event.CONTACT_ID,
                ContactsContract.CommonDataKinds.Event.START_DATE,
                ContactsContract.CommonDataKinds.Event.DISPLAY_NAME
        };
        final String selection = ContactsContract.Data.MIMETYPE + " = ? AND " +
                ContactsContract.CommonDataKinds.Event.TYPE + " = ?";
        final String[] selectionArgs = new String[]{
                ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE,
                String.valueOf(ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY)
        };
        final List<CalendarEvent> birthdays = new LinkedList<>();
        final LocalDate maxDate = LocalDate.now().plusDays(lookaheadDays);
        final boolean stripEmojis = new Prefs(GBApplication.getDeviceSpecificSharedPrefs(deviceAddress))
                .getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_STRIP_EMOJIS, false);

        try (Cursor birthdayCursor = mContext.getContentResolver().query(ContactsContract.Data.CONTENT_URI, projection, selection, selectionArgs, ContactsContract.CommonDataKinds.Event.START_DATE + " ASC")) {
            if (birthdayCursor == null || birthdayCursor.getCount() == 0) {
                return birthdays;
            }
            while (birthdayCursor.moveToNext()) {
                final String contactId = birthdayCursor.getString(birthdayCursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Event.CONTACT_ID));
                final String birthdayStr = birthdayCursor.getString(birthdayCursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Event.START_DATE));
                final String displayName = birthdayCursor.getString(birthdayCursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Event.DISPLAY_NAME));
                final LocalDate birthday = parseBirthday(birthdayStr);
                if (birthday == null || birthday.isAfter(maxDate)) {
                    continue;
                }

                // Follow the same logic as CalendarContract - all day events have the start
                // timestamp at the UTC midnight boundary
                final long startTimestampUtc = DateTimeUtils.dayStartUtc(birthday).getTime();

                final String rawBirthdayTitle = mContext.getString(R.string.contact_birthday, displayName);
                birthdays.add(new CalendarEvent(
                        startTimestampUtc,
                        startTimestampUtc + 86400000L - 1L,
                        contactId.hashCode(),
                        contactId.hashCode(),
                        stripEmojis ? stripEmojis(rawBirthdayTitle, true) : rawBirthdayTitle,
                        null,
                        null,
                        mContext.getString(R.string.birthdays),
                        mContext.getString(R.string.pref_contacts_title),
                        0,
                        0,
                        true,
                        null,
                        CalendarContract.ACCOUNT_TYPE_LOCAL,
                        null,
                        null,
                        0,
                        0
                ));
            }
        } catch (final Exception e) {
            LOG.error("Failed to query birthdays", e);
        }
        return birthdays;
    }

    @Nullable
    private LocalDate parseBirthday(final String birthdayStr) {
        final LocalDate birthday;
        final LocalDate now = LocalDate.now();

        try {
            if (birthdayStr.startsWith("--")) {
                // MM-DD
                final String monthDay = birthdayStr.substring(2);
                birthday = LocalDate.parse(now.getYear() + "-" + monthDay, DateTimeFormatter.ofPattern("yyyy-MM-dd"));
            } else {
                birthday = LocalDate.parse(birthdayStr, DateTimeFormatter.ISO_LOCAL_DATE).withYear(now.getYear());
            }
        } catch (final DateTimeParseException e) {
            LOG.error("Failed to parse birthday {}", birthdayStr, e);
            return null;
        }

        if (birthday.isAfter(now) || birthday.isEqual(now)) {
            return birthday;
        }

        return birthday.plusYears(1);
    }

    public List<CalendarEntry> getCalendars() {
        final String[] COLOR_PROJECTION = new String[] {
            CalendarContract.Colors.COLOR, CalendarContract.Colors.ACCOUNT_NAME
        };

        final String COLOR_SELECTION = CalendarContract.Colors.COLOR_TYPE + " = " + CalendarContract.Colors.TYPE_EVENT;

        Map<String, Set<Integer>> eventColors = new HashMap<>();
        try (Cursor colorCursor = mContext.getContentResolver().query(CalendarContract.Colors.CONTENT_URI, COLOR_PROJECTION, COLOR_SELECTION, null,  CalendarContract.Colors.ACCOUNT_NAME)) {
            if (colorCursor != null && colorCursor.getCount() > 0) {
                while (colorCursor.moveToNext()) {
                    final int color = colorCursor.getInt(colorCursor.getColumnIndexOrThrow(CalendarContract.Colors.COLOR));
                    final String account = colorCursor.getString(colorCursor.getColumnIndexOrThrow(CalendarContract.Colors.ACCOUNT_NAME));
                    if (eventColors.containsKey(account)) {
                        eventColors.get(account).add(color);
                    } else {
                        // Some events have no color, aka 0, add that as an option to all lists.
                        eventColors.put(account, new HashSet<>(List.of(0, color)));
                    }
                }
            }
        } catch (final Exception e) {
            LOG.warn("failed to getting colors", e);
        }

        final String[] CALENDAR_PROJECTION = new String[]{
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME,
                CalendarContract.Calendars.CALENDAR_COLOR
        };

        ArrayList<CalendarEntry> out = new ArrayList<>();
        try (Cursor cur = mContext.getContentResolver().query(
                CalendarContract.Calendars.CONTENT_URI, CALENDAR_PROJECTION, null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                out.add(new CalendarEntry(cur.getString(0),
                                          cur.getString(1),
                                          cur.getInt(2),
                                          eventColors.getOrDefault(cur.getString(1),
                                                                   new HashSet<>(List.of()))));
            }
        }
        return out;
    }

    private boolean isExtendedPropertyBlacklisted(long eventId) {
        final Prefs prefs = new Prefs(GBApplication.getDeviceSpecificSharedPrefs(deviceAddress));
        final EventFilterSettings filters = resolveEventFilterSettings(prefs);
        boolean filterFocusTime = filters.filterFocusTime();
        boolean filterWorkingLocations = filters.filterWorkingLocations();

        // If both filters are disabled, or the API level is not high enough, no need to even try
        // querying the properties table.
        if (!filterFocusTime && !filterWorkingLocations) {
            return false;
        }

        try (Cursor propCursor = mContext.getContentResolver().query(
                CalendarContract.ExtendedProperties.CONTENT_URI,
                new String[] { CalendarContract.ExtendedProperties.VALUE },
                CalendarContract.Reminders.EVENT_ID + " = ? AND " +
                    CalendarContract.ExtendedProperties.NAME + " = ?",
                new String[]{ String.valueOf(eventId), "shared:calendarProviderEventType" },
                null)) {
            while (propCursor != null && propCursor.moveToNext()) {
                String propValue = propCursor.getString(propCursor.getColumnIndexOrThrow(CalendarContract.ExtendedProperties.VALUE));
                if (isExtendedPropertyTypeBlacklisted(propValue, filterFocusTime, filterWorkingLocations)) {
                    return true;
                }
            }
        } catch (final Exception e) {
            LOG.warn("Failed to query extended properties for event {}", eventId, e);
        }
        return false;
    }

    public boolean isCalendarBlacklisted(String calendarUniqueName) {
        if (calendarBlacklist == null) {
            LOG.warn("isCalendarBlacklisted: calendarBlacklist is null!");
        }
        return calendarBlacklist != null && calendarBlacklist.contains(calendarUniqueName);
    }

    public void addCalendarToBlacklist(String calendarUniqueName) {
        if (calendarBlacklist.add(calendarUniqueName)) {
            LOG.info("Blacklisted calendar {}", calendarUniqueName);
            saveCalendarsBlackList();
        } else {
            LOG.warn("Calendar {} already blacklisted!", calendarUniqueName);
        }
    }

    public void removeFromCalendarBlacklist(String calendarUniqueName) {
        calendarBlacklist.remove(calendarUniqueName);
        LOG.info("Unblacklisted calendar {}", calendarUniqueName);
        saveCalendarsBlackList();
    }

    private void loadCalendarsBlackList() {
        SharedPreferences sharedPrefs = GBApplication.getDeviceSpecificSharedPrefs(deviceAddress);

        LOG.info("Loading calendarBlacklist");
        final Set<String> storedBlacklist = sharedPrefs.getStringSet(GBPrefs.CALENDAR_BLACKLIST, null);
        calendarBlacklist = storedBlacklist != null ? new HashSet<>(storedBlacklist) : new HashSet<>();
        LOG.info("Loaded calendarBlacklist has {} entries", calendarBlacklist.size());
    }

    private void saveCalendarsBlackList() {
        final SharedPreferences sharedPrefs = GBApplication.getDeviceSpecificSharedPrefs(deviceAddress);

        LOG.info("Saving calendarBlacklist with {} entries", calendarBlacklist.size());
        SharedPreferences.Editor editor = sharedPrefs.edit();
        if (calendarBlacklist.isEmpty()) {
            editor.putStringSet(GBPrefs.CALENDAR_BLACKLIST, null);
        } else {
            Prefs.putStringSet(editor, GBPrefs.CALENDAR_BLACKLIST, calendarBlacklist);
        }
        editor.apply();
    }

    public boolean isColorBlacklistedForCalendar(String calendarUniqueName, int color) {
        if (colorBlacklist == null) {
            LOG.warn("isColorBlacklistedForCalendar: colorBlacklist is null!");
        }
        return colorBlacklist != null &&
               colorBlacklist.containsKey(calendarUniqueName) &&
               colorBlacklist.get(calendarUniqueName).contains(color);
    }

    public void addColorToBlacklistForCalendar(String calendarUniqueName, int color) {
        if (colorBlacklist.containsKey(calendarUniqueName)) {
            if (colorBlacklist.get(calendarUniqueName).add(color)) {
                LOG.info("Blacklisted color {} {}", calendarUniqueName, color);
                saveColorBlackList();
            } else {
                LOG.warn("Color {} {} already blacklisted!", calendarUniqueName, color);
            }
        } else {
            colorBlacklist.put(calendarUniqueName, new HashSet<>(List.of(color)));
            LOG.info("Blacklisted color {} {}", calendarUniqueName, color);
            saveColorBlackList();
        }
    }

    public void removeColorFromBlacklistForCalendar(String calendarUniqueName, int color) {
        if (colorBlacklist.containsKey(calendarUniqueName)) {
            colorBlacklist.get(calendarUniqueName).remove(color);
            if (colorBlacklist.get(calendarUniqueName).isEmpty()) {
                colorBlacklist.remove(calendarUniqueName);
            }
            LOG.info("Unblacklisted color {} {}", calendarUniqueName, color);
            saveColorBlackList();
        }
    }

    private void loadColorBlackList() {
        SharedPreferences sharedPrefs = GBApplication.getDeviceSpecificSharedPrefs(deviceAddress);
        colorBlacklist = new HashMap<>();
        String serializedColorBlackList = sharedPrefs.getString(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_COLOR_BLACKLIST, null);
        if (serializedColorBlackList != null && !serializedColorBlackList.isEmpty()) {
            LOG.info("Loading colorBlacklist from json {}", serializedColorBlackList);
            JSONObject json = null;
            try {
                json = new JSONObject(serializedColorBlackList);
                for (Iterator<String> it = json.keys(); it.hasNext(); ) {
                    String calendarName = it.next();
                    JSONArray colorJson = json.getJSONArray(calendarName);
                    HashSet<Integer> colors = new HashSet<>();
                    for (int i = 0; i < colorJson.length(); i++) {
                        colors.add(colorJson.getInt(i));
                    }
                    colorBlacklist.put(calendarName, colors);
                }
            } catch (JSONException e) {
                LOG.warn("Error parsing colors from prefs: {}", e.toString());
            }
        }

        LOG.info("Loaded colorBlacklist has {} entries", colorBlacklist.size());
    }

    private void saveColorBlackList() {
        final SharedPreferences sharedPrefs = GBApplication.getDeviceSpecificSharedPrefs(deviceAddress);

        LOG.info("Saving colorBlacklist with {} entries", colorBlacklist.size());
        SharedPreferences.Editor editor = sharedPrefs.edit();
        if (colorBlacklist.isEmpty()) {
            editor.putString(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_COLOR_BLACKLIST, null);
        } else {
            JSONObject json = new JSONObject();
            for (Map.Entry<String, HashSet<Integer>> entry : colorBlacklist.entrySet()) {
                JSONArray colorList = new JSONArray();
                for (int color : entry.getValue()) {
                    colorList.put(color);
                }
                try {
                    json.put(entry.getKey(), colorList);
                } catch (JSONException e) {
                    LOG.warn("Error serializing colors to prefs: {}", e.toString());
                }
            }

            editor.putString(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_COLOR_BLACKLIST, json.toString());
        }
        editor.apply();
    }

}
