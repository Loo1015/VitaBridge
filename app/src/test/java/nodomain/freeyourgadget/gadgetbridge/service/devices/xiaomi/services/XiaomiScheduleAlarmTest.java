/*  Copyright (C) 2026 VitaBridge contributors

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

import static nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_DAILY;
import static nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_ONCE;
import static nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_SAT;
import static nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_SUN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.junit.Before;
import org.junit.Test;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractDeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.XiaomiCoordinator;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.AlarmDetails;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.AlarmInfo;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Alarms;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Schedule;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.WearCommon;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiSupport;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiPreferences;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.services.XiaomiScheduleService;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * Watch alarm IDs after band-side churn no longer line up with the GB slot index. These tests
 * pin the source-of-truth import, slot <-> watch-ID mapping and safe app -> watch writes.
 */
public class XiaomiScheduleAlarmTest extends TestBase {
    private static final int CMD_ALARMS_GET = 0;
    private static final int CMD_ALARMS_CREATE = 1;
    private static final int CMD_ALARMS_EDIT = 2;
    private static final int CMD_ALARMS_DELETE = 4;
    private static final int COMMAND_TYPE = XiaomiScheduleService.COMMAND_TYPE;

    private GBDevice device;
    private XiaomiSupport support;
    private XiaomiScheduleService service;
    private final List<XiaomiProto.Command> sent = new ArrayList<>();
    private final List<Integer> requestsByTypeAndSubtype = new ArrayList<>();
    private final List<GBDeviceEvent> events = new ArrayList<>();

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        device = new GBDevice("AA:BB:CC:DD:EE:11", "Band 8 Pro", null, null,
                DeviceType.XIAOMI_WATCH_S1_ACTIVE);
        device.setFirmwareVersion("1.2.3");
        device.setModel("4.0");
        GBApplication.getDeviceSpecificSharedPrefs(device.getAddress()).edit()
                .clear()
                .putInt(XiaomiPreferences.PREF_ALARM_SLOTS, 10)
                .commit();

        support = mock(XiaomiSupport.class);
        when(support.getDevice()).thenReturn(device);
        when(support.getContext()).thenReturn(getContext());
        when(support.getCoordinator()).thenReturn((XiaomiCoordinator) device.getDeviceCoordinator());
        doAnswer(invocation -> {
            events.add(invocation.getArgument(0));
            return null;
        }).when(support).evaluateGBDeviceEvent(any(GBDeviceEvent.class));
        doAnswer(invocation -> {
            sent.add(invocation.getArgument(1));
            return null;
        }).when(support).sendCommand(anyString(), any(XiaomiProto.Command.class));
        doAnswer(invocation -> {
            // requestAlarms() uses sendCommand(task, type, subtype) rather than a proto command.
            if ((int) invocation.getArgument(1) == COMMAND_TYPE) {
                requestsByTypeAndSubtype.add(invocation.getArgument(2));
            }
            return null;
        }).when(support).sendCommand(anyString(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt());

        service = new XiaomiScheduleService(support);
        // A fresh Xiaomi pairing has no cached slot count until the watch sends its list.
        service.initialize();
        sent.clear();
        requestsByTypeAndSubtype.clear();
        events.clear();
    }

