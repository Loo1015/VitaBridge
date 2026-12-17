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

import android.content.Intent;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TimeZone;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.entities.User;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.Reminder;
import nodomain.freeyourgadget.gadgetbridge.model.WorldClock;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.AlarmDelete;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.AlarmDetails;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.AlarmInfo;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.ReminderDelete;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.ReminderDetails;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Reminders;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.ReminderInfo;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Schedule;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.WearCommon;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.WorldClocks;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiPreferences;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiSupport;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;

public class XiaomiScheduleService extends AbstractXiaomiService {
    private static final Logger LOG = LoggerFactory.getLogger(XiaomiScheduleService.class);

    public static final int COMMAND_TYPE = 17;

    private static final int CMD_ALARMS_GET = 0;
    private static final int CMD_ALARMS_CREATE = 1;
    private static final int CMD_ALARMS_EDIT = 2;
    private static final int CMD_ALARMS_DELETE = 4;
    private static final int CMD_SLEEP_MODE_GET = 8;
    private static final int CMD_SLEEP_MODE_SET = 9;
    private static final int CMD_WORLD_CLOCKS_GET = 10;
    private static final int CMD_WORLD_CLOCKS_SET = 11;
    private static final int CMD_REMINDERS_GET = 14;
    private static final int CMD_REMINDERS_CREATE = 15;
    private static final int CMD_REMINDERS_EDIT = 17;
    private static final int CMD_REMINDERS_DELETE = 18;

    private static final int REPETITION_ONCE = 0;
    private static final int REPETITION_DAILY = 1;
    private static final int REPETITION_WEEKLY = 5;
    private static final int REPETITION_MONTHLY = 7;
    private static final int REPETITION_YEARLY = 8;

    private static final int ALARM_SMART = 1;
    private static final int ALARM_NORMAL = 2;

    // Reminders created by this service will have this prefix
    private static final String REMINDER_DB_PREFIX = "xiaomi_";

    private static final Map<String, String> WORLD_CLOCK_CODES = new HashMap<String, String>() {{
        put("Europe/Lisbon", "C173");
        put("Australia/Sydney", "C151");
        // TODO map everything
    }};

    // Map of GB alarm slot (0-indexed) to the Alarm returned by the watch. The slot does NOT
    // necessarily match the watch ID: after band-side churn the watch may reuse high IDs, so the
    // mapping is rebuilt from each watch list using watchAlarmIds below.
    private final Map<Integer, Alarm> watchAlarms = new HashMap<>();
    // Map of GB alarm slot to the real watch alarm ID, so edits/deletes can address the right alarm.
    private final Map<Integer, Integer> watchAlarmIds = new HashMap<>();
    private final Map<String, Reminder> watchReminders = new HashMap<>();

    private int maxAlarms = 0;
    private boolean alarmsSynced = false;
    // Latest user save that arrived before the first watch list of this connection.
    private ArrayList<? extends Alarm> stashedAlarms = null;

    private int pendingAlarmAcks = 0;
    private int pendingReminderAcks = 0;

    public XiaomiScheduleService(final XiaomiSupport support) {
        super(support);
    }

    @Override
    public void handleCommand(final XiaomiProto.Command cmd) {
        switch (cmd.getSubtype()) {
            case CMD_ALARMS_GET:
                handleAlarms(cmd.getSchedule().getAlarms());
                return;
            case CMD_ALARMS_CREATE:
                if (pendingAlarmAcks > 0) {
                    pendingAlarmAcks--;
                }
                LOG.debug("Got alarms create ack, remaining {}", pendingAlarmAcks);
                if (pendingAlarmAcks <= 0) {
                    LOG.debug("Requesting alarms after all acks");
                    requestAlarms();
                }
                return;
            case CMD_SLEEP_MODE_SET:
                LOG.debug("Got sleep mode set ack, status={}", cmd.getStatus());
                return;
            case CMD_WORLD_CLOCKS_GET:
                handleWorldClocks(cmd.getSchedule().getWorldClocks());
                return;
            case CMD_SLEEP_MODE_GET:
                handleSleepModeConfig(cmd.getSchedule().getSleepMode());
                return;
            case CMD_REMINDERS_GET:
                handleReminders(cmd.getSchedule().getReminders());
                return;
            case CMD_REMINDERS_CREATE:
                if (pendingReminderAcks > 0) {
                    pendingReminderAcks--;
                }
                LOG.debug("Got reminders create ack, remaining {}", pendingReminderAcks);
                if (pendingReminderAcks <= 0) {
                    LOG.debug("Requesting reminders after all acks");
                    requestReminders();
                }
                return;
        }

        LOG.warn("Unknown schedule command subtype {} (type={})", cmd.getSubtype(), cmd.getType());
    }

