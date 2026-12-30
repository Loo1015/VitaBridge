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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.DeviceConfig;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSettingsSyncHelper;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider;

public class GetDeviceSwitchStatusRequest extends Request {
    private static final Logger LOG = LoggerFactory.getLogger(GetDeviceSwitchStatusRequest.class);
    private static final int DEFAULT_QUERY_MASK =
            DeviceConfig.DeviceSwitchStatus.SWITCH_BT_DISCONNECTION_REMINDER
                    | DeviceConfig.DeviceSwitchStatus.SWITCH_DO_NOT_DISTURB;

    public GetDeviceSwitchStatusRequest(HuaweiSupportProvider support) {
        super(support);
        this.serviceId = DeviceConfig.id;
        this.commandId = DeviceConfig.DeviceSwitchStatus.id;
    }

    @Override
    protected boolean requestSupported() {
        return supportProvider.getDeviceState().supportsDeviceSwitchStatusQuery();
    }

    @Override
    protected List<byte[]> createRequest() throws RequestCreationException {
        try {
            return new DeviceConfig.DeviceSwitchStatus.Request(paramsProvider, DEFAULT_QUERY_MASK).serialize();
        } catch (HuaweiPacket.CryptoException e) {
            throw new RequestCreationException(e);
        }
    }

    @Override
    protected void processResponse() throws ResponseParseException {
        if (!(receivedPacket instanceof DeviceConfig.DeviceSwitchStatus.Response))
            throw new ResponseTypeMismatchException(receivedPacket, DeviceConfig.DeviceSwitchStatus.Response.class);
        LOG.debug("handle GetDeviceSwitchStatus");
        HuaweiSettingsSyncHelper.applyDeviceSwitchStatusResponse(
                supportProvider,
                (DeviceConfig.DeviceSwitchStatus.Response) receivedPacket
        );
    }
}
