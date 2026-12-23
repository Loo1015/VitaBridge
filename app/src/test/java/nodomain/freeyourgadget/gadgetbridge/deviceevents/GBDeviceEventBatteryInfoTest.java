/*  Copyright (C) 2026 VitaBridge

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
package nodomain.freeyourgadget.gadgetbridge.deviceevents;

import static nodomain.freeyourgadget.gadgetbridge.impl.GBDevice.BATTERY_UNKNOWN;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GBDeviceEventBatteryInfoTest {
    private static final int THRESHOLD = 15;

    @Test
    public void notifiesWhenCrossingThreshold() {
        assertTrue(GBDeviceEventBatteryInfo.shouldNotifyLow(THRESHOLD + 1, THRESHOLD, THRESHOLD));
        assertTrue(GBDeviceEventBatteryInfo.shouldNotifyLow(20, 14, THRESHOLD));
    }

    @Test
    public void doesNotNotifyOnEveryPercentDropBelowThreshold() {
        // The reported bug: once already low, each 1% drop re-alerts the notification.
        assertFalse(GBDeviceEventBatteryInfo.shouldNotifyLow(15, 14, THRESHOLD));
        assertFalse(GBDeviceEventBatteryInfo.shouldNotifyLow(14, 13, THRESHOLD));
        assertFalse(GBDeviceEventBatteryInfo.shouldNotifyLow(13, 12, THRESHOLD));
        assertFalse(GBDeviceEventBatteryInfo.shouldNotifyLow(1, 0, THRESHOLD));
    }

    @Test
    public void notifiesOnFirstConnectWhenAlreadyLow() {
        assertTrue(GBDeviceEventBatteryInfo.shouldNotifyLow(BATTERY_UNKNOWN, 10, THRESHOLD));
    }

    @Test
    public void doesNotNotifyWhenLevelUnknownOrIncreasing() {
        assertFalse(GBDeviceEventBatteryInfo.shouldNotifyLow(10, BATTERY_UNKNOWN, THRESHOLD));
        assertFalse(GBDeviceEventBatteryInfo.shouldNotifyLow(10, 11, THRESHOLD));
        assertFalse(GBDeviceEventBatteryInfo.shouldNotifyLow(10, 10, THRESHOLD));
    }

    @Test
    public void rearmsAfterChargingBackAboveThreshold() {
        // Back above the threshold the low notification is removed, so crossing again alerts.
        assertTrue(GBDeviceEventBatteryInfo.shouldNotifyLow(20, 15, THRESHOLD));
    }

    @Test
    public void respectsThresholdBoundary() {
        // At exactly the threshold with no crossing, no new alert.
        assertFalse(GBDeviceEventBatteryInfo.shouldNotifyLow(15, 15, THRESHOLD));
        assertTrue(GBDeviceEventBatteryInfo.shouldNotifyLow(16, 15, THRESHOLD));
    }
}
