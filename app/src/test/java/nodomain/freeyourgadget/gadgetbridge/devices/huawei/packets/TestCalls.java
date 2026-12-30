/*  Copyright (C) 2022 Martin.JM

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
    along with this program.  If not, see <http://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets;

import org.junit.Assert;
import org.junit.Test;

import java.lang.reflect.Field;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;

public class TestCalls {

    @Test
    public void testAnswerCallResponseAccept() throws NoSuchFieldException, IllegalAccessException, HuaweiPacket.ParseException {
        byte[] raw = new byte[] {(byte) 0x5A, (byte) 0x00, (byte) 0x06, (byte) 0x00, (byte) 0x04, (byte) 0x01, (byte) 0x01, (byte) 0x01, (byte) 0x02, (byte) 0x99, (byte) 0x6B};

        Field tlvField = HuaweiPacket.class.getDeclaredField("tlv");
        tlvField.setAccessible(true);

        HuaweiTLV expectedTlv = new HuaweiTLV().put(0x01, (byte) 0x02);

        HuaweiPacket packet = new HuaweiPacket(null).parse(raw);
        packet.parseTlv();

        Assert.assertEquals(0x04, packet.serviceId);
        Assert.assertEquals(0x01, packet.commandId);
        Assert.assertEquals(expectedTlv, tlvField.get(packet));
        Assert.assertTrue(packet.complete);
        Assert.assertTrue(packet instanceof Calls.AnswerCallResponse);
        Assert.assertEquals(Calls.AnswerCallResponse.Action.CALL_ACCEPT, ((Calls.AnswerCallResponse) packet).action);
    }

    @Test
    public void testAnswerCallResponseReject() throws NoSuchFieldException, IllegalAccessException, HuaweiPacket.ParseException {
        byte[] raw = new byte[] {(byte) 0x5A, (byte) 0x00, (byte) 0x06, (byte) 0x00, (byte) 0x04, (byte) 0x01, (byte) 0x01, (byte) 0x01, (byte) 0x01, (byte) 0xA9, (byte) 0x08};

        Field tlvField = HuaweiPacket.class.getDeclaredField("tlv");
        tlvField.setAccessible(true);

        HuaweiTLV expectedTlv = new HuaweiTLV().put(0x01, (byte) 0x01);

        HuaweiPacket packet = new HuaweiPacket(null).parse(raw);
        packet.parseTlv();

        Assert.assertEquals(0x04, packet.serviceId);
        Assert.assertEquals(0x01, packet.commandId);
        Assert.assertEquals(expectedTlv, tlvField.get(packet));
        Assert.assertTrue(packet.complete);
        Assert.assertTrue(packet instanceof Calls.AnswerCallResponse);
        Assert.assertEquals(Calls.AnswerCallResponse.Action.CALL_REJECT, ((Calls.AnswerCallResponse) packet).action);
    }

    @Test
    public void testRejectCallWithSmsResponseFull() throws HuaweiPacket.ParseException {
        HuaweiTLV tlvPayload = new HuaweiTLV()
                .put(0x01, 1)
                .put(0x02, "13800138000")
                .put(0x03, "正在开会，稍后回电")
                .put(0x04, "13900139000");

        HuaweiPacket rawPacket = new HuaweiPacket(null) {
            {
                this.serviceId = Calls.id;
                this.commandId = Calls.RejectCallWithSmsResponse.id;
                this.tlv = tlvPayload;
                this.complete = true;
                this.isEncrypted = false;
                this.isSliced = false;
            }
        };
        byte[] raw = rawPacket.serialize().get(0);

        HuaweiPacket parsed = new HuaweiPacket(null).parse(raw);
        parsed.parseTlv();

        Assert.assertEquals(Calls.id, parsed.serviceId);
        Assert.assertEquals(Calls.RejectCallWithSmsResponse.id, parsed.commandId);
        Assert.assertTrue(parsed instanceof Calls.RejectCallWithSmsResponse);
        Calls.RejectCallWithSmsResponse resp = (Calls.RejectCallWithSmsResponse) parsed;
        Assert.assertEquals(1, resp.operationType);
        Assert.assertEquals("13800138000", resp.phoneNumber);
        Assert.assertEquals("正在开会，稍后回电", resp.message);
        Assert.assertEquals("13900139000", resp.outgoingNumber);
    }

    @Test
    public void testRejectCallWithSmsResponseMinimal() throws HuaweiPacket.ParseException {
        HuaweiTLV tlvPayload = new HuaweiTLV()
                .put(0x02, "10086")
                .put(0x03, "Sorry, busy now");

        HuaweiPacket rawPacket = new HuaweiPacket(null) {
            {
                this.serviceId = Calls.id;
                this.commandId = Calls.RejectCallWithSmsResponse.id;
                this.tlv = tlvPayload;
                this.complete = true;
                this.isEncrypted = false;
                this.isSliced = false;
            }
        };
        byte[] raw = rawPacket.serialize().get(0);

        HuaweiPacket parsed = new HuaweiPacket(null).parse(raw);
        parsed.parseTlv();

        Assert.assertTrue(parsed instanceof Calls.RejectCallWithSmsResponse);
        Calls.RejectCallWithSmsResponse resp = (Calls.RejectCallWithSmsResponse) parsed;
        Assert.assertEquals(0, resp.operationType);
        Assert.assertEquals("10086", resp.phoneNumber);
        Assert.assertEquals("Sorry, busy now", resp.message);
        Assert.assertNull(resp.outgoingNumber);
    }
}
