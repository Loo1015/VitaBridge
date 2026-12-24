package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.p2p;

import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Test;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiP2PManager;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.calendar.CalendarEvent;

public class HuaweiP2PCalendarServiceTest extends TestBase {
    private static final String TEST_ADDRESS = "AA:BB:CC:DD:EE:11";

    private HuaweiP2PCalendarService createService() {
        final HuaweiP2PManager manager = mock(HuaweiP2PManager.class);
        final HuaweiSupportProvider provider = mock(HuaweiSupportProvider.class);
        final GBDevice device = mock(GBDevice.class);
        final HuaweiState state = mock(HuaweiState.class);

        when(manager.getSupportProvider()).thenReturn(provider);
        when(provider.getDevice()).thenReturn(device);
        when(provider.getDeviceState()).thenReturn(state);
        when(device.getAddress()).thenReturn(TEST_ADDRESS);
        when(state.supportsExternalCalendarService()).thenReturn(false);

        final HuaweiP2PCalendarService service = spy(new HuaweiP2PCalendarService(manager));
        doNothing().when(service).sendPing(any());
        return service;
    }

    private static CalendarEvent sampleEvent() {
        return new CalendarEvent(
                1_800_000_000_000L,
                1_800_000_360_000L,
                1L,
                1L,
                "Meeting",
                null,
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
    public void handleDataClearsLastCalendarEventsWhenSyncDisabled() {
        GBApplication.getDeviceSpecificSharedPrefs(TEST_ADDRESS)
                .edit()
                .putBoolean(DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR, false)
                .commit();

        final HuaweiP2PCalendarService service = createService();
        ReflectionHelpers.setField(service, "lastCalendarEvents", List.of(sampleEvent()));

        service.handleData(new byte[]{0x01});

        assertNull(ReflectionHelpers.getField(service, "lastCalendarEvents"));
        verify(service).sendPing(any());
    }

    @Test
    public void unregisterClearsLastCalendarEvents() {
        final HuaweiP2PCalendarService service = createService();
        ReflectionHelpers.setField(service, "lastCalendarEvents", List.of(sampleEvent()));

        service.unregister();

        assertNull(ReflectionHelpers.getField(service, "lastCalendarEvents"));
    }
}
