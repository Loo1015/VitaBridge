package nodomain.freeyourgadget.gadgetbridge.util.calendar;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.provider.CalendarContract.Reminders;

import org.junit.Test;

public class CalendarReminderMethodTest {
    @Test
    public void localAndDefaultMethodsKeepExplicitOffsets() {
        assertTrue(CalendarManager.isLocalReminder(Reminders.METHOD_DEFAULT, 60));
        assertTrue(CalendarManager.isLocalReminder(Reminders.METHOD_ALERT, 60));
        assertTrue(CalendarManager.isLocalReminder(Reminders.METHOD_ALERT, 0));
    }

    @Test
    public void unknownOffsetAndRemoteDeliveryDoNotCreateLocalAlerts() {
        assertFalse(CalendarManager.isLocalReminder(Reminders.METHOD_DEFAULT, Reminders.MINUTES_DEFAULT));
        assertFalse(CalendarManager.isLocalReminder(Reminders.METHOD_EMAIL, 60));
        assertFalse(CalendarManager.isLocalReminder(Reminders.METHOD_SMS, 60));
    }
}
