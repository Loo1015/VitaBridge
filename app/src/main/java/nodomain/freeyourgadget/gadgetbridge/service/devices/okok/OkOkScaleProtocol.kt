/*  Copyright (C) 2026 VitaBridge contributors
    Ported from openScale OkOkHandler (GPL-3.0-or-later, Copyright (C) 2025 olie.xdev
    <olie.xdeveloper@googlemail.com> and openScale contributors), combined with AGPL-3.0 per Section 13.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.okok

/**
 * Passive BLE manufacturer-data parser for OKOK / Chipsea broadcast smart scales.
 *
 * Ported from openScale GPLv3 `OkOkHandler`:
 * - V20 (`0x20CA`): 19-byte payload, stable flag, XOR checksum (`0x20 ^ bytes[0..11]`), weight + impedance
 * - V11 (`0x11CA`): 23-byte payload, XOR checksum (`0xCA ^ 0x11 ^ bytes[0..15]`), weight + unit/resolution
 * - VF0 (`0xF0FF`): 4+ byte payload, weight
 * - C0 (`0x??C0` low byte `0xC0`): 13+ byte payload, MAC-embedded, stable flag, unit/resolution, weight + impedance
 */
object OkOkScaleProtocol {

    const val MANUF_V20: Int = 0x20CA
    const val MANUF_V11: Int = 0x11CA
    const val MANUF_VF0: Int = 0xF0FF

    private const val AD_TYPE_MANUFACTURER_DATA = 0xFF
    private const val IDX_V20_FINAL = 6
    private const val IDX_V20_WEIGHT_MSB = 8
    private const val IDX_V20_WEIGHT_LSB = 9
    private const val IDX_V20_IMPEDANCE_MSB = 10
    private const val IDX_V20_IMPEDANCE_LSB = 11
    private const val IDX_V20_CHECKSUM = 12

    private const val IDX_V11_WEIGHT_MSB = 3
    private const val IDX_V11_WEIGHT_LSB = 4
    private const val IDX_V11_BODY_PROPERTIES = 9
    private const val IDX_V11_CHECKSUM = 16

    private const val IDX_VF0_WEIGHT_LSB = 2
    private const val IDX_VF0_WEIGHT_MSB = 3

    private const val IDX_C0_WEIGHT_MSB = 0
    private const val IDX_C0_WEIGHT_LSB = 1
    private const val IDX_C0_IMPEDANCE_MSB = 2
    private const val IDX_C0_IMPEDANCE_LSB = 3
    private const val IDX_C0_ATTRIB = 6
    private const val IDX_C0_MAC = 7
    private const val C0_FRAME_SIZE = 13

    private const val UNIT_KG = 0
    private const val UNIT_JIN = 1
    private const val UNIT_LB = 2
    private const val UNIT_STLB = 3

    private const val LB_PER_KG = 2.204623f
    private const val KG_PER_STONE = 6.350293f
    private const val KG_PER_LB = 0.453592f

    private const val WEIGHT_MIN_KG = 2.0f
    private const val WEIGHT_MAX_KG = 300.0f

    enum class Variant { V20, V11, VF0, C0 }

    data class ParsedReading(
        val variant: Variant,
        val weightKg: Float,
        val impedanceOhm: Float?,
    )

    /**
     * Extracts all Manufacturer Specific Data (`AD type 0xFF`) entries as `(companyId, payload)`
     * from a raw BLE scan record.
     */
    fun extractManufacturerData(rawScanRecord: ByteArray?): Map<Int, ByteArray> {
        if (rawScanRecord == null || rawScanRecord.size < 4) return emptyMap()
        val out = LinkedHashMap<Int, ByteArray>()
        var pos = 0
        while (pos < rawScanRecord.size) {
            val length = rawScanRecord[pos].toInt() and 0xFF
            if (length == 0) break
            val nextPos = pos + 1 + length
            if (nextPos > rawScanRecord.size) break
            val adType = rawScanRecord[pos + 1].toInt() and 0xFF
            if (adType == AD_TYPE_MANUFACTURER_DATA && length >= 3) {
                val companyId = (rawScanRecord[pos + 2].toInt() and 0xFF) or
                    ((rawScanRecord[pos + 3].toInt() and 0xFF) shl 8)
                out[companyId] = rawScanRecord.copyOfRange(pos + 4, nextPos)
            }
            pos = nextPos
        }
        return out
    }

    fun isSupportedCandidate(name: String?, address: String?, rawScanRecord: ByteArray?): Boolean {
        val m = extractManufacturerData(rawScanRecord)
        if (m.isEmpty()) return false
        val cleanName = name?.trim().orEmpty()
        val hasC0 = m.keys.any { (it and 0xFF) == 0xC0 }
        val knownName = cleanName.equals("ADV", ignoreCase = false) ||
            cleanName.equals("Chipsea-BLE", ignoreCase = false) ||
            cleanName.startsWith("Yoda0", ignoreCase = true) ||
            cleanName.startsWith("Yoda1", ignoreCase = true) ||
            (cleanName.isEmpty() && hasC0) ||
            embedsOwnMac(m, address)
        if (!knownName) return false
        return m.containsKey(MANUF_V20) ||
            m.containsKey(MANUF_V11) ||
            m.containsKey(MANUF_VF0) ||
            hasC0
    }

    fun parseManufacturerData(m: Map<Int, ByteArray>): ParsedReading? {
        parseV20(m)?.let { return it }
        parseV11(m)?.let { return it }
        parseVF0(m)?.let { return it }
        parseC0(m)?.let { return it }
        return null
    }

