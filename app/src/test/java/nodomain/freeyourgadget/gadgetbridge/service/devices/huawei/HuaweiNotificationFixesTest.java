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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei;

import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.FileUpload;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Notifications;
import nodomain.freeyourgadget.gadgetbridge.model.AppNotificationType;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendNotificationRequest;

public class HuaweiNotificationFixesTest {

    private static final HuaweiPacket.ParamsProvider PLAIN_PARAMS = new HuaweiPacket.ParamsProvider() {
        @Override
        public boolean areTransactionsCrypted() {
            return false;
        }
    };

    @Test
    public void truncateUtf8Bytes_neverExceedsMaxBytesOrSplitsCjkAndEmoji() {
        // 200 Chinese chars = 600 UTF-8 bytes; Honor Band 10 effective limit = 491 bytes
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            sb.append('汉');
        }
        String truncated = HuaweiNotificationHelper.truncateUtf8Bytes(sb.toString(), 491);
        Assert.assertNotNull(truncated);
        Assert.assertTrue(truncated.endsWith("..."));
        byte[] bytes = truncated.getBytes(StandardCharsets.UTF_8);
        Assert.assertTrue("UTF-8 bytes must be <= 491, was " + bytes.length, bytes.length <= 491);
        // 491 - 3 = 488 -> 162 * 3 = 486 + 3 = 489 bytes
        Assert.assertEquals(489, bytes.length);

        // 4-byte emoji surrogate pair boundary: "😀😀😀" = 12 UTF-8 bytes
        String emojis = "\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00";
        String truncEmoji = HuaweiNotificationHelper.truncateUtf8Bytes(emojis, 9);
        Assert.assertEquals("\uD83D\uDE00...", truncEmoji);
        Assert.assertTrue(truncEmoji.getBytes(StandardCharsets.UTF_8).length <= 9);
        // Ensure no dangling high/low surrogate
        for (int i = 0; i < truncEmoji.length(); i++) {
            char c = truncEmoji.charAt(i);
            if (Character.isHighSurrogate(c)) {
                Assert.assertTrue(i + 1 < truncEmoji.length() && Character.isLowSurrogate(truncEmoji.charAt(i + 1)));
                i++;
            } else {
                Assert.assertFalse(Character.isLowSurrogate(c));
            }
        }

