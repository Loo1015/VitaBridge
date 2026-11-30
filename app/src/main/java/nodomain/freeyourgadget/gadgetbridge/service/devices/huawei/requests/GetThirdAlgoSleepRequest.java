package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiThirdAlgoSleepFrame;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider;

public final class GetThirdAlgoSleepRequest extends Request {
    private static final byte COUNT_COMMAND = 0x2B;
    private static final byte FRAME_COMMAND = 0x2C;
    private final HuaweiTLV query;
    private final int index;
    private final int count;
    private final List<HuaweiThirdAlgoSleepFrame> frames;
    private final Consumer<List<HuaweiThirdAlgoSleepFrame>> onComplete;

    public GetThirdAlgoSleepRequest(HuaweiSupportProvider support, int start, int end,
                                   Consumer<List<HuaweiThirdAlgoSleepFrame>> onComplete) {
        this(support, new HuaweiTLV().put(0x02, start).put(0x03, end), -1, 0, new ArrayList<>(), onComplete);
    }

    private GetThirdAlgoSleepRequest(HuaweiSupportProvider support, HuaweiTLV query, int index, int count,
                                     List<HuaweiThirdAlgoSleepFrame> frames,
                                     Consumer<List<HuaweiThirdAlgoSleepFrame>> onComplete) {
        super(support);
        this.serviceId = 0x07;
        this.commandId = index < 0 ? COUNT_COMMAND : FRAME_COMMAND;
        this.query = query;
        this.index = index;
        this.count = count;
        this.frames = frames;
        this.onComplete = onComplete;
        setupTimeoutUntilNext(60000);
    }

    @Override
    protected List<byte[]> createRequest() throws RequestCreationException {
        HuaweiPacket packet = new HuaweiPacket(paramsProvider);
        packet.serviceId = serviceId;
        packet.commandId = commandId;
        packet.setTlv(query);
        packet.complete = true;
        try {
            return packet.serialize();
        } catch (HuaweiPacket.CryptoException error) {
            throw new RequestCreationException(error);
        }
    }

    @Override
    protected void processResponse() throws ResponseParseException {
        HuaweiTLV response = receivedPacket.getTlv();
        try {
            if (commandId == COUNT_COMMAND) {
                requestFrame(0, Short.toUnsignedInt(response.getShort(0x01)));
                return;
            }
            HuaweiThirdAlgoSleepFrame frame = HuaweiThirdAlgoSleepFrame.parse(response);
            if (frame.index() != index) {
                throw new ResponseParseException("Unexpected sleep frame index " + frame.index() + ", expected " + index);
            }
            frames.add(frame);
            requestFrame(index + 1, count);
        } catch (HuaweiPacket.MissingTagException | IllegalArgumentException | java.nio.BufferUnderflowException error) {
            throw new ResponseParseException("Invalid ThirdAlgoSciSleep response", error);
        }
    }

    private void requestFrame(int nextIndex, int frameCount) {
        if (nextIndex >= frameCount) {
            onComplete.accept(frames);
            return;
        }
        GetThirdAlgoSleepRequest next = new GetThirdAlgoSleepRequest(supportProvider,
                new HuaweiTLV().put(0x01, (short) nextIndex), nextIndex, frameCount, frames, onComplete);
        next.setFinalizeReq(finalizeReq);
        nextRequest(next);
    }
}
