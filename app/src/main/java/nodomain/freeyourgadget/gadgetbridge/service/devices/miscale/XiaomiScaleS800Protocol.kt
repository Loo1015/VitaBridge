/*  Copyright (C) 2026 VitaBridge contributors
    Ported from openScale XiaomiS800Lib (GPL-3.0-or-later, Copyright (C) 2026 openScale contributors)
    and ble-scale-sync (GPL-3.0, Copyright (C) Kristián Partl), combined with AGPL-3.0 per Section 13.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.miscale

import org.bouncycastle.shaded.crypto.engines.AESEngine
import org.bouncycastle.shaded.crypto.modes.CCMBlockCipher
import org.bouncycastle.shaded.crypto.params.AEADParameters
import org.bouncycastle.shaded.crypto.params.KeyParameter

/**
 * MiBeacon v5 encrypted broadcast parser for the Xiaomi Body Composition Scale S800
 * (`xiaomi.scales.ms116`, PID `0x51E2`) and Xiaomi Smart Scale S200 (`MJTZC02YM`,
 * PIDs `0x45C9`, `0x4C04`, `0x4DCB`).
 *
 * Ported from openScale GPLv3 `XiaomiS800Lib` / ble-scale-sync (GPL-3.0).
 * Both models broadcast object `0x4E16` carrying weight over passive `0xFE95` BLE
 * advertisements encrypted with AES-128-CCM (AAD `0x11`, 4-byte MIC) using the device's
 * 32-hex Mi Home bindkey. S200 measurement frames omit the MAC field, so the nonce is
 * constructed from the Bluetooth address (in reversed frame byte order) or a cached frame MAC.
 */
object XiaomiScaleS800Protocol {

    const val S800_PID: Int = 0x51E2
    val S200_PIDS: Set<Int> = setOf(0x45C9, 0x4C04, 0x4DCB)
    val ALL_PRODUCT_IDS: Set<Int> = S200_PIDS + S800_PID

    private const val FC_ENCRYPTED = 0x08
    private const val FC_MAC_INCLUDED = 0x10
    private const val FC_CAPABILITY_INCLUDED = 0x20
    private const val CAPABILITY_IO = 0x20
    private const val OBJ_MEASUREMENT = 0x4E16
    private const val WEIGHT_MIN_KG = 10f
    private const val WEIGHT_MAX_KG = 250f
    private const val MAC_TAG_BITS = 32
    private val MIBEACON_AAD = byteArrayOf(0x11)

    data class ParsedReading(
        val productId: Int,
        val weightKg: Float,
        val deviceTimestampSeconds: Long?,
        val frameCounter: Int,
    )

    sealed class ParseResult {
        data class Parsed(val reading: ParsedReading) : ParseResult()
        data object MissingBindkey : ParseResult()
        data object InvalidBindkey : ParseResult()
        data object Ignored : ParseResult()
    }

    fun isS800OrS200ScanRecord(rawScanRecord: ByteArray?): Boolean {
        val serviceData = XiaomiScaleS400Protocol.extractMiBeaconServiceData(rawScanRecord) ?: return false
        val pid = XiaomiScaleS400Protocol.extractProductId(serviceData) ?: return false
        return pid in ALL_PRODUCT_IDS
    }

    fun macFrameOrderFromFrame(data: ByteArray): ByteArray? {
        if (data.size < 11) return null
        val fc = leU16(data, 0)
        if ((fc and FC_MAC_INCLUDED) == 0) return null
        return data.copyOfRange(5, 11)
    }

    fun macFrameOrderFromAddress(address: String?): ByteArray? {
        if (address.isNullOrBlank()) return null
        val parts = address.trim().split(":")
        if (parts.size != 6) return null
        return parts.map { it.toIntOrNull(16)?.toByte() ?: return null }.reversed().toByteArray()
    }

