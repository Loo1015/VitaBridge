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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices

import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice

/** Shared capability helpers for the Devices tab and device settings entry points. */
internal fun hasDeviceSpecificSettings(device: GBDevice): Boolean {
    val coordinator = device.deviceCoordinator
    val spec = coordinator.getDeviceSettings(device)
    val hasDeviceOptions = if (spec != null) {
        spec.items.isNotEmpty()
    } else {
        coordinator.getDeviceSpecificSettings(device)?.allScreens?.isNotEmpty() == true ||
            coordinator.getSupportedLanguageSettings(device) != null
    }
    return hasDeviceOptions ||
        coordinator.supportedDeviceSpecificAuthenticationSettings?.isNotEmpty() == true ||
        coordinator.supportedDeviceSpecificConnectionSettings.isNotEmpty()
}

internal fun hasDeviceSettingsScreen(device: GBDevice, screen: DeviceSpecificSettingsScreen): Boolean {
    val coordinator = device.deviceCoordinator
    val spec = coordinator.getDeviceSettings(device)
    if (spec?.findScreen(screen.key) != null) return true
    return coordinator.getDeviceSpecificSettings(device)
        ?.getScreen(screen.key)
        ?.any { it != screen.xml } == true
}
