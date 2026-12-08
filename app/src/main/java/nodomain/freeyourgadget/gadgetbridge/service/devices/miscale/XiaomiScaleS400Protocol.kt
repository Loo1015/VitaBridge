/*  Copyright (C) 2026 VitaBridge contributors
    Protocol specification and test vectors referenced from Bluetooth-Devices/xiaomi-ble
    (Apache-2.0, Copyright (C) Bluetooth-Devices contributors).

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.miscale

import org.bouncycastle.shaded.crypto.engines.AESEngine
import org.bouncycastle.shaded.crypto.modes.CCMBlockCipher
import org.bouncycastle.shaded.crypto.params.AEADParameters
import org.bouncycastle.shaded.crypto.params.KeyParameter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * MiBeacon v5 encrypted broadcast parser and dual-frequency measurement aggregator for the
 * Xiaomi Body Composition Scale S400 (`MJTZC01YM`) and S400 Pro (`MJTZC03YM`).
 *
 * Protocol specification cross-verified against Bluetooth-Devices/xiaomi-ble (Apache-2.0):
 * - Service Data UUID `0xFE95` (MiBeacon v4/v5)
 * - AES-128-CCM (4-byte MIC, AAD `0x11`, 12-byte nonce = `mac_reversed + data[2..4] + data[-7..-5]`)
 * - Object `0x6E16` (9 bytes `<BII`: `profile_id`, packed `mass|heart_rate|impedance`, `timestamp`)
 * - Barefoot weigh-in emits Packet 1 (weight + optional HR + 50 kHz low-freq impedance) followed by
 *   Packet 2 (250 kHz high-freq impedance); socks-on weigh-in emits Packet 1 with `impedance == 0`.
 */
object XiaomiScaleS400Protocol {

    val SERVICE_UUID_MIBEACON: UUID = UUID.fromString("0000fe95-0000-1000-8000-00805f9b34fb")
    const val SERVICE_UUID_16_MIBEACON: Int = 0xFE95
    const val OBJECT_ID_S400_MEASUREMENT: Int = 0x6E16

    /** Known MiBeacon product IDs for Xiaomi Body Composition Scale S400 (MJTZC01YM). */
    val S400_PRODUCT_IDS: Set<Int> = setOf(0x30D9, 0x3BD5, 0x48CF, 0x4FC2)

    /** Known MiBeacon product IDs for Xiaomi Body Composition Scale S400 Pro (MJTZC03YM). */
    val S400_PRO_PRODUCT_IDS: Set<Int> = setOf(0x4B05, 0x78BD)

    val ALL_S400_PRODUCT_IDS: Set<Int> = S400_PRODUCT_IDS + S400_PRO_PRODUCT_IDS

    private const val AD_TYPE_SERVICE_DATA_16BIT = 0x16
    private const val S400_PRO_NO_WEIGHT_MARKER = 0x7FF
    private val MIBEACON_AAD = byteArrayOf(0x11)

    sealed class MeasurementPacket {
        abstract val productId: Int
        abstract val frameCounter: Int
        abstract val profileId: Int
        abstract val deviceTimestampSeconds: Long

        data class WeightWithLowImpedance(
            override val productId: Int,
            override val frameCounter: Int,
            override val profileId: Int,
            override val deviceTimestampSeconds: Long,
            val weightKg: Float,
            val heartRateBpm: Int?,
            val impedanceLowOhm: Float,
        ) : MeasurementPacket()

        data class HighFrequencyImpedance(
            override val productId: Int,
            override val frameCounter: Int,
            override val profileId: Int,
            override val deviceTimestampSeconds: Long,
            val impedanceHighOhm: Float,
        ) : MeasurementPacket()

        data class WeightOnly(
            override val productId: Int,
            override val frameCounter: Int,
            override val profileId: Int,
            override val deviceTimestampSeconds: Long,
            val weightKg: Float,
            val heartRateBpm: Int?,
        ) : MeasurementPacket()