    @Override
    public void initialize() {
        watchAlarms.clear();
        watchAlarmIds.clear();
        watchReminders.clear();
        maxAlarms = 0;
        alarmsSynced = false;
        stashedAlarms = null;
        pendingAlarmAcks = 0;
        pendingReminderAcks = 0;

        if (getCoordinator().supportsAlarms()) {
            requestAlarms();
        }
        requestReminders();
        requestWorldClocks();
        getSupport().sendCommand("get sleep mode", COMMAND_TYPE, CMD_SLEEP_MODE_GET);
    }

    @Override
    public boolean onSendConfiguration(final String config, final Prefs prefs) {
        switch (config) {
            case DeviceSettingsPreferenceConst.PREF_REFRESH_ALARMS_FROM_DEVICE:
                requestAlarms();
                return true;
            case DeviceSettingsPreferenceConst.PREF_SLEEP_MODE_SCHEDULE_ENABLED:
            case DeviceSettingsPreferenceConst.PREF_SLEEP_MODE_SCHEDULE_START:
            case DeviceSettingsPreferenceConst.PREF_SLEEP_MODE_SCHEDULE_END:
                setSleepModeConfig();
                return true;
        }

        return false;
    }

    public void requestReminders() {
        getSupport().sendCommand("request reminders", COMMAND_TYPE, CMD_REMINDERS_GET);
    }