    @Test
    public void firstSyncImportsWatchAlarmsAndStoresUnusedSlots() {
        final Alarms alarms = Alarms.newBuilder()
                .setMaxAlarms(10)
                .addAlarm(watchAlarm(1, 8, 0, Alarm.ALARM_MON | Alarm.ALARM_TUE | Alarm.ALARM_WED
                        | Alarm.ALARM_THU | Alarm.ALARM_FRI | Alarm.ALARM_SAT, true))
                .addAlarm(watchAlarm(2, 9, 0, ALARM_DAILY, true))
                .build();

        final int broadcastCount = countAlarmsBroadcasts(() -> service.handleAlarms(alarms));

        final List<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> dbAlarms =
                daoSession.getAlarmDao().loadAll();
        assertEquals(10, dbAlarms.size());

        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm first = atPosition(dbAlarms, 0);
        assertFalse(first.getUnused());
        assertTrue(first.getEnabled());
        assertEquals(8, first.getHour());
        assertEquals(0, first.getMinute());
        assertEquals(Alarm.ALARM_MON | Alarm.ALARM_TUE | Alarm.ALARM_WED
                | Alarm.ALARM_THU | Alarm.ALARM_FRI | Alarm.ALARM_SAT, first.getRepetition());

        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm second = atPosition(dbAlarms, 1);
        assertFalse(second.getUnused());
        assertEquals(9, second.getHour());
        assertEquals(ALARM_DAILY, second.getRepetition());

        for (int slot = 2; slot < 10; slot++) {
            final nodomain.freeyourgadget.gadgetbridge.entities.Alarm unused = atPosition(dbAlarms, slot);
            assertTrue("slot " + slot + " should be unused", unused.getUnused());
            assertFalse(unused.getEnabled());
            assertEquals(6, unused.getHour());
            assertEquals(30, unused.getMinute());
        }
        assertTrue("the UI must be told to reload the alarm list", broadcastCount > 0);

        // Re-syncing the same list must not duplicate rows (the unique index is device+user+slot).
        service.handleAlarms(alarms);
        assertEquals(10, daoSession.getAlarmDao().loadAll().size());
    }

    @Test
    public void highWatchIdIsMappedToLowestFreeSlotAndEditedWithRealId() {
        receiveWatchList(alarms(10, watchAlarm(13, 7, 30, ALARM_DAILY, true)));
        sent.clear();

        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm imported = atPosition(loadAlarms(), 0);
        assertFalse(imported.getUnused());
        assertEquals(7, imported.getHour());

        // Editing the alarm at slot 0 must address watch ID 13, not slot + 1.
        final ArrayList<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> appList =
                new ArrayList<>(loadAlarms());
        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm edited = appList.get(0);
        edited.setHour(10);
        edited.setMinute(15);
        service.onSetAlarms(appList);

        final XiaomiProto.Command edit = onlyCommand(CMD_ALARMS_EDIT);
        assertEquals(13, edit.getSchedule().getEditAlarm().getId());
        assertEquals(10, edit.getSchedule().getEditAlarm().getAlarmDetails().getTime().getHour());
        assertEquals(15, edit.getSchedule().getEditAlarm().getAlarmDetails().getTime().getMinute());
    }

    @Test
    public void highWatchIdIsDeletedWithRealId() {
        receiveWatchList(alarms(10, watchAlarm(13, 7, 30, ALARM_DAILY, true)));
        sent.clear();

        final ArrayList<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> appList =
                new ArrayList<>(loadAlarms());
        appList.get(0).setUnused(true);
        service.onSetAlarms(appList);

        final XiaomiProto.Command delete = onlyCommand(CMD_ALARMS_DELETE);
        assertEquals(1, delete.getSchedule().getDeleteAlarm().getIdCount());
        assertEquals(13, delete.getSchedule().getDeleteAlarm().getId(0));
    }

    @Test
    public void staleLegacyRowIsMarkedUnusedWithoutDeletingOnWatch() {
        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm legacy = new nodomain.freeyourgadget.gadgetbridge.entities.Alarm(
                dbDevice().getId(), dbUser().getId(), 3, false, false, null, false,
                Alarm.ALARM_ONCE, 6, 30, false, null, null, 0, false);
        DBHelper.store(legacy);

        // Watch reports no alarm at slot 3 (or anywhere at all).
        receiveWatchList(alarms(10));
        sent.clear();

        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm after = atPosition(loadAlarms(), 3);
        assertTrue(after.getUnused());
        assertTrue(onlyCommandOrNull(CMD_ALARMS_DELETE) == null);
    }

