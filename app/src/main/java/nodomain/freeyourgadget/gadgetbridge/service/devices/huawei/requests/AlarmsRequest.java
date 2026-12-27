/*  Copyright (C) 2024 Damien Gaignon, Martin.JM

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests;

import static nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Alarms.EventAlarmsRequest;
import static nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Alarms.SmartAlarmRequest;

import android.widget.Toast;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiConstants;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Alarms;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

public class AlarmsRequest extends Request {
    private static final Logger LOG = LoggerFactory.getLogger(AlarmsRequest.class);

    private final boolean smart;
    private int expectedEventAlarmCount = 0;
    private EventAlarmsRequest eventAlarmsRequest = null;
    private SmartAlarmRequest smartAlarmRequest = null;

    public AlarmsRequest(HuaweiSupportProvider support, boolean smart) {
        super(support);
        this.smart = smart;
        this.serviceId = Alarms.id;
        this.commandId = smart ? SmartAlarmRequest.id : EventAlarmsRequest.id;
        if (!smart)
            eventAlarmsRequest = new EventAlarmsRequest(support.getParamsProvider());
    }

    public void addEventAlarm(Alarm alarm, boolean increasePosition) {
        if (!alarm.getUnused()) {
            int index = alarm.getPosition() + (increasePosition ? 1 : 0);
            if (index < 1 || index > 255) {
                LOG.warn("Skipping out-of-range Huawei event alarm index {}", index);
                return;
            }
            eventAlarmsRequest.addEventAlarm(new Alarms.EventAlarm(
                    (byte) index,
                    alarm.getEnabled(),
                    (byte) alarm.getHour(),
                    (byte) alarm.getMinute(),
                    (byte) alarm.getRepetition(),
                    alarm.getTitle()
            ));
            expectedEventAlarmCount++;
        }
    }

    public void buildSmartAlarm(Alarm alarm) {
        Integer smartWakeupInterval = alarm.getSmartWakeupInterval();
        this.smartAlarmRequest = new SmartAlarmRequest(
                paramsProvider,
                new Alarms.SmartAlarm(
                        alarm.getEnabled() && !alarm.getUnused(),
                        (byte) alarm.getHour(),
                        (byte) alarm.getMinute(),
                        (byte) alarm.getRepetition(),
                        smartWakeupInterval == null ? Alarms.SmartAlarm.DEFAULT_AHEAD_MINUTES : smartWakeupInterval.byteValue()
                )
        );
    }

    @Override
    protected List<byte[]> createRequest() throws RequestCreationException {
        try {
            if (eventAlarmsRequest != null) {
                return eventAlarmsRequest.serialize();
            } else if (smartAlarmRequest != null) {
                return smartAlarmRequest.serialize();
            } else {
                throw new RequestCreationException("No alarms set");
            }
        } catch (HuaweiPacket.CryptoException e) {
            throw new RequestCreationException(e);
        }
    }

    @Override
    protected void processResponse() {
        Integer resultCode = (receivedPacket != null && receivedPacket.getTlv() != null)
                ? receivedPacket.getTlv().getInteger(0x7F, null)
                : null;
        if (resultCode != null && resultCode != HuaweiConstants.RESULT_SUCCESS_INT) {
            LOG.warn("Huawei alarm write rejected (cmd=0x{}, code={})",
                    Integer.toHexString(this.commandId & 0xFF), resultCode);
            GB.toast(
                    getContext(),
                    getContext().getString(R.string.vb_alarms_write_rejected_limit),
                    Toast.LENGTH_LONG,
                    GB.WARN
            );
            if (!smart && supportProvider.getDeviceState().supportsChangingAlarm()) {
                supportProvider.refreshEventAlarmsFromDevice(null);
            }
            return;
        }
        LOG.debug("handle Alarm (cmd=0x{}, code={})",
                Integer.toHexString(this.commandId & 0xFF), resultCode);
        if (!smart && supportProvider.getDeviceState().supportsChangingAlarm()) {
            supportProvider.refreshEventAlarmsFromDevice(expectedEventAlarmCount);
        }
    }
}
