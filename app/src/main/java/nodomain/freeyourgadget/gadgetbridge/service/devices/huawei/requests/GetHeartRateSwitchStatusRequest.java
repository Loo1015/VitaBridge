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
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.FitnessData;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSettingsSyncHelper;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider;

public class GetHeartRateSwitchStatusRequest extends Request {
    private static final Logger LOG = LoggerFactory.getLogger(GetHeartRateSwitchStatusRequest.class);

    public GetHeartRateSwitchStatusRequest(HuaweiSupportProvider support) {
        super(support);
        this.serviceId = FitnessData.id;
        this.commandId = FitnessData.HeartRateSwitchStatus.id;
    }

    @Override
    protected boolean requestSupported() {
        return supportProvider.getDeviceState().supportsHeartRateSwitchStatusQuery();
    }

    @Override
    protected List<byte[]> createRequest() throws RequestCreationException {
        try {
            return new FitnessData.HeartRateSwitchStatus.Request(paramsProvider).serialize();
        } catch (HuaweiPacket.CryptoException e) {
            throw new RequestCreationException(e);
        }
    }

    @Override
    protected void processResponse() throws ResponseParseException {
        if (!(receivedPacket instanceof FitnessData.HeartRateSwitchStatus.Response))
            throw new ResponseTypeMismatchException(receivedPacket, FitnessData.HeartRateSwitchStatus.Response.class);
        LOG.debug("handle GetHeartRateSwitchStatus");
        HuaweiSettingsSyncHelper.applyHeartRateSwitchStatusResponse(
                supportProvider,
                (FitnessData.HeartRateSwitchStatus.Response) receivedPacket
        );
    }
}