    @Test
    public void saveBeforeFirstSyncIsStashedAndAppliedAfterWatchList() {
        final ArrayList<Alarm> appList = new ArrayList<>();
        appList.add(alarmAt(0, 7, 45, ALARM_DAILY, true, false));
        appList.add(alarmAt(1, 12, 0, ALARM_ONCE, true, false));

        service.onSetAlarms(appList);

        // Nothing destructive may be sent before the watch list arrives; only a refresh request.
        assertFalse("edit sent before sync", anyCommand(CMD_ALARMS_EDIT) != null);
        assertFalse("delete sent before sync", anyCommand(CMD_ALARMS_DELETE) != null);
        assertTrue("no create/edit/delete expected before sync",
                sent.stream().noneMatch(cmd -> cmd.getSubtype() == CMD_ALARMS_EDIT
                        || cmd.getSubtype() == CMD_ALARMS_DELETE
                        || cmd.getSubtype() == CMD_ALARMS_CREATE));
        assertEquals(1, countAlarmRequests());

        sent.clear();
        receiveWatchList(alarms(10,
                watchAlarm(1, 8, 0, ALARM_DAILY, true),
                watchAlarm(2, 9, 0, ALARM_DAILY, true)));

        // User's stashed 07:45 was applied to watch ID 1; slot 1 now differs from 09:00 so it is
        // edited as watch ID 2. Slot 0 of the stashed list is unused and must not trigger a delete.
        final List<XiaomiProto.Command> edits = commands(CMD_ALARMS_EDIT);
        assertEquals(2, edits.size());
        assertEquals(1, edits.get(0).getSchedule().getEditAlarm().getId());
        assertEquals(7, edits.get(0).getSchedule().getEditAlarm().getAlarmDetails().getTime().getHour());
        assertEquals(2, edits.get(1).getSchedule().getEditAlarm().getId());
        assertEquals(12, edits.get(1).getSchedule().getEditAlarm().getAlarmDetails().getTime().getHour());
        assertNull(anyCommand(CMD_ALARMS_DELETE));
        assertEquals("refresh after applying the stashed list", 2, countAlarmRequests());
    }

    @Test
    public void editAndDeleteWithoutCreatesSendTrailingRefresh() {
        receiveWatchList(alarms(10,
                watchAlarm(1, 8, 0, ALARM_DAILY, true),
                watchAlarm(2, 9, 0, ALARM_DAILY, true)));
        sent.clear();
        requestsByTypeAndSubtype.clear();

        final ArrayList<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> appList =
                new ArrayList<>(loadAlarms());
        appList.get(0).setHour(11);
        appList.get(1).setUnused(true);
        service.onSetAlarms(appList);

        assertEquals(1, commands(CMD_ALARMS_EDIT).size());
        assertEquals(1, commands(CMD_ALARMS_DELETE).size());
        assertEquals("a trailing GET must make the final reply reflect the writes",
                1, countAlarmRequests());
    }

    @Test
    public void createsPendingDoNotSendTrailingRefresh() {
        // A fresh slot has no watch alarm, so onSetAlarms creates it; the create ack path will
        // request the list and no extra GET should be sent here.
        receiveWatchList(alarms(10));
        final ArrayList<Alarm> appList = new ArrayList<>();
        appList.add(alarmAt(0, 7, 45, ALARM_DAILY, true, false));
        sent.clear();
        requestsByTypeAndSubtype.clear();

        service.onSetAlarms(appList);

        assertEquals(1, commands(CMD_ALARMS_CREATE).size());
        assertEquals("create acks already refresh; no duplicate GET", 0, countAlarmRequests());
    }

    @Test
    public void unusedSlotWithoutWatchAlarmSendsNoCommand() {
        receiveWatchList(alarms(10));
        sent.clear();

        final ArrayList<Alarm> appList = new ArrayList<>();
        appList.add(alarmAt(0, 6, 30, Alarm.ALARM_ONCE, false, true));
        service.onSetAlarms(appList);

        assertTrue("an unused slot on both sides must be a no-op", sent.isEmpty());
    }

    @Test
    public void coordinatorCapabilityIsBrandNeutral() {
        assertTrue(new XiaomiCoordinatorForTest().supportsAlarmRefreshFromDevice(device));
        assertFalse(new AbstractDeviceCoordinatorForTest().supportsAlarmRefreshFromDevice(device));
    }