    fun parseV20(m: Map<Int, ByteArray>): ParsedReading? {
        val data = m[MANUF_V20] ?: return null
        if (data.size != 19) return null
        val finalFlag = (data[IDX_V20_FINAL].toInt() and 0x01) != 0
        if (!finalFlag) return null

        var checksum = 0x20
        for (i in 0 until IDX_V20_CHECKSUM) {
            checksum = checksum xor (data[i].toInt() and 0xFF)
        }
        if ((data[IDX_V20_CHECKSUM].toInt() and 0xFF) != (checksum and 0xFF)) return null

        val divider = if ((data[IDX_V20_FINAL].toInt() and 0x04) != 0) 100.0f else 10.0f
        val weightKg = u16be(data[IDX_V20_WEIGHT_MSB], data[IDX_V20_WEIGHT_LSB]) / divider
        if (weightKg !in WEIGHT_MIN_KG..WEIGHT_MAX_KG) return null
        val imp = u16be(data[IDX_V20_IMPEDANCE_MSB], data[IDX_V20_IMPEDANCE_LSB]) / 10.0f
        return ParsedReading(Variant.V20, weightKg, imp.takeIf { it > 0f })
    }

    fun parseV11(m: Map<Int, ByteArray>): ParsedReading? {
        val data = m[MANUF_V11] ?: return null
        if (data.size != IDX_V11_CHECKSUM + 7) return null

        var checksum = 0xCA xor 0x11
        for (i in 0 until IDX_V11_CHECKSUM) {
            checksum = checksum xor (data[i].toInt() and 0xFF)
        }
        if ((data[IDX_V11_CHECKSUM].toInt() and 0xFF) != (checksum and 0xFF)) return null

        val props = data[IDX_V11_BODY_PROPERTIES].toInt() and 0xFF
        val divider = resolutionDivider((props ushr 1) and 0x03)
        val raw = u16be(data[IDX_V11_WEIGHT_MSB], data[IDX_V11_WEIGHT_LSB])
        val weightKg = convertUnit((props ushr 3) and 0x03, raw, divider, data[IDX_V11_WEIGHT_MSB], data[IDX_V11_WEIGHT_LSB])
            ?: return null
        if (weightKg !in WEIGHT_MIN_KG..WEIGHT_MAX_KG) return null
        return ParsedReading(Variant.V11, weightKg, null)
    }

    fun parseVF0(m: Map<Int, ByteArray>): ParsedReading? {
        val data = m[MANUF_VF0] ?: return null
        if (data.size < 4) return null
        val weightKg = u16be(data[IDX_VF0_WEIGHT_MSB], data[IDX_VF0_WEIGHT_LSB]) / 10.0f
        if (weightKg !in WEIGHT_MIN_KG..WEIGHT_MAX_KG) return null
        return ParsedReading(Variant.VF0, weightKg, null)
    }

    fun parseC0(m: Map<Int, ByteArray>): ParsedReading? {
        val entry = m.entries.firstOrNull { (it.key and 0xFF) == 0xC0 } ?: return null
        val data = entry.value
        if (data.size < C0_FRAME_SIZE) return null

        val attrib = data[IDX_C0_ATTRIB].toInt() and 0xFF
        if ((attrib and 0x01) == 0) return null

        val divider = resolutionDivider((attrib ushr 1) and 0x03)
        val raw = u16be(data[IDX_C0_WEIGHT_MSB], data[IDX_C0_WEIGHT_LSB])
        val weightKg = convertUnit((attrib ushr 3) and 0x03, raw, divider, data[IDX_C0_WEIGHT_MSB], data[IDX_C0_WEIGHT_LSB])
            ?: return null
        if (weightKg !in WEIGHT_MIN_KG..WEIGHT_MAX_KG) return null
        val imp = u16be(data[IDX_C0_IMPEDANCE_MSB], data[IDX_C0_IMPEDANCE_LSB]) / 10.0f
        return ParsedReading(Variant.C0, weightKg, imp.takeIf { it > 0f })
    }

    private fun embedsOwnMac(m: Map<Int, ByteArray>, address: String?): Boolean {
        if (address.isNullOrBlank()) return false
        val data = m.entries.firstOrNull { (it.key and 0xFF) == 0xC0 }?.value ?: return false
        if (data.size < C0_FRAME_SIZE) return false
        val parts = address.trim().split(":")
        if (parts.size != 6) return false
        return parts.indices.all { i ->
            parts[i].toIntOrNull(16) == (data[IDX_C0_MAC + i].toInt() and 0xFF)
        }
    }

    private fun resolutionDivider(code: Int): Float = when (code) {
        0 -> 10.0f
        1 -> 1.0f
        2 -> 100.0f
        else -> 10.0f
    }

    private fun convertUnit(unitCode: Int, raw: Int, divider: Float, msb: Byte, lsb: Byte): Float? = when (unitCode) {
        UNIT_KG -> raw / divider
        UNIT_JIN -> raw / (divider * 2.0f)
        UNIT_LB -> (raw / divider) / LB_PER_KG
        UNIT_STLB -> {
            val stones = msb.toInt() and 0xFF
            val pounds = (lsb.toInt() and 0xFF) / divider
            stones * KG_PER_STONE + pounds * KG_PER_LB
        }
        else -> null
    }

    private fun u16be(msb: Byte, lsb: Byte): Int =
        ((msb.toInt() and 0xFF) shl 8) or (lsb.toInt() and 0xFF)
}
