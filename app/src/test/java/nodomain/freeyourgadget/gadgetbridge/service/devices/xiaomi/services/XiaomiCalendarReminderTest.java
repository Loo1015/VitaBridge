package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;

import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.CalendarInfo;
import nodomain.freeyourgadget.gadgetbridge.util.calendar.CalendarEvent;

public class XiaomiCalendarReminderTest {
    private static final long START = 1_800_000_000_750L;
    private static final long HOUR = 3_600_000L;

    private CalendarInfo roundTrip(long now, Long... reminders) throws IOException {
        CalendarEvent event = new CalendarEvent(START, START + HOUR, 1, 2, "Meeting", null, null,
                "Local", "Local", 0, 0, false, null, null, null, null, 0, 0);
        event.setRemindersAbsoluteTs(Arrays.asList(reminders));
        return CalendarInfo.parseFrom(XiaomiCalendarService.buildEvent(event, now).toByteArray());
    }

    @Test
    public void silentEventKeepsScheduleWithoutEncodingZero() throws IOException {
        CalendarInfo silent = roundTrip(START - HOUR);
        assertFalse(silent.hasNotifyMinutesBefore());
        assertEquals("Meeting", silent.getTitle());
        assertEquals(START / 1000, silent.getStart());
        assertEquals((START + HOUR) / 1000, silent.getEnd());
        CalendarInfo onTime = roundTrip(START - HOUR, START);
        assertTrue(onTime.hasNotifyMinutesBefore());
        assertEquals(0, onTime.getNotifyMinutesBefore());
    }

    @Test
    public void oneHourLeadSurvivesSubsecondStartAndDoesNotMoveEvent() throws IOException {
        CalendarInfo event = roundTrip(START - 2 * HOUR, START - HOUR);
        assertEquals(60, event.getNotifyMinutesBefore());
        assertEquals(START / 1000, event.getStart());
    }

    @Test
    public void nextReminderIsIndependentOfProviderOrder() throws IOException {
        assertEquals(60, roundTrip(START - HOUR, START, START - HOUR).getNotifyMinutesBefore());
        assertEquals(60, roundTrip(START - HOUR, START - HOUR, START).getNotifyMinutesBefore());
        assertEquals(15, roundTrip(START - HOUR / 2, START - HOUR, START - HOUR / 4).getNotifyMinutesBefore());
    }

    @Test
    public void expiredAndPostStartRemindersNeverBecomeUnsignedOffsets() throws IOException {
        assertFalse(roundTrip(START - 1, START - HOUR, START + HOUR).hasNotifyMinutesBefore());
    }
}