    @Test
    public void refreshConfigKeyRequestsAlarmsFromWatch() {
        service.onSendConfiguration(
                nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_REFRESH_ALARMS_FROM_DEVICE,
                null);
        assertEquals(1, countAlarmRequests());
    }

    @Test
    public void unsolicitedWatchEditDeleteAndToggleTriggerRefresh() {
        receiveWatchList(alarms(10, watchAlarm(1, 8, 0, ALARM_DAILY, true)));
        requestsByTypeAndSubtype.clear();

        // Watch-initiated update (2), single remove (3), batch remove (4), toggle (5)
        for (final int subtype : new int[]{2, 3, 4, 5}) {
            service.handleCommand(XiaomiProto.Command.newBuilder()
                    .setType(COMMAND_TYPE)
                    .setSubtype(subtype)
                    .setSchedule(Schedule.newBuilder().setAckId(1))
                    .build());
        }

        assertEquals("each unsolicited mutation must trigger a full alarm refresh",
                4, countAlarmRequests());
    }

    @Test
    public void ownEditAndDeleteAcksDoNotDoubleRequestAlarms() {
        receiveWatchList(alarms(10,
                watchAlarm(1, 8, 0, ALARM_DAILY, true),
                watchAlarm(2, 9, 0, ALARM_DAILY, true)));
        sent.clear();
        requestsByTypeAndSubtype.clear();

        final ArrayList<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> appList =
                new ArrayList<>(loadAlarms());
        appList.get(0).setHour(11);
        appList.get(1).setUnused(true);
        service.onSetAlarms(appList);
        assertEquals("trailing refresh sent once", 1, countAlarmRequests());

        // Watch sends edit ACK (subtype 2) and delete ACK (subtype 4)
        service.handleCommand(XiaomiProto.Command.newBuilder()
                .setType(COMMAND_TYPE)
                .setSubtype(CMD_ALARMS_EDIT)
                .setStatus(0)
                .build());
        service.handleCommand(XiaomiProto.Command.newBuilder()
                .setType(COMMAND_TYPE)
                .setSubtype(CMD_ALARMS_DELETE)
                .setStatus(0)
                .build());

        assertEquals("own write ACKs must not trigger extra GET requests",
                1, countAlarmRequests());

        // A late status-only ACK arriving after handleAlarms must also be ignored
        receiveWatchList(alarms(10, watchAlarm(1, 11, 0, ALARM_DAILY, true)));
        requestsByTypeAndSubtype.clear();
        service.handleCommand(XiaomiProto.Command.newBuilder()
                .setType(COMMAND_TYPE)
                .setSubtype(CMD_ALARMS_EDIT)
                .setStatus(0)
                .build());
        assertEquals("status-only ACK without schedule must not re-request",
                0, countAlarmRequests());
    }

    // --- helpers -----------------------------------------------------------------------------

    private void receiveWatchList(final Alarms alarms) {
        service.handleCommand(XiaomiProto.Command.newBuilder()
                .setType(COMMAND_TYPE)
                .setSubtype(CMD_ALARMS_GET)
                .setSchedule(Schedule.newBuilder().setAlarms(alarms))
                .build());
    }

    private static Alarms alarms(final int maxAlarms, final AlarmInfo... watchAlarms) {
        final Alarms.Builder builder = Alarms.newBuilder().setMaxAlarms(maxAlarms);
        for (final AlarmInfo alarm : watchAlarms) {
            builder.addAlarm(alarm);
        }
        return builder.build();
    }

    private static AlarmInfo watchAlarm(final int id, final int hour, final int minute,
                                        final int repetition, final boolean enabled) {
        return AlarmInfo.newBuilder()
                .setId(id)
                .setAlarmDetails(AlarmDetails.newBuilder()
                        .setTime(WearCommon.HourMinute.newBuilder().setHour(hour).setMinute(minute))
                        .setRepeatMode(repetition == ALARM_DAILY ? 1 : 5)
                        .setRepeatFlags(repetition == ALARM_DAILY ? 0 : repetition)
                        .setEnabled(enabled)
                        .setSmart(2))
                .build();
    }

