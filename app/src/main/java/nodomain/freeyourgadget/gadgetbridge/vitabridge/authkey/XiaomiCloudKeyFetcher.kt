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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorAuthKeySecurity.UrlScope
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.io.IOException
import java.math.BigInteger
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Locale

/**
 * Direct official Xiaomi Cloud client for fetching pairing keys from Mi Fitness (`miothealth`)
 * and Mi Home (`xiaomiio`) via official QR login or password + captcha / isolated 2FA WebView.
 */
class XiaomiCloudKeyFetcher(
    private val transport: VendorHttpTransport,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val deviceId: String = generateDeviceId(),
    private val userAgent: String = DEFAULT_MOBILE_USER_AGENT,
) {
    enum class TargetService(
        val sid: String,
        val qs: String,
        val callback: String,
    ) {
        MI_FITNESS(
            sid = "miothealth",
            qs = "%3Fsid%3Dmiothealth%26_json%3Dtrue",
            callback = "https://sts-hlth.io.mi.com/healthapp/sts",
        ),
        MI_HOME(
            sid = "xiaomiio",
            qs = "%3Fsid%3Dxiaomiio%26_json%3Dtrue",
            callback = "https://sts.api.io.mi.com/sts",
        ),
    }

    private val miHomeApiUserAgent: String =
        "Android-14-1.0.0-Pixel-136-$deviceId APP/xiaomi.smarthome APPV/90500"

    private fun seedAccountCookies() {
        transport.setCookie(ACCOUNT_BASE, "deviceId", deviceId, "/")
    }

    /**
     * Initiates Xiaomi official QR / one-tap login for either [TargetService.MI_FITNESS] or
     * [TargetService.MI_HOME], explicitly supplying `sid`, `qs`, and `callback`.
     */
    suspend fun startQrLogin(
        service: TargetService,
        locale: String = "zh_CN",
    ): QrChallenge {
        seedAccountCookies()
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("account.xiaomi.com")
            .addPathSegments("longPolling/loginUrl")
            .addQueryParameter("_group", "DEFAULT")
            .addQueryParameter("_qrsize", "480")
            .addQueryParameter("qs", service.qs)
            .addQueryParameter("bizDeviceType", "")
            .addQueryParameter("callback", service.callback)
            .addQueryParameter("_hasLogo", "false")
            .addQueryParameter("theme", "")
            .addQueryParameter("type", "false")
            .addQueryParameter("sid", service.sid)
            .addQueryParameter("needTheme", "false")
            .addQueryParameter("showActiveX", "false")
            .addQueryParameter("serviceParam", "")
            .addQueryParameter("_locale", locale)
            .addQueryParameter("_dc", clockMs().toString())
            .build()

        val resp = executeChecked(
            VendorHttpRequest(
                url = url.toString(),
                scope = UrlScope.XIAOMI_AUTH,
                method = VendorHttpRequest.Method.GET,
                headers = defaultHeaders(),
            ),
        )
        if (resp.code == 429) throw VendorAuthException.RateLimited()
        val json = parseXiaomiJson(resp.bodyText)
        val code = json.optInt("code", -1)
        if (code != 0) {
            throw mapXiaomiError(resp.code, code)
        }
        val rawLoginUrl = json.optString("loginUrl", "").trim()
        val rawPollUrl = json.optString("lp", "").trim()
        if (rawLoginUrl.isEmpty() || rawPollUrl.isEmpty()) {
            throw VendorAuthException.UnexpectedResponse("Missing QR loginUrl or pollUrl")
        }
        val loginUrl = VendorAuthKeySecurity.requireAllowedUrl(rawLoginUrl, UrlScope.XIAOMI_AUTH).toString()
        val pollUrl = VendorAuthKeySecurity.requireAllowedUrl(rawPollUrl, UrlScope.XIAOMI_AUTH).toString()
        val timeoutSec = json.optInt("timeout", 300).coerceIn(30, 600)
        return QrChallenge(loginUrl = loginUrl, pollUrl = pollUrl, timeoutSec = timeoutSec)
    }

    /**
     * Long-polls [QrChallenge.pollUrl] (35s per request, immediately cancellable via coroutine)
     * until approved, expired, or refused, then completes STS token exchange.
     */
    suspend fun awaitQrApproval(
        challenge: QrChallenge,
        service: TargetService,
        isForeground: () -> Boolean = { true },
        resumeSignal: Flow<Unit>? = null,
        resumeGraceMs: Long = RESUME_INFLIGHT_GRACE_MS,
    ): XiaomiAuthSession {
        val validatedPollUrl = VendorAuthKeySecurity.requireAllowedUrl(challenge.pollUrl, UrlScope.XIAOMI_AUTH)
        val deadlineMs = clockMs() + challenge.timeoutSec.coerceIn(30, 600) * 1000L
        var retryDelayMs = 1_000L
        var consecutiveForegroundIoErrors = 0

        suspend fun waitBeforePollingAgain(resetBackoff: Boolean = false) {
            if (resetBackoff) retryDelayMs = 1_000L
            val remainingMs = deadlineMs - clockMs()
            if (remainingMs <= 0L) throw VendorAuthException.QrExpired()
            val waitMs = minOf(retryDelayMs, remainingMs)
            if (resumeSignal != null) {
                val resumed = withTimeoutOrNull(waitMs) {
                    resumeSignal.first()
                    true
                } ?: false
                if (resumed) {
                    retryDelayMs = 1_000L
                    return
                }
            } else {
                if (clockMs() + retryDelayMs >= deadlineMs) throw VendorAuthException.QrExpired()
                delay(waitMs)
            }
            retryDelayMs = (retryDelayMs * 2).coerceAtMost(8_000L)
        }

        while (clockMs() < deadlineMs) {
            currentCoroutineContext().ensureActive()
            val pollRequest = VendorHttpRequest(
                url = validatedPollUrl.toString(),
                scope = UrlScope.XIAOMI_AUTH,
                method = VendorHttpRequest.Method.GET,
                headers = defaultHeaders(),
                readTimeoutMs = QR_POLL_READ_TIMEOUT_MS,
            )
            val resp = try {
                executePollWithResumeRefresh(pollRequest, resumeSignal, resumeGraceMs)
            } catch (_: StalePollRefreshException) {
                currentCoroutineContext().ensureActive()
                LOG.debug("QR poll refreshed after foreground resume")
                retryDelayMs = 1_000L
                continue
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: SocketTimeoutException) {
                LOG.debug("QR poll timeout (foreground={})", isForeground())
                waitBeforePollingAgain()
                continue
            } catch (io: IOException) {
                val fg = isForeground()
                LOG.warn("QR poll IO failure (foreground={}, type={})", fg, io.javaClass.simpleName)
                if (!fg) {
                    // Android / OEM ROMs frequently abort background sockets while switching to Custom Tabs / Mi Home.
                    waitBeforePollingAgain()
                    continue
                }
                consecutiveForegroundIoErrors++
                if (consecutiveForegroundIoErrors > MAX_FOREGROUND_IO_RETRIES) {
                    throw VendorAuthException.NetworkError("Network error while waiting for QR approval", io)
                }
                waitBeforePollingAgain()
                continue
            }

            if (resp.code == 429) {
                LOG.warn("QR poll rate limited (HTTP 429)")
                throw VendorAuthException.RateLimited()
            }
            if (resp.code in TRANSIENT_POLL_HTTP_CODES) {
                consecutiveForegroundIoErrors = 0
                LOG.debug("QR poll transient HTTP {}", resp.code)
                waitBeforePollingAgain()
                continue
            }
            if (resp.bodyText.isBlank()) {
                consecutiveForegroundIoErrors = 0
                LOG.debug("QR poll blank body HTTP {}", resp.code)
                waitBeforePollingAgain()
                continue
            }
            consecutiveForegroundIoErrors = 0

            val json = parseXiaomiJson(resp.bodyText)
            val code = json.optInt("code", -1)
            if (code == 70022) {
                LOG.warn("QR poll rate limited (code=70022)")
                throw VendorAuthException.RateLimited()
            }
            if (code == 0) {
                LOG.debug("QR poll approved for sid={}", service.sid)
                val nonce = extractExactIntegerString(json, "nonce")
                val userId = extractExactIntegerString(json, "userId")
                val cUserId = json.optString("cUserId", "").trim()
                val ssecurity = json.optString("ssecurity", "").trim()
                    .ifEmpty { extractSsecurityFromExtensionPragma(resp) }
                val location = json.optString("location", "").trim()
                if (ssecurity.isEmpty() || location.isEmpty()) {
                    throw VendorAuthException.UnexpectedResponse("Missing ssecurity or STS location from QR response")
                }
                val seedCookies = mutableMapOf<String, String>()
                collectValidSetCookies(resp, validatedPollUrl, seedCookies)
                return exchangeServiceToken(
                    location = location,
                    nonce = nonce,
                    ssecurity = ssecurity,
                    initialUserId = userId,
                    initialCUserId = cUserId,
                    seedCookies = seedCookies,
                )
            }

            val desc = json.optString("desc", "").lowercase(Locale.ROOT)
            when {
                desc.contains("refus") || desc.contains("cancel") || desc.contains("reject") || code == 70020 ->
                    throw VendorAuthException.QrRefused()
                desc.contains("timeout") || desc.contains("expir") || code in setOf(70016, 87001, 20003) ->
                    throw VendorAuthException.QrExpired()
                else -> {
                    LOG.warn("QR poll unexpected code={}", code)
                    throw VendorAuthException.UnexpectedResponse()
                }
            }
        }
        throw VendorAuthException.QrExpired()
    }

    /**
     * Performs password login (or retries with a user-entered captcha code using [pending]).
     * Always wipes [passwordChars] in `finally`, and never passes `hash` in URL query parameters.
     */
    suspend fun startPasswordLogin(
        service: TargetService,
        username: String,
        passwordChars: CharArray,
        locale: String = "zh_CN",
        captchaCode: String? = null,
        pending: XiaomiPendingPasswordState? = null,
    ): XiaomiLoginStepResult {
        val activePending: XiaomiPendingPasswordState = if (pending != null) {
            VendorAuthKeySecurity.zeroChars(passwordChars)
            pending
        } else {
            val hash = try {
                XiaomiCloudCrypto.md5HexUpper(passwordChars)
            } finally {
                VendorAuthKeySecurity.zeroChars(passwordChars)
            }
            try {
                seedAccountCookies()
                val loginUrl = HttpUrl.Builder()
                    .scheme("https")
                    .host("account.xiaomi.com")
                    .addPathSegments("pass/serviceLogin")
                    .addQueryParameter("sid", service.sid)
                    .addQueryParameter("_json", "true")
                    .addQueryParameter("_locale", locale)
                    .build()
                val step1Resp = executeChecked(
                    VendorHttpRequest(
                        url = loginUrl.toString(),
                        scope = UrlScope.XIAOMI_AUTH,
                        method = VendorHttpRequest.Method.GET,
                        headers = defaultHeaders(),
                    ),
                )
                val step1Json = parseXiaomiJson(step1Resp.bodyText)
                // Note: code == 70016 is the normal unauthenticated state for /pass/serviceLogin.
                val sign = step1Json.optString("_sign", "").trim()
                val qs = step1Json.optString("qs", "").trim().ifEmpty { service.qs }
                val callback = step1Json.optString("callback", "").trim().ifEmpty { service.callback }
                if (sign.isEmpty()) {
                    throw VendorAuthException.UnexpectedResponse("Missing _sign from Xiaomi serviceLogin")
                }
                XiaomiPendingPasswordState(
                    username = username.trim(),
                    passwordHash = hash,
                    qs = qs,
                    sign = sign,
                    callback = callback,
                    sid = service.sid,
                    locale = locale,
                )
            } catch (t: Throwable) {
                VendorAuthKeySecurity.zeroChars(hash)
                throw t
            }
        }

        val formFields = mutableListOf(
            "qs" to activePending.qs,
            "sid" to activePending.sid,
            "_sign" to activePending.sign,
            "callback" to activePending.callback,
            "user" to activePending.username,
            "hash" to String(activePending.passwordHash),
            "_json" to "true",
            "_locale" to activePending.locale,
        )
        if (!captchaCode.isNullOrBlank()) {
            formFields += "captCode" to captchaCode.trim()
        }

        val auth2Url = "https://account.xiaomi.com/pass/serviceLoginAuth2"
        val step2Resp = try {
            executeChecked(
                VendorHttpRequest(
                    url = auth2Url,
                    scope = UrlScope.XIAOMI_AUTH,
                    method = VendorHttpRequest.Method.POST,
                    headers = defaultHeaders(),
                    formFields = formFields,
                ),
            )
        } catch (t: Throwable) {
            activePending.wipe()
            throw t
        }

        val json = try {
            parseXiaomiJson(step2Resp.bodyText)
        } catch (t: Throwable) {
            activePending.wipe()
            throw t
        }

        // Xiaomi may return both captchaUrl and a credential error. Credential errors must win,
        // otherwise an incorrect password is presented as an endless captcha loop.
        val code = json.optInt("code", -1)
        val captchaUrl = json.optString("captchaUrl", "").trim()
        if (captchaUrl.isNotEmpty() && code !in setOf(70016, 70002, 20003)) {
            val resolvedCaptcha = try {
                VendorAuthKeySecurity.resolveRedirectUrl(ACCOUNT_BASE_URL, captchaUrl, UrlScope.XIAOMI_AUTH)
            } catch (t: Throwable) {
                activePending.wipe()
                throw t
            }
            val imgResp = try {
                executeChecked(
                    VendorHttpRequest(
                        url = resolvedCaptcha.toString(),
                        scope = UrlScope.XIAOMI_AUTH,
                        method = VendorHttpRequest.Method.GET,
                        headers = defaultHeaders(),
                    ),
                )
            } catch (t: Throwable) {
                activePending.wipe()
                throw t
            }
            return XiaomiLoginStepResult.CaptchaRequired(
                imageBytes = imgResp.bodyBytes,
                pending = activePending,
                isRetry = !captchaCode.isNullOrBlank(),
            )
        }

        val notificationUrl = json.optString("notificationUrl", "").trim()
        if (notificationUrl.isNotEmpty()) {
            val resolvedNotif = try {
                VendorAuthKeySecurity.resolveRedirectUrl(ACCOUNT_BASE_URL, notificationUrl, UrlScope.XIAOMI_AUTH)
            } catch (t: Throwable) {
                activePending.wipe()
                throw t
            }
            val prefillCookies = transport.exportCookiesForUrl(ACCOUNT_BASE)
            return XiaomiLoginStepResult.TwoFactorRequired(
                notificationUrl = resolvedNotif.toString(),
                prefillCookies = prefillCookies,
                pending = activePending,
            )
        }

        val ssecurity = json.optString("ssecurity", "").trim()
            .ifEmpty { extractSsecurityFromExtensionPragma(step2Resp) }
        val location = json.optString("location", "").trim()
        if (ssecurity.isNotEmpty() && location.isNotEmpty()) {
            activePending.wipe()
            val nonce = extractExactIntegerString(json, "nonce")
            val userId = extractExactIntegerString(json, "userId")
            val cUserId = json.optString("cUserId", "").trim()
            val seedCookies = mutableMapOf<String, String>()
            collectValidSetCookies(step2Resp, auth2Url.toHttpUrl(), seedCookies)
            val session = exchangeServiceToken(
                location = location,
                nonce = nonce,
                ssecurity = ssecurity,
                initialUserId = userId,
                initialCUserId = cUserId,
                seedCookies = seedCookies,
            )
            return XiaomiLoginStepResult.Success(session)
        }

        activePending.wipe()
        throw mapXiaomiError(step2Resp.code, code)
    }

    /**
     * Completes 2FA after the isolated WebView intercepts `/identity/result/check` or `Auth2/end`.
     * [mergedCookiesByUrl] must include cookies from `https://account.xiaomi.com/`,
     * `https://account.xiaomi.com/identity/result/check`, and [interceptedUrl] (preserving
     * `Path=/identity` `identity_session`).
     */
    suspend fun completeTwoFactor(
        service: TargetService,
        interceptedUrl: String,
        mergedCookiesByUrl: List<Pair<String, String>>,
        pending: XiaomiPendingPasswordState,
    ): XiaomiAuthSession {
        try {
            val seedCookies = mutableMapOf<String, String>()
            for ((cookieUrl, cookieHeader) in mergedCookiesByUrl) {
                if (cookieHeader.isBlank()) continue
                transport.importCookieHeader(cookieUrl, cookieHeader)
                collectValidHeaderCookies(cookieHeader, seedCookies)
            }

            var currentUrl = VendorAuthKeySecurity.requireAllowedUrl(interceptedUrl, UrlScope.XIAOMI_AUTH)
            var capturedSsecurity = ""
            var capturedNonce = ""
            var stsUrl = ""

            var hop = 0
            while (hop <= VendorAuthKeySecurity.MAX_REDIRECT_HOPS && stsUrl.isEmpty()) {
                var resp = executeChecked(
                    VendorHttpRequest(
                        url = currentUrl.toString(),
                        scope = UrlScope.XIAOMI_AUTH,
                        method = VendorHttpRequest.Method.GET,
                        headers = defaultHeaders(),
                    ),
                )
                collectValidSetCookies(resp, currentUrl, seedCookies)
                if (capturedSsecurity.isEmpty()) {
                    capturedSsecurity = extractSsecurityFromExtensionPragma(resp)
                }

                // Auth2/end sometimes returns a 200 "Xiaomi Account - Tips" page requiring a second GET for the 302.
                if (resp.code == 200 && resp.bodyText.contains("Xiaomi Account - Tips")) {
                    resp = executeChecked(
                        VendorHttpRequest(
                            url = currentUrl.toString(),
                            scope = UrlScope.XIAOMI_AUTH,
                            method = VendorHttpRequest.Method.GET,
                            headers = defaultHeaders(),
                        ),
                    )
                    collectValidSetCookies(resp, currentUrl, seedCookies)
                    if (capturedSsecurity.isEmpty()) {
                        capturedSsecurity = extractSsecurityFromExtensionPragma(resp)
                    }
                }

                val loc = resp.header("Location")?.trim().orEmpty()
                if (resp.code in 300..399 && loc.isNotEmpty()) {
                    val resolved = currentUrl.resolve(loc)
                        ?: throw VendorAuthException.UntrustedRedirect("Invalid 2FA redirect location")
                    val resolvedStr = resolved.toString()
                    if (isStsEndpoint(resolved)) {
                        stsUrl = VendorAuthKeySecurity.requireAllowedUrl(resolvedStr, UrlScope.XIAOMI_STS).toString()
                        break
                    }
                    if (hop == VendorAuthKeySecurity.MAX_REDIRECT_HOPS) {
                        throw VendorAuthException.UntrustedRedirect("Too many 2FA redirects")
                    }
                    currentUrl = VendorAuthKeySecurity.requireAllowedUrl(resolvedStr, UrlScope.XIAOMI_AUTH)
                    hop++
                    continue
                }

                // Fallback: extract STS URL and/or JSON fields from 200 body.
                val body = resp.bodyText
                val maybeJson = runCatching { parseXiaomiJson(body) }.getOrNull()
                if (maybeJson != null) {
                    if (capturedSsecurity.isEmpty()) {
                        capturedSsecurity = maybeJson.optString("ssecurity", "").trim()
                    }
                    if (capturedNonce.isEmpty()) {
                        capturedNonce = extractExactIntegerString(maybeJson, "nonce")
                    }
                    val jUserId = extractExactIntegerString(maybeJson, "userId")
                    if (jUserId.isNotEmpty() && seedCookies["userId"].isNullOrEmpty()) {
                        seedCookies["userId"] = jUserId
                    }
                    val jCUserId = maybeJson.optString("cUserId", "").trim()
                    if (jCUserId.isNotEmpty() && seedCookies["cUserId"].isNullOrEmpty()) {
                        seedCookies["cUserId"] = jCUserId
                    }
                    val jLoc = maybeJson.optString("location", "").trim()
                    if (jLoc.isNotEmpty()) {
                        stsUrl = VendorAuthKeySecurity.requireAllowedUrl(jLoc, UrlScope.XIAOMI_STS).toString()
                        break
                    }
                }

                val match = STS_URL_REGEX.find(body.replace("\\/", "/").replace("&amp;", "&"))
                if (match != null) {
                    stsUrl = VendorAuthKeySecurity.requireAllowedUrl(match.value, UrlScope.XIAOMI_STS).toString()
                    break
                }
                break
            }

            if (capturedSsecurity.isEmpty() || stsUrl.isEmpty()) {
                throw VendorAuthException.UnexpectedResponse("Failed to complete 2FA STS handoff for ${service.sid}")
            }

            return exchangeServiceToken(
                location = stsUrl,
                nonce = capturedNonce,
                ssecurity = capturedSsecurity,
                initialUserId = seedCookies["userId"].orEmpty(),
                initialCUserId = seedCookies["cUserId"].orEmpty(),
                seedCookies = seedCookies,
            )
        } finally {
            pending.wipe()
        }
    }

    /**
     * Exchanges an STS callback URL for `serviceToken` / `yetAnotherServiceToken` / `cUserId` / `userId`,
     * manually following up to [VendorAuthKeySecurity.MAX_REDIRECT_HOPS] hops within [UrlScope.XIAOMI_STS]
     * and harvesting valid non-expired `Set-Cookie` headers on every hop.
     */
    internal suspend fun exchangeServiceToken(
        location: String,
        nonce: String,
        ssecurity: String,
        initialUserId: String = "",
        initialCUserId: String = "",
        seedCookies: Map<String, String> = emptyMap(),
    ): XiaomiAuthSession {
        var currentUrl = VendorAuthKeySecurity.requireAllowedUrl(location, UrlScope.XIAOMI_STS)
        if (nonce.isNotEmpty() && currentUrl.queryParameter("clientSign") == null) {
            val clientSign = XiaomiCloudCrypto.computeClientSign(nonce, ssecurity)
            currentUrl = currentUrl.newBuilder()
                .addQueryParameter("clientSign", clientSign)
                .build()
        }

        val captured = mutableMapOf<String, String>()
        for ((k, v) in seedCookies) {
            val clean = v.trim()
            if (clean.isNotEmpty() && !clean.equals("EXPIRED", ignoreCase = true)) {
                captured[k] = clean
            }
        }
        if (initialUserId.isNotBlank() && captured["userId"].isNullOrEmpty()) {
            captured["userId"] = initialUserId.trim()
        }
        if (initialCUserId.isNotBlank() && captured["cUserId"].isNullOrEmpty()) {
            captured["cUserId"] = initialCUserId.trim()
        }

        var hop = 0
        while (hop <= VendorAuthKeySecurity.MAX_REDIRECT_HOPS) {
            val resp = executeChecked(
                VendorHttpRequest(
                    url = currentUrl.toString(),
                    scope = UrlScope.XIAOMI_STS,
                    method = VendorHttpRequest.Method.GET,
                    headers = defaultHeaders(),
                ),
            )
            collectValidSetCookies(resp, currentUrl, captured)
            if (resp.code in 300..399) {
                val loc = resp.header("Location")?.trim().orEmpty()
                if (loc.isEmpty()) break
                if (hop == VendorAuthKeySecurity.MAX_REDIRECT_HOPS) {
                    throw VendorAuthException.UntrustedRedirect("Too many STS redirects")
                }
                currentUrl = VendorAuthKeySecurity.resolveRedirectUrl(currentUrl, loc, UrlScope.XIAOMI_STS)
                hop++
                continue
            }
            break
        }

        val serviceToken = captured["serviceToken"].orEmpty()
        if (serviceToken.isEmpty()) {
            throw VendorAuthException.UnexpectedResponse("Missing serviceToken after STS exchange")
        }
        return XiaomiAuthSession(
            userId = captured["userId"].orEmpty().ifEmpty { initialUserId.trim() },
            cUserId = captured["cUserId"].orEmpty().ifEmpty { initialCUserId.trim() },
            ssecurity = ssecurity,
            serviceToken = serviceToken,
            yetAnotherServiceToken = captured["yetAnotherServiceToken"].orEmpty(),
        )
    }

    /**
     * Fetches paired wearable keys from Mi Fitness (`hlth.io.mi.com`).
     * When [preferredRegion] is null and the default endpoint returns no devices, probes international
     * regions (`de`, `sg`, `us`, `ru`, `i2`) and returns on the first non-empty hit.
     */
    suspend fun fetchMiFitnessDevices(
        session: XiaomiAuthSession,
        preferredRegion: MiFitnessRegion? = null,
    ): List<FetchedDeviceKey> {
        val regions = if (preferredRegion != null) {
            listOf(preferredRegion)
        } else {
            listOf(MiFitnessRegion.DEFAULT) + MiFitnessRegion.FALLBACK_INTERNATIONAL_REGIONS
        }

        val cookieHeader = buildList {
            if (session.cUserId.isNotEmpty()) add("cUserId=${session.cUserId}")
            if (session.userId.isNotEmpty()) add("userId=${session.userId}")
            add("serviceToken=${session.serviceToken}")
        }.joinToString("; ")

        var lastError: Throwable? = null
        for (region in regions) {
            val path = "/app/v1/source/get_source_list"
            val url = "https://${region.host}$path"
            val nonce = XiaomiCloudCrypto.generateNonce(nowMs = clockMs())
            val dataJson = JSONObject()
                .put("page_size", 50)
                .put("status", 1)
                .toString()
            val encrypted = XiaomiCloudCrypto.encryptParams(
                method = "POST",
                signingPath = XiaomiCloudCrypto.computeSigningPath(path, ""),
                params = mapOf("data" to dataJson),
                nonceBase64 = nonce,
                ssecurityBase64 = session.ssecurity,
                includeSsecurityParam = false,
                resetCipherPerParam = false,
            )

            val resp = try {
                executeChecked(
                    VendorHttpRequest(
                        url = url,
                        scope = UrlScope.XIAOMI_API,
                        method = VendorHttpRequest.Method.POST,
                        headers = defaultHeaders() + mapOf("Cookie" to cookieHeader),
                        formFields = encrypted.entries.map { it.key to it.value },
                    ),
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Throwable) {
                if (preferredRegion != null) throw e
                lastError = e
                continue
            }

            if (resp.code == 401 || resp.code == 403) {
                throw VendorAuthException.InvalidCredentials("Mi Fitness session rejected")
            }
            if (resp.code == 429) {
                throw VendorAuthException.RateLimited()
            }
            if (resp.code !in 200..299 || resp.bodyText.isBlank()) {
                if (preferredRegion != null) {
                    throw VendorAuthException.UnexpectedResponse("Mi Fitness API HTTP ${resp.code}")
                }
                continue
            }

            val decrypted = try {
                XiaomiCloudCrypto.decryptResponse(resp.bodyText, nonce, session.ssecurity)
            } catch (e: Throwable) {
                if (preferredRegion != null) throw e
                lastError = e
                continue
            }

            val parsed = parseMiFitnessDeviceList(decrypted)
            if (parsed.isNotEmpty()) {
                return parsed
            }
        }
        if (lastError != null && preferredRegion != null) throw lastError
        return emptyList()
    }

    /**
     * Fetches BLE beacon keys (bindkeys) from Mi Home (`api.io.mi.com`) across own and shared homes.
     */
    suspend fun fetchMiHomeDevices(
        session: XiaomiAuthSession,
        region: MiHomeRegion = MiHomeRegion.CN,
        targetMac: String? = null,
    ): List<FetchedDeviceKey> {
        // Avoid silent multi-region fan-out right after login to reduce risk-control triggers.
        val effectiveRegion = if (region == MiHomeRegion.AUTO) MiHomeRegion.CN else region
        val targeted = VendorAuthKeyMatcher.normalizeMac(targetMac).isNotEmpty()
        return fetchMiHomeRegion(session, effectiveRegion, targetMac, onlyTarget = region == MiHomeRegion.AUTO && targeted)
    }

    private suspend fun fetchMiHomeRegion(
        session: XiaomiAuthSession,
        region: MiHomeRegion,
        targetMac: String?,
        onlyTarget: Boolean,
    ): List<FetchedDeviceKey> {
        val host = if (region == MiHomeRegion.CN) "api.io.mi.com" else "${region.id}.api.io.mi.com"
        val homes = linkedSetOf<Pair<Long, Long>>() // (homeId, homeOwner)

        val ownResp = callMiHomeApi(
            host = host,
            session = session,
            endpointPath = "/v2/homeroom/gethome",
            dataJson = JSONObject()
                .put("fg", true)
                .put("fetch_share", true)
                .put("fetch_share_dev", true)
                .put("limit", 300)
                .put("app_ver", 7)
                .toString(),
        )
        val ownList = ownResp.optJSONObject("result")?.optJSONArray("homelist")
        if (ownList != null) {
            for (i in 0 until ownList.length()) {
                val item = ownList.optJSONObject(i) ?: continue
                val homeId = extractLong(item, "id") ?: continue
                val owner = extractLong(item, "uid") ?: session.userId.toLongOrNull() ?: continue
                homes.add(homeId to owner)
            }
        }

        // Also query shared families via get_device_cnt.
        val shareResp = try {
            callMiHomeApi(
                host = host,
                session = session,
                endpointPath = "/v2/user/get_device_cnt",
                dataJson = JSONObject()
                    .put("fetch_own", true)
                    .put("fetch_share", true)
                    .put("fetch_share_dev", true)
                    .put("limit", 300)
                    .toString(),
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        }
        val shareFamilies = shareResp?.optJSONObject("result")
            ?.optJSONObject("share")
            ?.optJSONArray("share_family")
        if (shareFamilies != null) {
            for (i in 0 until shareFamilies.length()) {
                val fam = shareFamilies.optJSONObject(i) ?: continue
                val homeId = extractLong(fam, "home_id") ?: continue
                val owner = extractLong(fam, "home_owner") ?: continue
                homes.add(homeId to owner)
            }
        }

        val candidatesByDid = linkedMapOf<String, MiHomeDeviceCandidate>()
        for ((homeId, homeOwner) in homes.take(MAX_MI_HOME_HOMES)) {
            val devPayload = JSONObject()
                .put("home_owner", homeOwner) // Must stay JSON Long numeric
                .put("home_id", homeId)       // Must stay JSON Long numeric
                .put("limit", 200)
                .put("get_split_device", true)
                .put("support_smart_home", true)
                .toString()
            val devResp = try {
                callMiHomeApi(
                    host = host,
                    session = session,
                    endpointPath = "/v2/home/home_device_list",
                    dataJson = devPayload,
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                continue
            }
            val devArray = devResp.optJSONObject("result")?.optJSONArray("device_info") ?: continue
            for (i in 0 until devArray.length()) {
                val dev = devArray.optJSONObject(i) ?: continue
                val did = dev.optString("did", "").trim()
                val mac = dev.optString("mac", "").trim()
                if (did.isEmpty() || mac.isEmpty()) continue
                if (did !in candidatesByDid) {
                    candidatesByDid[did] = MiHomeDeviceCandidate(
                        did = did,
                        name = dev.optString("name", "").trim().ifEmpty {
                            dev.optString("model", "").trim().ifEmpty { "Xiaomi BLE Device" }
                        },
                        mac = mac,
                        model = dev.optString("model", "").trim().ifEmpty { null },
                        isOnline = dev.optBoolean("isOnline", true),
                    )
                }
            }
        }

        val normalizedTarget = VendorAuthKeyMatcher.normalizeMac(targetMac)
        val exactTargets = candidatesByDid.values.filter {
            normalizedTarget.isNotEmpty() && VendorAuthKeyMatcher.normalizeMac(it.mac) == normalizedTarget
        }
        val otherBle = candidatesByDid.values.filter { cand ->
            cand !in exactTargets && cand.did.contains("blt", ignoreCase = true)
        }
        val toQuery = (if (onlyTarget) exactTargets else exactTargets + otherBle).take(MAX_MI_HOME_BLE_QUERIES)

        val results = mutableListOf<FetchedDeviceKey>()
        for (cand in toQuery) {
            val keyResp = try {
                callMiHomeApi(
                    host = host,
                    session = session,
                    endpointPath = "/v2/device/blt_get_beaconkey",
                    dataJson = JSONObject()
                        .put("did", cand.did)
                        .put("pdid", 1)
                        .toString(),
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                continue
            }
            val beaconKey = keyResp.optJSONObject("result")?.optString("beaconkey", "")?.trim().orEmpty()
            if (VendorAuthKeySecurity.isValid32HexKey(beaconKey)) {
                results += FetchedDeviceKey(
                    provider = AuthKeyProvider.MI_HOME,
                    name = cand.name,
                    mac = cand.mac,
                    authKey = VendorAuthKeySecurity.normalize32HexLower(beaconKey),
                    isActive = cand.isOnline,
                    model = cand.model,
                )
                if (onlyTarget) return results
            }
        }
        return results
    }

    private suspend fun callMiHomeApi(
        host: String,
        session: XiaomiAuthSession,
        endpointPath: String,
        dataJson: String,
    ): JSONObject {
        val fullPath = "/app$endpointPath"
        val url = "https://$host$fullPath"
        val nonce = XiaomiCloudCrypto.generateNonce(nowMs = clockMs())
        val encrypted = XiaomiCloudCrypto.encryptParams(
            method = "POST",
            signingPath = XiaomiCloudCrypto.computeSigningPath(fullPath, "/app/"),
            params = mapOf("data" to dataJson),
            nonceBase64 = nonce,
            ssecurityBase64 = session.ssecurity,
            includeSsecurityParam = true,
            resetCipherPerParam = true,
        )
        val cookieHeader = buildList {
            if (session.userId.isNotEmpty()) add("userId=${session.userId}")
            if (session.cUserId.isNotEmpty()) add("cUserId=${session.cUserId}")
            add("serviceToken=${session.serviceToken}")
            if (session.yetAnotherServiceToken.isNotEmpty()) {
                add("yetAnotherServiceToken=${session.yetAnotherServiceToken}")
            }
        }.joinToString("; ")

        val resp = executeChecked(
            VendorHttpRequest(
                url = url,
                scope = UrlScope.XIAOMI_API,
                method = VendorHttpRequest.Method.POST,
                headers = mapOf(
                    "User-Agent" to miHomeApiUserAgent,
                    "Cookie" to cookieHeader,
                    "MIOT-ENCRYPT-ALGORITHM" to "ENCRYPT-RC4",
                    "x-xiaomi-protocal-flag-cli" to "PROTOCAL-HTTP2",
                ),
                formFields = encrypted.entries.map { it.key to it.value },
            ),
        )
        if (resp.code == 401 || resp.code == 403) {
            throw VendorAuthException.InvalidCredentials("Mi Home session rejected")
        }
        if (resp.code == 429) {
            throw VendorAuthException.RateLimited()
        }
        if (resp.code !in 200..299 || resp.bodyText.isBlank()) {
            throw VendorAuthException.UnexpectedResponse("Mi Home API HTTP ${resp.code}")
        }
        val plain = XiaomiCloudCrypto.decryptResponse(resp.bodyText, nonce, session.ssecurity)
        return try {
            JSONObject(plain)
        } catch (e: Exception) {
            throw VendorAuthException.UnexpectedResponse("Malformed Mi Home JSON response", e)
        }
    }

    private fun parseMiFitnessDeviceList(plainJson: String): List<FetchedDeviceKey> {
        val root = try {
            JSONObject(plainJson)
        } catch (e: Exception) {
            throw VendorAuthException.UnexpectedResponse("Malformed Mi Fitness JSON response", e)
        }
        val list: JSONArray = root.optJSONObject("result")?.optJSONArray("list") ?: return emptyList()
        val out = mutableListOf<FetchedDeviceKey>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val detail = extractDetailObject(item)
            val rawKey = listOf(
                detail?.optString("auth_key", ""),
                detail?.optString("encryptKey", ""),
                detail?.optString("bind_key", ""),
                item.optString("auth_key", ""),
                item.optString("encryptKey", ""),
                item.optString("bind_key", ""),
            ).firstOrNull { VendorAuthKeySecurity.isValidMiFitnessKey(it) }?.trim() ?: continue

            val formattedKey = if (VendorAuthKeySecurity.isValid32HexKey(rawKey)) {
                VendorAuthKeySecurity.normalize32HexLower(rawKey)
            } else {
                rawKey
            }
            val mac = detail?.optString("mac", "").orEmpty()
                .ifBlank { item.optString("mac", "") }
                .ifBlank { detail?.optString("address", "").orEmpty() }
                .trim()
            val model = item.optString("model", "").trim()
                .ifEmpty { detail?.optString("model", "").orEmpty().trim() }
                .ifEmpty { null }
            val name = item.optString("name", "").trim()
                .ifEmpty { detail?.optString("name", "").orEmpty().trim() }
                .ifEmpty { model ?: "Xiaomi Wearable" }
            val isActive = item.optInt("status", 1) == 1
            out += FetchedDeviceKey(
                provider = AuthKeyProvider.MI_FITNESS,
                name = name,
                mac = mac,
                authKey = formattedKey,
                isActive = isActive,
                model = model,
            )
        }
        return out
    }

    private fun extractDetailObject(item: JSONObject): JSONObject? {
        val raw = item.opt("detail") ?: return null
        return when (raw) {
            is JSONObject -> raw
            is String -> raw.trim().takeIf { it.startsWith("{") }?.let {
                runCatching { JSONObject(it) }.getOrNull()
            }
            else -> null
        }
    }

    private suspend fun executePollWithResumeRefresh(
        request: VendorHttpRequest,
        resumeSignal: Flow<Unit>?,
        resumeGraceMs: Long,
    ): VendorHttpResponse {
        if (resumeSignal == null) {
            return transport.execute(request)
        }
        return coroutineScope {
            val pollJob = async { transport.execute(request) }
            val watcher = launch {
                resumeSignal.first()
                if (resumeGraceMs > 0L) {
                    delay(resumeGraceMs)
                }
                pollJob.cancel(StalePollRefreshException())
            }
            try {
                pollJob.await()
            } finally {
                watcher.cancel()
            }
        }
    }

    private class StalePollRefreshException : CancellationException("Refresh stalled QR poll after resume")

    private suspend fun executeChecked(request: VendorHttpRequest): VendorHttpResponse {
        return try {
            transport.execute(request)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (auth: VendorAuthException) {
            throw auth
        } catch (io: IOException) {
            throw VendorAuthException.NetworkError("Network request failed", io)
        }
    }

    private fun parseXiaomiJson(raw: String): JSONObject {
        val cleaned = VendorAuthKeySecurity.stripXiaomiJsonPrefix(raw)
        return try {
            JSONObject(cleaned)
        } catch (e: Exception) {
            throw VendorAuthException.UnexpectedResponse("Malformed Xiaomi JSON response", e)
        }
    }

    private fun extractSsecurityFromExtensionPragma(resp: VendorHttpResponse): String {
        val header = resp.header("extension-pragma")?.trim().orEmpty()
        if (header.isEmpty()) return ""
        return runCatching { JSONObject(header).optString("ssecurity", "").trim() }.getOrDefault("")
    }

    /**
     * Parses every `Set-Cookie` header using `okhttp3.Cookie.parse` and strictly ignores cleanup headers
     * (`Max-Age=0`, `expiresAt <= now`, blank values, or `"EXPIRED"` case-insensitively) so captured
     * tokens are never overwritten by Xiaomi's cleanup headers.
     */
    private fun collectValidSetCookies(
        resp: VendorHttpResponse,
        url: HttpUrl,
        target: MutableMap<String, String>,
    ) {
        val now = System.currentTimeMillis()
        for (raw in resp.headers("Set-Cookie")) {
            if (ZERO_MAX_AGE_REGEX.containsMatchIn(raw)) continue
            val parsed = Cookie.parse(url, raw) ?: continue
            if (parsed.expiresAt <= now) continue
            val value = parsed.value.trim()
            if (value.isEmpty() || value.equals("EXPIRED", ignoreCase = true)) continue
            if (parsed.name in SESSION_COOKIE_NAMES) {
                target[parsed.name] = value
            }
        }
    }

    private fun collectValidHeaderCookies(cookieHeader: String, target: MutableMap<String, String>) {
        for (pair in cookieHeader.split(';')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim()
            if (name !in SESSION_COOKIE_NAMES) continue
            if (value.isEmpty() || value.equals("EXPIRED", ignoreCase = true)) continue
            target[name] = value
        }
    }

    private fun isStsEndpoint(url: HttpUrl): Boolean {
        val host = url.host.lowercase(Locale.ROOT)
        if (host == "account.xiaomi.com" || host.endsWith(".account.xiaomi.com")) {
            return false
        }
        return VendorAuthKeySecurity.isAllowedHost(host, UrlScope.XIAOMI_STS)
    }

    private fun extractExactIntegerString(json: JSONObject, key: String): String {
        val raw = json.opt(key) ?: return ""
        return when (raw) {
            is Long -> raw.toString()
            is Int -> raw.toString()
            is BigInteger -> raw.toString()
            is Number -> raw.toLong().toString()
            is String -> raw.trim()
            else -> ""
        }
    }

    private fun extractLong(json: JSONObject, key: String): Long? {
        val raw = json.opt(key) ?: return null
        return when (raw) {
            is Long -> raw
            is Int -> raw.toLong()
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull()
            else -> null
        }
    }

    private fun mapXiaomiError(httpCode: Int, xiaomiCode: Int): VendorAuthException = when {
        httpCode == 429 || xiaomiCode == 70022 -> VendorAuthException.RateLimited()
        xiaomiCode == 87001 -> VendorAuthException.CaptchaInvalid()
        xiaomiCode in setOf(70016, 70002, 20003) -> VendorAuthException.InvalidCredentials()
        else -> VendorAuthException.UnexpectedResponse("Xiaomi auth error code=$xiaomiCode http=$httpCode")
    }

    private fun defaultHeaders(): Map<String, String> = mapOf(
        "User-Agent" to userAgent,
    )

    private data class MiHomeDeviceCandidate(
        val did: String,
        val name: String,
        val mac: String,
        val model: String?,
        val isOnline: Boolean,
    )

    companion object {
        private val LOG = LoggerFactory.getLogger(XiaomiCloudKeyFetcher::class.java)
        private const val ACCOUNT_BASE = "https://account.xiaomi.com/"
        private val ACCOUNT_BASE_URL = ACCOUNT_BASE.toHttpUrl()
        private const val QR_POLL_READ_TIMEOUT_MS = 35_000L
        internal const val RESUME_INFLIGHT_GRACE_MS = 2_500L
        private const val MAX_FOREGROUND_IO_RETRIES = 4
        private const val MAX_MI_HOME_HOMES = 5
        private const val MAX_MI_HOME_BLE_QUERIES = 15
        private val TRANSIENT_POLL_HTTP_CODES = setOf(408, 502, 503, 504)

        const val DEFAULT_MOBILE_USER_AGENT: String =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val SESSION_COOKIE_NAMES = setOf(
            "serviceToken",
            "yetAnotherServiceToken",
            "cUserId",
            "userId",
        )

        private val ZERO_MAX_AGE_REGEX = Regex("""(?i)(?:^|;\s*)Max-Age\s*=\s*-?0+(?:\s*;|$)""")

        private val STS_URL_REGEX = Regex(
            """https://(?:sts-hlth\.io\.mi\.com|sts\.hlth\.io\.mi\.com|sts\.api\.io\.mi\.com|[A-Za-z0-9-]+\.sts(?:-hlth)?\.io\.mi\.com|[A-Za-z0-9-]+\.sts\.api\.io\.mi\.com)[^\s"'<>]+""",
        )

        fun generateDeviceId(): String {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
            val rnd = SecureRandom()
            return buildString(16) {
                repeat(16) { append(alphabet[rnd.nextInt(alphabet.length)]) }
            }
        }
    }
}
