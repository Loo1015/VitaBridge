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
package nodomain.freeyourgadget.gadgetbridge.util;

import static nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_DAILY;
import static nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_ONCE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.junit.Before;
import org.junit.Test;
import org.robolectric.shadows.ShadowLooper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/** Unit tests for the shared device -> DB alarm reconciliation. */
public class AlarmSyncHelperTest extends TestBase {
    private GBDevice device;

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        device = new GBDevice("AA:BB:CC:DD:EE:33", "Test Band", null, null, DeviceType.TEST);
        device.setFirmwareVersion("1.2.3");
        device.setModel("4.0");
    }

    @Test
    public void emptyDbFullListImportsAllReportedSlotsAndMarksRestUnused() {
        final Map<Integer, Alarm> fromDevice = new HashMap<>();
        fromDevice.put(0, alarm(0, 8, 15, ALARM_DAILY, true));
        fromDevice.put(1, alarm(1, 9, 30, ALARM_DAILY, true));

        final int broadcasts = countBroadcasts(() ->
                assertEquals(5, AlarmSyncHelper.syncAlarmsFromDevice(device, 5, fromDevice, true)));

        final List<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> alarms = loadAlarms();
        assertEquals(5, alarms.size());
        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm first = atPosition(alarms, 0);
        assertFalse(first.getUnused());
        assertEquals(8, first.getHour());
        assertEquals(15, first.getMinute());
        assertEquals(ALARM_DAILY, first.getRepetition());
        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm second = atPosition(alarms, 1);
        assertFalse(second.getUnused());
        assertEquals(9, second.getHour());
        for (int slot = 2; slot < 5; slot++) {
            final nodomain.freeyourgadget.gadgetbridge.entities.Alarm unused = atPosition(alarms, slot);
            assertTrue(unused.getUnused());
            assertFalse(unused.getEnabled());
            assertEquals(6, unused.getHour());
            assertEquals(30, unused.getMinute());
        }
        assertTrue("the UI must be told to reload", broadcasts > 0);
    }

    @Test
    public void partialListLeavesUnreportedSlotsUntouched() {
        // Seed a used alarm at slot 2 with a distinctive title; a partial reply that only reports
        // slot 0 must not mark it unused or overwrite its title.
        DBHelper.store(new nodomain.freeyourgadget.gadgetbridge.entities.Alarm(
                dbDevice().getId(), dbUser().getId(), 2, true, false, null, false,
                ALARM_DAILY, 11, 45, false, "keep-me", null, 0, false));

        final Map<Integer, Alarm> fromDevice = new HashMap<>();
        fromDevice.put(0, alarm(0, 7, 15, ALARM_DAILY, true));

        AlarmSyncHelper.syncAlarmsFromDevice(device, 3, fromDevice, false);

        final List<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> alarms = loadAlarms();
        assertEquals(3, alarms.size());
        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm untouched = atPosition(alarms, 2);
        assertFalse("unreported slot must stay used on a partial reply", untouched.getUnused());
        assertEquals(11, untouched.getHour());
        assertEquals("keep-me", untouched.getTitle());
        assertFalse(atPosition(alarms, 0).getUnused());
    }

    @Test
    public void deviceSlotAtOrBeyondSlotCountIsIgnored() {
        final Map<Integer, Alarm> fromDevice = new HashMap<>();
        fromDevice.put(0, alarm(0, 7, 0, ALARM_ONCE, true));
        fromDevice.put(10, alarm(10, 12, 0, ALARM_ONCE, true));

        assertEquals(3, AlarmSyncHelper.syncAlarmsFromDevice(device, 3, fromDevice, true));

        final List<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> alarms = loadAlarms();
        assertEquals(3, alarms.size());
        assertFalse(atPosition(alarms, 0).getUnused());
        for (int slot = 1; slot < 3; slot++) {
            assertTrue(atPosition(alarms, slot).getUnused());
        }
    }

    @Test
    public void noBroadcastWhenNothingChanged() {
        final Map<Integer, Alarm> fromDevice = new HashMap<>();
        fromDevice.put(0, alarm(0, 8, 15, ALARM_DAILY, true));
        AlarmSyncHelper.syncAlarmsFromDevice(device, 3, fromDevice, true);

        final int broadcasts = countBroadcasts(() ->
                assertEquals(0, AlarmSyncHelper.syncAlarmsFromDevice(device, 3, fromDevice, true)));
        assertEquals(0, broadcasts);
    }

    @Test
    public void staleUsedDisabledPlaceholderIsCleanedOnFullList() {
        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm stale = new nodomain.freeyourgadget.gadgetbridge.entities.Alarm(
                dbDevice().getId(), dbUser().getId(), 2, false, false, null, false,
                ALARM_ONCE, 6, 30, false, "legacy", "legacy", 0, false);
        DBHelper.store(stale);

        final int broadcasts = countBroadcasts(() ->
                assertEquals(3, AlarmSyncHelper.syncAlarmsFromDevice(device, 3, new HashMap<>(), true)));

        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm after = atPosition(loadAlarms(), 2);
        assertTrue(after.getUnused());
        assertEquals("legacy", after.getTitle());
        assertTrue(broadcasts > 0);
    }

    // --- helpers -----------------------------------------------------------------------------

    private Alarm alarm(int slot, int hour, int minute, int repetition, boolean enabled) {
        return new nodomain.freeyourgadget.gadgetbridge.entities.Alarm(
                dbDevice().getId(), dbUser().getId(), slot, enabled, false, null, false,
                repetition, hour, minute, false, null, null, 0, false);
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

    private int countBroadcasts(final Runnable action) {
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
}