    fun decryptMiBeaconV5(data: ByteArray, bindKey: ByteArray, macFrameOrder: ByteArray): ByteArray? {
        if (data.size < 12 || bindKey.size != 16 || macFrameOrder.size != 6) return null
        val fc = leU16(data, 0)
        if ((fc and FC_ENCRYPTED) == 0) return null
        var cipherStart = if ((fc and FC_MAC_INCLUDED) != 0) 11 else 5
        if ((fc and FC_CAPABILITY_INCLUDED) != 0) {
            if (data.size <= cipherStart) return null
            val capability = data[cipherStart].toInt() and 0xFF
            cipherStart += if ((capability and CAPABILITY_IO) != 0) 2 else 1
        }
        if (data.size < cipherStart + 7) return null

        val cipher = data.copyOfRange(cipherStart, data.size - 7)
        val extCnt = data.copyOfRange(data.size - 7, data.size - 4)
        val mic = data.copyOfRange(data.size - 4, data.size)
        val nonce = macFrameOrder + data.copyOfRange(2, 5) + extCnt
        val cipherText = cipher + mic

        return try {
            val ccm = CCMBlockCipher.newInstance(AESEngine.newInstance())
            val params = AEADParameters(KeyParameter(bindKey), MAC_TAG_BITS, nonce, MIBEACON_AAD)
            ccm.init(false, params)
            val out = ByteArray(ccm.getOutputSize(cipherText.size))
            val n = ccm.processBytes(cipherText, 0, cipherText.size, out, 0)
            ccm.doFinal(out, n)
            out
        } catch (_: Exception) {
            null
        }
    }

    fun parseWeightKg(decrypted: ByteArray, productId: Int = S800_PID): Float? {
        if (decrypted.size < 3) return null
        val type = leU16(decrypted, 0)
        val len = decrypted[2].toInt() and 0xFF
        if (type != OBJ_MEASUREMENT || len < 9 || decrypted.size < 3 + len) return null
        val value = decrypted.copyOfRange(3, 3 + len)
        val weight = if (productId in S200_PIDS) {
            leU32(value, 1) / 100.0f
        } else {
            leU16(value, 7) / 100.0f
        }
        return if (weight in WEIGHT_MIN_KG..WEIGHT_MAX_KG) weight else null
    }

    fun parseS200TimestampSec(decrypted: ByteArray): Long? {
        if (decrypted.size < 12 || leU16(decrypted, 0) != OBJ_MEASUREMENT) return null
        return leU32(decrypted, 3 + 5)
    }

    fun parseAdvertisement(
        serviceData: ByteArray,
        deviceAddress: String,
        bindkeyHex: String?,
        cachedFrameMac: ByteArray? = null,
    ): ParseResult {
        if (serviceData.size < 12) return ParseResult.Ignored
        val productId = XiaomiScaleS400Protocol.extractProductId(serviceData) ?: return ParseResult.Ignored
        if (productId !in ALL_PRODUCT_IDS) return ParseResult.Ignored
        val fc = leU16(serviceData, 0)
        if ((fc and FC_ENCRYPTED) == 0) return ParseResult.Ignored

        val keyBytes = XiaomiScaleS400Protocol.normalizeBindkey(bindkeyHex)
            ?: return ParseResult.MissingBindkey
        val mac = macFrameOrderFromFrame(serviceData)
            ?: cachedFrameMac
            ?: macFrameOrderFromAddress(deviceAddress)
            ?: return ParseResult.Ignored

        val decrypted = decryptMiBeaconV5(serviceData, keyBytes, mac)
            ?: return ParseResult.InvalidBindkey
        val weightKg = parseWeightKg(decrypted, productId)
            ?: return ParseResult.Ignored
        val tsSec = if (productId in S200_PIDS) parseS200TimestampSec(decrypted) else null
        val frameCounter = serviceData[4].toInt() and 0xFF
        return ParseResult.Parsed(
            ParsedReading(
                productId = productId,
                weightKg = weightKg,
                deviceTimestampSeconds = tsSec,
                frameCounter = frameCounter,
            ),
        )
    }

    private fun leU32(d: ByteArray, off: Int): Long =
        leU16(d, off).toLong() or (leU16(d, off + 2).toLong() shl 16)

    private fun leU16(d: ByteArray, off: Int): Int =
        (d[off].toInt() and 0xFF) or ((d[off + 1].toInt() and 0xFF) shl 8)
}
