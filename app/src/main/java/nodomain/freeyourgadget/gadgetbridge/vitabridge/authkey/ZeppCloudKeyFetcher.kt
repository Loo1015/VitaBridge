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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorAuthKeySecurity.UrlScope
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Wipe-on-resize / wipe-on-close byte buffer for assembling form bodies containing sensitive
 * passwords without ever allocating an immutable `String` copy or leaking old grown arrays.
 */
internal class ZeroableByteArrayOutputStream(initialCapacity: Int = 512) {
    private var buf: ByteArray = ByteArray(initialCapacity.coerceAtLeast(64))
    var size: Int = 0
        private set

    fun writeByte(b: Int) {
        ensureCapacity(size + 1)
        buf[size++] = b.toByte()
    }

    fun writeBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        if (length <= 0) return
        ensureCapacity(size + length)
        System.arraycopy(bytes, offset, buf, size, length)
        size += length
    }

    fun writeAscii(text: String) {
        ensureCapacity(size + text.length)
        for (i in text.indices) {
            buf[size++] = (text[i].code and 0x7F).toByte()
        }
    }

    internal fun rawBuffer(): ByteArray = buf

    fun wipe() {
        buf.fill(0)
        size = 0
    }

    private fun ensureCapacity(minCapacity: Int) {
        if (minCapacity <= buf.size) return
        var newCap = buf.size * 2
        if (newCap < minCapacity) newCap = minCapacity
        val newBuf = ByteArray(newCap)
        System.arraycopy(buf, 0, newBuf, 0, size)
        // Immediately scrub the old array before releasing it to GC.
        buf.fill(0)
        buf = newBuf
    }
}

/**
 * Direct official Zepp / Zepp Life (Huami) client for fetching 32-hex device pairing keys.
 *
 * - Never constructs an immutable `String` for the user's password (encodes `CharArray` directly
 *   into [ZeroableByteArrayOutputStream] and encrypts in place, zeroing both buffers in `finally`).
 * - Sends `x-hm-ekv: 1` strictly on `/v2/registrations/tokens` and NEVER on `/v2/client/login`.
 * - Parses Step 1's 303 `Location` (`s3-us-west-2.amazonaws.com/...`) locally without issuing any
 *   network request or logging the URL.
 * - Always logs out via `/v1/client/logout` inside `finally { withContext(NonCancellable) { ... } }`.
 */
