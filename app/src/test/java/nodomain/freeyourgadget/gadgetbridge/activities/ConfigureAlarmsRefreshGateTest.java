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

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * ConfigureAlarms requests a device alarm refresh only on the first open. Returning from
 * AlarmDetails must not re-read the watch: the edit is stored in the DB but sent in onPause, so a
 * refresh reply would otherwise overwrite the unsent edit with the watch's old state.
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
}
