package nodomain.freeyourgadget.gadgetbridge.service.devices.miscale

import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleFormulaResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cryptographic and state-machine verification for Xiaomi Body Composition Scale S400
 * (`MJTZC01YM`) and S400 Pro (`MJTZC03YM`) using real captured MiBeacon v5 test vectors
 * from Bluetooth-Devices/xiaomi-ble (Apache-2.0).
 */
class XiaomiScaleS400ProtocolTest {

    private fun hex(s: String): ByteArray {
        val clean = s.replace(" ", "")
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    @Test
    fun decryptsRealS400Packet1AndPacket2AndAggregatesDualFrequencyWeighIn() {
        val mac = "8C:D0:B2:F6:BE:EF"
        val bindkey = "0728974d657a4b60964c1b1677f35f7c"
        // Real captured S400 (MJTZC01YM, product 0x3BD5) Packet 1: 69.9 kg, 543.2 ohm (50 kHz), 92 bpm
        val pkt1Bytes = hex("4859d53b0abc078ff2348c844138e930220000009e538599")
        // Real captured S400 (MJTZC01YM, product 0x3BD5) Packet 2: 497.6 ohm (250 kHz)
        val pkt2Bytes = hex("4859d53b0bd6ef0b25db72785e7e2f46d6000000d8642df6")

        val res1 = XiaomiScaleS400Protocol.parseAdvertisement(pkt1Bytes, mac, bindkey)
        assertTrue("Expected Packet 1 to decrypt, got $res1", res1 is XiaomiScaleS400Protocol.ParseResult.Parsed)
        val p1 = (res1 as XiaomiScaleS400Protocol.ParseResult.Parsed).packet as
            XiaomiScaleS400Protocol.MeasurementPacket.WeightWithLowImpedance
        assertEquals(0x3BD5, p1.productId)
        assertEquals(1, p1.profileId)
        assertEquals(69.9f, p1.weightKg, 0.01f)
        assertEquals(543.2f, p1.impedanceLowOhm, 0.05f)
        assertEquals(92, p1.heartRateBpm)

        val res2 = XiaomiScaleS400Protocol.parseAdvertisement(pkt2Bytes, mac, bindkey)
        assertTrue("Expected Packet 2 to decrypt, got $res2", res2 is XiaomiScaleS400Protocol.ParseResult.Parsed)
        val p2 = (res2 as XiaomiScaleS400Protocol.ParseResult.Parsed).packet as
            XiaomiScaleS400Protocol.MeasurementPacket.HighFrequencyImpedance
        assertEquals(1, p2.profileId)
        assertEquals(497.6f, p2.impedanceHighOhm, 0.05f)

        val aggregator = XiaomiScaleS400Aggregator()
        // Packet 1 is buffered awaiting Packet 2.
        assertNull(aggregator.onPacket(p1, 1_000_000L))
        assertTrue(aggregator.hasPendingLowPacket)
        // Duplicate burst of Packet 1 within dedup window is ignored.
        assertNull(aggregator.onPacket(p1, 1_000_500L))
        // Packet 2 completes the dual-frequency weigh-in.
        val completed = aggregator.onPacket(p2, 1_001_500L)
        assertNotNull(completed)
        assertEquals(69.9f, completed!!.weightKg, 0.01f)
        assertEquals(92, completed.heartRateBpm)
        assertEquals(543.2f, completed.impedanceLowOhm!!, 0.05f)
        assertEquals(497.6f, completed.impedanceHighOhm!!, 0.05f)
        assertEquals(498, completed.effectiveImpedanceOhm)
        assertFalse(aggregator.hasPendingLowPacket)

        // Duplicate Packet 2 burst does not emit a second weigh-in.
        assertNull(aggregator.onPacket(p2, 1_002_000L))
    }

    @Test
    fun decryptsRealS400ProPacket2With0x7FFNoWeightMarker() {
        val mac = "D0:7B:6F:F6:BE:EF"
        val bindkey = "5b3c8a1e9d2f47c6b0a4e8d1c7f29a63"
        val pkt2ProBytes = hex("4859054b12a3bc6db82994e10dd162d0340000005e55f7e5")

        val res = XiaomiScaleS400Protocol.parseAdvertisement(pkt2ProBytes, mac, bindkey)
        assertTrue("Expected S400 Pro Packet 2 to decrypt, got $res", res is XiaomiScaleS400Protocol.ParseResult.Parsed)
        val p2 = (res as XiaomiScaleS400Protocol.ParseResult.Parsed).packet as
            XiaomiScaleS400Protocol.MeasurementPacket.HighFrequencyImpedance
        assertEquals(0x4B05, p2.productId)
        assertEquals(1, p2.profileId)
        assertEquals(498.0f, p2.impedanceHighOhm, 0.05f)
    }

    @Test
    fun decryptsRealS400ResetPacketAndRejectsWrongOrMissingBindkey() {
        val mac = "04:AE:47:67:C6:7C"
        val bindkey = "02d2900363ef629c736a4549677acbee"
        val resetBytes = hex("4859d53b72036c6794355a19dbc864bfb3000000e4151dc8")

        val res = XiaomiScaleS400Protocol.parseAdvertisement(resetBytes, mac, bindkey)
        assertTrue(res is XiaomiScaleS400Protocol.ParseResult.Parsed)
        assertTrue((res as XiaomiScaleS400Protocol.ParseResult.Parsed).packet is XiaomiScaleS400Protocol.MeasurementPacket.Reset)

        val wrong = XiaomiScaleS400Protocol.parseAdvertisement(resetBytes, mac, "00000000000000000000000000000000")
        assertEquals(XiaomiScaleS400Protocol.ParseResult.InvalidBindkey, wrong)

        val missing = XiaomiScaleS400Protocol.parseAdvertisement(resetBytes, mac, "")
        assertEquals(XiaomiScaleS400Protocol.ParseResult.MissingBindkey, missing)
    }

    @Test
    fun extractsMiBeaconServiceDataFromRawBleScanRecordForDiscovery() {
        // Real S400 product ID 0x4FC2 service data: 10 59 c2 4f 04 56 34 12 38 c1 a4
        val serviceData = hex("1059c24f0456341238c1a4")
        // Build raw BLE scan record: [Flags AD] + [Service Data 16-bit 0xFE95 AD]
        val flagsAd = byteArrayOf(0x02, 0x01, 0x06)
        val sdHeader = byteArrayOf((serviceData.size + 3).toByte(), 0x16, 0x95.toByte(), 0xFE.toByte())
        val rawRecord = flagsAd + sdHeader + serviceData

        val extracted = XiaomiScaleS400Protocol.extractMiBeaconServiceData(rawRecord)
        assertNotNull(extracted)
        assertEquals(0x4FC2, XiaomiScaleS400Protocol.extractProductId(extracted))
        assertTrue(XiaomiScaleS400Protocol.isS400ScanRecord(rawRecord))
        assertFalse(XiaomiScaleS400Protocol.isS400ScanRecord(byteArrayOf(0x02, 0x01, 0x06)))
    }

    @Test
    fun aggregatorFallbackFlushSaves50kHzReadingWhenPacket2Missing() {
        val aggregator = XiaomiScaleS400Aggregator()
        val p1 = XiaomiScaleS400Protocol.MeasurementPacket.WeightWithLowImpedance(
            productId = 0x3BD5,
            frameCounter = 10,
            profileId = 1,
            deviceTimestampSeconds = 0L,
            weightKg = 70.2f,
            heartRateBpm = 76,
            impedanceLowOhm = 540.0f,
        )
        assertNull(aggregator.onPacket(p1, 2_000_000L))
        val flushed = aggregator.flushPending(2_004_000L)
        assertNotNull(flushed)
        assertEquals(70.2f, flushed!!.weightKg, 0.01f)
        assertEquals(540, flushed.effectiveImpedanceOhm)
        assertNull(flushed.impedanceHighOhm)
    }

    @Test
    fun s400BodyCompositionFormulaAndBindkeyValidationAreWired() {
        assertNotNull(XiaomiScaleS400Protocol.normalizeBindkey("0728974d657a4b60964c1b1677f35f7c"))
        assertNotNull(XiaomiScaleS400Protocol.normalizeBindkey("0x0728974D-657A-4B60-964C-1B1677F35F7C"))
        assertNull(XiaomiScaleS400Protocol.normalizeBindkey("0728974d657a4b60964c1b16")) // 24 hex too short
        assertNull(XiaomiScaleS400Protocol.normalizeBindkey("not-hex"))

        assertEquals(
            VitaBridgeScaleFormulaResolver.FormulaFamily.XIAOMI_S400,
            VitaBridgeScaleFormulaResolver.formulaFamilyFor(DeviceType.XIAOMI_SCALE_S400),
        )
        assertTrue(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.XIAOMI_SCALE_S400))

        // Typical adult male: 175 cm, 70 kg, 30 yrs, 250 kHz impedance 498 ohm
        val comp = VitaBridgeScaleFormulaResolver.compute(
            deviceType = DeviceType.XIAOMI_SCALE_S400,
            gender = ActivityUser.GENDER_MALE,
            ageYears = 30,
            heightCm = 175,
            weightKg = 70.0f,
            impedanceOhm = 498.0f,
        )
        assertNotNull(comp)
        assertTrue("Body fat should be physiological, got ${comp!!.bodyFatPercent}", comp.bodyFatPercent in 10f..30f)
        assertTrue("Water % should be physiological, got ${comp.bodyWaterPercent}", comp.bodyWaterPercent in 45f..70f)
        assertTrue("Muscle mass should be physiological, got ${comp.muscleMassKg}", comp.muscleMassKg in 20f..45f)
        assertTrue("Bone mass should be physiological, got ${comp.boneMassKg}", comp.boneMassKg in 1.5f..5f)
        assertTrue("BMR should be physiological, got ${comp.basalMetabolicRate}", comp.basalMetabolicRate in 1300..2200)
    }
}
