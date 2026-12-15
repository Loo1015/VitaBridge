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
package nodomain.freeyourgadget.gadgetbridge.devices.huawei;

import org.junit.Assert;
import org.junit.Test;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.devices.RealtimeHeartRateMode;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.HrRriTest;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class HrRriTestPacketTest extends TestBase {

    private final HuaweiPacket.ParamsProvider unencryptedParams = new HuaweiPacket.ParamsProvider() {
        @Override
        public byte getDeviceSupportType() {
            return 0;
        }

        @Override
        public byte[] getSecretKey() {
            return new byte[16];
        }

        @Override
        public byte[] getIv() {
            return new byte[16];
        }

        @Override
        public boolean areTransactionsCrypted() {
            return false;
        }

        @Override
        public int getMtu() {
            return 0;
        }

        @Override
        public int getSliceSize() {
            return 0xF4;
        }
    };

    private HuaweiPacket roundTripThroughParser(byte serviceId, byte commandId, HuaweiTLV payload) throws Exception {
        HuaweiPacket raw = new HuaweiPacket(unencryptedParams);
        raw.serviceId = serviceId;
        raw.commandId = commandId;
        raw.isEncrypted = false;
        raw.complete = true;
        raw.setTlv(payload);
        List<byte[]> frames = raw.serialize();
        Assert.assertEquals(1, frames.size());
        return new HuaweiPacket(unencryptedParams).parse(frames.get(0));
    }

    @Test
    public void openOrCloseRequest_encodesStateWithAndWithoutSpeakerState() {
        HrRriTest.OpenOrClose.Request legacyReq = new HrRriTest.OpenOrClose.Request(
                unencryptedParams, HrRriTest.OpenOrClose.STATE_START_RRI);
        Assert.assertEquals(HrRriTest.id, legacyReq.serviceId);
        Assert.assertEquals(HrRriTest.OpenOrClose.id, legacyReq.commandId);
        Assert.assertEquals(Integer.valueOf(3), legacyReq.getTlv().getAsInteger(0x01, -1));
        Assert.assertFalse(legacyReq.getTlv().contains(0x02));

        HrRriTest.OpenOrClose.Request withSpeaker = new HrRriTest.OpenOrClose.Request(
                unencryptedParams, HrRriTest.OpenOrClose.STATE_START_HR, HrRriTest.OpenOrClose.SPEAKER_ON);
        Assert.assertEquals(Integer.valueOf(1), withSpeaker.getTlv().getAsInteger(0x01, -1));
        Assert.assertEquals(Integer.valueOf(2), withSpeaker.getTlv().getAsInteger(0x02, -1));

        HrRriTest.OpenOrClose.Request startHrNoSpeaker = new HrRriTest.OpenOrClose.Request(
                unencryptedParams, HrRriTest.OpenOrClose.STATE_START_HR);
        Assert.assertEquals(Integer.valueOf(1), startHrNoSpeaker.getTlv().getAsInteger(0x01, -1));
        Assert.assertFalse(startHrNoSpeaker.getTlv().contains(0x02));

        HrRriTest.OpenOrClose.Request stopHrNoSpeaker = new HrRriTest.OpenOrClose.Request(
                unencryptedParams, HrRriTest.OpenOrClose.STATE_STOP_HR);
        Assert.assertEquals(Integer.valueOf(2), stopHrNoSpeaker.getTlv().getAsInteger(0x01, -1));
        Assert.assertFalse(stopHrNoSpeaker.getTlv().contains(0x02));
    }

    @Test
    public void openOrCloseResponse_dispatchesAndParsesErrorCode() throws Exception {
        HuaweiTLV okTlv = new HuaweiTLV().put(0x7F, HrRriTest.OpenOrClose.ERROR_CODE_SUCCESS);
        HuaweiPacket parsedOk = roundTripThroughParser(HrRriTest.id, HrRriTest.OpenOrClose.id, okTlv);
        Assert.assertTrue(parsedOk instanceof HrRriTest.OpenOrClose.Response);
        parsedOk.parseTlv();
        Assert.assertEquals(Integer.valueOf(100000), ((HrRriTest.OpenOrClose.Response) parsedOk).errorCode);

        HuaweiTLV errTlv = new HuaweiTLV().put(0x7F, 100004);
        HuaweiPacket parsedErr = roundTripThroughParser(HrRriTest.id, HrRriTest.OpenOrClose.id, errTlv);
        parsedErr.parseTlv();
        Assert.assertEquals(Integer.valueOf(100004), ((HrRriTest.OpenOrClose.Response) parsedErr).errorCode);
    }

    @Test
    public void heartRateDataResponse_parsesOfficialNestedAndFallbackLayouts() throws Exception {
        // Primary official Honor Health layout (Jinij): 0x81 -> 0x82 -> {0x03 rate, 0x04 time}
        HuaweiTLV inner1 = new HuaweiTLV().put(0x03, (byte) 74).put(0x04, 1765770000);
        HuaweiTLV inner2 = new HuaweiTLV().put(0x03, (byte) 0xFF).put(0x04, 1765770001);
        HuaweiTLV outer = new HuaweiTLV().put(0x81, new HuaweiTLV().put(0x82, inner1).put(0x82, inner2));

        HuaweiPacket parsed = roundTripThroughParser(HrRriTest.id, HrRriTest.HeartRateData.id, outer);
        Assert.assertTrue(parsed instanceof HrRriTest.HeartRateData.Response);
        parsed.parseTlv();
        HrRriTest.HeartRateData.Response resp = (HrRriTest.HeartRateData.Response) parsed;
        Assert.assertEquals(2, resp.entries.size());
        Assert.assertEquals(74, resp.entries.get(0).rate);
        Assert.assertEquals(1765770000, resp.entries.get(0).timeSeconds);
        // 0xFF decoded as unsigned 255 (filtered later by HeartRateUtils.isValidHeartRateValue)
        Assert.assertEquals(255, resp.entries.get(1).rate);

        // Fallback 1: 0x82 -> 0x83 -> {0x04 rate, 0x05 time}
        HuaweiTLV fb1 = new HuaweiTLV().put(0x82, new HuaweiTLV().put(0x83,
                new HuaweiTLV().put(0x04, (byte) 81).put(0x05, 1765770010)));
        HuaweiPacket parsedFb1 = roundTripThroughParser(HrRriTest.id, HrRriTest.HeartRateData.id, fb1);
        parsedFb1.parseTlv();
        HrRriTest.HeartRateData.Response fb1Resp = (HrRriTest.HeartRateData.Response) parsedFb1;
        Assert.assertEquals(1, fb1Resp.entries.size());
        Assert.assertEquals(81, fb1Resp.entries.get(0).rate);
        Assert.assertEquals(1765770010, fb1Resp.entries.get(0).timeSeconds);

        // Fallback 2: flat tag 0x03
        HuaweiTLV fb2 = new HuaweiTLV().put(0x03, (byte) 68).put(0x04, 1765770020);
        HuaweiPacket parsedFb2 = roundTripThroughParser(HrRriTest.id, HrRriTest.HeartRateData.id, fb2);
        parsedFb2.parseTlv();
        HrRriTest.HeartRateData.Response fb2Resp = (HrRriTest.HeartRateData.Response) parsedFb2;
        Assert.assertEquals(1, fb2Resp.entries.size());
        Assert.assertEquals(68, fb2Resp.entries.get(0).rate);
        Assert.assertEquals(1765770020, fb2Resp.entries.get(0).timeSeconds);

        // Empty TLV yields empty list without throwing
        HuaweiPacket parsedEmpty = roundTripThroughParser(HrRriTest.id, HrRriTest.HeartRateData.id, new HuaweiTLV());
        parsedEmpty.parseTlv();
        Assert.assertTrue(((HrRriTest.HeartRateData.Response) parsedEmpty).entries.isEmpty());
    }

    @Test
    public void rriDataResponse_populatesBothUnsignedAndLegacyFieldsAndHandlesMissingContainer() throws Exception {
        HuaweiTLV sub1 = new HuaweiTLV().put(0x04, (short) 845).put(0x05, (byte) 100);
        // Unsigned SQI >= 128 verifies unsigned int decoding alongside legacy byte field
        HuaweiTLV sub2 = new HuaweiTLV().put(0x04, (short) 1024).put(0x05, (byte) 200);
        HuaweiTLV payload = new HuaweiTLV().put(0x82, new HuaweiTLV().put(0x83, sub1).put(0x83, sub2));

        HuaweiPacket parsed = roundTripThroughParser(HrRriTest.id, HrRriTest.RriData.id, payload);
        Assert.assertTrue(parsed instanceof HrRriTest.RriData.Response);
        parsed.parseTlv();
        HrRriTest.RriData.Response resp = (HrRriTest.RriData.Response) parsed;
        Assert.assertEquals(2, resp.containers.size());

        Assert.assertEquals(845, resp.containers.get(0).rriMs);
        Assert.assertEquals(100, resp.containers.get(0).sqiValue);
        Assert.assertEquals((short) 845, resp.containers.get(0).rri);
        Assert.assertEquals((byte) 100, resp.containers.get(0).sqi);

        Assert.assertEquals(1024, resp.containers.get(1).rriMs);
        Assert.assertEquals(200, resp.containers.get(1).sqiValue);
        Assert.assertEquals((short) 1024, resp.containers.get(1).rri);
        Assert.assertEquals((byte) 200, resp.containers.get(1).sqi);

        // Missing 0x82 container returns empty list without throwing
        HuaweiPacket empty = roundTripThroughParser(HrRriTest.id, HrRriTest.RriData.id, new HuaweiTLV());
        empty.parseTlv();
        Assert.assertNotNull(((HrRriTest.RriData.Response) empty).containers);
        Assert.assertTrue(((HrRriTest.RriData.Response) empty).containers.isEmpty());
    }

    @Test
    public void huaweiState_hrRriRealtimeStreamIsIndependentFromLegacyService07() {
        HuaweiState state = new HuaweiState("AA:BB:CC:DD:EE:19");
        Assert.assertFalse(state.supportsHrRriRealtimeStream());
        Assert.assertFalse(state.supportsRealtimeHeartRate());

        // Legacy 0x07/0x1C must NOT activate Service 0x19 streaming
        state.addCommandsForService(0x07, new byte[]{0x1c});
        Assert.assertTrue(state.supportsRealtimeHeartRate());
        Assert.assertFalse(state.supportsHrRriRealtimeStream());

        // Service 0x19/0x01 activates supportsHrRriRealtimeStream cleanly
        state.addCommandsForService(HrRriTest.id, new byte[]{HrRriTest.OpenOrClose.id});
        Assert.assertTrue(state.supportsHrRriRealtimeStream());
        Assert.assertTrue(state.supportsRealtimeHeartRate());
    }

    @Test
    public void huaweiStateAndCoordinator_excludeHonorBand10FromStubbedService19Stream() {
        final GBDevice honorBand10 = new GBDevice(
                "70:A7:03:CA:33:D5", "HONOR Band 10-3D5", "Honor Band 10", null, DeviceType.HONORBAND10);
        final GBDevice watchGt = new GBDevice(
                "AA:BB:CC:DD:EE:20", "HUAWEI WATCH GT", "Watch GT", null, DeviceType.HUAWEIWATCHGT);

        final HuaweiState honorState = HuaweiDeviceStateManager.get(honorBand10);
        final HuaweiState watchState = HuaweiDeviceStateManager.get(watchGt);
        honorState.addCommandsForService(HrRriTest.id, new byte[]{HrRriTest.OpenOrClose.id});
        watchState.addCommandsForService(HrRriTest.id, new byte[]{HrRriTest.OpenOrClose.id});

        Assert.assertTrue(honorState.supportsHrRriRealtimeStream());
        Assert.assertFalse(honorState.supportsHrRriRealtimeStream(honorBand10));
        Assert.assertTrue(watchState.supportsHrRriRealtimeStream(watchGt));
        Assert.assertTrue(watchState.supportsHrRriRealtimeStream(null));

        Assert.assertEquals(
                RealtimeHeartRateMode.UNSUPPORTED,
                honorBand10.getDeviceCoordinator().getRealtimeHeartRateMode(honorBand10)
        );
        Assert.assertFalse(honorBand10.getDeviceCoordinator().supportsRealtimeRri(honorBand10));
        Assert.assertEquals(
                RealtimeHeartRateMode.CONTINUOUS_STREAM,
                watchGt.getDeviceCoordinator().getRealtimeHeartRateMode(watchGt)
        );
        Assert.assertTrue(watchGt.getDeviceCoordinator().supportsRealtimeRri(watchGt));
    }
}
