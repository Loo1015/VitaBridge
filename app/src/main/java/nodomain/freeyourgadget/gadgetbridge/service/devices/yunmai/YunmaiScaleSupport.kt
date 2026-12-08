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
package nodomain.freeyourgadget.gadgetbridge.service.devices.yunmai

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.GenericWeightSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.GenericWeightSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.WeightUnit
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeScaleBanner
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import org.slf4j.LoggerFactory
import java.util.Locale
import kotlin.math.abs

/**
 * BLE GATT support for Yunmai SE / Mini / Color / Scale-3 body composition scales.
 */
class YunmaiScaleSupport : AbstractBTLESingleDeviceSupport(LOG) {

    private var lastSavedWeightKg: Float = -1f
    private var lastSavedTsMs: Long = 0L

    init {
        addSupportedService(YunmaiScaleProtocol.UUID_SERVICE_MEAS)
        addSupportedService(YunmaiScaleProtocol.UUID_SERVICE_CMD)
    }

    override fun useAutoConnect(): Boolean = false

    override fun initializeDevice(builder: TransactionBuilder): TransactionBuilder {
        lastSavedWeightKg = -1f
        lastSavedTsMs = 0L
        builder.setDeviceState(GBDevice.State.INITIALIZING)

        val user = ActivityUser()
        val useKg = GBApplication.getPrefs().weightUnit != WeightUnit.POUND
        val cmdChar = getCharacteristic(YunmaiScaleProtocol.UUID_CHAR_CMD)
        val measChar = getCharacteristic(YunmaiScaleProtocol.UUID_CHAR_MEAS)

        if (cmdChar != null) {
            builder.write(
                cmdChar,
                *YunmaiScaleProtocol.buildUserPacket(
                    heightCm = user.heightCm,
                    ageYears = user.age,
                    isMale = user.gender == ActivityUser.GENDER_MALE,
                    useKg = useKg,
                ),
            )
            builder.write(cmdChar, *YunmaiScaleProtocol.buildSetTimePacket(System.currentTimeMillis() / 1000L))
        }
        if (measChar != null) {
            builder.notify(measChar, true)
        }
        if (cmdChar != null) {
            builder.write(cmdChar, *YunmaiScaleProtocol.MAGIC_START)
        }
        builder.setDeviceState(GBDevice.State.INITIALIZED)
        return builder
    }

    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean {
        if (super.onCharacteristicChanged(gatt, characteristic, value)) {
            return true
        }
        if (characteristic.uuid != YunmaiScaleProtocol.UUID_CHAR_MEAS) {
            return false
        }
        val parsed = YunmaiScaleProtocol.parseFinalFrame(value) ?: return true
        val nowMs = System.currentTimeMillis()
        if (abs(parsed.timestampMillis - lastSavedTsMs) <= 2_000L &&
            abs(parsed.weightKg - lastSavedWeightKg) <= 0.01f
        ) {
            LOG.debug("Skipping duplicate Yunmai measurement: {} kg", parsed.weightKg)
            return true
        }
        lastSavedWeightKg = parsed.weightKg
        lastSavedTsMs = parsed.timestampMillis

        saveMeasurement(parsed.weightKg, parsed.resistanceOhm, parsed.timestampMillis.takeIf { it > 0L } ?: nowMs)
        return true
    }

    private fun saveMeasurement(weightKg: Float, resistanceOhm: Int?, timestampMillis: Long) {
        try {
            GBApplication.acquireDB().use { db ->
                val provider = GenericWeightSampleProvider(gbDevice, db.daoSession)
                val sample = GenericWeightSample().apply {
                    timestamp = timestampMillis
                    this.weightKg = weightKg
                    if (resistanceOhm != null && resistanceOhm > 0) {
                        this.impedanceOhm = resistanceOhm
                    }
                }
                provider.persistSamples(sample, context)
            }
            GB.signalActivityDataFinish(gbDevice)
            LOG.info("Saved Yunmai weigh-in: {} kg, resistance={}", weightKg, resistanceOhm)
            if (VitaBridgeUiMode.isEnabled()) {
                if (resistanceOhm != null && resistanceOhm > 0) {
                    VitaBridgeScaleBanner.showBodyCompositionRecorded(context)
                } else {
                    VitaBridgeScaleBanner.showWeightRecorded(context, weightKg)
                }
                VitaBridgeScalePowerManager.onScaleReadingRecorded(context, gbDevice)
            } else {
                GB.toast(context, String.format(Locale.US, "%.2f kg", weightKg), Toast.LENGTH_SHORT, GB.INFO)
            }
        } catch (ex: Exception) {
            LOG.error("Failed to save Yunmai measurement", ex)
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(YunmaiScaleSupport::class.java)
    }
}
