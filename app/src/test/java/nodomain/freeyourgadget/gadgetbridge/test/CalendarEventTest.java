package nodomain.freeyourgadget.gadgetbridge.test;

import static junit.framework.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.entities.CalendarSyncStateDao;
import nodomain.freeyourgadget.gadgetbridge.externalevents.CalendarReceiver;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.util.calendar.CalendarEvent;

public class CalendarEventTest extends TestBase {
    private static final long BEGIN = 1;
    private static final long END = 2;
    private static final long ID_1 = 100;
    private static final long ID_2 = 101;
    private static final String CALNAME_1 = "cal1";
    private static final String CALACCOUNTNAME_1 = "account1";
    private static final int COLOR_1 = 185489;
    private static final int COLOR_CAL = 0xFF00FF00;

    @Test
    public void testHashCode() {
        CalendarEvent c1 =
                new CalendarEvent(BEGIN, END, ID_1, 30,"something", null, null, CALNAME_1, CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 0, 1);
        CalendarEvent c2 =
                new CalendarEvent(BEGIN, END, ID_1, 30,null, "something", null, CALNAME_1, CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 3, 0);
        CalendarEvent c3 =
                new CalendarEvent(BEGIN, END, ID_1, 30, null, null, "something", CALNAME_1, CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 2, 2);
        CalendarEvent c4 =
                new CalendarEvent(BEGIN, END, ID_1, 30,null, null, "something", CALNAME_1, CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, "some", null, null, null, 1, 3);

        assertEquals(c1.hashCode(), c1.hashCode());
        assertNotEquals(c1.hashCode(), c2.hashCode());
        assertNotEquals(c2.hashCode(), c3.hashCode());
        assertNotEquals(c3.hashCode(), c4.hashCode());
    }


    @Test
    public void testSync() {
        List<CalendarEvent> eventList = new ArrayList<>();
        eventList.add(new CalendarEvent(BEGIN, END, ID_1, 55, null, "something", null, CALNAME_1, CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 3, 0));

        GBDevice dummyGBDevice = createDummyGDevice("00:00:01:00:03");
        dummyGBDevice.setState(GBDevice.State.INITIALIZED);
//        Device device = DBHelper.getDevice(dummyGBDevice, daoSession);
        CalendarReceiver testCR = new CalendarReceiver(getContext(), dummyGBDevice);

        testCR.syncCalendar(eventList);

        eventList.add(new CalendarEvent(BEGIN, END, ID_2, 63, null, "something", null, CALNAME_1, CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 3, 0));
        testCR.syncCalendar(eventList);

        CalendarSyncStateDao calendarSyncStateDao = daoSession.getCalendarSyncStateDao();
        assertEquals(2, calendarSyncStateDao.count());
    }

    @Test
    public void testFreshReceiverRemovesOrphanedEventFromDisabledCalendar() {
        CalendarEvent eventA = new CalendarEvent(BEGIN, END, ID_1, 55, "Event A", "desc", null, "calA", CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 0, 0);
        CalendarEvent eventB = new CalendarEvent(BEGIN, END, ID_2, 63, "Event B", "desc", null, "calB", CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 0, 0);

        GBDevice dummyGBDevice = createDummyGDevice("00:00:01:00:04");
        dummyGBDevice.setState(GBDevice.State.INITIALIZED);

        // First session syncs both calendars into CalendarSyncState.
        CalendarReceiver initialReceiver = new CalendarReceiver(getContext(), dummyGBDevice);
        initialReceiver.syncCalendar(List.of(eventA, eventB), daoSession);
        CalendarSyncStateDao calendarSyncStateDao = daoSession.getCalendarSyncStateDao();
        assertEquals(2, calendarSyncStateDao.count());

        // Simulate app restart / reconnect with a brand-new CalendarReceiver (empty eventState)
        // when calendar A has been disabled so only event B remains.
        CalendarReceiver restartedReceiver = new CalendarReceiver(getContext(), dummyGBDevice);
        restartedReceiver.syncCalendar(List.of(eventB), daoSession);

        assertEquals(1, calendarSyncStateDao.count());
        assertEquals(ID_2, calendarSyncStateDao.loadAll().get(0).getCalendarEntryId());
    }

    @Test
    public void testSyncEmptyListDeletesAllEventsAndSupportsReappearingEvent() {
        CalendarEvent event1 = new CalendarEvent(BEGIN, END, ID_1, 55, "Event 1", null, null, CALNAME_1, CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 0, 0);
        CalendarEvent event2 = new CalendarEvent(BEGIN, END, ID_2, 63, "Event 2", null, null, CALNAME_1, CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 0, 0);
        CalendarEvent event3 = new CalendarEvent(BEGIN, END, 102L, 64, "Event 3", null, null, CALNAME_1, CALACCOUNTNAME_1, COLOR_CAL, COLOR_1, false, null, null, null, null, 0, 0);

        GBDevice dummyGBDevice = createDummyGDevice("00:00:01:00:05");
        dummyGBDevice.setState(GBDevice.State.INITIALIZED);
        CalendarReceiver receiver = new CalendarReceiver(getContext(), dummyGBDevice);
        CalendarSyncStateDao calendarSyncStateDao = daoSession.getCalendarSyncStateDao();

        receiver.syncCalendar(List.of(event1, event2, event3), daoSession);
        assertEquals(3, calendarSyncStateDao.count());

        receiver.syncCalendar(List.of(), daoSession);
        assertEquals(0, calendarSyncStateDao.count());

        // Re-enabling a previously deleted event should store it back cleanly.
        receiver.syncCalendar(List.of(event1), daoSession);
        assertEquals(1, calendarSyncStateDao.count());
        assertEquals(ID_1, calendarSyncStateDao.loadAll().get(0).getCalendarEntryId());
    }

}