    public void handleReminders(final Reminders reminders) {
        LOG.debug("Got {} reminders from the watch", reminders.getReminderCount());

        final GBDeviceEventUpdatePreferences eventUpdatePreferences = new GBDeviceEventUpdatePreferences()
                .withPreference(XiaomiPreferences.PREF_REMINDER_SLOTS, reminders.getMaxReminders());

        getSupport().evaluateGBDeviceEvent(eventUpdatePreferences);

        watchReminders.clear();
        for (final var reminder : reminders.getReminderList()) {
            final var gbReminder = new nodomain.freeyourgadget.gadgetbridge.entities.Reminder();
            gbReminder.setReminderId(REMINDER_DB_PREFIX + reminder.getId());
            gbReminder.setMessage(reminder.getReminderDetails().getTitle());
            gbReminder.setDate(XiaomiPreferences.toDate(reminder.getReminderDetails().getDate(), reminder.getReminderDetails().getTime()));

            switch (reminder.getReminderDetails().getRepeatMode()) {
                case REPETITION_DAILY:
                    gbReminder.setRepetition(Reminder.EVERY_DAY);
                    break;
                case REPETITION_WEEKLY:
                    gbReminder.setRepetition(Reminder.EVERY_WEEK);
                    // TODO support for weekly repeat flags reminder.getReminderDetails().getRepeatFlags()
                    break;
                case REPETITION_MONTHLY:
                    gbReminder.setRepetition(Reminder.EVERY_MONTH);
                    break;
                case REPETITION_YEARLY:
                    gbReminder.setRepetition(Reminder.EVERY_YEAR);
                    break;
                case REPETITION_ONCE:
                default:
                    gbReminder.setRepetition(Reminder.ONCE);
                    break;
            }

            watchReminders.put(gbReminder.getReminderId(), gbReminder);
        }

        final List<nodomain.freeyourgadget.gadgetbridge.entities.Reminder> dbReminders = DBHelper.getReminders(getSupport().getDevice());

        final Set<String> dbReminderIds = new HashSet<>();

        int numUpdatedReminders = 0;

        // Delete reminders that do not exist on the watch anymore
        for (nodomain.freeyourgadget.gadgetbridge.entities.Reminder reminder : dbReminders) {
            if (!reminder.getReminderId().startsWith(REMINDER_DB_PREFIX)) {
                LOG.debug("Deleting reminder {}", reminder.getReminderId());
                DBHelper.delete(reminder);
                numUpdatedReminders++;
                continue;
            }

            dbReminderIds.add(reminder.getReminderId());
        }

        // Persist unknown reminders
        // We assume that reminders are not modifiable from the watch, unlike alarms
        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession daoSession = db.getDaoSession();
            final Device device = DBHelper.getDevice(getSupport().getDevice(), daoSession);
            final User user = DBHelper.getUser(daoSession);

            for (final Reminder watchReminder : watchReminders.values()) {
                final String reminderId = watchReminder.getReminderId();
                if (dbReminderIds.contains(reminderId)) {
                    continue;
                }

                // Reminder not known - persist it to database
                LOG.info("Persisting reminder {}", reminderId);

                final nodomain.freeyourgadget.gadgetbridge.entities.Reminder reminder = new nodomain.freeyourgadget.gadgetbridge.entities.Reminder();
                reminder.setReminderId(watchReminder.getReminderId());
                reminder.setDate(watchReminder.getDate());
                reminder.setMessage(watchReminder.getMessage());
                reminder.setRepetition(watchReminder.getRepetition());
                reminder.setDeviceId(device.getId());
                reminder.setUserId(user.getId());

                DBHelper.store(reminder);

                numUpdatedReminders++;
            }
        } catch (final Exception e) {
            LOG.error("Error accessing database", e);
        }