        // Exact fit does not truncate
        String exact = "你好世界";
        Assert.assertEquals(exact, HuaweiNotificationHelper.truncateUtf8Bytes(exact, 12));
    }

    @Test
    public void resolveNotificationType_defaultsToGenericAndMapsSmsEmailCorrectly() {
        Assert.assertEquals(
                Notifications.NotificationType.sms,
                HuaweiNotificationHelper.resolveNotificationType(NotificationType.GENERIC_SMS)
        );
        Assert.assertEquals(
                Notifications.NotificationType.sms,
                HuaweiNotificationHelper.resolveNotificationType(NotificationType.GOOGLE_MESSENGER)
        );
        Assert.assertEquals(
                Notifications.NotificationType.email,
                HuaweiNotificationHelper.resolveNotificationType(NotificationType.GENERIC_EMAIL)
        );
        Assert.assertEquals(
                Notifications.NotificationType.email,
                HuaweiNotificationHelper.resolveNotificationType(NotificationType.GMAIL)
        );
        // Previously wrongly mapped to SMS (0x02) in upstream!
        Assert.assertEquals(
                Notifications.NotificationType.generic,
                HuaweiNotificationHelper.resolveNotificationType(NotificationType.GENERIC_CALENDAR)
        );
        Assert.assertEquals(
                Notifications.NotificationType.generic,
                HuaweiNotificationHelper.resolveNotificationType(NotificationType.GENERIC_NAVIGATION)
        );
        Assert.assertEquals(
                Notifications.NotificationType.generic,
                HuaweiNotificationHelper.resolveNotificationType(NotificationType.UNKNOWN)
        );
        Assert.assertEquals(
                Notifications.NotificationType.generic,
                HuaweiNotificationHelper.resolveNotificationType(null)
        );
    }

    @Test
    public void appNotificationType_includesDomesticSmsAndEmailPackages() {
        AppNotificationType map = AppNotificationType.getInstance();
        Assert.assertEquals(NotificationType.GENERIC_SMS, map.get("com.hihonor.mms"));
        Assert.assertEquals(NotificationType.GENERIC_SMS, map.get("com.huawei.mms"));
        Assert.assertEquals(NotificationType.GENERIC_SMS, map.get("com.oplus.mms"));
        Assert.assertEquals(NotificationType.GENERIC_SMS, map.get("com.vivo.mms"));
        Assert.assertEquals(NotificationType.GENERIC_EMAIL, map.get("com.tencent.androidqqmail"));
        Assert.assertEquals(NotificationType.GENERIC_EMAIL, map.get("com.netease.mail"));
        Assert.assertEquals(NotificationType.GENERIC_EMAIL, map.get("com.hihonor.email"));
    }

    @Test
    public void resolveSpecFields_usesMessagingStyleFallback() {
        NotificationSpec spec = new NotificationSpec(1);
        spec.setSourceName("微信");
        spec.setConversationTitle("家庭群");
        spec.setConversationSender("妈妈");
        spec.setConversationBody("今晚回来吃饭吗");

        Assert.assertEquals("家庭群", HuaweiNotificationHelper.resolveTitle(spec, 504));
        Assert.assertEquals("妈妈", HuaweiNotificationHelper.resolveSender(spec, 504));
        Assert.assertEquals("今晚回来吃饭吗", HuaweiNotificationHelper.resolveBody(spec, 504));
    }

    @Test
    public void notificationConstraints_readsHonorBand10BigEndianShortsCorrectly() {
        // Real Honor Band 10 saved constraints: 0002 01F8 0001 0003 0040 0001 0003 0040 0001 0003 0040
        byte[] honorBand10Constraints = new byte[]{
                0x00, 0x02,
                0x01, (byte) 0xF8,
                0x00, 0x01, 0x00, 0x03, 0x00, 0x40,
                0x00, 0x01, 0x00, 0x03, 0x00, 0x40,
                0x00, 0x01, 0x00, 0x03, 0x00, 0x40
        };
        ByteBuffer buf = ByteBuffer.wrap(honorBand10Constraints);

        Assert.assertEquals(2, HuaweiState.getNotificationConstraint(buf, Notifications.NotificationConstraintsType.contentFormat));
        Assert.assertEquals(504, HuaweiState.getNotificationConstraint(buf, Notifications.NotificationConstraintsType.contentLength));
        Assert.assertTrue(HuaweiState.supportsNotificationConstraint(buf, Notifications.NotificationConstraintsType.yellowPagesSupport));
        Assert.assertTrue(HuaweiState.supportsNotificationConstraint(buf, Notifications.NotificationConstraintsType.contentSignSupport));
        Assert.assertTrue(HuaweiState.supportsNotificationConstraint(buf, Notifications.NotificationConstraintsType.incomingNumberSupport));

        // Default constraints have support flags = 0x0000
        ByteBuffer defaults = ByteBuffer.wrap(Notifications.defaultConstraints);
        Assert.assertFalse(HuaweiState.supportsNotificationConstraint(defaults, Notifications.NotificationConstraintsType.incomingNumberSupport));
    }

    @Test
    public void compactHonorRemoveAction_serializesExactTwoTagTlv() throws Exception {
        Notifications.NotificationRemoveAction packet = new Notifications.NotificationRemoveAction(
                PLAIN_PARAMS,
                Notifications.NotificationType.generic,
                (short) 0x002A
        );
        Assert.assertEquals(Notifications.id, packet.serviceId);
        Assert.assertEquals(Notifications.NotificationRemoveAction.id, packet.commandId);

        HuaweiTLV tlv = packet.getTlv();
        Assert.assertNotNull(tlv);
        Assert.assertEquals(2, tlv.get().size());
        Assert.assertEquals(Byte.valueOf((byte) 0x7F), tlv.getByte(0x01));
        Assert.assertEquals(Short.valueOf((short) 0x002A), tlv.getShort(0x02));
        Assert.assertArrayEquals(
                new byte[]{0x01, 0x01, 0x7F, 0x02, 0x02, 0x00, 0x2A},
                tlv.serialize()
        );
    }

    @Test
    public void fileInfoSendResponse_toleratesMissing7fTag() throws Exception {
        FileUpload.FileInfoSend.Response emptyResp = new FileUpload.FileInfoSend.Response(PLAIN_PARAMS);
        emptyResp.setTlv(new HuaweiTLV());
        emptyResp.parseTlv();
        Assert.assertEquals(100000, emptyResp.result);

        FileUpload.FileInfoSend.Response errResp = new FileUpload.FileInfoSend.Response(PLAIN_PARAMS);
        errResp.setTlv(new HuaweiTLV().put(0x7f, 100004));
        errResp.parseTlv();
        Assert.assertEquals(100004, errResp.result);
    }

    @Test
    public void notificationConstraintsResponse_normalizesBitmask03ToUtf8ForAllFields() throws Exception {
        // Exact Honor Band 10 0x02/0x02 response payload: tag 0x13 = 0x03 (UCS-2 | UTF-8 bitmask)
        HuaweiTLV items = new HuaweiTLV()
                .put(0x91, new HuaweiTLV().put(0x12, (byte) 0x01).put(0x13, (byte) 0x03).put(0x14, (short) 0x01F8))
                .put(0x91, new HuaweiTLV().put(0x12, (byte) 0x02).put(0x13, (byte) 0x03).put(0x14, (short) 0x0078))
                .put(0x91, new HuaweiTLV().put(0x12, (byte) 0x03).put(0x13, (byte) 0x03).put(0x14, (short) 0x0040))
                .put(0x91, new HuaweiTLV().put(0x12, (byte) 0x04).put(0x13, (byte) 0x03).put(0x14, (short) 0x0040))
                .put(0x91, new HuaweiTLV().put(0x12, (byte) 0x05).put(0x13, (byte) 0x03).put(0x14, (short) 0x0040))
                .put(0x91, new HuaweiTLV().put(0x12, (byte) 0x07).put(0x13, (byte) 0x03).put(0x14, (short) 0x0040))
                .put(0x91, new HuaweiTLV().put(0x12, (byte) 0x06).put(0x13, (byte) 0x03).put(0x14, (short) 0x0040));

        HuaweiTLV root = new HuaweiTLV()
                .put(0x81, new HuaweiTLV()
                        .put(0x82, new HuaweiTLV()
                                .put(0x03, (byte) 0x7F)
                                .put(0x84)
                                .put(0x90, items)));

        Notifications.NotificationConstraints.Response resp = new Notifications.NotificationConstraints.Response(PLAIN_PARAMS);
        resp.setTlv(root);
        resp.parseTlv();

        ByteBuffer c = resp.constraints;
        Assert.assertNotNull(c);
        Assert.assertEquals(2, HuaweiState.getNotificationConstraint(c, Notifications.NotificationConstraintsType.contentFormat));
        Assert.assertEquals(504, HuaweiState.getNotificationConstraint(c, Notifications.NotificationConstraintsType.contentLength));
        Assert.assertTrue(HuaweiState.supportsNotificationConstraint(c, Notifications.NotificationConstraintsType.yellowPagesSupport));
        Assert.assertEquals(2, HuaweiState.getNotificationConstraint(c, Notifications.NotificationConstraintsType.yellowPagesFormat));
        Assert.assertEquals(64, HuaweiState.getNotificationConstraint(c, Notifications.NotificationConstraintsType.yellowPagesLength));
        Assert.assertTrue(HuaweiState.supportsNotificationConstraint(c, Notifications.NotificationConstraintsType.contentSignSupport));
        Assert.assertEquals(2, HuaweiState.getNotificationConstraint(c, Notifications.NotificationConstraintsType.contentSignFormat));
        Assert.assertEquals(64, HuaweiState.getNotificationConstraint(c, Notifications.NotificationConstraintsType.contentSignLength));
        Assert.assertTrue(HuaweiState.supportsNotificationConstraint(c, Notifications.NotificationConstraintsType.incomingNumberSupport));
        Assert.assertEquals(2, HuaweiState.getNotificationConstraint(c, Notifications.NotificationConstraintsType.incomingNumberFormat));
        Assert.assertEquals(64, HuaweiState.getNotificationConstraint(c, Notifications.NotificationConstraintsType.incomingNumberLength));
    }

    @Test
    public void huaweiState_normalizesStaleCachedBitmask03ToUtf8() {
        byte[] legacyCachedConstraints = new byte[]{
                0x00, 0x02,
                0x01, (byte) 0xF8,
                0x00, 0x01, 0x00, 0x03, 0x00, 0x40,
                0x00, 0x01, 0x00, 0x03, 0x00, 0x40,
                0x00, 0x01, 0x00, 0x03, 0x00, 0x40
        };
        ByteBuffer buf = ByteBuffer.wrap(legacyCachedConstraints);

        Assert.assertEquals(2, HuaweiState.getNormalizedNotificationTextFormat(buf, Notifications.NotificationConstraintsType.contentFormat));
        Assert.assertEquals(2, HuaweiState.getNormalizedNotificationTextFormat(buf, Notifications.NotificationConstraintsType.yellowPagesFormat));
        Assert.assertEquals(2, HuaweiState.getNormalizedNotificationTextFormat(buf, Notifications.NotificationConstraintsType.contentSignFormat));
        Assert.assertEquals(2, HuaweiState.getNormalizedNotificationTextFormat(buf, Notifications.NotificationConstraintsType.incomingNumberFormat));
    }

    @Test
    public void sendNotificationRequest_incomingCall_encodesPhoneNumberWithUtf8AndOmitsBlankNumber() throws Exception {
        HuaweiSupportProvider support = Mockito.mock(HuaweiSupportProvider.class);
        HuaweiState state = Mockito.mock(HuaweiState.class);
        Mockito.when(support.getParamsProvider()).thenReturn(PLAIN_PARAMS);
        Mockito.when(support.getDeviceState()).thenReturn(state);
        Mockito.when(support.getNotificationId()).thenReturn((short) 0x12, (short) 0x13, (short) 0x14);
        Mockito.when(state.supportsIncomingNumber()).thenReturn(true);
        Mockito.when(state.getContentFormat()).thenReturn(2);
        // Simulate stale/bitmask value returning 0x03
        Mockito.when(state.getIncomingNumberFormat()).thenReturn(3);
        Mockito.when(state.getContentLength()).thenReturn(504);
        Mockito.when(state.getIncomingNumberLength()).thenReturn(64);

        // Case 1: Normal incoming call with phone number
        CallSpec call = new CallSpec();
        call.setCommand(CallSpec.CALL_INCOMING);
        call.setName("18149214536");
        call.setNumber("18149214536");

        SendNotificationRequest req = new SendNotificationRequest(support);
        req.buildNotificationTLVFromCallSpec(call);
        HuaweiPacket packet = req.getPacket();
        Assert.assertNotNull(packet);
        List<HuaweiTLV> elements = packet.getTlv().getObject(0x84).getObject(0x8C).getObjects(0x8D);
        Assert.assertEquals(2, elements.size());

        Assert.assertEquals(Byte.valueOf((byte) 0x01), elements.get(0).getByte(0x0E));
        Assert.assertEquals(Byte.valueOf((byte) 0x02), elements.get(0).getByte(0x0F));
        Assert.assertEquals("18149214536", elements.get(0).getString(0x10));

        Assert.assertEquals(Byte.valueOf((byte) 0x07), elements.get(1).getByte(0x0E));
        Assert.assertEquals(Byte.valueOf((byte) 0x02), elements.get(1).getByte(0x0F));
        Assert.assertEquals("18149214536", elements.get(1).getString(0x10));

        // Case 2: Blank phone number omits tag 0x0E=0x07
        CallSpec noNumber = new CallSpec();
        noNumber.setCommand(CallSpec.CALL_INCOMING);
        noNumber.setName("Unknown");
        noNumber.setNumber("");

        SendNotificationRequest reqNoNumber = new SendNotificationRequest(support);
        reqNoNumber.buildNotificationTLVFromCallSpec(noNumber);
        HuaweiPacket parsedNoNumber = reqNoNumber.getPacket();
        Assert.assertNotNull(parsedNoNumber);
        List<HuaweiTLV> noNumberElements = parsedNoNumber.getTlv().getObject(0x84).getObject(0x8C).getObjects(0x8D);
        Assert.assertEquals(1, noNumberElements.size());
        Assert.assertEquals(Byte.valueOf((byte) 0x01), noNumberElements.get(0).getByte(0x0E));
        Assert.assertEquals(Byte.valueOf((byte) 0x02), noNumberElements.get(0).getByte(0x0F));

        // Case 3: Overlong phone number truncated to incomingNumberLength (64 bytes)
        StringBuilder longNum = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            longNum.append('9');
        }
        CallSpec longCall = new CallSpec();
        longCall.setCommand(CallSpec.CALL_INCOMING);
        longCall.setName("Caller");
        longCall.setNumber(longNum.toString());

        SendNotificationRequest reqLong = new SendNotificationRequest(support);
        reqLong.buildNotificationTLVFromCallSpec(longCall);
        HuaweiPacket parsedLong = reqLong.getPacket();
        Assert.assertNotNull(parsedLong);
        List<HuaweiTLV> longElements = parsedLong.getTlv().getObject(0x84).getObject(0x8C).getObjects(0x8D);
        Assert.assertEquals(2, longElements.size());
        Assert.assertEquals(Byte.valueOf((byte) 0x07), longElements.get(1).getByte(0x0E));
        Assert.assertEquals(Byte.valueOf((byte) 0x02), longElements.get(1).getByte(0x0F));
        String sentNumber = longElements.get(1).getString(0x10);
        Assert.assertNotNull(sentNumber);
        Assert.assertTrue("Expected <= 64 UTF-8 bytes, got " + sentNumber.getBytes(StandardCharsets.UTF_8).length,
                sentNumber.getBytes(StandardCharsets.UTF_8).length <= 64);
    }
}
