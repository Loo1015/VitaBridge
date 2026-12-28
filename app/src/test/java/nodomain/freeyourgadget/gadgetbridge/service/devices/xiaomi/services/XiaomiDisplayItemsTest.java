/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsUtils;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.devices.huami.HuamiConst;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiSystem;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiSupport;
import nodomain.freeyourgadget.gadgetbridge.util.preferences.DevicePrefs;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28}, application = Application.class)
public class XiaomiDisplayItemsTest {
    private static final String KEY_POSSIBLE_VALUES =
            DeviceSettingsUtils.getPrefPossibleValuesKey(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE);
    private static final String KEY_POSSIBLE_LABELS =
            DeviceSettingsUtils.getPrefPossibleValueLabelsKey(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE);

    private SharedPreferences sharedPrefs;
    private DevicePrefs devicePrefs;
    private XiaomiSupport support;
    private XiaomiSystemService service;

    @Before
    public void setUp() {
        final Application app = RuntimeEnvironment.getApplication();
        sharedPrefs = app.getSharedPreferences("xiaomi_display_items_test", Context.MODE_PRIVATE);
        sharedPrefs.edit().clear().commit();
        devicePrefs = new DevicePrefs(sharedPrefs, mock(GBDevice.class));

        final Context mockContext = mock(Context.class);
        when(mockContext.getString(R.string.menuitem_more)).thenReturn("More");

        support = mock(XiaomiSupport.class);
        when(support.getContext()).thenReturn(mockContext);

        service = spy(new XiaomiSystemService(support));
        doReturn(devicePrefs).when(service).getDevicePrefs();
    }

    @Test
    public void handleDisplayItemsWithoutCanMoreOmitsSyntheticMoreAndPreservesAllPersistCodes() {
        final XiaomiSystem.DisplayItems incoming = XiaomiSystem.DisplayItems.newBuilder()
                .addDisplayItem(XiaomiSystem.DisplayItem.newBuilder()
                        .setCode("workout").setName("Workout").setIsSettings(1))
                .addDisplayItem(XiaomiSystem.DisplayItem.newBuilder()
                        .setCode("settings").setName("Settings").setIsSettings(1))
                .addDisplayItem(XiaomiSystem.DisplayItem.newBuilder()
                        .setCode("weather").setName("Weather"))
                .addDisplayItem(XiaomiSystem.DisplayItem.newBuilder()
                        .setCode("alarm").setName("Alarm").setDisabled(true))
                .build();

        service.handleDisplayItems(incoming);

        final ArgumentCaptor<GBDeviceEventUpdatePreferences> captor =
                ArgumentCaptor.forClass(GBDeviceEventUpdatePreferences.class);
        verify(support).evaluateGBDeviceEvent(captor.capture());

        final Map<String, Object> prefs = captor.getValue().preferences;
        assertEquals("workout,settings,weather,alarm", prefs.get(KEY_POSSIBLE_VALUES));
        assertEquals("workout,settings", prefs.get(XiaomiSystemService.PREF_DISPLAY_ITEMS_PERSIST_CODES));
        assertEquals("", prefs.get(XiaomiSystemService.PREF_DISPLAY_ITEMS_CAN_MORE_CODES));
        assertEquals("workout,settings,weather", prefs.get(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE));
    }

    @Test
    public void handleDisplayItemsWithCanMoreIncludesMoreEntryAndRoundTripsInMoreSection() {
        final XiaomiSystem.DisplayItems incoming = XiaomiSystem.DisplayItems.newBuilder()
                .addDisplayItem(XiaomiSystem.DisplayItem.newBuilder()
                        .setCode("workout").setName("Workout").setIsSettings(1))
                .addDisplayItem(XiaomiSystem.DisplayItem.newBuilder()
                        .setCode("weather").setName("Weather").setUnknown5(1).setInMoreSection(true))
                .build();

        service.handleDisplayItems(incoming);

        final ArgumentCaptor<GBDeviceEventUpdatePreferences> captor =
                ArgumentCaptor.forClass(GBDeviceEventUpdatePreferences.class);
        verify(support).evaluateGBDeviceEvent(captor.capture());

        final Map<String, Object> prefs = captor.getValue().preferences;
        assertEquals("workout,weather,more", prefs.get(KEY_POSSIBLE_VALUES));
        assertEquals("Workout,Weather,More", prefs.get(KEY_POSSIBLE_LABELS));
        assertEquals("workout,more,weather", prefs.get(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE));
        assertEquals("weather", prefs.get(XiaomiSystemService.PREF_DISPLAY_ITEMS_CAN_MORE_CODES));
    }