        if (numUpdatedReminders > 0) {
            final Intent intent = new Intent(DeviceService.ACTION_SAVE_REMINDERS);
            LocalBroadcastManager.getInstance(getSupport().getContext()).sendBroadcast(intent);
        }
    }

    public void onSetReminders(final ArrayList<? extends Reminder> reminders) {
        final List<Integer> remindersToDelete = new ArrayList<>();

        pendingReminderAcks = 0;

        final Set<String> newReminderIds = new HashSet<>();
        for (final Reminder reminder : reminders) {
            newReminderIds.add(reminder.getReminderId());
        }

        for (final Reminder watchReminder : watchReminders.values()) {
            if (!newReminderIds.contains(watchReminder.getReminderId())) {
                final Integer watchId = Integer.parseInt(watchReminder.getReminderId().replace(REMINDER_DB_PREFIX, ""));
                remindersToDelete.add(watchId);
            }
        }

        for (final Integer id : remindersToDelete) {
            watchReminders.remove(REMINDER_DB_PREFIX + id);
        }

        for (final Reminder reminder : reminders) {
            final boolean isCreateReminder;
            if (reminder.getReminderId().startsWith(REMINDER_DB_PREFIX) && watchReminders.containsKey(reminder.getReminderId())) {
                // Update reminder on the watch if needed
                final Reminder watchReminder = watchReminders.get(reminder.getReminderId());
                if (watchReminder != null && remindersEqual(reminder, watchReminder)) {
                    LOG.debug("Reminder {} is already up-to-date on watch", watchReminder.getReminderId());
                    continue;
                }

                isCreateReminder = (watchReminder == null);
            } else {
                isCreateReminder = true;
            }

            final Calendar reminderTime = GregorianCalendar.getInstance(TimeZone.getTimeZone("UTC"));
            reminderTime.setTimeInMillis(reminder.getDate().getTime());

            final var reminderDetails = ReminderDetails.newBuilder()
                    .setTime(WearCommon.Time.newBuilder()
                            .setHour(reminderTime.get(Calendar.HOUR_OF_DAY))
                            .setMinute(reminderTime.get(Calendar.MINUTE))
                            .setSecond(reminderTime.get(Calendar.SECOND))
                            .setMillisecond(reminderTime.get(Calendar.MILLISECOND))
                            .build())
                    .setDate(WearCommon.Date.newBuilder()
                            .setYear(reminderTime.get(Calendar.YEAR))
                            .setMonth(reminderTime.get(Calendar.MONTH) + 1)
                            .setDay(reminderTime.get(Calendar.DATE))
                            .build())
                    .setTitle(reminder.getMessage());

            switch (reminder.getRepetition()) {
                case Reminder.EVERY_DAY:
                    reminderDetails.setRepeatMode(REPETITION_DAILY);
                    break;
                case Reminder.EVERY_WEEK:
                    reminderDetails.setRepeatMode(REPETITION_WEEKLY);
                    reminderDetails.setRepeatFlags((reminderTime.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1);
                    break;
                case Reminder.EVERY_MONTH:
                    reminderDetails.setRepeatMode(REPETITION_MONTHLY);
                    break;
                case Reminder.EVERY_YEAR:
                    reminderDetails.setRepeatMode(REPETITION_YEARLY);
                    break;
                case Reminder.ONCE:
                default:
                    reminderDetails.setRepeatMode(REPETITION_ONCE);
                    break;
            }

            final var schedule = Schedule.newBuilder();

            if (!isCreateReminder) {
                // update existing alarm
                LOG.debug("Update reminder {}", reminder.getReminderId());
                watchReminders.put(reminder.getReminderId(), reminder);
                schedule.setEditReminder(
                        ReminderInfo.newBuilder()
                                .setId(Integer.parseInt(reminder.getReminderId().replace(REMINDER_DB_PREFIX, "")))
                                .setReminderDetails(reminderDetails)
                                .build()
                );
            } else {
                LOG.debug("Create reminder {}", reminder.getReminderId());
                // watchReminders will be updated later, since we don't know the correct ID here
                pendingReminderAcks++;
                schedule.setCreateReminder(reminderDetails);
            }

            getSupport().sendCommand(
                    (isCreateReminder ? "create" : "update") + " reminder " + reminder.getReminderId(),
                    XiaomiProto.Command.newBuilder()
                            .setType(COMMAND_TYPE)
                            .setSubtype(isCreateReminder ? CMD_REMINDERS_CREATE : CMD_REMINDERS_EDIT)
                            .setSchedule(schedule)
                            .build()
            );
        }

        if (!remindersToDelete.isEmpty()) {
            final var reminderDelete = ReminderDelete.newBuilder()
                    .addAllId(remindersToDelete)
                    .build();

            final var schedule = Schedule.newBuilder()
                    .setDeleteReminder(reminderDelete)
                    .build();

            getSupport().sendCommand(
                    "delete " + remindersToDelete.size() + " reminders",
                    XiaomiProto.Command.newBuilder()
                            .setType(COMMAND_TYPE)
                            .setSubtype(CMD_REMINDERS_DELETE)
                            .setSchedule(schedule)
                            .build()
            );
        }
    }

    public void onSetWorldClocks(final ArrayList<? extends WorldClock> clocks) {
        final var worldClocksBuilder = WorldClocks.newBuilder();

        for (final WorldClock clock : clocks) {
            final String clockCode = WORLD_CLOCK_CODES.get(clock.getTimeZoneId());
            if (clockCode != null) {
                worldClocksBuilder.addWorldClock(clockCode);
            } else {
                LOG.warn("Unknown timezone code for {}", clock.getTimeZoneId());
            }
        }

        final var schedule = Schedule.newBuilder()
                .setWorldClocks(worldClocksBuilder.build())
                .build();

        getSupport().sendCommand(
                "send world clocks",
                XiaomiProto.Command.newBuilder()
                        .setType(COMMAND_TYPE)
                        .setSubtype(CMD_WORLD_CLOCKS_SET)
                        .setSchedule(schedule)
                        .build()
        );
    }

    public void requestWorldClocks() {
        getSupport().sendCommand("get world clocks", COMMAND_TYPE, CMD_WORLD_CLOCKS_GET);
    }

    public void handleWorldClocks(final nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.WorldClocks worldClocks) {
        LOG.info("Got {} world clocks: {}", worldClocks.getWorldClockCount(), worldClocks.getWorldClockList());
        // TODO map the world clock codes
    }

    public void onSetAlarms(final ArrayList<? extends Alarm> alarms) {
        if (!alarmsSynced) {
            // The list the app holds may still be the legacy/default one. Editing or deleting the
            // watch from it before we know the real alarm IDs would destroy alarms set on the band.
            // Keep the user's latest choice and apply it once the watch list arrives.
            LOG.info("Alarms saved before the first sync - stashing {} alarms and requesting the watch list", alarms.size());
            stashedAlarms = new ArrayList<>(alarms);
            requestAlarms();
            return;
        }

        applyAlarms(alarms);
    }

    /**
     * Reconciles the app's alarm list to the watch, addressing existing alarms by their real watch
     * ID from {@link #watchAlarmIds} rather than by slot + 1.
     */
    private void applyAlarms(final ArrayList<? extends Alarm> alarms) {
        final List<Integer> alarmsToDelete = new ArrayList<>();
        boolean sentWrite = false;

        pendingAlarmAcks = 0;

        for (final Alarm alarm : alarms) {
            final int slot = alarm.getPosition();
            final Alarm watchAlarm = watchAlarms.get(slot);

            if (alarm.getUnused() && watchAlarm == null) {
                // Unused on both - nothing to do (this is the common case for free slots).
                continue;
            }

            if (alarm.getUnused() && watchAlarm != null) {
                final Integer watchId = watchAlarmIds.get(slot);
                if (watchId == null) {
                    LOG.warn("Not deleting alarm at slot {} - no watch ID is known", slot);
                    continue;
                }
                alarmsToDelete.add(watchId);
                watchAlarms.remove(slot);
                watchAlarmIds.remove(slot);
                LOG.debug("Delete alarm {} from watch", watchId);
                continue;
            }

            if (watchAlarm != null && alarmsEqual(alarm, watchAlarm)) {
                // Already up-to-date on the watch.
                continue;
            }

            final var hourMinute = WearCommon.HourMinute.newBuilder()
                    .setHour(alarm.getHour())
                    .setMinute(alarm.getMinute())
                    .build();

            final var alarmDetails = AlarmDetails.newBuilder()
                    .setTime(hourMinute)
                    .setEnabled(alarm.getEnabled())
                    .setSmart(alarm.getSmartWakeup() ? ALARM_SMART : ALARM_NORMAL);

            switch (alarm.getRepetition()) {
                case Alarm.ALARM_ONCE:
                    alarmDetails.setRepeatMode(REPETITION_ONCE);
                    break;
                case Alarm.ALARM_DAILY:
                    alarmDetails.setRepeatMode(REPETITION_DAILY);
                    break;
                default:
                    alarmDetails.setRepeatMode(REPETITION_WEEKLY);
                    alarmDetails.setRepeatFlags(alarm.getRepetition());
                    break;
            }

            final var schedule = Schedule.newBuilder();

            final boolean isEdit = watchAlarm != null;
            if (isEdit) {
                final Integer watchId = watchAlarmIds.get(slot);
                if (watchId == null) {
                    LOG.warn("Not updating alarm at slot {} - no watch ID is known", slot);
                    continue;
                }
                LOG.debug("Update alarm {} on watch (slot {})", watchId, slot);
                watchAlarms.put(slot, alarm);
                schedule.setEditAlarm(
                    AlarmInfo.newBuilder()
                        .setId(watchId)
                        .setAlarmDetails(alarmDetails)
                        .build()
                );
            } else {
                LOG.debug("Create alarm in slot {}", slot);
                // watchAlarms will be updated later, since we don't know the correct ID here
                pendingAlarmAcks++;
                schedule.setCreateAlarm(alarmDetails);
            }

            getSupport().sendCommand(
                    (isEdit ? "update" : "create") + " alarm " + slot,
                    XiaomiProto.Command.newBuilder()
                            .setType(COMMAND_TYPE)
                            .setSubtype(isEdit ? CMD_ALARMS_EDIT : CMD_ALARMS_CREATE)
                            .setSchedule(schedule)
                            .build()
            );
            sentWrite = true;
        }

        if (!alarmsToDelete.isEmpty()) {
            final var alarmDelete = AlarmDelete.newBuilder()
                    .addAllId(alarmsToDelete)
                    .build();

            final var schedule = Schedule.newBuilder()
                    .setDeleteAlarm(alarmDelete)
                    .build();

            getSupport().sendCommand(
                    "delete " + alarmsToDelete.size() + " unused alarms",
                    XiaomiProto.Command.newBuilder()
                            .setType(COMMAND_TYPE)
                            .setSubtype(CMD_ALARMS_DELETE)
                            .setSchedule(schedule)
                            .build()
            );
            sentWrite = true;
        }

        if (sentWrite && pendingAlarmAcks == 0) {
            // A GET reply that was requested before these writes may still be in flight. Without a
            // fresh request, its pre-edit state would be reconciled into the DB and undo the user's
            // edit. Creates already trigger requestAlarms() on their acks, so do not double-request.
            LOG.debug("Requesting alarms after edit/delete writes");
            requestAlarms();
        }
    }

    public void requestAlarms() {
        getSupport().sendCommand("get alarms", COMMAND_TYPE, CMD_ALARMS_GET);
    }

    public void handleAlarms(final nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Alarms alarms) {
        LOG.debug("Got {} alarms from the watch (max {})", alarms.getAlarmCount(), alarms.getMaxAlarms());

        final int reportedMaxAlarms = alarms.getMaxAlarms();
        if (reportedMaxAlarms > 0) {
            maxAlarms = reportedMaxAlarms;
        } else {
            // Some firmware omits the slot count; fall back to the coordinator's cached value.
            maxAlarms = getCoordinator().getAlarmSlotCount(getSupport().getDevice());
        }

        final GBDeviceEventUpdatePreferences eventUpdatePreferences = new GBDeviceEventUpdatePreferences()
                .withPreference(XiaomiPreferences.PREF_ALARM_SLOTS, maxAlarms);

        getSupport().evaluateGBDeviceEvent(eventUpdatePreferences);

        // Map watch alarms to GB slots: keep id-1 where that slot is in range and still free,
        // then place leftovers (e.g. high IDs left by band-side churn) into the lowest free slots.
        watchAlarms.clear();
        watchAlarmIds.clear();
        final Set<Integer> usedSlots = new HashSet<>();
        final List<nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.AlarmInfo> unplaced = new ArrayList<>();

        for (final var alarm : alarms.getAlarmList()) {
            final int slot = alarm.getId() - 1;
            if (slot >= 0 && slot < maxAlarms && usedSlots.add(slot)) {
                putWatchAlarm(slot, alarm);
            } else {
                unplaced.add(alarm);
            }
        }

        for (final var alarm : unplaced) {
            int freeSlot = -1;
            for (int slot = 0; slot < maxAlarms; slot++) {
                if (!usedSlots.contains(slot)) {
                    freeSlot = slot;
                    break;
                }
            }
            if (freeSlot < 0) {
                LOG.warn("No free alarm slot for watch alarm id={} (max={})", alarm.getId(), maxAlarms);
                continue;
            }
            usedSlots.add(freeSlot);
            putWatchAlarm(freeSlot, alarm);
        }

        reconcileAlarmsWithWatch();

        alarmsSynced = true;
        if (stashedAlarms != null) {
            // The user saved during connect. Their explicit intent is newest, so apply it now that
            // the real watch IDs are known. applyAlarms() requests a fresh list when it writes.
            final ArrayList<? extends Alarm> stashed = stashedAlarms;
            stashedAlarms = null;
            LOG.info("Applying alarm list stashed before the first sync");
            applyAlarms(stashed);
        }
    }

    private void putWatchAlarm(final int slot, final nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.AlarmInfo alarm) {
        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm gbAlarm = new nodomain.freeyourgadget.gadgetbridge.entities.Alarm();
        gbAlarm.setUnused(false); // If the band sent it, it's not unused
        gbAlarm.setPosition(slot);
        gbAlarm.setEnabled(alarm.getAlarmDetails().getEnabled());
        gbAlarm.setSmartWakeup(alarm.getAlarmDetails().getSmart() == ALARM_SMART);
        gbAlarm.setHour(alarm.getAlarmDetails().getTime().getHour());
        gbAlarm.setMinute(alarm.getAlarmDetails().getTime().getMinute());
        switch (alarm.getAlarmDetails().getRepeatMode()) {
            case REPETITION_ONCE:
                gbAlarm.setRepetition(Alarm.ALARM_ONCE);
                break;
            case REPETITION_DAILY:
                gbAlarm.setRepetition(Alarm.ALARM_DAILY);
                break;
            case REPETITION_WEEKLY:
                gbAlarm.setRepetition(alarm.getAlarmDetails().getRepeatFlags());
                break;
        }

        watchAlarms.put(slot, gbAlarm);
        watchAlarmIds.put(slot, alarm.getId());
    }

    /**
     * The watch is the source of truth: create a DB row for every slot, import the alarms the watch
     * holds and mark every other slot unused. This is intentionally a Xiaomi-local placeholder
     * (unused/disabled/06:30) rather than AlarmUtils.createDefaultAlarm(), which marks rows as
     * used and would resurface as ghost alarms in the UI.
     */
    private void reconcileAlarmsWithWatch() {
        int numUpdatedAlarms = 0;

        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession daoSession = db.getDaoSession();
            final Device device = DBHelper.getDevice(getSupport().getDevice(), daoSession);
            final User user = DBHelper.getUser(daoSession);

            // Query the DAO directly instead of DBHelper.getAlarms(): the latter limits by the
            // coordinator's cached slot count, which may still be stale while we are importing a
            // new, larger alarm list from the watch.
            final Map<Integer, nodomain.freeyourgadget.gadgetbridge.entities.Alarm> dbBySlot = new HashMap<>();
            for (final nodomain.freeyourgadget.gadgetbridge.entities.Alarm alarm
                    : daoSession.getAlarmDao().queryBuilder()
                            .where(
                                    nodomain.freeyourgadget.gadgetbridge.entities.AlarmDao.Properties.DeviceId.eq(device.getId()),
                                    nodomain.freeyourgadget.gadgetbridge.entities.AlarmDao.Properties.UserId.eq(user.getId()))
                            .build().list()) {
                dbBySlot.put(alarm.getPosition(), alarm);
            }

            for (int slot = 0; slot < maxAlarms; slot++) {
                final Alarm fromWatch = watchAlarms.get(slot);
                nodomain.freeyourgadget.gadgetbridge.entities.Alarm dbAlarm = dbBySlot.get(slot);

                if (dbAlarm == null) {
                    dbAlarm = new nodomain.freeyourgadget.gadgetbridge.entities.Alarm(
                            device.getId(), user.getId(), slot, false, false, null, false,
                            Alarm.ALARM_ONCE, 6, 30, true, null, null, 0, false);
                    numUpdatedAlarms++;
                    LOG.info("Adding missing alarm slot {}", slot);
                } else if (fromWatch == null ? dbAlarm.getUnused() : alarmsEqual(dbAlarm, fromWatch)) {
                    continue;
                } else {
                    numUpdatedAlarms++;
                    LOG.info("Updating alarm slot {}, unused={}", slot, fromWatch == null);
                }

                dbAlarm.setUnused(fromWatch == null);
                if (fromWatch != null) {
                    dbAlarm.setEnabled(fromWatch.getEnabled());
                    dbAlarm.setSmartWakeup(fromWatch.getSmartWakeup());
                    dbAlarm.setHour(fromWatch.getHour());
                    dbAlarm.setMinute(fromWatch.getMinute());
                    dbAlarm.setRepetition(fromWatch.getRepetition());
                }
                daoSession.insertOrReplace(dbAlarm);
            }
        } catch (final Exception e) {
            LOG.error("Error accessing database while syncing alarms", e);
        }

        if (numUpdatedAlarms > 0) {
            final Intent intent = new Intent(DeviceService.ACTION_SAVE_ALARMS);
            LocalBroadcastManager.getInstance(getSupport().getContext()).sendBroadcast(intent);
        }
    }

    private boolean alarmsEqual(final Alarm alarm1, final Alarm alarm2) {
        return alarm1.getUnused() == alarm2.getUnused() &&
                alarm1.getEnabled() == alarm2.getEnabled() &&
                alarm1.getSmartWakeup() == alarm2.getSmartWakeup() &&
                alarm1.getHour() == alarm2.getHour() &&
                alarm1.getMinute() == alarm2.getMinute() &&
                alarm1.getRepetition() == alarm2.getRepetition();
    }

    private boolean remindersEqual(final Reminder reminder1, final Reminder reminder2) {
        return Objects.equals(reminder1.getMessage(), reminder2.getMessage()) &&
                Objects.equals(reminder1.getDate(), reminder2.getDate()) &&
                reminder1.getRepetition() == reminder2.getRepetition();
    }

    private void handleSleepModeConfig(final nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.SleepMode sleepMode) {
        LOG.debug("Got sleep mode config");

        final String start = XiaomiPreferences.prefFromHourMin(sleepMode.getSchedule().getStart());
        final String end = XiaomiPreferences.prefFromHourMin(sleepMode.getSchedule().getEnd());

        final GBDeviceEventUpdatePreferences eventUpdatePreferences = new GBDeviceEventUpdatePreferences()
                .withPreference(XiaomiPreferences.FEAT_SLEEP_MODE_SCHEDULE, true)
                .withPreference("prefs_enable_sleep_time", null)
                .withPreference(DeviceSettingsPreferenceConst.PREF_SLEEP_MODE_SCHEDULE_ENABLED, sleepMode.getEnabled())
                .withPreference(DeviceSettingsPreferenceConst.PREF_SLEEP_MODE_SCHEDULE_START, start)
                .withPreference(DeviceSettingsPreferenceConst.PREF_SLEEP_MODE_SCHEDULE_END, end);

        getSupport().evaluateGBDeviceEvent(eventUpdatePreferences);
    }

    private void setSleepModeConfig() {
        LOG.debug("Set sleep mode config");

        final Prefs prefs = getDevicePrefs();
        final boolean enabled = prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_SLEEP_MODE_SCHEDULE_ENABLED, false);
        final Date start = prefs.getTimePreference(DeviceSettingsPreferenceConst.PREF_SLEEP_MODE_SCHEDULE_START, "22:00");
        final Date end = prefs.getTimePreference(DeviceSettingsPreferenceConst.PREF_SLEEP_MODE_SCHEDULE_END, "06:00");

        final var sleepMode = nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.SleepMode.newBuilder()
                .setEnabled(enabled)
                .setSchedule(nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.SleepModeSchedule.newBuilder()
                        .setUnknown3(0)
                        .setStart(XiaomiPreferences.prefToHourMin(start))
                        .setEnd(XiaomiPreferences.prefToHourMin(end)))
                .build();

        getSupport().sendCommand(
                "set sleep mode",
                XiaomiProto.Command.newBuilder()
                        .setType(COMMAND_TYPE)
                        .setSubtype(CMD_SLEEP_MODE_SET)
                        .setSchedule(Schedule.newBuilder().setSleepMode(sleepMode))
                        .build()
        );
    }
}
