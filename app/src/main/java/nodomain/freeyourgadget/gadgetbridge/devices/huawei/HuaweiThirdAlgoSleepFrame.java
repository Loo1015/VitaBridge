package nodomain.freeyourgadget.gadgetbridge.devices.huawei;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

public record HuaweiThirdAlgoSleepFrame(int index, long start, long end, int score, List<Stage> stages) {
    private static final long LOOKBACK_SECONDS = 10L * 24 * 60 * 60;

    public record Stage(long start, int duration, int sampleStage) {}

    /**
     * Match HONOR Health's sleep-day query window: align both the 10-day lookback floor and the
     * previous sleep sync watermark down to the local 20:00 sleep-day boundary so mid-night
     * wakeups or updated sleep segments within the same sleep day are re-fetched completely.
     */
    public static int computeQueryStart(int lastSyncSeconds, int endSeconds, ZoneId zone) {
        long lookbackBoundary = alignToSleepDayStart(Integer.toUnsignedLong(endSeconds) - LOOKBACK_SECONDS, zone);
        if (lastSyncSeconds <= 0) {
            return (int) lookbackBoundary;
        }
        long alignedStart = alignToSleepDayStart(Integer.toUnsignedLong(lastSyncSeconds), zone);
        return (int) Math.max(alignedStart, lookbackBoundary);
    }

    static long alignToSleepDayStart(long epochSeconds, ZoneId zone) {
        ZonedDateTime time = Instant.ofEpochSecond(epochSeconds).atZone(zone);
        ZonedDateTime boundary = time.toLocalDate().atTime(20, 0).atZone(zone);
        if (boundary.isAfter(time)) {
            boundary = boundary.minusDays(1);
        }
        return boundary.toEpochSecond();
    }

    public static HuaweiThirdAlgoSleepFrame parse(HuaweiTLV response) throws HuaweiPacket.MissingTagException {
        int index = Short.toUnsignedInt(response.getShort(0x01));
        long start = Integer.toUnsignedLong(response.getInteger(0x06));
        long end = Integer.toUnsignedLong(response.getInteger(0x07));
        if (end <= start) {
            throw new IllegalArgumentException("Invalid sleep frame interval");
        }
        int score = Byte.toUnsignedInt(response.getByte(0x04, (byte) 0));
        List<Stage> stages = new ArrayList<>();
        long timestamp = start;
        for (HuaweiTLV entry : response.getObject(0x88).getObjects(0x89)) {
            int duration = Short.toUnsignedInt(entry.getShort(0x0A));
            int sampleStage = toSampleStage(Byte.toUnsignedInt(entry.getByte(0x0B)));
            if (timestamp + duration > end) {
                throw new IllegalArgumentException("Sleep stages exceed frame interval");
            }
            if (duration > 0) {
                stages.add(new Stage(timestamp, duration, sampleStage));
                timestamp += duration;
            }
        }
        return new HuaweiThirdAlgoSleepFrame(index, start, end, score, List.copyOf(stages));
    }

    static int toSampleStage(int stage) {
        // HONOR Health's QX_SLEEP_TYPE constants mapped to HuaweiSleepSessionProvider's stored stages.
        return switch (stage) {
            case 0 -> 4; // Awake
            case 1 -> 2; // REM
            case 2 -> 1; // Light
            case 3 -> 3; // Deep
            case 4 -> 5; // Nap
            default -> 0;
        };
    }
}
