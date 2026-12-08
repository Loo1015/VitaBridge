/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.devices.picooc

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.GenericWeightSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.picooc.PicoocScaleSupport
import java.util.regex.Pattern

/**
 * Coordinator for the PICOOC Mini Lite (`PICOOC-L`) passive-broadcast body composition scale.
 */
class PicoocScaleCoordinator : AbstractBLEDeviceCoordinator() {

    override fun getSupportedDeviceName(): Pattern = NAME_PATTERN

    override fun isExperimental(): Boolean = true

    override fun getManufacturer(): String = "PICOOC"

    override fun getBatteryCount(device: GBDevice): Int = 0

    override fun getBondingStyle(): Int = BONDING_STYLE_NONE

    override fun getWeightSampleProvider(
        device: GBDevice,
        session: DaoSession,
    ): TimeSampleProvider<out WeightSample> = GenericWeightSampleProvider(device, session)

    override fun supportsWeightMeasurement(device: GBDevice): Boolean = true

    override fun supportsStandardImpedanceCalibration(device: GBDevice): Boolean = true

    override fun supportsCharts(device: GBDevice): Boolean = true

    override fun createDeviceSupport(device: GBDevice): DeviceSupport = PicoocScaleSupport()

    override fun getDeviceNameResource(): Int = R.string.devicetype_picooc_scale

    override fun getDefaultIconResource(): Int = R.drawable.ic_device_miscale

    override fun getDeviceKind(device: GBDevice): DeviceCoordinator.DeviceKind =
        DeviceCoordinator.DeviceKind.SCALE

    companion object {
        private val NAME_PATTERN: Pattern = Pattern.compile(
            "^PICOOC-L$",
            Pattern.CASE_INSENSITIVE,
        )
    }
}
