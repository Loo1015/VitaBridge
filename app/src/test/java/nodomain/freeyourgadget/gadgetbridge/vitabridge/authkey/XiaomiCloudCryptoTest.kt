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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

class XiaomiCloudCryptoTest {

    @Test
    fun base64ViaOkioHasNoLineBreaksAndRoundTripsLongPayloads() {
        val raw = ByteArray(128) { (it * 7 + 13).toByte() }
        val encoded = XiaomiCloudCrypto.encodeBase64(raw)
        assertFalse("Base64 must never include LF", encoded.contains('\n'))
        assertFalse("Base64 must never include CR", encoded.contains('\r'))
        assertArrayEquals(raw, XiaomiCloudCrypto.decodeBase64(encoded))
    }

    @Test
    fun rc4Drop1024IsSymmetricAndDiffersFromUndroppedRc4() {
        val keyB64 = XiaomiCloudCrypto.encodeBase64("0123456789abcdef".toByteArray(StandardCharsets.UTF_8))
        val plain = "hello xiaomi mi fitness rc4-drop-1024".toByteArray(StandardCharsets.UTF_8)

        val cipher = XiaomiCloudCrypto.makeRc4Drop1024(keyB64).process(plain)
        val decrypted = XiaomiCloudCrypto.makeRc4Drop1024(keyB64).process(cipher)
        assertArrayEquals(plain, decrypted)

        val undropped = XiaomiCloudCrypto.Rc4(XiaomiCloudCrypto.decodeBase64(keyB64)).process(plain)
        assertFalse("RC4-drop[1024] must differ from undropped RC4", cipher.contentEquals(undropped))
    }

    @Test
    fun deriveRc4KeyAndGenerateNonceAreDeterministic() {
        val ssecBytes = ByteArray(16) { (it + 1).toByte() }
        val ssecB64 = XiaomiCloudCrypto.encodeBase64(ssecBytes)
        val rnd = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val nowMs = 60_000L * 0x01020304L
        val nonceB64 = XiaomiCloudCrypto.generateNonce(timeDiffMs = 60_000L, randomBytes = rnd, nowMs = nowMs)
        val nonceBytes = XiaomiCloudCrypto.decodeBase64(nonceB64)
        assertEquals(12, nonceBytes.size)
        assertArrayEquals(rnd, nonceBytes.copyOfRange(0, 8))
        assertEquals(0x01.toByte(), nonceBytes[8])
        assertEquals(0x02.toByte(), nonceBytes[9])
        assertEquals(0x03.toByte(), nonceBytes[10])
        assertEquals(0x05.toByte(), nonceBytes[11])

        val derived = XiaomiCloudCrypto.deriveRc4Key(ssecB64, nonceB64)
        val expectedDigest = MessageDigest.getInstance("SHA-256").apply {
            update(ssecBytes)
            update(nonceBytes)
        }.digest()
        assertEquals(XiaomiCloudCrypto.encodeBase64(expectedDigest), derived)
    }

    @Test
    fun computeSigningPathHandlesMiFitnessAndMiHomePrefixes() {
        assertEquals(
            "/app/v1/source/get_source_list",
            XiaomiCloudCrypto.computeSigningPath("/app/v1/source/get_source_list", ""),
        )
        assertEquals(
            "/v2/homeroom/gethome",
            XiaomiCloudCrypto.computeSigningPath("/app/v2/homeroom/gethome", "/app/"),
        )
        assertEquals(
            "/v2/device/blt_get_beaconkey",
            XiaomiCloudCrypto.computeSigningPath("/app/v2/device/blt_get_beaconkey", "/app/"),
        )
    }

    @Test
    fun encryptParamsSupportsStreamingMiFitnessAndPerParamResetMiHome() {
        val ssecB64 = XiaomiCloudCrypto.encodeBase64("super-secret-16b".toByteArray(StandardCharsets.UTF_8))
        val nonceB64 = XiaomiCloudCrypto.generateNonce(
            randomBytes = byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2),
            nowMs = 1_700_000_000_000L,
        )
        val rc4Key = XiaomiCloudCrypto.deriveRc4Key(ssecB64, nonceB64)
        val dataJson = """{"page_size":50,"status":1}"""

