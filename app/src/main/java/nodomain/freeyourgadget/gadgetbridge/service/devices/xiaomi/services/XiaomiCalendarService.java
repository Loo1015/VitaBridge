/*  Copyright (C) 2023-2024 José Rebelo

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.services;

import static nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.TimeUnit;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.model.CalendarEventSpec;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Calendar;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.CalendarInfo;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiSupport;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;
import nodomain.freeyourgadget.gadgetbridge.util.calendar.CalendarEvent;
import nodomain.freeyourgadget.gadgetbridge.util.calendar.CalendarManager;

public class XiaomiCalendarService extends AbstractXiaomiService {
    private static final Logger LOG = LoggerFactory.getLogger(XiaomiCalendarService.class);

    public static final int COMMAND_TYPE = 12;

    private static final int CMD_CALENDAR_SET = 1;
    private static final int CMD_CALENDAR_WEAR_REQUEST = 2;

    public static final int MAX_EVENTS = 20;
    static final int MAX_TITLE_BYTES = 90;
    static final int MAX_DESCRIPTION_BYTES = 45;
    static final int MAX_LOCATION_BYTES = 60;

    private CalendarInfo.List lastSync;

    public XiaomiCalendarService(final XiaomiSupport support) {
        super(support);
    }

    @Override
    public void handleCommand(final XiaomiProto.Command cmd) {
        switch (cmd.getSubtype()) {
            case CMD_CALENDAR_SET:
                if (cmd.hasStatus() && cmd.getStatus() != 0) {
                    LOG.warn("Calendar sync returned non-zero status {}", cmd.getStatus());
                } else {
                    LOG.debug("Got calendar sync ack, status={}", cmd.getStatus());
                }
                return;
            case CMD_CALENDAR_WEAR_REQUEST:
                LOG.debug("Device requested calendar sync");
                syncCalendar(true);
                return;
            default:
                LOG.warn("Unknown calendar command {}", cmd.getSubtype());
        }
    }

    @Override
    public void initialize() {
        lastSync = null;
        if (!getCoordinator().supportsCalendarEvents(getSupport().getDevice())) {
            return;
        }
        syncCalendar();
    }

    @Override
    public boolean onSendConfiguration(final String config, final Prefs prefs) {
        if (CalendarManager.isCalendarSyncPreference(config)) {
            if (getCoordinator().supportsCalendarEvents(getSupport().getDevice())) {
                syncCalendar(true);
            }
            return true;
        }

        return false;
    }

    public void onAddCalendarEvent(final CalendarEventSpec ignoredCalendarEventSpec) {
        // we must sync everything
        syncCalendar();
    }

    public void onDeleteCalendarEvent(final byte ignoredType, final long ignoredId) {
        // we must sync everything
        syncCalendar();
    }

    public void syncCalendar() {
        syncCalendar(false);
    }

    public void syncCalendar(final boolean force) {
        if (!getCoordinator().supportsCalendarEvents(getSupport().getDevice())) {
            return;
        }
        final boolean syncEnabled = GBApplication.getDeviceSpecificSharedPrefs(getSupport().getDevice().getAddress())
                .getBoolean(PREF_SYNC_CALENDAR, false);
        final List<CalendarEvent> calendarEvents = syncEnabled
                ? new CalendarManager(getSupport().getContext(), getSupport().getDevice().getAddress()).getCalendarEventList()
                : List.of();
        syncCalendar(syncEnabled, calendarEvents, System.currentTimeMillis(), force);
    }

    @VisibleForTesting
    void syncCalendar(final boolean syncEnabled, final List<CalendarEvent> calendarEvents, final long now) {
        syncCalendar(syncEnabled, calendarEvents, now, false);
    }

    @VisibleForTesting
    void syncCalendar(final boolean syncEnabled, final List<CalendarEvent> calendarEvents, final long now, final boolean force) {
        // The next reminder may change between syncs even when the source event is identical.
        final CalendarInfo.List payload = buildSyncPayload(syncEnabled, calendarEvents, now);
        if (!force && payload.equals(lastSync)) {
            LOG.debug("Already synced this set of events, won't send to device");
            return;
        }

        final XiaomiProto.Command command = XiaomiProto.Command.newBuilder()
                .setType(COMMAND_TYPE)
                .setSubtype(CMD_CALENDAR_SET)
                .setCalendar(Calendar.newBuilder().setCalendarSync(payload))
                .build();
        LOG.debug("Syncing {} calendar events ({} bytes, force={}, disabled={})",
                payload.getEventCount(), command.getSerializedSize(), force, payload.getDisabled());
        getSupport().sendCommand("sync calendar", command);
        lastSync = payload;
    }

    @VisibleForTesting
    static CalendarInfo.List buildSyncPayload(final boolean syncEnabled, final List<CalendarEvent> calendarEvents, final long now) {
        final var calendarSync = CalendarInfo.List.newBuilder();

        if (!syncEnabled) {
            LOG.debug("Calendar sync is disabled");
            calendarSync.setDisabled(true);
        } else {
            // Explicitly clear proto2 optional disabled flag so firmware exits the disabled prompt.
            calendarSync.setDisabled(false);
            int nEvents = 0;

            for (final CalendarEvent calendarEvent : calendarEvents) {
                if (++nEvents > MAX_EVENTS) {
                    LOG.warn("Syncing only first {} events of {}", MAX_EVENTS, calendarEvents.size());
                    break;
                }

                calendarSync.addEvent(buildEvent(calendarEvent, now));
            }
        }

        return calendarSync.build();
    }

    static CalendarInfo buildEvent(final CalendarEvent event, final long now) {
        final CalendarInfo.Builder builder = CalendarInfo.newBuilder()
                .setTitle(truncateUtf8Bytes(event.getTitle(), MAX_TITLE_BYTES))
                .setDescription(truncateUtf8Bytes(event.getDescription(), MAX_DESCRIPTION_BYTES))
                .setLocation(truncateUtf8Bytes(event.getLocation(), MAX_LOCATION_BYTES))
                .setStart(event.getBeginSeconds())
                .setEnd((int) (event.getEnd() / 1000))
                .setAllDay(event.isAllDay());

        // Xiaomi firmware treats tag 7 (reminder_minutes) as proto2 required int32 (default 0 in
        // Mi Fitness v3.62.0). Omitting it causes the decoder to drop the entire CalendarInfo.List packet.
        // Reminder rows are unordered. Pick the next upcoming one, falling back to 0 when none apply.
        long next = Long.MAX_VALUE;
        for (final long reminder : event.getRemindersAbsoluteTs()) {
            if (reminder >= now && reminder <= event.getBegin() && reminder < next) {
                next = reminder;
            }
        }
        final int notifyMinutesBefore = (next != Long.MAX_VALUE)
                ? (int) TimeUnit.MILLISECONDS.toMinutes(event.getBegin() - next)
                : 0;
        builder.setNotifyMinutesBefore(notifyMinutesBefore);
        return builder.build();
    }

    @VisibleForTesting
    static String truncateUtf8Bytes(@Nullable final String value, final int maxBytes) {
        if (value == null || value.isEmpty() || maxBytes <= 0) {
            return "";
        }
        int byteCount = 0;
        int i = 0;
        final int len = value.length();
        while (i < len) {
            final int cp = value.codePointAt(i);
            final int cpBytes;
            if (cp <= 0x7F) {
                cpBytes = 1;
            } else if (cp <= 0x7FF) {
                cpBytes = 2;
            } else if (cp <= 0xFFFF) {
                cpBytes = 3;
            } else {
                cpBytes = 4;
            }
            if (byteCount + cpBytes > maxBytes) {
                return value.substring(0, i);
            }
            byteCount += cpBytes;
            i += Character.charCount(cp);
        }
        return value;
    }
}