    @Test
    public void setDisplayItemsNeverEmitsSyntheticMoreItemEvenFromLegacyPrefs() {
        sharedPrefs.edit()
                .putString(KEY_POSSIBLE_VALUES, "workout,weather,alarm,more")
                .putString(KEY_POSSIBLE_LABELS, "Workout,Weather,Alarm,More")
                .putString(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE, "weather,workout")
                .putString(XiaomiSystemService.PREF_DISPLAY_ITEMS_PERSIST_CODES, "workout")
                .putString(XiaomiSystemService.PREF_DISPLAY_ITEMS_CAN_MORE_CODES, "")
                .commit();

        service.setDisplayItems();

        final ArgumentCaptor<XiaomiProto.Command> captor = ArgumentCaptor.forClass(XiaomiProto.Command.class);
        verify(support).sendCommand(anyString(), captor.capture());

        final XiaomiProto.Command cmd = captor.getValue();
        assertEquals(XiaomiSystemService.COMMAND_TYPE, cmd.getType());
        assertEquals(XiaomiSystemService.CMD_DISPLAY_ITEMS_SET, cmd.getSubtype());

        final XiaomiSystem.DisplayItems out = cmd.getSystem().getDisplayItems();
        assertEquals(3, out.getDisplayItemCount());

        final XiaomiSystem.DisplayItem weather = out.getDisplayItem(0);
        assertEquals("weather", weather.getCode());
        assertFalse(weather.hasDisabled());
        assertFalse(weather.hasIsSettings());
        assertFalse(weather.hasUnknown5());
        assertFalse(weather.hasInMoreSection());

        final XiaomiSystem.DisplayItem workout = out.getDisplayItem(1);
        assertEquals("workout", workout.getCode());
        assertFalse(workout.hasDisabled());
        assertEquals(1, workout.getIsSettings());
        assertFalse(workout.hasUnknown5());

        final XiaomiSystem.DisplayItem alarm = out.getDisplayItem(2);
        assertEquals("alarm", alarm.getCode());
        assertTrue(alarm.getDisabled());
        assertFalse(alarm.hasUnknown5());
    }

    @Test
    public void setDisplayItemsReinsertsUncheckedPersistItemsBeforeMoreAndPreservesCanMore() {
        sharedPrefs.edit()
                .putString(KEY_POSSIBLE_VALUES, "workout,settings,weather,compass,more")
                .putString(KEY_POSSIBLE_LABELS, "Workout,Settings,Weather,Compass,More")
                .putString(HuamiConst.PREF_DISPLAY_ITEMS_SORTABLE, "workout,more,weather")
                .putString(XiaomiSystemService.PREF_DISPLAY_ITEMS_PERSIST_CODES, "workout,settings")
                .putString(XiaomiSystemService.PREF_DISPLAY_ITEMS_CAN_MORE_CODES, "weather,compass")
                .commit();

        service.setDisplayItems();

        final ArgumentCaptor<XiaomiProto.Command> captor = ArgumentCaptor.forClass(XiaomiProto.Command.class);
        verify(support).sendCommand(anyString(), captor.capture());

        final XiaomiSystem.DisplayItems out = captor.getValue().getSystem().getDisplayItems();
        assertEquals(4, out.getDisplayItemCount());

        assertEquals("workout", out.getDisplayItem(0).getCode());
        assertEquals(1, out.getDisplayItem(0).getIsSettings());
        assertFalse(out.getDisplayItem(0).getInMoreSection());

        final XiaomiSystem.DisplayItem settings = out.getDisplayItem(1);
        assertEquals("settings", settings.getCode());
        assertEquals(1, settings.getIsSettings());
        assertFalse(settings.hasDisabled());
        assertFalse(settings.hasInMoreSection());

        final XiaomiSystem.DisplayItem weather = out.getDisplayItem(2);
        assertEquals("weather", weather.getCode());
        assertEquals(1, weather.getUnknown5());
        assertTrue(weather.getInMoreSection());

        final XiaomiSystem.DisplayItem compass = out.getDisplayItem(3);
        assertEquals("compass", compass.getCode());
        assertTrue(compass.getDisabled());
        assertEquals(1, compass.getUnknown5());
        assertFalse(compass.hasInMoreSection());
    }

    @Test
    public void handleCommandHandlesDisplayItemsSetAck() {
        final XiaomiProto.Command ack = XiaomiProto.Command.newBuilder()
                .setType(XiaomiSystemService.COMMAND_TYPE)
                .setSubtype(XiaomiSystemService.CMD_DISPLAY_ITEMS_SET)
                .setStatus(0)
                .build();

        service.handleCommand(ack);
        verify(support, never()).sendCommand(anyString(), org.mockito.ArgumentMatchers.any());
    }
}
