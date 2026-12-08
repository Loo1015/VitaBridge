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
package nodomain.freeyourgadget.gadgetbridge.devices.miscale

import android.bluetooth.le.ScanFilter
import android.os.ParcelUuid
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.GenericWeightSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.miscale.XiaomiScaleS400Protocol
import nodomain.freeyourgadget.gadgetbridge.service.devices.miscale.XiaomiScaleS400Support
import java.util.regex.Pattern

/**
 * Coordinator for the Xiaomi Body Composition Scale S400 (`MJTZC01YM`) and S400 Pro (`MJTZC03YM`).
 *
 * Uses passive MiBeacon v5 encrypted BLE advertisements (`0xFE95`, object `0x6E16`) decrypted
 * locally with the scale's 32-character hexadecimal Mi Home bindkey.
 */
class XiaomiScaleS400Coordinator : AbstractBLEDeviceCoordinator() {

    override fun getSupportedDeviceName(): Pattern = NAME_PATTERN

    override fun supports(candidate: GBDeviceCandidate): Boolean {
        if (XiaomiScaleS400Protocol.isS400ScanRecord(candidate.scanRecord)) {
            return true
        }
        return super.supports(candidate)
    }

    override fun createBLEScanFilters(): Collection<ScanFilter> =
        listOf(
            ScanFilter.Builder()
                .setServiceData(ParcelUuid(XiaomiScaleS400Protocol.SERVICE_UUID_MIBEACON), byteArrayOf())
                .build(),
        )

    override fun isExperimental(): Boolean = true

    override fun getManufacturer(): String = "Xiaomi"

    override fun getBatteryCount(device: GBDevice): Int = 0

    override fun getBondingStyle(): Int = BONDING_STYLE_NONE

    override fun requiresAuthKey(): Boolean = true

    override fun validateAuthKey(authKey: String): Boolean =
        XiaomiScaleS400Protocol.normalizeBindkey(authKey) != null

    override fun getSupportedDeviceSpecificAuthenticationSettings(): IntArray =
        intArrayOf(R.xml.devicesettings_xiaomi_scale_s400_authkey)

    override fun getWeightSampleProvider(
        device: GBDevice,
        session: DaoSession,
    ): TimeSampleProvider<out WeightSample> = GenericWeightSampleProvider(device, session)

    override fun supportsWeightMeasurement(device: GBDevice): Boolean = true

    override fun supportsStandardImpedanceCalibration(device: GBDevice): Boolean = true

    override fun supportsCharts(device: GBDevice): Boolean = true

    override fun createDeviceSupport(device: GBDevice): DeviceSupport = XiaomiScaleS400Support()

    override fun getDeviceNameResource(): Int = R.string.devicetype_xiaomi_scale_s400

    override fun getDefaultIconResource(): Int = R.drawable.ic_device_miscale

    override fun getDeviceKind(device: GBDevice): DeviceCoordinator.DeviceKind =
        DeviceCoordinator.DeviceKind.SCALE

    companion object {
        private val NAME_PATTERN: Pattern = Pattern.compile(
            "(?:Xiaomi.*S400|MJTZC0[13]YM|yunmai\\.scales\\.ms10[347]|xiaomi\\.scales\\.ms110)",
            Pattern.CASE_INSENSITIVE,
        )
    }
}