        data class Reset(
            override val productId: Int,
            override val frameCounter: Int,
            override val profileId: Int,
            override val deviceTimestampSeconds: Long,
        ) : MeasurementPacket()
    }

    sealed class ParseResult {
        data class Parsed(val packet: MeasurementPacket) : ParseResult()
        data object MissingBindkey : ParseResult()
        data object InvalidBindkey : ParseResult()
        data object Ignored : ParseResult()
    }

    data class CompletedWeighIn(
        val weightKg: Float,
        val heartRateBpm: Int?,
        val impedanceLowOhm: Float?,
        val impedanceHighOhm: Float?,
        val profileId: Int,
        val timestampMillis: Long,
    ) {
        /**
         * Primary ohm impedance persisted to the sample table:
         * prefers the 250 kHz high-frequency impedance (used by S400 dual-frequency TBW/FFM
         * equations) and falls back to the 50 kHz low-frequency impedance when Packet 2 was missed.
         */
        val effectiveImpedanceOhm: Int?
            get() {
                val chosen = impedanceHighOhm ?: impedanceLowOhm ?: return null
                return Math.round(chosen).takeIf { it > 0 }
            }
    }

    /**
     * Extracts the 16-bit Service Data payload for UUID `0xFE95` from raw BLE advertisement bytes.
     */
    fun extractMiBeaconServiceData(rawScanRecord: ByteArray?): ByteArray? {
        if (rawScanRecord == null || rawScanRecord.size < 4) return null
        var pos = 0
        while (pos < rawScanRecord.size) {
            val length = rawScanRecord[pos].toInt() and 0xFF
            if (length == 0) break
            val nextPos = pos + 1 + length
            if (nextPos > rawScanRecord.size) break
            val adType = rawScanRecord[pos + 1].toInt() and 0xFF
            if (adType == AD_TYPE_SERVICE_DATA_16BIT && length >= 3) {
                val uuid16 = (rawScanRecord[pos + 2].toInt() and 0xFF) or
                    ((rawScanRecord[pos + 3].toInt() and 0xFF) shl 8)
                if (uuid16 == SERVICE_UUID_16_MIBEACON) {
                    return rawScanRecord.copyOfRange(pos + 4, nextPos)
                }
            }
            pos = nextPos
        }
        return null
    }

    /**
     * Reads the MiBeacon product ID (`uint16` LE at bytes `[2..3]`) if the payload is a valid
     * non-mesh MiBeacon v2+ header.
     */
    fun extractProductId(serviceData: ByteArray?): Int? {
        if (serviceData == null || serviceData.size < 5) return null
        val frctrl = (serviceData[0].toInt() and 0xFF) or ((serviceData[1].toInt() and 0xFF) shl 8)
        val isMesh = ((frctrl ushr 7) and 1) != 0
        val version = frctrl ushr 12
        if (isMesh || version < 2) return null
        return (serviceData[2].toInt() and 0xFF) or ((serviceData[3].toInt() and 0xFF) shl 8)
    }

    fun isS400ProductId(productId: Int?): Boolean = productId != null && productId in ALL_S400_PRODUCT_IDS

    fun isS400ScanRecord(rawScanRecord: ByteArray?): Boolean =
        isS400ProductId(extractProductId(extractMiBeaconServiceData(rawScanRecord)))

