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
package nodomain.freeyourgadget.gadgetbridge.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * Unit tests for ConfigureAlarms refresh gating, immediate/debounced sync coordination, unused slot
 * preparation, and brand-neutral default slot creation.
 */
public class ConfigureAlarmsRefreshGateTest extends TestBase {
    private GBDevice initializedXiaomiDevice() {
        final GBDevice device = new GBDevice("AA:BB:CC:DD:EE:22", "Band 8 Pro", null, null,
                DeviceType.XIAOMI_WATCH_S1_ACTIVE);
        GBApplication.getDeviceSpecificSharedPrefs(device.getAddress()).edit().clear().commit();
        device.setState(GBDevice.State.INITIALIZED);
        return device;
    }

    @Test
    public void refreshIsRequestedOnlyOnFirstOpen() {
        final ConfigureAlarms.AlarmRefreshGate gate = new ConfigureAlarms.AlarmRefreshGate();
        final GBDevice device = initializedXiaomiDevice();

        assertTrue("first onResume must refresh", gate.requestIfNeeded(device));
        assertFalse("returning from AlarmDetails must not refresh", gate.requestIfNeeded(device));
        assertFalse("later onResume must not refresh", gate.requestIfNeeded(device));
    }

    @Test
    public void nonXiaomiOrUninitializedDeviceIsNeverRefreshed() {
        final ConfigureAlarms.AlarmRefreshGate gate = new ConfigureAlarms.AlarmRefreshGate();
        final GBDevice xiaomi = initializedXiaomiDevice();
        xiaomi.setState(GBDevice.State.NOT_CONNECTED);

        assertFalse("uninitialized device must not refresh", gate.requestIfNeeded(xiaomi));
        // The generic TestDeviceCoordinator capability defaults to false.
        final GBDevice other = createDummyGDevice("AA:BB:CC:DD:EE:23");
        other.setState(GBDevice.State.INITIALIZED);
        assertFalse("unsupported device must not refresh", gate.requestIfNeeded(other));
        // A device that becomes supported later can still get its one refresh.
        assertTrue(gate.requestIfNeeded(initializedXiaomiDevice()));
    }

    @Test
    public void multiBrandReadBackDevicesSupportRefreshGate() {
        final GBDevice zepp = new GBDevice("AA:BB:CC:DD:EE:24", "Amazfit Balance", null, null,
                DeviceType.AMAZFITBALANCE);
        zepp.setState(GBDevice.State.INITIALIZED);
        assertTrue("ZeppOS device must support alarm refresh",
                new ConfigureAlarms.AlarmRefreshGate().requestIfNeeded(zepp));

        final GBDevice pixoo = new GBDevice("AA:BB:CC:DD:EE:25", "Pixoo", null, null,
                DeviceType.PIXOO);
        pixoo.setState(GBDevice.State.INITIALIZED);
        assertTrue("Pixoo device must support alarm refresh",
                new ConfigureAlarms.AlarmRefreshGate().requestIfNeeded(pixoo));

        final GBDevice glory = new GBDevice("AA:BB:CC:DD:EE:26", "DM58", null, null,
                DeviceType.DM58);
        glory.setState(GBDevice.State.INITIALIZED);
        assertTrue("GloryFitPro device must support alarm refresh",
                new ConfigureAlarms.AlarmRefreshGate().requestIfNeeded(glory));
    }

    @Test
    public void openingAndLeavingWithoutEditsNeverFlushes() {
        final FakeScheduler scheduler = new FakeScheduler();
        final int[] flushes = {0};
        final ConfigureAlarms.AlarmSyncCoordinator coordinator =
                new ConfigureAlarms.AlarmSyncCoordinator(scheduler, () -> flushes[0]++);

        coordinator.onPause();
        assertEquals(0, flushes[0]);
        assertFalse(coordinator.hasPendingSync());
    }

    @Test
    public void inlineEditsAreDebouncedAndCoalescedIntoSingleFlush() {
        final FakeScheduler scheduler = new FakeScheduler();
        final int[] flushes = {0};
        final ConfigureAlarms.AlarmSyncCoordinator coordinator =
                new ConfigureAlarms.AlarmSyncCoordinator(scheduler, () -> flushes[0]++);

        coordinator.onInlineEdit();
        coordinator.onInlineEdit();
        coordinator.onInlineEdit();

        assertTrue(coordinator.hasPendingSync());
        assertEquals(0, flushes[0]);
        assertEquals(ConfigureAlarms.INLINE_SYNC_DEBOUNCE_MS, scheduler.lastDelayMs);
        assertEquals(3, scheduler.scheduleCount);

        scheduler.runScheduled();

        assertEquals(1, flushes[0]);
        assertFalse(coordinator.hasPendingSync());
    }

    @Test
    public void leavingScreenFlushesPendingDebouncedInlineEditImmediately() {
        final FakeScheduler scheduler = new FakeScheduler();
        final int[] flushes = {0};
        final ConfigureAlarms.AlarmSyncCoordinator coordinator =
                new ConfigureAlarms.AlarmSyncCoordinator(scheduler, () -> flushes[0]++);

        coordinator.onInlineEdit();
        assertEquals(0, flushes[0]);

        coordinator.onPause();

        assertEquals(1, flushes[0]);
        assertNull("pending debounced runnable must be cancelled on pause", scheduler.pending);
        assertFalse(coordinator.hasPendingSync());
    }