    private Alarm alarmAt(final int position, final int hour, final int minute, final int repetition,
                          final boolean enabled, final boolean unused) {
        return new nodomain.freeyourgadget.gadgetbridge.entities.Alarm(
                dbDevice().getId(), dbUser().getId(), position, enabled, false, null, false,
                repetition, hour, minute, unused, null, null, 0, false);
    }

    private nodomain.freeyourgadget.gadgetbridge.entities.Device dbDevice() {
        return DBHelper.getDevice(device, daoSession);
    }

    private nodomain.freeyourgadget.gadgetbridge.entities.User dbUser() {
        return DBHelper.getUser(daoSession);
    }

    private List<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> loadAlarms() {
        return daoSession.getAlarmDao().loadAll();
    }

    private static nodomain.freeyourgadget.gadgetbridge.entities.Alarm atPosition(
            final List<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> alarms, final int position) {
        for (final nodomain.freeyourgadget.gadgetbridge.entities.Alarm alarm : alarms) {
            if (alarm.getPosition() == position) {
                return alarm;
            }
        }
        throw new AssertionError("no alarm at position " + position);
    }

    private int countAlarmRequests() {
        int count = 0;
        for (final int subtype : requestsByTypeAndSubtype) {
            if (subtype == CMD_ALARMS_GET) {
                count++;
            }
        }
        return count;
    }

    private int countCommands(final int subtype) {
        return commands(subtype).size();
    }

    private List<XiaomiProto.Command> commands(final int subtype) {
        final List<XiaomiProto.Command> result = new ArrayList<>();
        for (final XiaomiProto.Command cmd : sent) {
            if (cmd.getSubtype() == subtype) {
                result.add(cmd);
            }
        }
        return result;
    }

    private XiaomiProto.Command anyCommand(final int subtype) {
        final List<XiaomiProto.Command> found = commands(subtype);
        return found.isEmpty() ? null : found.get(0);
    }

    private XiaomiProto.Command onlyCommand(final int subtype) {
        final List<XiaomiProto.Command> found = commands(subtype);
        assertEquals("expected exactly one command of subtype " + subtype, 1, found.size());
        return found.get(0);
    }

    private XiaomiProto.Command onlyCommandOrNull(final int subtype) {
        return anyCommand(subtype);
    }

    private int countAlarmsBroadcasts(final Runnable action) {
        final int[] count = new int[1];
        final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(final Context context, final Intent intent) {
                count[0]++;
            }
        };
        final LocalBroadcastManager broadcasts = LocalBroadcastManager.getInstance(getContext());
        broadcasts.registerReceiver(receiver, new IntentFilter(DeviceService.ACTION_SAVE_ALARMS));
        try {
            action.run();
            ShadowLooper.shadowMainLooper().idle();
        } finally {
            broadcasts.unregisterReceiver(receiver);
        }
        return count[0];
    }

    /** Minimal XiaomiCoordinator subclass usable without the coordinator entry point / Hilt. */
    private static final class XiaomiCoordinatorForTest extends XiaomiCoordinator {
        @Override
        public int getDeviceNameResource() {
            return 0;
        }

        @Override
        public DeviceKind getDeviceKind(final GBDevice device) {
            return DeviceKind.FITNESS_BAND;
        }

        @Override
        public DeviceSupport createDeviceSupport(final GBDevice device) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getManufacturer() {
            return "Xiaomi";
        }
    }

    /** Minimal generic coordinator that uses the interface default (false). */
    private static final class AbstractDeviceCoordinatorForTest extends AbstractDeviceCoordinator {
        @Override
        public int getDeviceNameResource() {
            return 0;
        }

        @Override
        public DeviceKind getDeviceKind(final GBDevice device) {
            return DeviceKind.UNKNOWN;
        }

        @Override
        public DeviceSupport createDeviceSupport(final GBDevice device) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getManufacturer() {
            return "test";
        }
    }
}