    /**
     * Validates and decodes a 32-character hexadecimal Mi Home bindkey (16 bytes).
     * Accepts optional `0x` prefix and ignores whitespace, colons, and hyphens.
     */
    fun normalizeBindkey(raw: String?): ByteArray? {
        if (raw.isNullOrBlank()) return null
        var cleaned = raw.trim()
        if (cleaned.startsWith("0x", ignoreCase = true)) {
            cleaned = cleaned.substring(2)
        }
        cleaned = cleaned.replace(Regex("""[\s:-]"""), "")
        if (cleaned.length != 32 || !cleaned.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return null
        }
        return ByteArray(16) { idx ->
            cleaned.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }

    fun parseMacBytes(macAddress: String?): ByteArray? {
        if (macAddress.isNullOrBlank()) return null
        val hex = macAddress.trim().replace(":", "").replace("-", "")
        if (hex.length != 12 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return null
        }
        return ByteArray(6) { idx ->
            hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }

    fun parseAdvertisement(
        serviceData: ByteArray,
        macAddress: String,
        bindkeyHex: String?,
    ): ParseResult {
        if (serviceData.size < 5) return ParseResult.Ignored

        val sourceMac = parseMacBytes(macAddress) ?: return ParseResult.Ignored
        val frctrl = (serviceData[0].toInt() and 0xFF) or ((serviceData[1].toInt() and 0xFF) shl 8)
        val isMesh = ((frctrl ushr 7) and 1) != 0
        val version = frctrl ushr 12
        val hasObject = ((frctrl ushr 6) and 1) != 0
        val hasCapability = ((frctrl ushr 5) and 1) != 0
        val hasMac = ((frctrl ushr 4) and 1) != 0
        val isEncrypted = ((frctrl ushr 3) and 1) != 0

        if (isMesh || version < 2) return ParseResult.Ignored

        val productId = (serviceData[2].toInt() and 0xFF) or ((serviceData[3].toInt() and 0xFF) shl 8)
        if (!isS400ProductId(productId)) return ParseResult.Ignored
        val frameCounter = serviceData[4].toInt() and 0xFF

        var offset = 5
        val effectiveMac: ByteArray = if (hasMac) {
            if (serviceData.size < offset + 6) return ParseResult.Ignored
            val embeddedMac = ByteArray(6) { idx -> serviceData[offset + 5 - idx] }
            offset += 6
            if (!embeddedMac.contentEquals(sourceMac)) return ParseResult.Ignored
            embeddedMac
        } else {
            sourceMac
        }

        if (hasCapability) {
            if (serviceData.size < offset + 1) return ParseResult.Ignored
            val cap = serviceData[offset].toInt() and 0xFF
            offset += 1
            if ((cap and 0x20) != 0) {
                if (serviceData.size < offset + 1) return ParseResult.Ignored
                offset += 1
            }
        }

        if (!hasObject) return ParseResult.Ignored

        val objectBytes: ByteArray = if (isEncrypted) {
            if (version < 4) return ParseResult.Ignored
            val key = normalizeBindkey(bindkeyHex) ?: return ParseResult.MissingBindkey
            decryptMiBeaconV4V5(serviceData, offset, effectiveMac, key) ?: return ParseResult.InvalidBindkey
        } else {
            if (offset >= serviceData.size) return ParseResult.Ignored
            serviceData.copyOfRange(offset, serviceData.size)
        }

        return parseObjects(objectBytes, productId, frameCounter)
    }

    internal fun decryptMiBeaconV4V5(
        data: ByteArray,
        payloadOffset: Int,
        macBytes: ByteArray,
        bindkey: ByteArray,
    ): ByteArray? {
        if (bindkey.size != 16 || macBytes.size != 6) return null
        // Minimum encrypted tail: at least 2 bytes payload + 3 bytes ext counter + 4 bytes MIC
        if (data.size < payloadOffset + 9) return null

        val nonce = ByteArray(12)
        for (k in 0 until 6) {
            nonce[k] = macBytes[5 - k]
        }
        nonce[6] = data[2]
        nonce[7] = data[3]
        nonce[8] = data[4]
        nonce[9] = data[data.size - 7]
        nonce[10] = data[data.size - 6]
        nonce[11] = data[data.size - 5]

        val ciphertextLen = data.size - 7 - payloadOffset
        val input = ByteArray(ciphertextLen + 4)
        System.arraycopy(data, payloadOffset, input, 0, ciphertextLen)
        System.arraycopy(data, data.size - 4, input, ciphertextLen, 4)

        return try {
            val engine = AESEngine.newInstance()
            val cipher = CCMBlockCipher.newInstance(engine)
            cipher.init(false, AEADParameters(KeyParameter(bindkey), 32, nonce, MIBEACON_AAD))
            val out = ByteArray(cipher.getOutputSize(input.size))
            val len = cipher.processBytes(input, 0, input.size, out, 0)
            val finalLen = cipher.doFinal(out, len)
            out.copyOf(len + finalLen)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseObjects(
        payload: ByteArray,
        productId: Int,
        frameCounter: Int,
    ): ParseResult {
        var pos = 0
        while (pos + 3 <= payload.size) {
            val objId = (payload[pos].toInt() and 0xFF) or ((payload[pos + 1].toInt() and 0xFF) shl 8)
            val objLen = payload[pos + 2].toInt() and 0xFF
            val valueStart = pos + 3
            val valueEnd = valueStart + objLen
            if (valueEnd > payload.size) break
            if (objId == OBJECT_ID_S400_MEASUREMENT && objLen == 9) {
                val packet = parseObject6E16(payload, valueStart, productId, frameCounter)
                return ParseResult.Parsed(packet)
            }
            pos = valueEnd
        }
        return ParseResult.Ignored
    }

    private fun parseObject6E16(
        payload: ByteArray,
        offset: Int,
        productId: Int,
        frameCounter: Int,
    ): MeasurementPacket {
        val profileId = payload[offset].toInt() and 0xFF
        val packed = readUint32LE(payload, offset + 1)
        val timestampSec = readUint32LE(payload, offset + 5)

        var rawMass = (packed and 0x7FFL).toInt()
        val rawHr = ((packed ushr 11) and 0x7FL).toInt()
        val rawImpedance = (packed ushr 18).toInt()

        if (rawMass == S400_PRO_NO_WEIGHT_MARKER) {
            rawMass = 0
        }

        if (rawMass == 0 && rawHr == 0 && rawImpedance == 0) {
            return MeasurementPacket.Reset(productId, frameCounter, profileId, timestampSec)
        }

        val heartRate = if (rawHr in 1..126) rawHr + 50 else null
        if (rawMass == 0 && rawHr == 0 && rawImpedance > 0) {
            return MeasurementPacket.HighFrequencyImpedance(
                productId = productId,
                frameCounter = frameCounter,
                profileId = profileId,
                deviceTimestampSeconds = timestampSec,
                impedanceHighOhm = rawImpedance / 10.0f,
            )
        }

        val weightKg = rawMass / 10.0f
        if (rawImpedance > 0) {
            return MeasurementPacket.WeightWithLowImpedance(
                productId = productId,
                frameCounter = frameCounter,
                profileId = profileId,
                deviceTimestampSeconds = timestampSec,
                weightKg = weightKg,
                heartRateBpm = heartRate,
                impedanceLowOhm = rawImpedance / 10.0f,
            )
        }

        return MeasurementPacket.WeightOnly(
            productId = productId,
            frameCounter = frameCounter,
            profileId = profileId,
            deviceTimestampSeconds = timestampSec,
            weightKg = weightKg,
            heartRateBpm = heartRate,
        )
    }

    private fun readUint32LE(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
}

/**
 * Stateful session aggregator that pairs S400 Packet 1 (weight + 50 kHz low-frequency impedance)
 * with Packet 2 (250 kHz high-frequency impedance), handles socks-only weigh-ins, and suppresses
 * duplicate BLE advertisement bursts.
 */
class XiaomiScaleS400Aggregator(
    private val frameDedupWindowMs: Long = 3_000L,
    private val packetPairWindowMs: Long = 15_000L,
    private val weighInDedupWindowMs: Long = 12_000L,
) {
    private data class PendingLowPacket(
        val weightKg: Float,
        val heartRateBpm: Int?,
        val impedanceLowOhm: Float,
        val profileId: Int,
        val receivedAtMs: Long,
    )

    private var lastFrameCounter: Int? = null
    private var lastFrameAtMs: Long = 0L
    private var pendingLow: PendingLowPacket? = null
    private var lastEmitted: XiaomiScaleS400Protocol.CompletedWeighIn? = null

    val hasPendingLowPacket: Boolean get() = pendingLow != null

    @Synchronized
    fun onPacket(
        packet: XiaomiScaleS400Protocol.MeasurementPacket,
        nowMs: Long,
    ): XiaomiScaleS400Protocol.CompletedWeighIn? {
        if (lastFrameCounter == packet.frameCounter && nowMs - lastFrameAtMs in 0..frameDedupWindowMs) {
            return null
        }
        lastFrameCounter = packet.frameCounter
        lastFrameAtMs = nowMs

        return when (packet) {
            is XiaomiScaleS400Protocol.MeasurementPacket.Reset -> {
                val flushed = flushPendingLocked(nowMs)
                pendingLow = null
                flushed
            }
            is XiaomiScaleS400Protocol.MeasurementPacket.WeightOnly -> {
                pendingLow = null
                if (packet.weightKg <= 0f) return null
                emitIfFresh(
                    XiaomiScaleS400Protocol.CompletedWeighIn(
                        weightKg = packet.weightKg,
                        heartRateBpm = packet.heartRateBpm,
                        impedanceLowOhm = null,
                        impedanceHighOhm = null,
                        profileId = packet.profileId,
                        timestampMillis = nowMs,
                    ),
                )
            }
            is XiaomiScaleS400Protocol.MeasurementPacket.WeightWithLowImpedance -> {
                if (packet.weightKg <= 0f) return null
                pendingLow = PendingLowPacket(
                    weightKg = packet.weightKg,
                    heartRateBpm = packet.heartRateBpm,
                    impedanceLowOhm = packet.impedanceLowOhm,
                    profileId = packet.profileId,
                    receivedAtMs = nowMs,
                )
                null
            }
            is XiaomiScaleS400Protocol.MeasurementPacket.HighFrequencyImpedance -> {
                val pending = pendingLow ?: return null
                if (nowMs - pending.receivedAtMs > packetPairWindowMs) {
                    pendingLow = null
                    return null
                }
                pendingLow = null
                emitIfFresh(
                    XiaomiScaleS400Protocol.CompletedWeighIn(
                        weightKg = pending.weightKg,
                        heartRateBpm = pending.heartRateBpm,
                        impedanceLowOhm = pending.impedanceLowOhm,
                        impedanceHighOhm = packet.impedanceHighOhm,
                        profileId = pending.profileId,
                        timestampMillis = nowMs,
                    ),
                )
            }
        }
    }

    /**
     * Flushes a pending Packet 1 (weight + 50 kHz impedance) if Packet 2 (250 kHz) did not arrive
     * within the fallback delay, so the user still gets their weigh-in recorded.
     */
    @Synchronized
    fun flushPending(nowMs: Long): XiaomiScaleS400Protocol.CompletedWeighIn? = flushPendingLocked(nowMs)

    private fun flushPendingLocked(nowMs: Long): XiaomiScaleS400Protocol.CompletedWeighIn? {
        val pending = pendingLow ?: return null
        pendingLow = null
        return emitIfFresh(
            XiaomiScaleS400Protocol.CompletedWeighIn(
                weightKg = pending.weightKg,
                heartRateBpm = pending.heartRateBpm,
                impedanceLowOhm = pending.impedanceLowOhm,
                impedanceHighOhm = null,
                profileId = pending.profileId,
                timestampMillis = nowMs,
            ),
        )
    }

    private fun emitIfFresh(
        candidate: XiaomiScaleS400Protocol.CompletedWeighIn,
    ): XiaomiScaleS400Protocol.CompletedWeighIn? {
        val prev = lastEmitted
        if (prev != null && candidate.timestampMillis - prev.timestampMillis in 0..weighInDedupWindowMs) {
            val sameWeight = abs(candidate.weightKg - prev.weightKg) <= 0.05f
            val prevImp = prev.effectiveImpedanceOhm
            val candImp = candidate.effectiveImpedanceOhm
            val sameImp = prevImp == candImp ||
                (prevImp != null && candImp != null && abs(prevImp - candImp) <= 1)
            if (sameWeight && sameImp) {
                return null
            }
        }
        lastEmitted = candidate
        return candidate
    }
}
