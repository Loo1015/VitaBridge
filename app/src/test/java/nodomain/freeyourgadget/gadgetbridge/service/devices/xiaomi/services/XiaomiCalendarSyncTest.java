package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.XiaomiCoordinator;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.CalendarInfo;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiSupport;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;
import nodomain.freeyourgadget.gadgetbridge.util.calendar.CalendarEvent;

public class XiaomiCalendarSyncTest {
    private static final long START = 1_800_000_000_000L;
    private static final long HOUR = 3_600_000L;

    private static CalendarEvent event(final long id, final String title, final String calName) {
        return new CalendarEvent(
                START + id * 1000L,
                START + id * 1000L + HOUR,
                id,
                id,
                title,
                null,
                null,
                calName,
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

    private static XiaomiSupport mockSupport(final boolean supportsCalendar) {
        final XiaomiSupport support = mock(XiaomiSupport.class);
        final GBDevice device = mock(GBDevice.class);
        final XiaomiCoordinator coordinator = mock(XiaomiCoordinator.class);
        when(support.getDevice()).thenReturn(device);
        when(device.getDeviceCoordinator()).thenReturn(coordinator);
        when(coordinator.supportsCalendarEvents(device)).thenReturn(supportsCalendar);
        return support;
    }

    @Test
    public void buildSyncPayloadCapsAtTwentyEventsAndExplicitlyClearsDisabledFlag() {
        final List<CalendarEvent> many = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            many.add(event(i, "Event " + i, "Work"));
        }

        final CalendarInfo.List capped = XiaomiCalendarService.buildSyncPayload(true, many, START - HOUR);
        assertEquals(20, capped.getEventCount());
        final XiaomiCoordinator realCoordinator = mock(XiaomiCoordinator.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        assertEquals(20, realCoordinator.getMaxCalendarEvents(mock(GBDevice.class)));
        assertTrue(capped.hasDisabled());
        assertFalse(capped.getDisabled());

        final CalendarInfo.List empty = XiaomiCalendarService.buildSyncPayload(true, Collections.emptyList(), START - HOUR);
        assertEquals(0, empty.getEventCount());
        assertTrue(empty.hasDisabled());
        assertFalse(empty.getDisabled());

        final CalendarInfo.List disabled = XiaomiCalendarService.buildSyncPayload(false, many, START - HOUR);
        assertEquals(0, disabled.getEventCount());
        assertTrue(disabled.hasDisabled());
        assertTrue(disabled.getDisabled());
    }

    @Test
    public void disablingLastCalendarSendsEmptyPayloadReenableClearsDisabledAndForceBypassesDedup() {
        final XiaomiSupport support = mockSupport(true);
        final XiaomiCalendarService service = new XiaomiCalendarService(support);
        final ArgumentCaptor<XiaomiProto.Command> captor = ArgumentCaptor.forClass(XiaomiProto.Command.class);

        final CalendarEvent work = event(1, "Standup", "Work");
        final CalendarEvent home = event(2, "Dinner", "Home");

        service.syncCalendar(true, List.of(work, home), START - HOUR);
        service.syncCalendar(true, List.of(home), START - HOUR);
        service.syncCalendar(true, Collections.emptyList(), START - HOUR);
        service.syncCalendar(true, Collections.emptyList(), START - HOUR); // duplicate empty skipped
        service.syncCalendar(false, Collections.emptyList(), START - HOUR);
        service.syncCalendar(false, Collections.emptyList(), START - HOUR); // duplicate disabled skipped
        service.syncCalendar(true, List.of(home), START - HOUR); // re-enable must send disabled=false
        service.syncCalendar(true, List.of(home), START - HOUR, true); // force bypasses lastSync dedup

        verify(support, times(6)).sendCommand(anyString(), captor.capture());
        final List<XiaomiProto.Command> sent = captor.getAllValues();

        assertEquals(2, sent.get(0).getCalendar().getCalendarSync().getEventCount());
        assertEquals(1, sent.get(1).getCalendar().getCalendarSync().getEventCount());
        assertEquals(0, sent.get(2).getCalendar().getCalendarSync().getEventCount());
        assertTrue(sent.get(2).getCalendar().getCalendarSync().hasDisabled());
        assertFalse(sent.get(2).getCalendar().getCalendarSync().getDisabled());
        assertTrue(sent.get(3).getCalendar().getCalendarSync().hasDisabled());
        assertTrue(sent.get(3).getCalendar().getCalendarSync().getDisabled());
        assertEquals(1, sent.get(4).getCalendar().getCalendarSync().getEventCount());
        assertTrue(sent.get(4).getCalendar().getCalendarSync().hasDisabled());
        assertFalse(sent.get(4).getCalendar().getCalendarSync().getDisabled());
        assertEquals(1, sent.get(5).getCalendar().getCalendarSync().getEventCount());
        assertTrue(sent.get(5).getCalendar().getCalendarSync().hasDisabled());
        assertFalse(sent.get(5).getCalendar().getCalendarSync().getDisabled());
    }

    @Test
    public void onSendConfigurationHandlesBlacklistWhenSupportedAndSkipsWhenUnsupported() {
        final XiaomiSupport unsupported = mockSupport(false);
        final XiaomiCalendarService unsupportedService = new XiaomiCalendarService(unsupported);
        final Prefs prefs = mock(Prefs.class);

        assertTrue(unsupportedService.onSendConfiguration(GBPrefs.CALENDAR_BLACKLIST, prefs));
        assertTrue(unsupportedService.onSendConfiguration(DeviceSettingsPreferenceConst.PREF_CALENDAR_LOOKAHEAD_DAYS, prefs));
        assertFalse(unsupportedService.onSendConfiguration(DeviceSettingsPreferenceConst.PREF_TIMEFORMAT, prefs));
        verify(unsupported, never()).sendCommand(anyString(), any(XiaomiProto.Command.class));
    }

    @Test
    public void buildEventTruncatesFieldsByUtf8ByteLimitsWithoutSplittingCodePoints() {
        final String longTitle = "A日程🧘".repeat(15); // > 90 UTF-8 bytes
        final String longDescription = "🧘日程会议".repeat(10); // > 45 UTF-8 bytes
        final String longLocation = "会议室B-101 🧘".repeat(8); // > 60 UTF-8 bytes

        final CalendarEvent event = new CalendarEvent(
                START, START + HOUR, 1, 1,
                longTitle, longDescription, longLocation,
                "Work", "account", 0, 0, false,
                null, null, null, null, 0, 0
        );

        final CalendarInfo info = XiaomiCalendarService.buildEvent(event, START - HOUR);
        assertTruncatedValidUtf8(info.getTitle(), XiaomiCalendarService.MAX_TITLE_BYTES);
        assertTruncatedValidUtf8(info.getDescription(), XiaomiCalendarService.MAX_DESCRIPTION_BYTES);
        assertTruncatedValidUtf8(info.getLocation(), XiaomiCalendarService.MAX_LOCATION_BYTES);

        assertEquals("", XiaomiCalendarService.truncateUtf8Bytes(null, 10));
        assertEquals("abc", XiaomiCalendarService.truncateUtf8Bytes("abc", 3));
        assertEquals("日", XiaomiCalendarService.truncateUtf8Bytes("日程", 3));
        assertEquals("日", XiaomiCalendarService.truncateUtf8Bytes("日程", 5));
        assertEquals("", XiaomiCalendarService.truncateUtf8Bytes("🧘", 3));
        assertEquals("🧘", XiaomiCalendarService.truncateUtf8Bytes("🧘", 4));
    }

    private static void assertTruncatedValidUtf8(final String value, final int maxBytes) {
        assertFalse(value.isEmpty());
        assertTrue(value.getBytes(StandardCharsets.UTF_8).length <= maxBytes);
        for (int i = 0; i < value.length(); i++) {
            final char ch = value.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                assertTrue("Unpaired high surrogate at index " + i, i + 1 < value.length());
                assertTrue("Expected low surrogate after high surrogate at index " + i, Character.isLowSurrogate(value.charAt(i + 1)));
                i++;
            } else {
                assertFalse("Unpaired low surrogate at index " + i, Character.isLowSurrogate(ch));
            }
        }
    }

    @Test
    public void handleCommandTriggersForcedSyncOnWearRequestAndHandlesAck() {
        final XiaomiSupport support = mockSupport(true);
        final XiaomiCalendarService service = spy(new XiaomiCalendarService(support));
        doNothing().when(service).syncCalendar(true);

        final XiaomiProto.Command wearRequest = XiaomiProto.Command.newBuilder()
                .setType(XiaomiCalendarService.COMMAND_TYPE)
                .setSubtype(2)
                .build();
        service.handleCommand(wearRequest);
        verify(service, times(1)).syncCalendar(true);

        final XiaomiProto.Command ack = XiaomiProto.Command.newBuilder()
                .setType(XiaomiCalendarService.COMMAND_TYPE)
                .setSubtype(1)
                .setStatus(0)
                .build();
        service.handleCommand(ack);
        verify(service, times(1)).syncCalendar(true);
    }
}
