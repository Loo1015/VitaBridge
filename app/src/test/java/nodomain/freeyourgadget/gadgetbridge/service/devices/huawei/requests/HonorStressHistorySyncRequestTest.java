/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.
    SPDX-License-Identifier: AGPL-3.0-or-later
*/
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests;

import org.junit.Assert;
import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;

public class HonorStressHistorySyncRequestTest {
    @Test
    public void parsesObservedFrameCountResponse() throws Exception {
        final HuaweiTLV response = new HuaweiTLV().parse(new byte[]{
                (byte) 0x81, 0x08, 0x02, 0x02, 0x00, 0x01, 0x05, 0x02, 0x00, 0x00
        });

        Assert.assertEquals(1L, HonorStressHistorySyncRequest.parseFrameCount(response));
    }

    @Test
    public void parsesObservedStressFrameWithoutAssigningUnknownTag06() throws Exception {
        final HuaweiTLV response = new HuaweiTLV().parse(new byte[]{
                (byte) 0x81, 0x14,
                0x02, 0x02, 0x00, 0x00,
                (byte) 0x83, 0x0e,
                0x05, 0x04, 0x6b, 0x0d, 0x42, (byte) 0xbe,
                0x04, 0x02, 0x00, 0x33,
                0x06, 0x02, 0x00, 0x01
        });

        Assert.assertEquals(1, HonorStressHistorySyncRequest.parseFrames(response).size());
        final HonorStressHistorySyncRequest.Frame frame = HonorStressHistorySyncRequest.parseFrames(response).get(0);
        Assert.assertEquals(1_796_031_166L, frame.timestampSeconds);
        Assert.assertEquals(51, frame.score);
    }
}
