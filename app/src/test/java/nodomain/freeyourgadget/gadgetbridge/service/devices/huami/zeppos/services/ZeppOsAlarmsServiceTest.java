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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.services;

import static nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_DAILY;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Test;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.devices.huami.zeppos.ZeppOsCoordinator;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.ZeppOsSupport;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.ZeppOsTransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * A freshly paired Zepp OS band already has alarms. The CMD_RESPONSE payload must import them even
 * when the alarm table is empty, instead of silently dropping them.
 */
public class ZeppOsAlarmsServiceTest extends TestBase {
    private GBDevice device;
    private ZeppOsSupport support;
    private ZeppOsAlarmsService service;

    @Override
    public void setUp() throws Exception {
        super.setUp();
        device = new GBDevice("AA:BB:CC:DD:EE:44", "Amazfit Balance", null, null,
                DeviceType.AMAZFITBALANCE);
        device.setFirmwareVersion("1.2.3");
        device.setModel("4.0");

        support = mock(ZeppOsSupport.class);
        when(support.getDevice()).thenReturn(device);
        when(support.getCoordinator()).thenReturn((ZeppOsCoordinator) device.getDeviceCoordinator());
        when(support.getContext()).thenReturn(getContext());
        service = new ZeppOsAlarmsService(support);
    }

    @Test
    public void emptyDbImportsAlarmsFromResponse() {
        // CMD_RESPONSE, count=2, then two 10-byte alarm records: slot 0 at 07:15 and slot 1 at
        // 09:30, both enabled and repeating daily (127).
        final byte[] payload = response(
                alarmRecord(0, 7, 15, ALARM_DAILY),
                alarmRecord(1, 9, 30, ALARM_DAILY));

        service.handlePayload(payload);

        final List<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> alarms =
                daoSession.getAlarmDao().loadAll();
        final int slotCount = device.getDeviceCoordinator().getAlarmSlotCount(device);
        assertEquals(slotCount, alarms.size());

        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm first = atPosition(alarms, 0);
        assertFalse(first.getUnused());
        assertEquals(7, first.getHour());
        assertEquals(15, first.getMinute());
        assertEquals(ALARM_DAILY, first.getRepetition());

        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm second = atPosition(alarms, 1);
        assertFalse(second.getUnused());
        assertEquals(9, second.getHour());
        assertEquals(30, second.getMinute());

        for (int slot = 2; slot < slotCount; slot++) {
            final nodomain.freeyourgadget.gadgetbridge.entities.Alarm unused = atPosition(alarms, slot);
            assertFalse("slot " + slot + " should be an unused placeholder", unused.getEnabled());
            assertEquals(6, unused.getHour());
            assertEquals(30, unused.getMinute());
        }
    }

    @Test
    public void refreshConfigKeyRequestsAlarmsFromWatch() {
        final ZeppOsTransactionBuilder builder = mock(ZeppOsTransactionBuilder.class);
        when(support.createZeppOsTransactionBuilder(anyString())).thenReturn(builder);

        assertTrue(device.getDeviceCoordinator().supportsAlarmRefreshFromDevice(device));
        assertTrue(service.onSendConfiguration(
                DeviceSettingsPreferenceConst.PREF_REFRESH_ALARMS_FROM_DEVICE, null));
        verify(support).writeToChunked2021(
                eq(builder),
                eq(ZeppOsAlarmsService.ENDPOINT),
                aryEq(new byte[]{ZeppOsAlarmsService.CMD_REQUEST}),
                eq(false));
        verify(builder).queue();
    }

    private static byte[] response(final byte[]... records) {
        int length = 2;
        for (final byte[] record : records) {
            length += record.length;
        }
        final byte[] payload = new byte[length];
        payload[0] = ZeppOsAlarmsService.CMD_RESPONSE;
        payload[1] = (byte) records.length;
        int offset = 2;
        for (final byte[] record : records) {
            System.arraycopy(record, 0, payload, offset, record.length);
            offset += record.length;
        }
        return payload;
    }

    private static byte[] alarmRecord(final int position, final int hour, final int minute,
                                      final int repetition) {
        return new byte[]{
                ZeppOsAlarmsService.FLAG_ENABLED, // flags: enabled, not smart
                (byte) position,
                (byte) hour,
                (byte) minute,
                (byte) repetition,
                0, 0, 0, 0, 0,
        };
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
}
