/*  Copyright (C) 2024 Vitalii Tomin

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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Watchface;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider;

public class SendWatchfaceOperation extends Request {
    private static final Logger LOG = LoggerFactory.getLogger(SendWatchfaceOperation.class);
    private static final int RESPONSE_TIMEOUT_MS = 10_000;

    private final String watchfaceId;
    private final String version;
    private final byte operation;

    public SendWatchfaceOperation(HuaweiSupportProvider support, String watchfaceId, String version, byte operation) {
        super(support);
        this.serviceId = Watchface.id;
        this.commandId = Watchface.WatchfaceOperation.id;
        this.watchfaceId = watchfaceId != null ? watchfaceId : "";
        this.version = version != null ? version : "";
        this.operation = operation;
        setupTimeoutUntilNext(RESPONSE_TIMEOUT_MS);
    }

    public SendWatchfaceOperation(HuaweiSupportProvider support, String filename, byte operation) {
        this(
                support,
                Watchface.WatchfaceOperation.splitFileName(filename)[0],
                Watchface.WatchfaceOperation.splitFileName(filename)[1],
                operation
        );
    }

    @Override
    protected List<byte[]> createRequest() throws RequestCreationException {
        try {
            return new Watchface.WatchfaceOperation.Request(this.paramsProvider, this.watchfaceId, this.version, this.operation).serialize();
        } catch (HuaweiPacket.CryptoException e) {
            throw new RequestCreationException(e);
        }
    }

    @Override
    protected void processResponse() throws ResponseParseException {
        if (!(receivedPacket instanceof Watchface.WatchfaceOperation.Response)) {
            throw new ResponseTypeMismatchException(receivedPacket, Watchface.WatchfaceOperation.Response.class);
        }
        Watchface.WatchfaceOperation.Response resp = (Watchface.WatchfaceOperation.Response) receivedPacket;
        if (!resp.isSuccess()) {
            LOG.warn("Watchface operation {} rejected by device for id='{}' version='{}': resultCode={} (0x{})",
                    this.operation, this.watchfaceId, this.version, resp.resultCode, Integer.toHexString(resp.resultCode));
        }
    }

}