        // Mi Fitness: single RC4 stream across params, no ssecurity field.
        val mfPath = "/app/v1/source/get_source_list"
        val mfEnc = XiaomiCloudCrypto.encryptParams(
            method = "POST",
            signingPath = mfPath,
            params = mapOf("data" to dataJson),
            nonceBase64 = nonceB64,
            ssecurityBase64 = ssecB64,
            includeSsecurityParam = false,
            resetCipherPerParam = false,
        )
        assertNull("Mi Fitness must not include ssecurity param", mfEnc["ssecurity"])
        assertEquals(nonceB64, mfEnc["_nonce"])
        val mfRc4 = XiaomiCloudCrypto.makeRc4Drop1024(rc4Key)
        val decMfData = String(mfRc4.process(XiaomiCloudCrypto.decodeBase64(mfEnc.getValue("data"))), StandardCharsets.UTF_8)
        val decMfHash = String(mfRc4.process(XiaomiCloudCrypto.decodeBase64(mfEnc.getValue("rc4_hash__"))), StandardCharsets.UTF_8)
        assertEquals(dataJson, decMfData)
        assertEquals(XiaomiCloudCrypto.sha1Sign("POST", mfPath, mapOf("data" to dataJson), rc4Key), decMfHash)
        assertEquals(
            XiaomiCloudCrypto.sha1Sign(
                "POST",
                mfPath,
                mapOf("data" to mfEnc.getValue("data"), "rc4_hash__" to mfEnc.getValue("rc4_hash__")),
                rc4Key,
            ),
            mfEnc["signature"],
        )

        // Mi Home: fresh RC4-drop[1024] per param, includes ssecurity field.
        val mhPath = "/v2/homeroom/gethome"
        val mhEnc = XiaomiCloudCrypto.encryptParams(
            method = "POST",
            signingPath = mhPath,
            params = mapOf("data" to dataJson),
            nonceBase64 = nonceB64,
            ssecurityBase64 = ssecB64,
            includeSsecurityParam = true,
            resetCipherPerParam = true,
        )
        assertEquals(ssecB64, mhEnc["ssecurity"])
        assertEquals(nonceB64, mhEnc["_nonce"])
        val decMhData = String(
            XiaomiCloudCrypto.makeRc4Drop1024(rc4Key).process(XiaomiCloudCrypto.decodeBase64(mhEnc.getValue("data"))),
            StandardCharsets.UTF_8,
        )
        val decMhHash = String(
            XiaomiCloudCrypto.makeRc4Drop1024(rc4Key).process(XiaomiCloudCrypto.decodeBase64(mhEnc.getValue("rc4_hash__"))),
            StandardCharsets.UTF_8,
        )
        assertEquals(dataJson, decMhData)
        assertEquals(XiaomiCloudCrypto.sha1Sign("POST", mhPath, mapOf("data" to dataJson), rc4Key), decMhHash)
        // Encrypted rc4_hash__ must differ between streaming and reset modes.
        assertNotEquals(mfEnc["rc4_hash__"], mhEnc["rc4_hash__"])

        // Response decryption round-trip.
        val sampleResp = """{"code":0,"result":{"list":[]}}"""
        val encResp = XiaomiCloudCrypto.encodeBase64(
            XiaomiCloudCrypto.makeRc4Drop1024(rc4Key).process(sampleResp.toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(sampleResp, XiaomiCloudCrypto.decryptResponse(encResp, nonceB64, ssecB64))
    }

    @Test
    fun computeClientSignHandlesSigned64BitNegativeNonceWithoutPrecisionLoss() {
        val negativeNonce = "-7498213049812345678"
        val ssecurity = "YWJjZGVmZ2hpamtsbW5vcA=="
        val expected = XiaomiCloudCrypto.encodeBase64(
            MessageDigest.getInstance("SHA-1").digest("nonce=$negativeNonce&$ssecurity".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(expected, XiaomiCloudCrypto.computeClientSign(negativeNonce, ssecurity))
    }

    @Test
    fun md5HexUpperMatchesVectorAndWorksDirectlyOnCharArray() {
        val abc = "abc".toCharArray()
        assertEquals("900150983CD24FB0D6963F7D28E17F72", String(XiaomiCloudCrypto.md5HexUpper(abc)))

        val chars = "hello123".toCharArray()
        val digest = XiaomiCloudCrypto.md5HexUpper(chars)
        assertEquals("F30AA7A662C728B7407C54AE6BFD27D1", String(digest))
        assertTrue(digest.all { it in '0'..'9' || it in 'A'..'F' })

        val utf8Chars = "密码123".toCharArray()
        assertEquals("D18902DD4CC8DF459A9E769DC749888D", String(XiaomiCloudCrypto.md5HexUpper(utf8Chars)))

        VendorAuthKeySecurity.zeroChars(chars)
        VendorAuthKeySecurity.zeroChars(digest)
        VendorAuthKeySecurity.zeroChars(utf8Chars)
        assertTrue(chars.all { it == '\u0000' })
        assertTrue(digest.all { it == '\u0000' })
        assertTrue(utf8Chars.all { it == '\u0000' })
    }
}
