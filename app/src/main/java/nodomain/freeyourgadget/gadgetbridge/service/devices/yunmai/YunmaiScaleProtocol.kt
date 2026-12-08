/*  Copyright (C) 2026 VitaBridge contributors
    Ported from openScale YunmaiHandler (GPL-3.0-or-later, Copyright (C) 2025 olie.xdev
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
package nodomain.freeyourgadget.gadgetbridge.service.devices.yunmai

import java.util.UUID

/**
 * BLE GATT protocol codec for Yunmai SE / Mini / Color / Scale-3 smart body composition scales.
 *
 * Ported from openScale GPLv3 `YunmaiHandler`:
 * - Measurement service `0xFFE0` / notify characteristic `0xFFE4`
 * - Command service `0xFFE5` / write characteristic `0xFFE9`
 * - Write frame: `0D [size] [cmd] ... [xor(bytes[1..last-1])]`
 * - Final measurement notification: `data[3] == 0x02`, length >= 18:
 *   `0D [ver] [len] 02 00 [ts_u32_be] [uid_u32_be] [weight_u16_be/100] [resistance_u16_be] [fat_u16_be/100 if ver>=0x1E] [xor]`
 */
object YunmaiScaleProtocol {

    val UUID_SERVICE_MEAS: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    val UUID_CHAR_MEAS: UUID = UUID.fromString("0000ffe4-0000-1000-8000-00805f9b34fb")
    val UUID_SERVICE_CMD: UUID = UUID.fromString("0000ffe5-0000-1000-8000-00805f9b34fb")
    val UUID_CHAR_CMD: UUID = UUID.fromString("0000ffe9-0000-1000-8000-00805f9b34fb")

    const val DEFAULT_UID16: Int = 1
    private const val CMD_SET_USER: Byte = 0x10
    private const val CMD_SET_TIME: Byte = 0x11
    private const val CMD_GET_PROTOCOL_VERSION: Byte = 0x13
    private const val RESPONSE_MEASURED: Byte = 0x02
    private const val EARLIEST_PLAUSIBLE_TS_MS = 315_532_800_000L // 1980-01-01T00:00:00Z
    private const val WEIGHT_MIN_KG = 2.0f
    private const val WEIGHT_MAX_KG = 300.0f

    val MAGIC_START: ByteArray = byteArrayOf(0x0D, 0x05, CMD_GET_PROTOCOL_VERSION, 0x00, 0x16)

    data class ParsedMeasurement(
        val timestampMillis: Long,
        val userId: Long,
        val weightKg: Float,
        val resistanceOhm: Int?,
        val protocolVersion: Int,
        val inlineBodyFatPct: Float?,
    )

    fun buildUserPacket(
        heightCm: Int,
        ageYears: Int,
        isMale: Boolean,
        useKg: Boolean = true,
        uid16: Int = DEFAULT_UID16,
        isAthletic: Boolean = false,
    ): ByteArray {
        val clampedUid = uid16 and 0xFFFF
        val sex: Byte = if (isMale) 0x01 else 0x02
        val unit: Byte = if (useKg) 0x01 else 0x02
        val activity: Byte = if (isAthletic) 0x01 else 0x00
        val payload = byteArrayOf(
            0x0D, 0x12, CMD_SET_USER, 0x01, 0x00, 0x00,
            ((clampedUid ushr 8) and 0xFF).toByte(),
            (clampedUid and 0xFF).toByte(),
            heightCm.coerceIn(50, 250).toByte(),
            sex,
            ageYears.coerceIn(5, 120).toByte(),
            0x55, 0x5A, 0x00, 0x00,
            unit, activity,
            0x00,
        )
        payload[payload.lastIndex] = xorChecksum(payload, 1, payload.lastIndex)
        return payload
    }

    fun buildSetTimePacket(epochSeconds: Long): ByteArray {
        val ts = epochSeconds.coerceAtLeast(0L)
        val payload = byteArrayOf(
            0x0D, 0x0D, CMD_SET_TIME,
            ((ts ushr 24) and 0xFF).toByte(),
            ((ts ushr 16) and 0xFF).toByte(),
            ((ts ushr 8) and 0xFF).toByte(),
            (ts and 0xFF).toByte(),
            0x00, 0x00, 0x00, 0x00, 0x00,
            0x00,
        )
        payload[payload.lastIndex] = xorChecksum(payload, 1, payload.lastIndex)
        return payload
    }

    fun parseFinalFrame(
        frame: ByteArray,
        expectedUid: Long? = DEFAULT_UID16.toLong(),
        nowMillis: Long = System.currentTimeMillis(),
    ): ParsedMeasurement? {
        if (frame.size < 18) return null
        if (frame[3] != RESPONSE_MEASURED) return null

        val uid = u32be(frame, 9)
        if (expectedUid != null && uid != expectedUid) return null

        val weightKg = u16be(frame, 13) / 100.0f
        if (weightKg !in WEIGHT_MIN_KG..WEIGHT_MAX_KG) return null

        val rawTsMs = u32be(frame, 5) * 1000L
        val timestampMillis = if (rawTsMs >= EARLIEST_PLAUSIBLE_TS_MS) rawTsMs else nowMillis
        val resistance = u16be(frame, 15).takeIf { it > 0 }
        val protocolVer = frame[1].toInt() and 0xFF
        val inlineFat = if (protocolVer >= 0x1E && frame.size >= 20) {
            (u16be(frame, 17) / 100.0f).takeIf { it in 3.0f..75.0f }
        } else {
            null
        }
        return ParsedMeasurement(
            timestampMillis = timestampMillis,
            userId = uid,
            weightKg = weightKg,
            resistanceOhm = resistance,
            protocolVersion = protocolVer,
            inlineBodyFatPct = inlineFat,
        )
    }

    internal fun xorChecksum(bytes: ByteArray, start: Int, endExclusive: Int): Byte {
        var acc = 0
        for (i in start until endExclusive) {
            acc = acc xor (bytes[i].toInt() and 0xFF)
        }
        return acc.toByte()
    }

    private fun u16be(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    private fun u32be(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xFFL) shl 24) or
            ((data[offset + 1].toLong() and 0xFFL) shl 16) or
            ((data[offset + 2].toLong() and 0xFFL) shl 8) or
            (data[offset + 3].toLong() and 0xFFL)
}
