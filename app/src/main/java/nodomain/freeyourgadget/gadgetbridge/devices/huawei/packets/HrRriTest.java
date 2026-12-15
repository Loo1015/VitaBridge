/*  Copyright (C) 2025 Me7c7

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

import androidx.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;

public class HrRriTest {
    private static final Logger LOG = LoggerFactory.getLogger(HrRriTest.class);
    public static final byte id = 0x19;

    public static class OpenOrClose {
        public static final byte id = 0x01;
        public static final byte STATE_START_HR = 1;
        public static final byte STATE_STOP_HR = 2;
        public static final byte STATE_START_RRI = 3;
        public static final byte STATE_STOP_RRI = 4;
        public static final byte SPEAKER_OFF = 1;
        public static final byte SPEAKER_ON = 2;
        public static final int ERROR_CODE_SUCCESS = 100000;

        public static class Request extends HuaweiPacket {
            public Request(ParamsProvider paramsProvider, byte type) {
                this(paramsProvider, type, null);
            }

            public Request(ParamsProvider paramsProvider, byte type, @Nullable Byte speakerState) {
                super(paramsProvider);

                this.serviceId = HrRriTest.id;
                this.commandId = id;

                this.tlv = new HuaweiTLV().put(0x01, type);
                if (speakerState != null) {
                    this.tlv.put(0x02, speakerState.byteValue());
                }

                this.isEncrypted = true;
                this.complete = true;
            }
        }

        public static class Response extends HuaweiPacket {
            @Nullable
            public Integer errorCode;

            public Response(ParamsProvider paramsProvider) {
                super(paramsProvider);
            }

            @Override
            public void parseTlv() throws ParseException {
                this.errorCode = null;
                if (this.tlv != null && this.tlv.contains(0x7F)) {
                    this.errorCode = this.tlv.getAsInteger(0x7F, 0);
                }
            }
        }
    }

    public static class HeartRateData {
        public static final byte id = 0x03;

        public static class Response extends HuaweiPacket {
            public static class HeartRateEntry {
                public int rate;
                public int timeSeconds;

                @Override
                public String toString() {
                    return "HeartRateEntry{" +
                            "rate=" + rate +
                            ", timeSeconds=" + timeSeconds +
                            '}';
                }
            }

            public List<HeartRateEntry> entries = new ArrayList<>();

            public Response(ParamsProvider paramsProvider) {
                super(paramsProvider);
            }

            @Override
            public void parseTlv() throws ParseException {
                this.entries = new ArrayList<>();
                if (this.tlv == null) {
                    return;
                }
                // Primary layout (verified Honor Health Jinij): 0x81 -> 0x82 -> {0x03 rate, 0x04 time}
                if (this.tlv.contains(0x81)) {
                    HuaweiTLV container = this.tlv.getObject(0x81);
                    List<HuaweiTLV> subContainers = container.getObjects(0x82);
                    for (HuaweiTLV sub : subContainers) {
                        HeartRateEntry entry = new HeartRateEntry();
                        entry.rate = sub.getAsInteger(0x03, 0);
                        entry.timeSeconds = sub.getAsInteger(0x04, 0);
                        this.entries.add(entry);
                    }
                }
                // Fallback 1: 0x82 -> 0x83 -> {0x04/0x03 rate, 0x05 time}
                if (this.entries.isEmpty() && this.tlv.contains(0x82)) {
                    HuaweiTLV container = this.tlv.getObject(0x82);
                    List<HuaweiTLV> subContainers = container.getObjects(0x83);
                    for (HuaweiTLV sub : subContainers) {
                        HeartRateEntry entry = new HeartRateEntry();
                        int fallbackRate = sub.getAsInteger(0x03, 0);
                        entry.rate = sub.getAsInteger(0x04, fallbackRate);
                        entry.timeSeconds = sub.getAsInteger(0x05, 0);
                        this.entries.add(entry);
                    }
                }
                // Fallback 2: flat tag 0x03 or 0x01 (+ optional 0x04 time)
                if (this.entries.isEmpty() && (this.tlv.contains(0x03) || this.tlv.contains(0x01))) {
                    HeartRateEntry entry = new HeartRateEntry();
                    entry.rate = this.tlv.contains(0x03)
                            ? this.tlv.getAsInteger(0x03, 0)
                            : this.tlv.getAsInteger(0x01, 0);
                    entry.timeSeconds = this.tlv.getAsInteger(0x04, 0);
                    this.entries.add(entry);
                }
                if (this.entries.isEmpty()) {
                    LOG.debug("HrRriTest.HeartRateData parsed 0 entries from TLV: {}", this.tlv);
                }
            }
        }
    }

    public static class RriData {
        public static final byte id = 0x05;

        public static class Response extends HuaweiPacket {
            public static class rriSqiData {
                public short rri;
                public byte sqi;
                public int rriMs;
                public int sqiValue;

                @Override
                public String toString() {
                    return "SubContainer{" +
                            "rri=" + rri +
                            ", sqi=" + sqi +
                            ", rriMs=" + rriMs +
                            ", sqiValue=" + sqiValue +
                            '}';
                }
            }

            public List<rriSqiData> containers = new ArrayList<>();

            public Response(ParamsProvider paramsProvider) {
                super(paramsProvider);
            }

            @Override
            public void parseTlv() throws ParseException {
                this.containers = new ArrayList<>();
                if (this.tlv == null || !this.tlv.contains(0x82)) {
                    LOG.debug("HrRriTest.RriData missing 0x82 container, TLV: {}", this.tlv);
                    return;
                }
                HuaweiTLV container = this.tlv.getObject(0x82);
                List<HuaweiTLV> subContainers = container.getObjects(0x83);
                for (HuaweiTLV subContainerTlv : subContainers) {
                    rriSqiData rriSqi = new rriSqiData();
                    int rriVal = subContainerTlv.getAsInteger(0x04, 0);
                    int sqiVal = subContainerTlv.getAsInteger(0x05, 0);
                    rriSqi.rriMs = rriVal;
                    rriSqi.sqiValue = sqiVal;
                    rriSqi.rri = (short) rriVal;
                    rriSqi.sqi = (byte) sqiVal;
                    this.containers.add(rriSqi);
                }
            }
        }
    }

}
