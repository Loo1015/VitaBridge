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

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Cryptographic primitives for Xiaomi Cloud APIs (Mi Fitness `hlth.io.mi.com` & Mi Home `api.io.mi.com`).
 *
 * All Base64 encoding/decoding strictly uses `okio.ByteString` so it works identically on Android
 * API 24+ and plain JVM unit tests with zero line breaks.
 */
object XiaomiCloudCrypto {
    private val HEX_UPPER = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
    )
    private val SECURE_RANDOM = SecureRandom()

    class Rc4(key: ByteArray) {
        private val s = IntArray(256) { it }
        private var i = 0
        private var j = 0

        init {
            require(key.isNotEmpty()) { "RC4 key must not be empty" }
            var k = 0
            for (idx in 0 until 256) {
                k = (k + s[idx] + (key[idx % key.size].toInt() and 0xFF)) and 0xFF
                val tmp = s[idx]
                s[idx] = s[k]
                s[k] = tmp
            }
        }

        fun drop(count: Int) {
            repeat(count) {
                i = (i + 1) and 0xFF
                j = (j + s[i]) and 0xFF
                val tmp = s[i]
                s[i] = s[j]
                s[j] = tmp
            }
        }

        fun process(input: ByteArray): ByteArray {
            val out = ByteArray(input.size)
            for (idx in input.indices) {
                i = (i + 1) and 0xFF
                j = (j + s[i]) and 0xFF
                val tmp = s[i]
                s[i] = s[j]
                s[j] = tmp
                val keyStreamByte = s[(s[i] + s[j]) and 0xFF]
                out[idx] = (input[idx].toInt() xor keyStreamByte).toByte()
            }
            return out
        }
    }

    @JvmStatic
    fun encodeBase64(bytes: ByteArray): String = bytes.toByteString().base64()

    @JvmStatic
    fun decodeBase64(encoded: String): ByteArray =
        encoded.trim().decodeBase64()?.toByteArray()
            ?: throw VendorAuthException.UnexpectedResponse("Invalid Base64 payload")

    @JvmStatic
    fun makeRc4Drop1024(keyBase64: String): Rc4 {
        val keyBytes = decodeBase64(keyBase64)
        return try {
            Rc4(keyBytes).apply { drop(1024) }
        } finally {
            VendorAuthKeySecurity.zeroBytes(keyBytes)
        }
    }

    @JvmStatic
    fun deriveRc4Key(ssecurityBase64: String, nonceBase64: String): String {
        val ssec = decodeBase64(ssecurityBase64)
        val nonce = decodeBase64(nonceBase64)
        var digest: ByteArray? = null
        return try {
            val sha256 = MessageDigest.getInstance("SHA-256")
            sha256.update(ssec)
            sha256.update(nonce)
            digest = sha256.digest()
            encodeBase64(digest)
        } finally {
            VendorAuthKeySecurity.zeroBytes(ssec)
            VendorAuthKeySecurity.zeroBytes(nonce)
            VendorAuthKeySecurity.zeroBytes(digest)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun generateNonce(
        timeDiffMs: Long = 0L,
        randomBytes: ByteArray? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val buf = ByteArray(12)
        if (randomBytes != null) {
            require(randomBytes.size == 8) { "Nonce random prefix must be 8 bytes" }
            System.arraycopy(randomBytes, 0, buf, 0, 8)
        } else {
            val rnd = ByteArray(8)
            SECURE_RANDOM.nextBytes(rnd)
            System.arraycopy(rnd, 0, buf, 0, 8)
        }
        val minutes = ((nowMs + timeDiffMs) / 60_000L).toInt()
        buf[8] = ((minutes ushr 24) and 0xFF).toByte()
        buf[9] = ((minutes ushr 16) and 0xFF).toByte()
        buf[10] = ((minutes ushr 8) and 0xFF).toByte()
        buf[11] = (minutes and 0xFF).toByte()
        return encodeBase64(buf)
    }

    @JvmStatic
    fun computeSigningPath(fullPath: String, pathPrefix: String): String {
        if (pathPrefix.isNotEmpty() && fullPath.startsWith(pathPrefix)) {
            val rest = fullPath.substring(pathPrefix.length)
            return if (rest.startsWith("/")) rest else "/$rest"
        }
        return fullPath
    }

    @JvmStatic
    fun sha1Sign(
        method: String,
        signingPath: String,
        params: Map<String, String>,
        rc4KeyBase64: String,
    ): String {
        val sb = StringBuilder()
        sb.append(method.uppercase(Locale.ROOT))
        sb.append('&').append(signingPath)
        for ((k, v) in params.entries.sortedBy { it.key }) {
            sb.append('&').append(k).append('=').append(v)
        }
        sb.append('&').append(rc4KeyBase64)
        val digest = MessageDigest.getInstance("SHA-1").digest(sb.toString().toByteArray(StandardCharsets.UTF_8))
        return encodeBase64(digest)
    }

    /**
     * Encrypts and signs Xiaomi Cloud API parameters.
     *
     * - Mi Fitness (`hlth.io.mi.com`): `includeSsecurityParam = false`, `resetCipherPerParam = false`
     *   (single streaming RC4-drop[1024] instance across parameters).
     * - Mi Home (`api.io.mi.com`): `includeSsecurityParam = true`, `resetCipherPerParam = true`
     *   (fresh RC4-drop[1024] instance per parameter).
     */
    @JvmStatic
    fun encryptParams(
        method: String,
        signingPath: String,
        params: Map<String, String>,
        nonceBase64: String,
        ssecurityBase64: String,
        includeSsecurityParam: Boolean,
        resetCipherPerParam: Boolean,
    ): Map<String, String> {
        val rc4Key = deriveRc4Key(ssecurityBase64, nonceBase64)
        val plainOrdered = linkedMapOf<String, String>()
        for ((k, v) in params.entries.sortedBy { it.key }) {
            plainOrdered[k] = v
        }
        val rc4Hash = sha1Sign(method, signingPath, plainOrdered, rc4Key)
        plainOrdered["rc4_hash__"] = rc4Hash

        val encrypted = linkedMapOf<String, String>()
        val sharedRc4 = if (!resetCipherPerParam) makeRc4Drop1024(rc4Key) else null
        for ((k, v) in plainOrdered) {
            val cipher = sharedRc4 ?: makeRc4Drop1024(rc4Key)
            val encBytes = cipher.process(v.toByteArray(StandardCharsets.UTF_8))
            encrypted[k] = encodeBase64(encBytes)
        }

        val signature = sha1Sign(method, signingPath, encrypted, rc4Key)
        encrypted["signature"] = signature
        encrypted["_nonce"] = nonceBase64
        if (includeSsecurityParam) {
            encrypted["ssecurity"] = ssecurityBase64
        }
        return encrypted
    }

    @JvmStatic
    fun decryptResponse(
        bodyBase64: String,
        nonceBase64: String,
        ssecurityBase64: String,
    ): String {
        val rc4Key = deriveRc4Key(ssecurityBase64, nonceBase64)
        val cipherBytes = decodeBase64(bodyBase64)
        val plainBytes = makeRc4Drop1024(rc4Key).process(cipherBytes)
        return try {
            String(plainBytes, StandardCharsets.UTF_8)
        } finally {
            VendorAuthKeySecurity.zeroBytes(plainBytes)
        }
    }

    /**
     * Computes `clientSign = Base64(SHA1("nonce=$nonce&$ssecurityBase64"))`.
     * [nonce] is passed as an exact decimal integer string (supporting signed 64-bit negatives).
     */
    @JvmStatic
    fun computeClientSign(nonce: String, ssecurityBase64: String): String {
        val payload = "nonce=$nonce&$ssecurityBase64".toByteArray(StandardCharsets.UTF_8)
        return try {
            val digest = MessageDigest.getInstance("SHA-1").digest(payload)
            encodeBase64(digest)
        } finally {
            VendorAuthKeySecurity.zeroBytes(payload)
        }
    }

    /**
     * Computes uppercase 32-char MD5 hex directly from [password] `CharArray` without creating an
     * immutable `String` password, zeroing intermediate UTF-8 byte buffers in `finally`.
     */
    @JvmStatic
    fun md5HexUpper(password: CharArray): CharArray {
        val byteBuffer = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(password))
        var digest: ByteArray? = null
        return try {
            val md5 = MessageDigest.getInstance("MD5")
            if (byteBuffer.hasArray()) {
                md5.update(byteBuffer.array(), byteBuffer.arrayOffset() + byteBuffer.position(), byteBuffer.remaining())
            } else {
                val copy = ByteArray(byteBuffer.remaining())
                byteBuffer.get(copy)
                try {
                    md5.update(copy)
                } finally {
                    VendorAuthKeySecurity.zeroBytes(copy)
                }
            }
            digest = md5.digest()
            val hex = CharArray(digest.size * 2)
            for (i in digest.indices) {
                val b = digest[i].toInt() and 0xFF
                hex[i * 2] = HEX_UPPER[b ushr 4]
                hex[i * 2 + 1] = HEX_UPPER[b and 0x0F]
            }
            hex
        } finally {
            if (byteBuffer.hasArray()) {
                VendorAuthKeySecurity.zeroBytes(byteBuffer.array())
            }
            VendorAuthKeySecurity.zeroBytes(digest)
        }
    }
}