class ZeppCloudKeyFetcher(
    private val transport: VendorHttpTransport,
) {
    suspend fun fetchDevices(
        region: ZeppRegion,
        account: String,
        passwordChars: CharArray,
    ): List<FetchedDeviceKey> {
        val trimmedAccount = account.trim()
        val isCnMainlandMobile = CN_MOBILE_REGEX.matches(trimmedAccount)
        val normalizedAccount = if (region == ZeppRegion.CHINA && isCnMainlandMobile) {
            "+86$trimmedAccount"
        } else {
            trimmedAccount
        }
        val isPhone = isCnMainlandMobile || normalizedAccount.startsWith("+") ||
            (!normalizedAccount.contains('@') && normalizedAccount.all { it.isDigit() || it == '+' || it == '-' || it == ' ' })

        val encryptedPayload = try {
            buildEncryptedTokenForm(region, normalizedAccount, passwordChars)
        } finally {
            VendorAuthKeySecurity.zeroChars(passwordChars)
        }

        val accessToken = requestAccessToken(region, encryptedPayload)
        val session = loginWithAccessToken(region, accessToken, isPhone)
        return try {
            fetchDeviceKeys(session)
        } finally {
            withContext(NonCancellable) {
                logoutQuietly(session)
            }
        }
    }

    internal fun buildEncryptedTokenForm(
        region: ZeppRegion,
        emailOrPhone: String,
        passwordChars: CharArray,
    ): ByteArray {
        val out = ZeroableByteArrayOutputStream(512)
        return try {
            appendEncodedField(out, "emailOrPhone", emailOrPhone)
            appendEncodedCharField(out, "password", passwordChars)
            appendEncodedField(out, "state", "REDIRECTION")
            appendEncodedField(out, "client_id", "HuaMi")
            appendEncodedField(out, "country_code", if (region == ZeppRegion.CHINA) "CN" else "US")
            appendEncodedField(out, "token", "access")
            appendEncodedField(out, "token", "refresh")
            appendEncodedField(out, "redirect_uri", REDIRECT_URI)
            if (region == ZeppRegion.GLOBAL) {
                appendEncodedField(out, "region", "us-west-2")
            }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(AES_KEY, "AES"),
                IvParameterSpec(AES_IV),
            )
            cipher.doFinal(out.rawBuffer(), 0, out.size)
        } finally {
            out.wipe()
        }
    }

    private suspend fun requestAccessToken(region: ZeppRegion, encryptedBody: ByteArray): String {
        val url = if (region == ZeppRegion.CHINA) {
            "https://api-user.zepp.com/v2/registrations/tokens"
        } else {
            "https://api-user-us2.zepp.com/v2/registrations/tokens"
        }

        val resp = executeChecked(
            VendorHttpRequest(
                url = url,
                scope = UrlScope.ZEPP_API,
                method = VendorHttpRequest.Method.POST,
                headers = mapOf(
                    "x-hm-ekv" to "1",
                    "app_name" to APP_NAME,
                    "appplatform" to APP_PLATFORM,
                    "User-Agent" to USER_AGENT,
                ),
                rawBody = encryptedBody,
                contentType = "application/x-www-form-urlencoded; charset=UTF-8",
            ),
        )

        if (resp.code == 429) throw VendorAuthException.RateLimited()
        if (resp.code == 303 || resp.code == 302) {
            val location = resp.header("Location").orEmpty()
            val query = parseQueryParamsLocally(location)
            val err = query["error"]?.trim().orEmpty()
            if (err.isNotEmpty()) {
                throw mapZeppTokenError(err)
            }
            val access = query["access"]?.trim().orEmpty()
            if (access.isNotEmpty()) {
                return access
            }
            throw VendorAuthException.InvalidCredentials("Missing access token in Zepp redirect")
        }
        if (resp.code in 400..403) {
            throw VendorAuthException.InvalidCredentials("Zepp token request rejected")
        }
        throw VendorAuthException.UnexpectedResponse("Unexpected Zepp token HTTP ${resp.code}")
    }

    private suspend fun loginWithAccessToken(
        region: ZeppRegion,
        accessToken: String,
        isPhone: Boolean,
    ): ZeppSession {
        val loginUrl = if (region == ZeppRegion.CHINA) {
            "https://account.huami.com/v2/client/login"
        } else {
            "https://api-mifit-us2.zepp.com/v2/client/login"
        }
        val primaryThirdName = when {
            region == ZeppRegion.GLOBAL -> "huami"
            isPhone -> "huami_phone"
            else -> "email"
        }

        return try {
            performClientLogin(region, loginUrl, accessToken, primaryThirdName)
        } catch (err: VendorAuthException) {
            // For CN email logins, allow a single fallback to third_name=huami on non-credential errors.
            val canFallback = region == ZeppRegion.CHINA && !isPhone &&
                primaryThirdName == "email" &&
                err.kind != VendorAuthException.ErrorKind.INVALID_CREDENTIALS &&
                err.kind != VendorAuthException.ErrorKind.RATE_LIMITED &&
                err.kind != VendorAuthException.ErrorKind.NETWORK_ERROR
            if (canFallback) {
                performClientLogin(region, loginUrl, accessToken, "huami")
            } else {
                throw err
            }
        }
    }

    private suspend fun performClientLogin(
        region: ZeppRegion,
        loginUrl: String,
        accessToken: String,
        thirdName: String,
    ): ZeppSession {
        val resp = executeChecked(
            VendorHttpRequest(
                url = loginUrl,
                scope = UrlScope.ZEPP_API,
                method = VendorHttpRequest.Method.POST,
                // IMPORTANT: NEVER send x-hm-ekv on /v2/client/login (causes HTTP 400).
                headers = mapOf(
                    "app_name" to APP_NAME,
                    "appplatform" to APP_PLATFORM,
                    "User-Agent" to USER_AGENT,
                ),
                formFields = listOf(
                    "app_name" to APP_NAME,
                    "app_version" to APP_VERSION,
                    "code" to accessToken,
                    "country_code" to if (region == ZeppRegion.CHINA) "CN" else "US",
                    "device_id" to UUID.randomUUID().toString(),
                    "device_model" to APP_PLATFORM,
                    "grant_type" to "access_token",
                    "third_name" to thirdName,
                ),
            ),
        )

        if (resp.code == 429) throw VendorAuthException.RateLimited()
        if (resp.code == 401 || resp.code == 403) {
            throw VendorAuthException.InvalidCredentials("Zepp client login rejected")
        }
        if (resp.code !in 200..299 || resp.bodyText.isBlank()) {
            throw VendorAuthException.UnexpectedResponse("Zepp client login HTTP ${resp.code}")
        }

        val json = try {
            JSONObject(resp.bodyText)
        } catch (e: Exception) {
            throw VendorAuthException.UnexpectedResponse("Malformed Zepp client login JSON", e)
        }
        val errCode = json.optString("error_code", "").trim()
        if (errCode.isNotEmpty() && errCode != "0") {
            if (errCode in setOf("0106", "0107", "401")) {
                throw VendorAuthException.InvalidCredentials("Zepp login error")
            }
            throw VendorAuthException.UnexpectedResponse("Zepp login rejected")
        }

        val tokenInfo = json.optJSONObject("token_info")
            ?: throw VendorAuthException.UnexpectedResponse("Missing token_info in Zepp login response")
        val userId = tokenInfo.optString("user_id", "").trim()
        val appToken = tokenInfo.optString("app_token", "").trim()
        val loginToken = tokenInfo.optString("login_token", "").trim()
        if (userId.isEmpty() || appToken.isEmpty() || loginToken.isEmpty()) {
            throw VendorAuthException.UnexpectedResponse("Incomplete token_info from Zepp login")
        }

        val defaultMifit = if (region == ZeppRegion.CHINA) DEFAULT_CN_MIFIT_HOST else DEFAULT_GLOBAL_MIFIT_HOST
        val defaultAccount = if (region == ZeppRegion.CHINA) DEFAULT_CN_ACCOUNT_HOST else DEFAULT_GLOBAL_ACCOUNT_HOST
        val (resolvedMifit, resolvedAccount) = resolveDomains(json.opt("domains"), defaultMifit, defaultAccount)
        return ZeppSession(
            userId = userId,
            appToken = appToken,
            loginToken = loginToken,
            mifitHost = resolvedMifit,
            accountHost = resolvedAccount,
        )
    }

    private suspend fun fetchDeviceKeys(session: ZeppSession): List<FetchedDeviceKey> {
        val requestId = UUID.randomUUID().toString()
        val url = HttpUrl.Builder()
            .scheme("https")
            .host(session.mifitHost)
            .addPathSegment("users")
            .addPathSegment(session.userId)
            .addPathSegment("devices")
            .addQueryParameter("enableMultiDevice", "true")
            .addQueryParameter("enableMultiDeviceOnMultiType", "true")
            .addQueryParameter("userid", session.userId)
            .addQueryParameter("appid", ZEPP_APP_ID)
            .addQueryParameter("r", UUID.randomUUID().toString())
            .addQueryParameter("channel", ZEPP_CHANNEL)
            .addQueryParameter("cv", ZEPP_CV)
            .addQueryParameter("v", "2.0")
            .build()

        val resp = executeChecked(
            VendorHttpRequest(
                url = url.toString(),
                scope = UrlScope.ZEPP_API,
                method = VendorHttpRequest.Method.GET,
                headers = mapOf(
                    "apptoken" to session.appToken,
                    "x-request-id" to requestId,
                    "app_name" to APP_NAME,
                    "appplatform" to APP_PLATFORM,
                    "User-Agent" to USER_AGENT,
                ),
            ),
        )
        if (resp.code == 401 || resp.code == 403) {
            throw VendorAuthException.InvalidCredentials("Zepp device query rejected")
        }
        if (resp.code == 429) throw VendorAuthException.RateLimited()
        if (resp.code !in 200..299 || resp.bodyText.isBlank()) {
            throw VendorAuthException.UnexpectedResponse("Zepp devices HTTP ${resp.code}")
        }

        val json = try {
            JSONObject(resp.bodyText)
        } catch (e: Exception) {
            throw VendorAuthException.UnexpectedResponse("Malformed Zepp devices JSON", e)
        }
        val items = json.optJSONArray("items") ?: return emptyList()
        val result = mutableListOf<FetchedDeviceKey>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val additional = extractAdditionalInfo(item) ?: continue
            val authKey = additional.optString("auth_key", "").trim()
            if (!VendorAuthKeySecurity.isValid32HexKey(authKey)) continue

            val mac = item.optString("macAddress", "").trim()
                .ifEmpty { item.optString("mac", "").trim() }
            val active = item.optInt("activeStatus", 0) == 1
            val model = additional.optString("hardware_version", "").trim()
                .ifEmpty { item.optString("deviceSource", "").trim() }
                .ifEmpty { null }
            val name = additional.optString("product_name", "").trim()
                .ifEmpty { item.optString("deviceName", "").trim() }
                .ifEmpty { model ?: "Zepp / Amazfit" }
            result += FetchedDeviceKey(
                provider = AuthKeyProvider.ZEPP,
                name = name,
                mac = mac,
                authKey = VendorAuthKeySecurity.normalize32HexLower(authKey),
                isActive = active,
                model = model,
            )
        }
        return result
    }

    private suspend fun logoutQuietly(session: ZeppSession) {
        runCatching {
            val logoutUrl = "https://${session.accountHost}/v1/client/logout"
            transport.execute(
                VendorHttpRequest(
                    url = logoutUrl,
                    scope = UrlScope.ZEPP_API,
                    method = VendorHttpRequest.Method.POST,
                    headers = mapOf(
                        "app_name" to APP_NAME,
                        "appplatform" to APP_PLATFORM,
                        "User-Agent" to USER_AGENT,
                    ),
                    formFields = listOf(
                        "login_token" to session.loginToken,
                        // Upstream Huami API literally expects the typo "os_verison".
                        "os_verison" to "vnull",
                    ),
                ),
            )
        }
    }

    /**
     * Parses Zepp `/v2/client/login` `domains` supporting both `JSONArray`
     * (`[{"host": "...", "cnames": [...]}]`) and `JSONObject` map shapes, validating every host
     * against [UrlScope.ZEPP_API].
     */
    internal fun resolveDomains(
        rawDomains: Any?,
        defaultMifitHost: String,
        defaultAccountHost: String,
    ): Pair<String, String> {
        var mifitHost = defaultMifitHost
        var accountHost = defaultAccountHost

        when (rawDomains) {
            is JSONArray -> {
                for (i in 0 until rawDomains.length()) {
                    val entry = rawDomains.optJSONObject(i) ?: continue
                    val candidate = extractAllowedZeppHost(entry.optString("host", "")) ?: continue
                    val cnames = entry.optJSONArray("cnames")
                    val hints = mutableListOf(candidate)
                    if (cnames != null) {
                        for (j in 0 until cnames.length()) {
                            hints += cnames.optString(j, "").lowercase(Locale.ROOT)
                        }
                    }
                    if (hints.any { it.contains("api-mifit") }) {
                        mifitHost = candidate
                    }
                    if (hints.any { it.contains("account") }) {
                        accountHost = candidate
                    }
                }
            }

            is JSONObject -> {
                val keys = rawDomains.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val valueStr = rawDomains.optString(key, "")
                    val candidate = extractAllowedZeppHost(valueStr) ?: continue
                    val lowerKey = key.lowercase(Locale.ROOT)
                    if (lowerKey.contains("api-mifit") || lowerKey.contains("mifit")) {
                        mifitHost = candidate
                    } else if (lowerKey.contains("account")) {
                        accountHost = candidate
                    }
                }
            }
        }
        return mifitHost to accountHost
    }

    private fun extractAllowedZeppHost(rawValue: String): String? {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty()) return null
        val host = if (trimmed.contains("://")) {
            trimmed.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return null
        } else {
            trimmed.substringBefore('/').substringBefore(':').lowercase(Locale.ROOT)
        }
        return host.takeIf { VendorAuthKeySecurity.isAllowedHost(it, UrlScope.ZEPP_API) }
    }

    private fun extractAdditionalInfo(item: JSONObject): JSONObject? {
        val raw = item.opt("additionalInfo") ?: return null
        return when (raw) {
            is JSONObject -> raw
            is String -> raw.trim().takeIf { it.startsWith("{") }?.let {
                runCatching { JSONObject(it) }.getOrNull()
            }
            else -> null
        }
    }

    /**
     * Parses query params from the 303 `Location` purely locally without making any outbound request.
     */
    internal fun parseQueryParamsLocally(location: String): Map<String, String> {
        val rawQuery = runCatching { URI(location).rawQuery }.getOrNull()
            ?: location.substringAfter('?', "").substringBefore('#')
        if (rawQuery.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
            val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
            val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey)
            val value = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
            out[key] = value
        }
        return out
    }

    private fun mapZeppTokenError(errorCode: String): VendorAuthException {
        val lower = errorCode.lowercase(Locale.ROOT)
        return when {
            lower.contains("limit") || lower.contains("too_many") || lower == "429" ->
                VendorAuthException.RateLimited()
            else -> VendorAuthException.InvalidCredentials("Zepp authentication failed")
        }
    }

    private suspend fun executeChecked(request: VendorHttpRequest): VendorHttpResponse {
        return try {
            transport.execute(request)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (auth: VendorAuthException) {
            throw auth
        } catch (io: IOException) {
            throw VendorAuthException.NetworkError("Zepp network request failed", io)
        }
    }

    private fun appendEncodedField(out: ZeroableByteArrayOutputStream, name: String, value: String) {
        if (out.size > 0) out.writeByte('&'.code)
        writeUrlEncodedBytes(out, name.toByteArray(StandardCharsets.UTF_8))
        out.writeByte('='.code)
        writeUrlEncodedBytes(out, value.toByteArray(StandardCharsets.UTF_8))
    }

    private fun appendEncodedCharField(out: ZeroableByteArrayOutputStream, name: String, valueChars: CharArray) {
        if (out.size > 0) out.writeByte('&'.code)
        writeUrlEncodedBytes(out, name.toByteArray(StandardCharsets.UTF_8))
        out.writeByte('='.code)
        val encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(valueChars))
        try {
            if (encoded.hasArray()) {
                val start = encoded.arrayOffset() + encoded.position()
                writeUrlEncodedBytes(out, encoded.array(), start, encoded.remaining())
            } else {
                val copy = ByteArray(encoded.remaining())
                encoded.get(copy)
                try {
                    writeUrlEncodedBytes(out, copy)
                } finally {
                    VendorAuthKeySecurity.zeroBytes(copy)
                }
            }
        } finally {
            if (encoded.hasArray()) {
                VendorAuthKeySecurity.zeroBytes(encoded.array())
            }
        }
    }

    private fun writeUrlEncodedBytes(
        out: ZeroableByteArrayOutputStream,
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset,
    ) {
        for (i in offset until offset + length) {
            val b = bytes[i].toInt() and 0xFF
            when {
                b in 'A'.code..'Z'.code ||
                    b in 'a'.code..'z'.code ||
                    b in '0'.code..'9'.code ||
                    b == '-'.code || b == '_'.code || b == '.'.code || b == '*'.code -> out.writeByte(b)
                b == ' '.code -> out.writeByte('+'.code)
                else -> {
                    out.writeByte('%'.code)
                    out.writeByte(HEX_UPPER[b ushr 4].code)
                    out.writeByte(HEX_UPPER[b and 0x0F].code)
                }
            }
        }
    }

    companion object {
        private val AES_KEY = "xeNtBVqzDc6tuNTh".toByteArray(StandardCharsets.US_ASCII)
        private val AES_IV = "MAAAYAAAAAAAAABg".toByteArray(StandardCharsets.US_ASCII)
        private val CN_MOBILE_REGEX = Regex("^1[3-9]\\d{9}$")
        private val HEX_UPPER = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7',
            '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
        )

        private const val REDIRECT_URI =
            "https://s3-us-west-2.amazonaws.com/hm-registration/successsignin.html"
        private const val APP_NAME = "com.huami.midong"
        private const val APP_VERSION = "8.12.5"
        private const val APP_PLATFORM = "android_phone"
        private const val USER_AGENT = "Zepp/8.12.5 (Android 13)"
        private const val ZEPP_APP_ID = "425432909"
        private const val ZEPP_CHANNEL = "a100900101016"
        private const val ZEPP_CV = "151689_8.12.5"

        const val DEFAULT_GLOBAL_MIFIT_HOST = "api-mifit.zepp.com"
        const val DEFAULT_GLOBAL_ACCOUNT_HOST = "api-mifit-us2.zepp.com"
        const val DEFAULT_CN_MIFIT_HOST = "api-mifit-cn.huami.com"
        const val DEFAULT_CN_ACCOUNT_HOST = "account.huami.com"
    }
}
