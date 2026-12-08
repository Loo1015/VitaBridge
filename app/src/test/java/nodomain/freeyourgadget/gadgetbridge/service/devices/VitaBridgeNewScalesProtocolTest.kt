package nodomain.freeyourgadget.gadgetbridge.service.devices

import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.miscale.XiaomiScaleS800Protocol
import nodomain.freeyourgadget.gadgetbridge.service.devices.okok.OkOkScaleProtocol
import nodomain.freeyourgadget.gadgetbridge.service.devices.picooc.PicoocScaleProtocol
import nodomain.freeyourgadget.gadgetbridge.service.devices.yunmai.YunmaiScaleProtocol
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleFormulaResolver
import org.bouncycastle.shaded.crypto.engines.AESEngine
import org.bouncycastle.shaded.crypto.modes.CCMBlockCipher
import org.bouncycastle.shaded.crypto.params.AEADParameters
import org.bouncycastle.shaded.crypto.params.KeyParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeNewScalesProtocolTest {

    private fun encryptMiBeaconV5(
        pid: Int,
        includeMac: Boolean,
        macDisplay: String,
        bindkeyHex: String,
        plainObj: ByteArray,
    ): ByteArray {
        val macFrameOrder = XiaomiScaleS800Protocol.macFrameOrderFromAddress(macDisplay)!!
        val keyBytes = ByteArray(16) { bindkeyHex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val fc = 0x5800 or 0x0008 or (if (includeMac) 0x0010 else 0)
        val header = byteArrayOf(
            (fc and 0xFF).toByte(),
            ((fc ushr 8) and 0xFF).toByte(),
            (pid and 0xFF).toByte(),
            ((pid ushr 8) and 0xFF).toByte(),
            0x42.toByte(),
        )
        val extCnt = byteArrayOf(0x01, 0x02, 0x03)
        val nonce = macFrameOrder + header.copyOfRange(2, 5) + extCnt
        val ccm = CCMBlockCipher.newInstance(AESEngine.newInstance())
        ccm.init(true, AEADParameters(KeyParameter(keyBytes), 32, nonce, byteArrayOf(0x11)))
        val ctAndMic = ByteArray(ccm.getOutputSize(plainObj.size))
        val n = ccm.processBytes(plainObj, 0, plainObj.size, ctAndMic, 0)
        ccm.doFinal(ctAndMic, n)
        val cipher = ctAndMic.copyOfRange(0, ctAndMic.size - 4)
        val mic = ctAndMic.copyOfRange(ctAndMic.size - 4, ctAndMic.size)
        return if (includeMac) {
            header + macFrameOrder + cipher + extCnt + mic
        } else {
            header + cipher + extCnt + mic
        }
    }

    @Test
    fun xiaomiS800AndS200DecryptAndParseRoundTrip() {
        val bindkey = "0123456789abcdef0123456789abcdef"
        val mac = "AA:BB:CC:DD:EE:FF"

        // S800: object 0x4E16, len=9, weight u16 LE / 100 at value[7..8] => 72.35 kg (7235 = 0x1C43)
        val s800Obj = byteArrayOf(
            0x16, 0x4E, 0x09,
            0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x43, 0x1C,
        )
        val s800Frame = encryptMiBeaconV5(XiaomiScaleS800Protocol.S800_PID, true, mac, bindkey, s800Obj)
        val s800Res = XiaomiScaleS800Protocol.parseAdvertisement(s800Frame, mac, bindkey)
        assertTrue(s800Res is XiaomiScaleS800Protocol.ParseResult.Parsed)
        assertEquals(72.35f, (s800Res as XiaomiScaleS800Protocol.ParseResult.Parsed).reading.weightKg, 0.01f)

        // S200: MAC-omitted frame, object 0x4E16, len=9: profile(1) + weight u32 LE / 100 (6480 = 0x1950) + ts u32 LE (1700000000 = 0x6553F100)
        val s200Obj = byteArrayOf(
            0x16, 0x4E, 0x09,
            0x01,
            0x50, 0x19, 0x00, 0x00,
            0x00, 0xF1.toByte(), 0x53, 0x65,
        )
        val s200Frame = encryptMiBeaconV5(0x45C9, false, mac, bindkey, s200Obj)
        val s200Res = XiaomiScaleS800Protocol.parseAdvertisement(s200Frame, mac, bindkey)
        assertTrue(s200Res is XiaomiScaleS800Protocol.ParseResult.Parsed)
        val s200Reading = (s200Res as XiaomiScaleS800Protocol.ParseResult.Parsed).reading
        assertEquals(64.80f, s200Reading.weightKg, 0.01f)
        assertEquals(1_700_000_000L, s200Reading.deviceTimestampSeconds)

        // Wrong bindkey fails cleanly
        val badKeyRes = XiaomiScaleS800Protocol.parseAdvertisement(
            s800Frame,
            mac,
            "ffffffffffffffffffffffffffffffff",
        )
        assertEquals(XiaomiScaleS800Protocol.ParseResult.InvalidBindkey, badKeyRes)
    }

    @Test
    fun okokProtocolParsesV20V11Vf0AndC0() {
        // V20: 19 bytes, final=0x05 (stable + divider 100), weight=6850 -> 68.50 kg, imp=5120 -> 512.0 ohm
        val v20 = ByteArray(19)
        v20[6] = 0x05
        v20[8] = ((6850 ushr 8) and 0xFF).toByte()
        v20[9] = (6850 and 0xFF).toByte()
        v20[10] = ((5120 ushr 8) and 0xFF).toByte()
        v20[11] = (5120 and 0xFF).toByte()
        var cs = 0x20
        for (i in 0 until 12) cs = cs xor (v20[i].toInt() and 0xFF)
        v20[12] = cs.toByte()

        val rV20 = OkOkScaleProtocol.parseManufacturerData(mapOf(OkOkScaleProtocol.MANUF_V20 to v20))
        assertNotNull(rV20)
        assertEquals(OkOkScaleProtocol.Variant.V20, rV20!!.variant)
        assertEquals(68.50f, rV20.weightKg, 0.01f)
        assertEquals(512.0f, rV20.impedanceOhm!!, 0.1f)

        // Corrupt checksum rejected
        v20[12] = (v20[12].toInt() xor 0xFF).toByte()
        assertNull(OkOkScaleProtocol.parseManufacturerData(mapOf(OkOkScaleProtocol.MANUF_V20 to v20)))

        // C0: 13 bytes, weight=7000 (/100 => 70.0 kg), imp=4800 (/10 => 480.0 ohm), attrib=0x05 (stable + div 100 + kg), embedded MAC
        val c0 = ByteArray(13)
        c0[0] = ((7000 ushr 8) and 0xFF).toByte()
        c0[1] = (7000 and 0xFF).toByte()
        c0[2] = ((4800 ushr 8) and 0xFF).toByte()
        c0[3] = (4800 and 0xFF).toByte()
        c0[6] = 0x05
        byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66).copyInto(c0, 7)
        val rC0 = OkOkScaleProtocol.parseManufacturerData(mapOf(0x12C0 to c0))
        assertNotNull(rC0)
        assertEquals(OkOkScaleProtocol.Variant.C0, rC0!!.variant)
        assertEquals(70.0f, rC0.weightKg, 0.01f)
        assertEquals(480.0f, rC0.impedanceOhm!!, 0.1f)

        // Candidate discovery matches embedded MAC even under arbitrary vendor name
        val rawScanRecord = byteArrayOf((c0.size + 3).toByte(), 0xFF.toByte(), 0xC0.toByte(), 0x12) + c0
        assertTrue(OkOkScaleProtocol.isSupportedCandidate("OMIYA-C39-HW", "11:22:33:44:55:66", rawScanRecord))
        assertFalse(OkOkScaleProtocol.isSupportedCandidate("OMIYA-C39-HW", "AA:BB:CC:DD:EE:FF", rawScanRecord))
    }

    @Test
    fun picoocProtocolValidatesOnesComplementChecksumAndParsesMetrics() {
        // 16-byte manufacturer payload: [0..1] companyId, [2..15] payload
        val full = ByteArray(16)
        byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte()).copyInto(full, 0)
        full[6] = PicoocScaleProtocol.COMPLETE_STATE.toByte()
        full[7] = 0x1F
        // weight 65.25 kg = 1305 * 0.05 kg
        full[8] = ((1305 ushr 8) and 0xFF).toByte()
        full[9] = (1305 and 0xFF).toByte()
        // impedance 485.0 ohm = 4850 * 0.1 ohm
        full[10] = ((4850 ushr 8) and 0xFF).toByte()
        full[11] = (4850 and 0xFF).toByte()
        full[14] = 0x00
        var sum = 0
        for (i in 0 until 15) sum = (sum + (full[i].toInt() and 0xFF)) and 0xFF
        full[15] = (sum.inv() and 0xFF).toByte()

        val companyId = (full[0].toInt() and 0xFF) or ((full[1].toInt() and 0xFF) shl 8)
        val payload = full.copyOfRange(2, 16)
        val parsed = PicoocScaleProtocol.parse(companyId, payload)
        assertNotNull(parsed)
        assertTrue(parsed!!.complete)
        assertEquals(65.25f, parsed.weightKg, 0.01f)
        assertEquals(485.0f, parsed.impedanceOhm!!, 0.1f)

        // Bad checksum rejected
        val badPayload = payload.copyOf().apply { this[13] = (this[13].toInt() xor 0x01).toByte() }
        assertNull(PicoocScaleProtocol.parse(companyId, badPayload))
    }

    @Test
    fun yunmaiProtocolBuildsChecksumsAndParsesFinalFrame() {
        val userPkt = YunmaiScaleProtocol.buildUserPacket(heightCm = 175, ageYears = 28, isMale = true)
        assertEquals(18, userPkt.size)
        assertEquals(0x0D.toByte(), userPkt[0])
        assertEquals(YunmaiScaleProtocol.xorChecksum(userPkt, 1, userPkt.lastIndex), userPkt.last())

        val timePkt = YunmaiScaleProtocol.buildSetTimePacket(1_700_000_000L)
        assertEquals(13, timePkt.size)
        assertEquals(YunmaiScaleProtocol.xorChecksum(timePkt, 1, timePkt.lastIndex), timePkt.last())

        // Final frame (protocol 0x1E, 20 bytes): ts=1700000000, uid=1, weight=71.25 kg (7125), resistance=520, fat=18.40% (1840)
        val frame = ByteArray(20)
        frame[0] = 0x0D
        frame[1] = 0x1E
        frame[2] = 0x14
        frame[3] = 0x02
        val ts = 1_700_000_000L
        frame[5] = ((ts ushr 24) and 0xFF).toByte()
        frame[6] = ((ts ushr 16) and 0xFF).toByte()
        frame[7] = ((ts ushr 8) and 0xFF).toByte()
        frame[8] = (ts and 0xFF).toByte()
        frame[12] = 0x01 // uid = 1
        frame[13] = ((7125 ushr 8) and 0xFF).toByte()
        frame[14] = (7125 and 0xFF).toByte()
        frame[15] = ((520 ushr 8) and 0xFF).toByte()
        frame[16] = (520 and 0xFF).toByte()
        frame[17] = ((1840 ushr 8) and 0xFF).toByte()
        frame[18] = (1840 and 0xFF).toByte()
        frame[19] = YunmaiScaleProtocol.xorChecksum(frame, 1, 19)

        val parsed = YunmaiScaleProtocol.parseFinalFrame(frame)
        assertNotNull(parsed)
        assertEquals(71.25f, parsed!!.weightKg, 0.01f)
        assertEquals(520, parsed.resistanceOhm)
        assertEquals(18.40f, parsed.inlineBodyFatPct!!, 0.01f)
        assertEquals(ts * 1000L, parsed.timestampMillis)

        // Unstable measuring frame ignored
        frame[3] = 0x01
        assertNull(YunmaiScaleProtocol.parseFinalFrame(frame))
    }

    @Test
    fun formulaResolverAndCalibrationSupportNewScaleFamilies() {
        assertEquals(
            VitaBridgeScaleFormulaResolver.FormulaFamily.OKOK_V2,
            VitaBridgeScaleFormulaResolver.formulaFamilyFor(DeviceType.OKOK_SCALE),
        )
        assertEquals(
            VitaBridgeScaleFormulaResolver.FormulaFamily.YUNMAI,
            VitaBridgeScaleFormulaResolver.formulaFamilyFor(DeviceType.YUNMAI_SCALE),
        )
        val okokComp = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.OKOK_SCALE, ActivityUser.GENDER_MALE, 28, 175, 70f, 500f,
        )
        assertNotNull(okokComp)
        assertTrue(okokComp!!.bodyFatPercent in 5f..40f)
        assertTrue(okokComp.basalMetabolicRate in 1000..3000)

        val yunmaiComp = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.YUNMAI_SCALE, ActivityUser.GENDER_FEMALE, 26, 165, 55f, 540f,
        )
        assertNotNull(yunmaiComp)
        assertTrue(yunmaiComp!!.bodyFatPercent in 10f..45f)
        assertTrue(yunmaiComp.bodyWaterPercent in 35f..75f)

        assertTrue(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.OKOK_SCALE))
        assertTrue(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.YUNMAI_SCALE))
        assertTrue(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.PICOOC_SCALE))
        assertFalse(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.XIAOMI_SCALE_S800))
    }
}
