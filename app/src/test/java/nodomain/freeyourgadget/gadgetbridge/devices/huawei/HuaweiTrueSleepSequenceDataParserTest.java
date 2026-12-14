package nodomain.freeyourgadget.gadgetbridge.devices.huawei;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

public class HuaweiTrueSleepSequenceDataParserTest {

    @Test
    public void parseSleepDetails_nullOrShorterThan8BytesReturnsNull() {
        assertNull(HuaweiTrueSleepSequenceDataParser.parseSleepDetails(null, 1_700_000_000L));
        assertNull(HuaweiTrueSleepSequenceDataParser.parseSleepDetails(new byte[0], 1_700_000_000L));
        assertNull(HuaweiTrueSleepSequenceDataParser.parseSleepDetails(new byte[4], 1_700_000_000L));
        assertNull(HuaweiTrueSleepSequenceDataParser.parseSleepDetails(new byte[7], 1_700_000_000L));
    }

    @Test
    public void parseSleepDetails_trailing4ByteMalformedTailDoesNotUnderflow() {
        // 1 valid 8-byte entry (120s light sleep, status=1) + 4-byte malformed tail (total 12 bytes)
        ByteBuffer buf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(120);
        buf.put((byte) 1);
        buf.put(new byte[]{0, 0, 0});
        buf.putInt(60); // truncated tail without status/extra

        long start = 1_700_000_000L;
        List<HuaweiTrueSleepSequenceDataParser.SleepStage> stages =
                HuaweiTrueSleepSequenceDataParser.parseSleepDetails(buf.array(), start);

        assertNotNull(stages);
        assertEquals(2, stages.size());
        assertEquals(start, stages.get(0).getTime());
        assertEquals(1, stages.get(0).getStage());
        assertEquals(start + 60, stages.get(1).getTime());
        assertEquals(1, stages.get(1).getStage());
    }

    @Test
    public void parseSleepDetails_skipsInvalidNegativeAndZeroDurations() {
        ByteBuffer buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        // Negative duration -> skipped
        buf.putInt(-60);
        buf.put((byte) 2);
        buf.put(new byte[]{0, 0, 0});
        // Zero duration -> skipped
        buf.putInt(0);
        buf.put((byte) 3);
        buf.put(new byte[]{0, 0, 0});
        // Valid 60s REM (status=2)
        buf.putInt(60);
        buf.put((byte) 2);
        buf.put(new byte[]{0, 0, 0});

        long start = 1_700_000_000L;
        List<HuaweiTrueSleepSequenceDataParser.SleepStage> stages =
                HuaweiTrueSleepSequenceDataParser.parseSleepDetails(buf.array(), start);

        assertNotNull(stages);
        assertEquals(1, stages.size());
        assertEquals(start, stages.get(0).getTime());
        assertEquals(2, stages.get(0).getStage());
    }

    @Test
    public void parseSleepDetails_onlyInvalidEntriesReturnsEmptyList() {
        ByteBuffer buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(45); // not multiple of 60
        buf.put((byte) 1);
        buf.put(new byte[]{0, 0, 0});

        List<HuaweiTrueSleepSequenceDataParser.SleepStage> stages =
                HuaweiTrueSleepSequenceDataParser.parseSleepDetails(buf.array(), 1_700_000_000L);
        assertNotNull(stages);
        assertTrue(stages.isEmpty());
    }
}