    @Test
    public void editorFlowDoesNotFlushOnPauseAndFlushesImmediatelyOnReturn() {
        final FakeScheduler scheduler = new FakeScheduler();
        final int[] flushes = {0};
        final ConfigureAlarms.AlarmSyncCoordinator coordinator =
                new ConfigureAlarms.AlarmSyncCoordinator(scheduler, () -> flushes[0]++);

        coordinator.onInlineEdit();
        coordinator.onEditorOpening();
        coordinator.onPause();

        assertEquals("must not flush while transitioning to AlarmDetails", 0, flushes[0]);
        assertNull("queued inline timer must be paused while editing", scheduler.pending);
        assertTrue("earlier inline edit must remain dirty", coordinator.hasPendingSync());

        coordinator.onEditorReturned();

        assertEquals("returning from AlarmDetails must flush immediately", 1, flushes[0]);
        assertFalse(coordinator.hasPendingSync());
    }

    @Test
    public void editorCancelledWhenCleanDoesNotFlush() {
        final FakeScheduler scheduler = new FakeScheduler();
        final int[] flushes = {0};
        final ConfigureAlarms.AlarmSyncCoordinator coordinator =
                new ConfigureAlarms.AlarmSyncCoordinator(scheduler, () -> flushes[0]++);

        coordinator.onEditorOpening();
        coordinator.onEditorCancelled();

        assertEquals("cancelling a clean editor must never write to the device", 0, flushes[0]);
        assertFalse(coordinator.hasPendingSync());
        assertNull(scheduler.pending);
    }

    @Test
    public void editorCancelledPreservesAndReschedulesPriorInlineEdit() {
        final FakeScheduler scheduler = new FakeScheduler();
        final int[] flushes = {0};
        final ConfigureAlarms.AlarmSyncCoordinator coordinator =
                new ConfigureAlarms.AlarmSyncCoordinator(scheduler, () -> flushes[0]++);

        // An inline toggle before opening the editor was already pending.
        coordinator.onInlineEdit();
        coordinator.onEditorOpening();
        assertNull("editor opening pauses the inline debounce", scheduler.pending);

        coordinator.onEditorCancelled();

        assertEquals("cancellation itself must not flush", 0, flushes[0]);
        assertTrue("the earlier inline edit must remain dirty", coordinator.hasPendingSync());
        assertEquals("prior inline edit is re-scheduled with the debounce delay",
                ConfigureAlarms.INLINE_SYNC_DEBOUNCE_MS, scheduler.lastDelayMs);
        assertEquals("one initial inline debounce plus one re-schedule on cancel",
                2, scheduler.scheduleCount);

        scheduler.runScheduled();

        assertEquals("deferred inline edit flushes once", 1, flushes[0]);
        assertFalse(coordinator.hasPendingSync());
    }

    @Test
    public void manualRefreshFlushesPendingLocalEditFirst() {
        final FakeScheduler scheduler = new FakeScheduler();
        final int[] flushes = {0};
        final ConfigureAlarms.AlarmSyncCoordinator coordinator =
                new ConfigureAlarms.AlarmSyncCoordinator(scheduler, () -> flushes[0]++);

        coordinator.onInlineEdit();
        coordinator.onBeforeRefresh();

        assertEquals(1, flushes[0]);
        assertNull(scheduler.pending);
        assertFalse(coordinator.hasPendingSync());
    }

    @Test
    public void prepareUnusedSlotResetsStaleFieldsFromDeletedAlarm() {
        final GBDevice device = initializedXiaomiDevice();
        final Alarm recycled = new Alarm(1L, 1L, 2, false, true, 15, true,
                Alarm.ALARM_DAILY, 9, 45, true, "Old meeting", "Old desc", 2, false);

        ConfigureAlarms.prepareUnusedSlotForCreate(recycled, device);

        assertEquals(6, recycled.getHour());
        assertEquals(30, recycled.getMinute());
        assertEquals(Alarm.ALARM_ONCE, recycled.getRepetition());
        assertFalse(recycled.getEnabled());
        assertFalse(recycled.getSmartWakeup());
        assertNull(recycled.getSmartWakeupInterval());
        assertFalse(recycled.getSnooze());
        assertEquals("", recycled.getTitle());
        assertEquals("", recycled.getDescription());
        assertTrue("slot stays unused until AlarmDetails saves", recycled.getUnused());
    }

    @Test
    public void fillMissingAlarmsCreatesUnusedSlotsWithoutGhostAlarms() {
        final GBDevice device = new GBDevice("AA:BB:CC:DD:EE:27", "Pixoo", null, null,
                DeviceType.PIXOO);
        final List<Alarm> alarms = DBHelper.getAlarmsWithDefaults(device);

        assertEquals("Pixoo exposes 10 alarm slots", 10, alarms.size());
        for (final Alarm alarm : alarms) {
            assertTrue("missing slot " + alarm.getPosition() + " must be marked unused",
                    alarm.getUnused());
            assertFalse("missing slot " + alarm.getPosition() + " must be disabled",
                    alarm.getEnabled());
        }
    }

    private static final class FakeScheduler implements ConfigureAlarms.AlarmSyncCoordinator.Scheduler {
        Runnable pending;
        long lastDelayMs = -1;
        int scheduleCount = 0;

        @Override
        public void schedule(final Runnable task, final long delayMs) {
            pending = task;
            lastDelayMs = delayMs;
            scheduleCount++;
        }

        @Override
        public void cancel(final Runnable task) {
            if (pending == task) {
                pending = null;
            }
        }

        void runScheduled() {
            final Runnable task = pending;
            pending = null;
            if (task != null) {
                task.run();
            }
        }
    }
}
