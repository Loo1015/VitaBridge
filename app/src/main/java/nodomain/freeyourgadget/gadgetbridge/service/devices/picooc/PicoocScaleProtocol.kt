/*  Copyright (C) 2026 VitaBridge contributors
    Ported from openScale PicoocBroadcastHandler (GPL-3.0-or-later, Copyright (C) 2026 openScale
    contributors), combined with AGPL-3.0 per Section 13.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.picooc

/**
 * Passive BLE manufacturer-data parser for the PICOOC Mini Lite (`PICOOC-L`) scale.
 *
 * Ported from openScale GPLv3 `PicoocMiniLiteAdv`:
 * 16-byte manufacturer data (`[0..1]` company ID = first two MAC bytes, `[2..15]` 14-byte payload):
 * - `[0..5]`   device MAC
 * - `[6]`      state (`0x39` = completed measurement)
 * - `[7]`      protocol byte
 * - `[8..9]`   weight, unsigned BE in 0.05 kg units
 * - `[10..11]` impedance, unsigned BE in 0.1 ohm units (`0xFFFF` = unavailable)
 * - `[12..13]` secondary lb weight
 * - `[14]`     display unit
 * - `[15]`     one's-complement checksum (`sum(bytes[0..15]) & 0xFF == 0xFF`)
 */
object PicoocScaleProtocol {

    const val COMPLETE_STATE: Int = 0x39
    private const val PAYLOAD_SIZE = 14
    private const val MFR_SIZE = 16
    private const val WEIGHT_MIN_KG = 2.0f
    private const val WEIGHT_MAX_KG = 300.0f

    data class Frame(
        val state: Int,
        val protocol: Int,
        val weightKg: Float,
        val impedanceOhm: Float?,
        val displayUnit: Int,
    ) {
        val complete: Boolean get() = state == COMPLETE_STATE
    }

    fun parse(manufacturerId: Int, payload: ByteArray?): Frame? {
        if (payload == null || payload.size != PAYLOAD_SIZE) return null
        val mfr = ByteArray(MFR_SIZE)
        mfr[0] = (manufacturerId and 0xFF).toByte()
        mfr[1] = ((manufacturerId ushr 8) and 0xFF).toByte()
        payload.copyInto(mfr, destinationOffset = 2)

        var sum = 0
        for (b in mfr) {
            sum = (sum + (b.toInt() and 0xFF)) and 0xFF
        }
        if (sum != 0xFF) return null

        val state = mfr[6].toInt() and 0xFF
        val protocol = mfr[7].toInt() and 0xFF
        val weightKg = u16be(mfr, 8) / 20.0f
        if (weightKg !in WEIGHT_MIN_KG..WEIGHT_MAX_KG) return null
        val impedanceRaw = u16be(mfr, 10)
        val impedanceOhm = if (impedanceRaw == 0xFFFF || impedanceRaw == 0) {
            null
        } else {
            impedanceRaw / 10.0f
        }
        return Frame(
            state = state,
            protocol = protocol,
            weightKg = weightKg,
            impedanceOhm = impedanceOhm,
            displayUnit = mfr[14].toInt() and 0xFF,
        )
    }

    private fun u16be(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
}
