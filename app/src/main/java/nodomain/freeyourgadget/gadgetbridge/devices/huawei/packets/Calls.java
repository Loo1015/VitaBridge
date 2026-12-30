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
package nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;

public class Calls {

    // This doesn't include the initial calling notification, as that is handled
    // by the Notifications class.

    public static final byte id = 0x04;

    // TODO: tests

    public static class AnswerCallResponse extends HuaweiPacket {
        public static final byte id = 0x01;

        public enum Action {
            CALL_ACCEPT,
            CALL_REJECT,
            CALL_MUTE,
            UNKNOWN
        }

        public Action action = Action.UNKNOWN;

        public AnswerCallResponse(ParamsProvider paramsProvider) {
            super(paramsProvider);

            this.serviceId = Calls.id;
            this.commandId = id;

            this.isEncrypted = false;
        }

        @Override
        public void parseTlv() throws MissingTagException {
            // In Huawei/Honor 0x04/0x01 (HangupOperationType):
            // 0x01 = HANG_UP (reject call), 0x02 = MUTE (silence vibration/ringer).
            // Bluetooth-calling watches answer via Classic HFP, not BLE 0x04/0x01.
            final byte op = this.tlv.getByte(0x01);
            if (op == 0x01) {
                this.action = Action.CALL_REJECT;
            } else if (op == 0x02) {
                this.action = Action.CALL_MUTE;
            }
            // TODO: find more values, if there are any
        }
    }

    public static class RejectCallWithSmsResponse extends HuaweiPacket {
        public static final byte id = 0x02;

        public int operationType = 0;
        public String phoneNumber;
        public String message;
        public String outgoingNumber;

        public RejectCallWithSmsResponse(ParamsProvider paramsProvider) {
            super(paramsProvider);

            this.serviceId = Calls.id;
            this.commandId = id;

            this.isEncrypted = false;
        }

        @Override
        public void parseTlv() throws ParseException {
            if (this.tlv.contains(0x01)) {
                this.operationType = this.tlv.getAsInteger(0x01, 0);
            }
            if (this.tlv.contains(0x02)) {
                this.phoneNumber = this.tlv.getString(0x02);
            }
            if (this.tlv.contains(0x03)) {
                this.message = this.tlv.getString(0x03);
            }
            if (this.tlv.contains(0x04)) {
                this.outgoingNumber = this.tlv.getString(0x04);
            }
        }
    }
}
