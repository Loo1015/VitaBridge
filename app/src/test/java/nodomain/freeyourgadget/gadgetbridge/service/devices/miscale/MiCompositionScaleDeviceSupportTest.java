/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.miscale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothGattCharacteristic;

import org.junit.Test;

import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.TimeZone;

import nodomain.freeyourgadget.gadgetbridge.service.btle.BLETypeConversions;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattCharacteristic;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattService;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class MiCompositionScaleDeviceSupportTest extends TestBase {

    @Test
    public void supportsCurrentTimeServiceAndWritableCheck() {
        final boolean hasCurrentTime = new MiCompositionScaleDeviceSupport() {
            boolean supportsCurrentTime() {
                return getSupportedServices().contains(GattService.SERVICE_CURRENT_TIME.uuid);
            }
        }.supportsCurrentTime();
        assertTrue(hasCurrentTime);

        assertFalse(MiCompositionScaleDeviceSupport.supportsTimeWrite(null));

        final BluetoothGattCharacteristic readOnly = new BluetoothGattCharacteristic(
                GattCharacteristic.CHARACTERISTIC_CURRENT_TIME.uuid,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
        );
        assertFalse(MiCompositionScaleDeviceSupport.supportsTimeWrite(readOnly));

        final BluetoothGattCharacteristic writable = new BluetoothGattCharacteristic(
                GattCharacteristic.CHARACTERISTIC_CURRENT_TIME.uuid,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
        );
        assertTrue(MiCompositionScaleDeviceSupport.supportsTimeWrite(writable));
    }

    @Test
    public void currentTimePayloadUsesLocalWallClockInUtcPlus8() {
        final TimeZone originalTz = TimeZone.getDefault();
        try {
            final TimeZone shanghai = TimeZone.getTimeZone("Asia/Shanghai");
            TimeZone.setDefault(shanghai);

            final GregorianCalendar cal = new GregorianCalendar(shanghai);
            cal.set(2026, Calendar.NOVEMBER, 29, 13, 15, 42);
            cal.set(Calendar.MILLISECOND, 0);

            final byte[] bytes = BLETypeConversions.calendarToCurrentTime(cal, 0);
            assertEquals(10, bytes.length);
            assertEquals(2026, BLETypeConversions.toUint16(bytes, 0));
            assertEquals(11, BLETypeConversions.toUnsigned(bytes, 2));
            assertEquals(29, BLETypeConversions.toUnsigned(bytes, 3));
            assertEquals(13, BLETypeConversions.toUnsigned(bytes, 4));
            assertEquals(15, BLETypeConversions.toUnsigned(bytes, 5));
            assertEquals(42, BLETypeConversions.toUnsigned(bytes, 6));
        } finally {
            TimeZone.setDefault(originalTz);
        }
    }
}
