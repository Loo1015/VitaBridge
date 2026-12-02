package nodomain.freeyourgadget.gadgetbridge.devices.huawei;

import org.junit.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import nodomain.freeyourgadget.gadgetbridge.util.GB;

import static org.junit.Assert.assertEquals;

public class HuaweiThirdAlgoSleepFrameTest {
    @Test
    public void parsesHonorBand10Frame() throws Exception {
        String hex = """
                0102000002046B0C4C0003010004014905014806046B0C8A9407046B0CC92888814F
                89070A02003C0B010289070A0207800B010289070A0204EC0B010389070A02012C0B0102
                89070A0203840B010389070A0202940B010289070A0200F00B010389070A0201E00B0102
                89070A0201680B010389070A0200F00B010289070A0203480B010189070A0201A40B0102
                89070A0203480B010389070A0201A40B010189070A0200B40B010289070A0206180B0103
                89070A02030C0B010189070A0203FC0B010289070A0203C00B010189070A0202580B0102
                89070A0204380B010189070A0200B40B010289070A0202D00B0103
                """;
        byte[] bytes = GB.hexStringToByteArray(hex.replaceAll("\\s", ""));
        assertEquals(241, bytes.length);
        HuaweiThirdAlgoSleepFrame frame = HuaweiThirdAlgoSleepFrame.parse(new HuaweiTLV().parse(bytes));
        assertEquals(0, frame.index());
        assertEquals(Instant.parse("2026-11-29T20:27:00Z").getEpochSecond(), frame.start());
        assertEquals(Instant.parse("2026-11-30T00:54:00Z").getEpochSecond(), frame.end());
        assertEquals(73, frame.score());
        assertEquals(23, frame.stages().size());

        int[] totals = new int[6];
        long nextStart = frame.start();
        for (HuaweiThirdAlgoSleepFrame.Stage stage : frame.stages()) {
            assertEquals(nextStart, stage.start());
            nextStart += stage.duration();
            totals[stage.sampleStage()] += stage.duration();
        }
        assertEquals(frame.end(), nextStart);
        assertEquals(6060, totals[1]); // Light sleep
        assertEquals(4080, totals[2]); // REM
        assertEquals(5880, totals[3]); // Deep sleep
        assertEquals(0, totals[4]); // Awake
    }

    @Test
    public void awakeAndNapUseExistingStageValues() {
        assertEquals(4, HuaweiThirdAlgoSleepFrame.toSampleStage(0));
        assertEquals(5, HuaweiThirdAlgoSleepFrame.toSampleStage(4));
    }

    @Test
    public void computeQueryStartAlignsMidNightWakeupToPreviousEvening() {
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        int lastWakeup = (int) ZonedDateTime.of(2026, 12, 2, 5, 56, 0, 0, shanghai).toEpochSecond();
        int now = (int) ZonedDateTime.of(2026, 12, 2, 10, 54, 44, 0, shanghai).toEpochSecond();
        int expected = (int) ZonedDateTime.of(2026, 12, 1, 20, 0, 0, 0, shanghai).toEpochSecond();

        assertEquals(expected, HuaweiThirdAlgoSleepFrame.computeQueryStart(lastWakeup, now, shanghai));
    }

    @Test
    public void computeQueryStartAlignsEveningWatermarkToSameDay20() {
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        int eveningSync = (int) ZonedDateTime.of(2026, 12, 1, 22, 30, 0, 0, shanghai).toEpochSecond();
        int exactBoundary = (int) ZonedDateTime.of(2026, 12, 1, 20, 0, 0, 0, shanghai).toEpochSecond();
        int now = (int) ZonedDateTime.of(2026, 12, 2, 8, 0, 0, 0, shanghai).toEpochSecond();

        assertEquals(exactBoundary, HuaweiThirdAlgoSleepFrame.computeQueryStart(eveningSync, now, shanghai));
        assertEquals(exactBoundary, HuaweiThirdAlgoSleepFrame.computeQueryStart(exactBoundary, now, shanghai));
    }

    @Test
    public void computeQueryStartClampsZeroAndOldWatermarkToTenDayLookback() {
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        int now = (int) ZonedDateTime.of(2026, 12, 2, 10, 54, 44, 0, shanghai).toEpochSecond();
        int thirtyDaysAgo = (int) ZonedDateTime.of(2026, 11, 2, 8, 0, 0, 0, shanghai).toEpochSecond();
        int expectedFloor = (int) ZonedDateTime.of(2026, 11, 21, 20, 0, 0, 0, shanghai).toEpochSecond();

        assertEquals(expectedFloor, HuaweiThirdAlgoSleepFrame.computeQueryStart(0, now, shanghai));
        assertEquals(expectedFloor, HuaweiThirdAlgoSleepFrame.computeQueryStart(thirtyDaysAgo, now, shanghai));
    }
}
