package nodomain.freeyourgadget.gadgetbridge.service.devices.qhybrid.adapter.fossil_hr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.util.calendar.CalendarEvent;

public class FossilHRCalendarPayloadTest {
    private static CalendarEvent sampleEvent() {
        return new CalendarEvent(
                1_800_000_000_000L,
                1_800_000_360_000L,
                42L,
                42L,
                "Long Meeting Title",
                "Detailed Description",
                null,
                "Work",
                "account",
                0,
                0,
                false,
                null,
                null,
                null,
                null,
                0,
                0
        );
    }

    @Test
    public void disabledSyncProducesEmptyEventsArray() throws JSONException {
        final JSONObject payload = FossilHRWatchAdapter.buildCalendarPayload(
                false,
                List.of(sampleEvent()),
                5,
                40,
                40,
                "customWatchFace"
        );
        final JSONArray items = payload.getJSONObject("res")
                .getJSONObject("set")
                .getJSONArray("customWatchFace._.config.events");
        assertEquals(0, items.length());
    }

    @Test
    public void displaySettingsAndTargetAppChangeSerializedPayload() throws JSONException {
        final List<CalendarEvent> events = List.of(sampleEvent());

        final JSONObject full = FossilHRWatchAdapter.buildCalendarPayload(true, events, 5, 40, 40, "customWatchFace");
        final JSONObject truncated = FossilHRWatchAdapter.buildCalendarPayload(true, events, 5, 4, 5, "customWatchFace");
        final JSONObject retargeted = FossilHRWatchAdapter.buildCalendarPayload(true, events, 5, 40, 40, "agendaApp");

        assertNotEquals(full.toString(), truncated.toString());
        assertNotEquals(full.toString(), retargeted.toString());

        final JSONObject item = truncated.getJSONObject("res")
                .getJSONObject("set")
                .getJSONArray("customWatchFace._.config.events")
                .getJSONObject(0);
        assertEquals("Long", item.getString("title"));
        assertEquals("Detai", item.getString("desc"));
        assertTrue(retargeted.getJSONObject("res").getJSONObject("set").has("agendaApp._.config.events"));
    }

    @Test
    public void emptyEnabledSyncProducesEmptyEventsArray() throws JSONException {
        final JSONObject payload = FossilHRWatchAdapter.buildCalendarPayload(
                true,
                Collections.emptyList(),
                5,
                40,
                40,
                "customWatchFace"
        );
        final JSONArray items = payload.getJSONObject("res")
                .getJSONObject("set")
                .getJSONArray("customWatchFace._.config.events");
        assertEquals(0, items.length());
    }
}
