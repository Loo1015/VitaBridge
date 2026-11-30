/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.
    SPDX-License-Identifier: AGPL-3.0-or-later
*/
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Stress;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider;

/** Reads Honor Band 10 stress frames through its supported 20/01 and 20/02 history commands. */
public final class HonorStressHistorySyncRequest extends Request {
    private static final Logger LOG = LoggerFactory.getLogger(HonorStressHistorySyncRequest.class);
    private static final int RESPONSE_TIMEOUT_MS = 60_000;
    private static final int MAX_FRAME_COUNT = 10_000;

    private final int start;
    private final int end;

    public HonorStressHistorySyncRequest(final HuaweiSupportProvider support, final int start, final int end) {
        super(support);
        this.start = start;
        this.end = end;
        this.serviceId = Stress.id;
        this.commandId = 0x01;
        setupTimeoutUntilNext(RESPONSE_TIMEOUT_MS);
        setFinalizeReq(new SyncCallback(support));
    }

    @Override
    protected List<byte[]> createRequest() throws RequestCreationException {
        try {
            final HuaweiPacket packet = new HuaweiPacket(paramsProvider);
            packet.serviceId = Stress.id;
            packet.commandId = 0x01;
            packet.setTlv(new HuaweiTLV().put(0x81,
                    new HuaweiTLV().put(0x03, start).put(0x04, end)));
            return packet.serialize();
        } catch (HuaweiPacket.CryptoException e) {
            throw new RequestCreationException(e);
        }
    }

    @Override
    protected void processResponse() throws ResponseParseException {
        final long count = parseFrameCount(receivedPacket.getTlv());
        if (count < 0 || count > MAX_FRAME_COUNT) {
            throw new ResponseParseException("Invalid Honor stress frame count: " + count);
        }
        LOG.info("Honor stress history returned {} frame(s) for {}..{}", count, start, end);
        if (count > 0) {
            final FrameRequest first = new FrameRequest(supportProvider, (int) count, 0, start, end);
            first.setFinalizeReq(finalizeReq);
            this.nextRequest(first);
        }
    }

    private static final class SyncCallback extends RequestCallback {
        SyncCallback(final HuaweiSupportProvider support) {
            super(support);
        }

        @Override
        public void call(final Request request) {
            support.finishStressHistorySync();
        }

        @Override
        public void handleException(final Request request, final ResponseParseException e) {
            LOG.error("Honor stress history sync failed", e);
            support.finishStressHistorySync();
        }

        @Override
        public void timeout(final Request request) {
            LOG.warn("Honor stress history sync timed out at command {}", request.commandId & 0xff);
            request.handleNext();
        }
    }

    private static final class FrameRequest extends Request {
        private final int count;
        private final int index;
        private final int start;
        private final int end;

        FrameRequest(final HuaweiSupportProvider support, final int count, final int index, final int start, final int end) {
            super(support);
            this.count = count;
            this.index = index;
            this.start = start;
            this.end = end;
            this.serviceId = Stress.id;
            this.commandId = 0x02;
            setupTimeoutUntilNext(RESPONSE_TIMEOUT_MS);
        }

        @Override
        protected List<byte[]> createRequest() throws RequestCreationException {
            try {
                final HuaweiPacket packet = new HuaweiPacket(paramsProvider);
                packet.serviceId = Stress.id;
                packet.commandId = 0x02;
                // Frame one required the nested index on Honor Band 10; keep the verified frame-zero request.
                packet.setTlv(index > 0
                        ? new HuaweiTLV().put(0x81, new HuaweiTLV().put(0x02, (short) index))
                        : new HuaweiTLV().put(0x01, (short) index));
                return packet.serialize();
            } catch (HuaweiPacket.CryptoException e) {
                throw new RequestCreationException(e);
            }
        }

        @Override
        protected void processResponse() throws ResponseParseException {
            final HuaweiTLV envelope = readContainer(receivedPacket.getTlv());
            final long returnedIndex = readUnsigned(findValue(envelope, 0x02), 2);
            if (returnedIndex != index) {
                throw new ResponseParseException("Honor stress frame index mismatch: requested " + index + ", received " + returnedIndex);
            }

            final List<Frame> frames = parseFrames(receivedPacket.getTlv());
            if (frames.isEmpty()) {
                throw new ResponseParseException("Honor stress frame response contains no recognized records");
            }
            for (Frame frame : frames) {
                if (frame.timestampSeconds >= start && frame.timestampSeconds <= end) {
                    // 05 is the observed timestamp and 04 the observed score. 06 remains uninterpreted;
                    // level has no confirmed field mapping in this response, so persist the model default 0.
                    supportProvider.addStressData(frame.timestampSeconds * 1000L,
                            frame.timestampSeconds * 1000L, (byte) frame.score, (byte) 0);
                }
            }

            if (index + 1 < count) {
                final FrameRequest next = new FrameRequest(supportProvider, count, index + 1, start, end);
                next.setFinalizeReq(finalizeReq);
                this.nextRequest(next);
            }
        }
    }

    static final class Frame {
        final long timestampSeconds;
        final int score;

        Frame(final long timestampSeconds, final int score) {
            this.timestampSeconds = timestampSeconds;
            this.score = score;
        }
    }

    static long parseFrameCount(final HuaweiTLV response) throws ResponseParseException {
        final HuaweiTLV envelope = readContainer(response);
        return readUnsigned(findValue(envelope, 0x02), 2);
    }

    static List<Frame> parseFrames(final HuaweiTLV response) throws ResponseParseException {
        final HuaweiTLV envelope = readContainer(response);
        final List<Frame> frames = new ArrayList<>();
        for (HuaweiTLV.TLV entry : envelope.get()) {
            if ((entry.getTag() & 0xff) != 0x83) {
                continue;
            }
            final HuaweiTLV record = parseTlv(entry.getValue());
            final long timestamp = readUnsigned(findValue(record, 0x05), 4);
            final long score = readUnsigned(findValue(record, 0x04), 2);
            frames.add(new Frame(timestamp, (int) score));
        }
        return frames;
    }

    private static HuaweiTLV readContainer(final HuaweiTLV response) throws ResponseParseException {
        final byte[] value = findValue(response, 0x81);
        return parseTlv(value);
    }

    private static HuaweiTLV parseTlv(final byte[] bytes) throws ResponseParseException {
        try {
            return new HuaweiTLV().parse(bytes);
        } catch (RuntimeException e) {
            throw new ResponseParseException("Malformed Honor stress history TLV", e);
        }
    }

    private static byte[] findValue(final HuaweiTLV tlv, final int tag) throws ResponseParseException {
        if (tlv != null) {
            for (HuaweiTLV.TLV entry : tlv.get()) {
                if ((entry.getTag() & 0xff) == tag) {
                    return entry.getValue();
                }
            }
        }
        throw new ResponseParseException("Missing Honor stress history TLV tag " + Integer.toHexString(tag));
    }

    private static long readUnsigned(final byte[] bytes, final int expectedLength) throws ResponseParseException {
        if (bytes.length != expectedLength) {
            throw new ResponseParseException("Unexpected Honor stress field length " + bytes.length + " (expected " + expectedLength + ")");
        }
        final ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        if (expectedLength == 2) {
            return buffer.getShort() & 0xffffL;
        }
        if (expectedLength == 4) {
            return buffer.getInt() & 0xffffffffL;
        }
        throw new ResponseParseException("Unsupported unsigned field length " + expectedLength);
    }
}
