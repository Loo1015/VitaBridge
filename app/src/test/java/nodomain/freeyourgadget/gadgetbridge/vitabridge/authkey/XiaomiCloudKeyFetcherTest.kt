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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

class XiaomiCloudKeyFetcherTest {

    private class FakeTransport(
        private val handler: suspend (VendorHttpRequest) -> VendorHttpResponse,
    ) : VendorHttpTransport {
        val requests = mutableListOf<VendorHttpRequest>()
        val importedCookies = mutableListOf<Pair<String, String>>()
        val jar = InMemoryVendorCookieJar()

        override suspend fun execute(request: VendorHttpRequest): VendorHttpResponse {
            VendorAuthKeySecurity.requireAllowedUrl(request.url, request.scope)
            requests += request
            return handler(request)
        }

        override fun exportCookiesForUrl(url: String): List<VendorCookie> = jar.exportForUrl(url)

        override fun importCookieHeader(url: String, cookieHeader: String) {
            importedCookies += url to cookieHeader
            jar.importCookieHeader(url, cookieHeader)
        }

        override fun setCookie(url: String, name: String, value: String, path: String) {
            jar.setCookie(url, name, value, path)
        }

        override fun clearCookies() {
            jar.clear()
        }
    }

    private fun encryptXiaomiResponse(plainJson: String, nonceB64: String, ssecB64: String): ByteArray {
        val rc4Key = XiaomiCloudCrypto.deriveRc4Key(ssecB64, nonceB64)
        val enc = XiaomiCloudCrypto.encodeBase64(
            XiaomiCloudCrypto.makeRc4Drop1024(rc4Key).process(plainJson.toByteArray(StandardCharsets.UTF_8)),
        )
        return enc.toByteArray(StandardCharsets.UTF_8)
    }

    @Test
    fun miFitnessQrLoginRetriesTimeoutHandlesNegativeNonceFiltersExpiredSetCookieAndProbesInternational() = runTest {
        val ssecurity = XiaomiCloudCrypto.encodeBase64("0123456789abcdef".toByteArray(StandardCharsets.UTF_8))
        val negativeNonce = "-7498213049812345678"
        var pollAttempts = 0
        var now = 1_700_000_000_000L

        lateinit var transport: FakeTransport
        transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            when {
                url.encodedPath == "/longPolling/loginUrl" -> {
                    assertEquals("miothealth", url.queryParameter("sid"))
                    assertEquals("%3Fsid%3Dmiothealth%26_json%3Dtrue", url.queryParameter("qs"))
                    assertEquals("https://sts-hlth.io.mi.com/healthapp/sts", url.queryParameter("callback"))
                    VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = (
                            """&&&START&&&{"code":0,"loginUrl":"https://account.xiaomi.com/fe/service/login/qrcode?ticket=T1",""" +
                                """"lp":"https://ak.lp.account.xiaomi.com/lp/s?id=P1","timeout":120}"""
                            ).toByteArray(StandardCharsets.UTF_8),
                    )
                }

                url.host == "ak.lp.account.xiaomi.com" -> {
                    pollAttempts++
                    if (pollAttempts == 1) {
                        now += 35_000L
                        throw SocketTimeoutException("poll window timeout")
                    }
                    VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = (
                            """&&&START&&&{"code":0,"userId":123456789,"cUserId":"CUID_OK",""" +
                                """"nonce":$negativeNonce,"ssecurity":"$ssecurity",""" +
                                """"location":"https://sts-hlth.io.mi.com/healthapp/sts?d=1&followup=https%3A%2F%2Fhlth.io.mi.com"}"""
                            ).toByteArray(StandardCharsets.UTF_8),
                    )
                }

                url.host == "sts-hlth.io.mi.com" && url.queryParameter("step") == null -> {
                    val expectedSign = XiaomiCloudCrypto.computeClientSign(negativeNonce, ssecurity)
                    assertEquals(expectedSign, url.queryParameter("clientSign"))
                    assertEquals(1, url.queryParameterValues("clientSign").size)
                    VendorHttpResponse(
                        code = 302,
                        headers = mapOf(
                            "Location" to listOf("/healthapp/sts?step=2"),
                            "Set-Cookie" to listOf(
                                "serviceToken=VALID_SVC_TOKEN; Path=/; Secure",
                                "cUserId=VALID_CUSER; Path=/; Secure",
                            ),
                        ),
                        bodyBytes = ByteArray(0),
                    )
                }

                url.host == "sts-hlth.io.mi.com" && url.queryParameter("step") == "2" -> {
                    // Xiaomi sends EXPIRED / Max-Age=0 cleanup headers that must NOT overwrite valid tokens.
                    VendorHttpResponse(
                        code = 200,
                        headers = mapOf(
                            "Set-Cookie" to listOf(
                                "serviceToken=EXPIRED; Max-Age=0; Path=/",
                                "cUserId=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/",
                            ),
                        ),
                        bodyBytes = "ok".toByteArray(StandardCharsets.UTF_8),
                    )
                }

                url.host == "hlth.io.mi.com" && url.encodedPath == "/app/v1/source/get_source_list" -> {
                    val nonce = req.formFields.orEmpty().first { it.first == "_nonce" }.second
                    assertTrue(req.headers["Cookie"].orEmpty().contains("serviceToken=VALID_SVC_TOKEN"))
                    assertTrue(req.headers["Cookie"].orEmpty().contains("cUserId=VALID_CUSER"))
                    VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = encryptXiaomiResponse("""{"code":0,"result":{"list":[]}}""", nonce, ssecurity),
                    )
                }

                url.host == "de.hlth.io.mi.com" && url.encodedPath == "/app/v1/source/get_source_list" -> {
                    val nonce = req.formFields.orEmpty().first { it.first == "_nonce" }.second
                    val detailJsonString = JSONObject()
                        .put("mac", "22:33:44:55:66:77")
                        .put("auth_key", "0") // Sentinel must be skipped in favor of encryptKey.
                        .put("encryptKey", "1234567890")
                        .toString()
                    val payload = JSONObject().put(
                        "result",
                        JSONObject().put(
                            "list",
                            org.json.JSONArray()
                                .put(
                                    JSONObject()
                                        .put("name", "Mi Band 8")
                                        .put("model", "miwear.watch.n66")
                                        .put("status", 1)
                                        .put(
                                            "detail",
                                            JSONObject()
                                                .put("mac", "AA:BB:CC:DD:EE:FF")
                                                .put("auth_key", "0123456789ABCDEF0123456789ABCDEF"),
                                        ),
                                )
                                .put(
                                    JSONObject()
                                        .put("name", "Mi Band Legacy")
                                        .put("status", 1)
                                        .put("detail", detailJsonString),
                                )
                                .put(
                                    JSONObject()
                                        .put("name", "Bogus Short Key")
                                        .put("status", 1)
                                        .put("detail", JSONObject().put("mac", "00:11:22:33:44:55").put("auth_key", "1")),
                                ),
                        ),
                    ).toString()
                    VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = encryptXiaomiResponse(payload, nonce, ssecurity),
                    )
                }

                else -> error("Unexpected request: ${req.url}")
            }
        }

        val fetcher = XiaomiCloudKeyFetcher(
            transport = transport,
            clockMs = { now },
            deviceId = "STABLEDEVICEID01",
        )
        val challenge = fetcher.startQrLogin(XiaomiCloudKeyFetcher.TargetService.MI_FITNESS, "zh_CN")
        assertTrue(challenge.pollUrl.startsWith("https://ak.lp.account.xiaomi.com/"))
        val loginReq = transport.requests.first { it.url.contains("/longPolling/loginUrl") }
        assertEquals("", loginReq.url.toHttpUrl().queryParameter("serviceParam"))
        assertEquals(XiaomiCloudKeyFetcher.DEFAULT_MOBILE_USER_AGENT, loginReq.headers["User-Agent"])
        assertFalse(loginReq.headers["User-Agent"].orEmpty().contains("ONEPLUS A3010"))
        assertFalse(loginReq.headers["User-Agent"].orEmpty().contains("APPV/62830"))
        assertEquals("STABLEDEVICEID01", transport.jar.exportForUrl("https://account.xiaomi.com/").firstOrNull { it.name == "deviceId" }?.value)

        val session = fetcher.awaitQrApproval(challenge, XiaomiCloudKeyFetcher.TargetService.MI_FITNESS)
        assertEquals(2, pollAttempts)
        assertEquals("VALID_SVC_TOKEN", session.serviceToken)
        assertEquals("VALID_CUSER", session.cUserId)

        // Default null region must NOT fan out across international hosts.
        val defaultDevices = fetcher.fetchMiFitnessDevices(session, preferredRegion = null)
        assertTrue(defaultDevices.isEmpty())

        // Explicitly selecting DE queries de.hlth.io.mi.com and parses both valid keys.
        val devices = fetcher.fetchMiFitnessDevices(session, preferredRegion = MiFitnessRegion.DE)
        assertEquals(2, devices.size)
        assertEquals("Mi Band 8", devices[0].name)
        assertEquals("0123456789abcdef0123456789abcdef", devices[0].authKey)
        assertEquals("Mi Band Legacy", devices[1].name)
        assertEquals("1234567890", devices[1].authKey)
    }

    @Test
    fun emptyApprovalResponsesBackOffAndRateLimitStopsPolling() = runTest {
        val challenge = QrChallenge("https://account.xiaomi.com/", "https://lp.account.xiaomi.com/lp/s", 120)
        for (limit in listOf(
            VendorHttpResponse(429, emptyMap(), ByteArray(0)),
            VendorHttpResponse(200, emptyMap(), """{"code":70022}""".toByteArray()),
        )) {
            val started = testScheduler.currentTime
            val attempts = mutableListOf<Long>()
            val fake = FakeTransport {
                attempts.add(testScheduler.currentTime - started)
                when (attempts.size) {
                    1 -> VendorHttpResponse(200, emptyMap(), ByteArray(0))
                    2 -> VendorHttpResponse(504, emptyMap(), ByteArray(0))
                    3 -> limit
                    else -> error("Poll restarted after a rate limit")
                }
            }
            try {
                XiaomiCloudKeyFetcher(fake).awaitQrApproval(challenge, XiaomiCloudKeyFetcher.TargetService.MI_HOME)
                error("Expected rate limit")
            } catch (_: VendorAuthException.RateLimited) {
                assertEquals(listOf(0L, 1_000L, 3_000L), attempts)
            }
        }
    }

    @Test
    fun qrPollingCancellationPropagatesImmediatelyToTransport() = runTest {
        var underlyingCancelled = false
        val transport = FakeTransport {
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { underlyingCancelled = true }
            }
        }
        val fetcher = XiaomiCloudKeyFetcher(transport)
        val challenge = QrChallenge(
            loginUrl = "https://account.xiaomi.com/fe/service/login/qrcode?t=1",
            pollUrl = "https://ak.lp.account.xiaomi.com/lp/s?id=cancel",
            timeoutSec = 120,
        )
        val job = async {
            fetcher.awaitQrApproval(challenge, XiaomiCloudKeyFetcher.TargetService.MI_FITNESS)
        }
        testScheduler.runCurrent()
        job.cancelAndJoin()
        assertTrue("Cancelling QR poll coroutine must cancel underlying transport call", underlyingCancelled)
    }

    @Test
    fun passwordLoginHandles70016CaptchaPriorityAndTwoFactorIdentitySessionAndTipsDoubleGet() = runTest {
        val ssecurity = XiaomiCloudCrypto.encodeBase64("fedcba9876543210".toByteArray(StandardCharsets.UTF_8))
        var auth2Calls = 0
        var endCalls = 0

        lateinit var transport: FakeTransport
        transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            when {
                url.encodedPath == "/pass/serviceLogin" -> {
                    // code=70016 is normal unauthenticated response.
                    VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = (
                            """&&&START&&&{"code":70016,"_sign":"SIGN_ABC","qs":"%3Fsid%3Dmiothealth%26_json%3Dtrue",""" +
                                """"callback":"https://sts-hlth.io.mi.com/healthapp/sts"}"""
                            ).toByteArray(StandardCharsets.UTF_8),
                    )
                }

                url.encodedPath == "/pass/serviceLoginAuth2" -> {
                    // hash MUST be in POST form body, NEVER in URL query.
                    assertFalse("hash must never appear in URL", req.url.contains("hash="))
                    val form = req.formFields.orEmpty().toMap()
                    assertNotNull(form["hash"])
                    auth2Calls++
                    if (auth2Calls == 1) {
                        // captchaUrl takes priority over non-zero error code.
                        VendorHttpResponse(
                            code = 200,
                            headers = emptyMap(),
                            bodyBytes = """&&&START&&&{"code":87001,"captchaUrl":"/pass/getCode?icodeType=login"}"""
                                .toByteArray(StandardCharsets.UTF_8),
                        )
                    } else {
                        assertEquals("ABCD", form["captCode"])
                        VendorHttpResponse(
                            code = 200,
                            headers = emptyMap(),
                            bodyBytes = """&&&START&&&{"code":0,"notificationUrl":"https://account.xiaomi.com/identity/authStart?context=ctx1"}"""
                                .toByteArray(StandardCharsets.UTF_8),
                        )
                    }
                }

                url.encodedPath == "/pass/getCode" -> {
                    VendorHttpResponse(code = 200, headers = emptyMap(), bodyBytes = byteArrayOf(1, 2, 3, 4))
                }

                url.encodedPath == "/identity/result/check" -> {
                    // Verify Path=/identity identity_session was imported into transport jar.
                    val sentCookies = transport.jar.loadForRequest(url).associate { it.name to it.value }
                    assertEquals("ID_SESSION_777", sentCookies["identity_session"])
                    VendorHttpResponse(
                        code = 302,
                        headers = mapOf("Location" to listOf("/pass/serviceLoginAuth2/end?ticket=1")),
                        bodyBytes = ByteArray(0),
                    )
                }

                url.encodedPath == "/pass/serviceLoginAuth2/end" -> {
                    endCalls++
                    if (endCalls == 1) {
                        VendorHttpResponse(
                            code = 200,
                            headers = emptyMap(),
                            bodyBytes = "<html><title>Xiaomi Account - Tips</title></html>".toByteArray(StandardCharsets.UTF_8),
                        )
                    } else {
                        VendorHttpResponse(
                            code = 302,
                            headers = mapOf(
                                "extension-pragma" to listOf("""{"ssecurity":"$ssecurity"}"""),
                                "Location" to listOf("https://sts-hlth.io.mi.com/healthapp/sts?clientSign=PRE_SIGNED"),
                                "Set-Cookie" to listOf(
                                    "userId=9990001; Path=/",
                                    "cUserId=CUSER_2FA; Path=/",
                                    "serviceToken=EXPIRED; Max-Age=0; Path=/",
                                ),
                            ),
                            bodyBytes = ByteArray(0),
                        )
                    }
                }

                url.host == "sts-hlth.io.mi.com" -> {
                    // clientSign already present; must not be duplicated.
                    assertEquals(listOf("PRE_SIGNED"), url.queryParameterValues("clientSign"))
                    VendorHttpResponse(
                        code = 200,
                        headers = mapOf(
                            "Set-Cookie" to listOf("serviceToken=FINAL_2FA_SVC; Path=/; Secure"),
                        ),
                        bodyBytes = "ok".toByteArray(StandardCharsets.UTF_8),
                    )
                }

                else -> error("Unexpected URL: ${req.url}")
            }
        }

        val fetcher = XiaomiCloudKeyFetcher(transport)
        val pwdChars = "MySecretPass!".toCharArray()
        val step1 = fetcher.startPasswordLogin(
            service = XiaomiCloudKeyFetcher.TargetService.MI_FITNESS,
            username = "user@example.com",
            passwordChars = pwdChars,
            locale = "zh_CN",
        )
        assertTrue("Plaintext password CharArray must be zeroed immediately", pwdChars.all { it == '\u0000' })
        assertTrue(step1 is XiaomiLoginStepResult.CaptchaRequired)
        val captchaStep = step1 as XiaomiLoginStepResult.CaptchaRequired
        assertEquals(4, captchaStep.imageBytes.size)

        val step2 = fetcher.startPasswordLogin(
            service = XiaomiCloudKeyFetcher.TargetService.MI_FITNESS,
            username = "user@example.com",
            passwordChars = CharArray(0),
            locale = "zh_CN",
            captchaCode = "ABCD",
            pending = captchaStep.pending,
        )
        assertTrue(step2 is XiaomiLoginStepResult.TwoFactorRequired)
        val twoFaStep = step2 as XiaomiLoginStepResult.TwoFactorRequired

        val session = fetcher.completeTwoFactor(
            service = XiaomiCloudKeyFetcher.TargetService.MI_FITNESS,
            interceptedUrl = "https://account.xiaomi.com/identity/result/check?ticket=ok",
            mergedCookiesByUrl = listOf(
                "https://account.xiaomi.com/" to "deviceId=DEV1",
                "https://account.xiaomi.com/identity/result/check" to "identity_session=ID_SESSION_777",
                "https://account.xiaomi.com/identity/result/check?ticket=ok" to "identity_session=ID_SESSION_777",
            ),
            pending = twoFaStep.pending,
        )
        assertEquals(2, endCalls)
        assertEquals("FINAL_2FA_SVC", session.serviceToken)
        assertEquals("CUSER_2FA", session.cUserId)
        assertEquals("9990001", session.userId)
        assertTrue("pending.passwordHash must be zeroed after 2FA", twoFaStep.pending.passwordHash.all { it == '\u0000' })
    }

    @Test
    fun miHomeMergesSharedHomesUsesLongHomeIdsAndPrioritizesTargetMacAndBltDevices() = runTest {
        val ssecurity = XiaomiCloudCrypto.encodeBase64("mihome-secret-16".toByteArray(StandardCharsets.UTF_8))
        val session = XiaomiAuthSession(
            userId = "10001",
            cUserId = "C10001",
            ssecurity = ssecurity,
            serviceToken = "MH_SVC",
            yetAnotherServiceToken = "MH_YAST",
        )
        val queriedBeaconDids = mutableListOf<String>()
        val seenHomeListPayloads = mutableListOf<JSONObject>()

        lateinit var transport: FakeTransport
        transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            assertEquals("ENCRYPT-RC4", req.headers["MIOT-ENCRYPT-ALGORITHM"])
            assertEquals("PROTOCAL-HTTP2", req.headers["x-xiaomi-protocal-flag-cli"])
            val ua = req.headers["User-Agent"].orEmpty()
            assertTrue("Mi Home API UA must identify xiaomi.smarthome", ua.contains("APP/xiaomi.smarthome"))
            assertFalse("Mi Home API UA must not use legacy ONEPLUS A3010", ua.contains("ONEPLUS A3010"))
            assertFalse("Mi Home API UA must not use legacy APPV/62830", ua.contains("APPV/62830"))
            assertTrue(req.headers["Cookie"].orEmpty().contains("yetAnotherServiceToken=MH_YAST"))

            val form = req.formFields.orEmpty().toMap()
            assertEquals(ssecurity, form["ssecurity"])
            val nonce = form.getValue("_nonce")
            val rc4Key = XiaomiCloudCrypto.deriveRc4Key(ssecurity, nonce)
            val decryptedData = String(
                XiaomiCloudCrypto.makeRc4Drop1024(rc4Key).process(XiaomiCloudCrypto.decodeBase64(form.getValue("data"))),
                StandardCharsets.UTF_8,
            )

            val respJson = when (url.encodedPath) {
                "/app/v2/homeroom/gethome" -> """{"code":0,"result":{"homelist":[{"id":111222333444,"uid":10001}]}}"""
                "/app/v2/user/get_device_cnt" ->
                    """{"code":0,"result":{"share":{"share_family":[{"home_id":999888777666,"home_owner":20002}]}}}"""
                "/app/v2/home/home_device_list" -> {
                    val dataObj = JSONObject(decryptedData)
                    // Verify home_owner and home_id are JSON Long numbers, NOT Strings!
                    assertTrue("home_owner must be JSON Long/Number", dataObj.get("home_owner") is Number)
                    assertTrue("home_id must be JSON Long/Number", dataObj.get("home_id") is Number)
                    seenHomeListPayloads += dataObj
                    if (dataObj.getLong("home_id") == 111222333444L) {
                        """{"code":0,"result":{"device_info":[
                            {"did":"12345678","name":"WiFi Lamp","mac":"11:11:11:11:11:11","model":"yeelink.light","isOnline":true},
                            {"did":"blt.3.scale_other","name":"Other BLE","mac":"22:22:22:22:22:22","model":"yunmai.scale","isOnline":true}
                        ]}}"""
                    } else {
                        """{"code":0,"result":{"device_info":[
                            {"did":"blt.3.s400","name":"Xiaomi Scale S400","mac":"AA:BB:CC:DD:EE:FF","model":"yunmai.scales.ms103","isOnline":true}
                        ]}}"""
                    }
                }
                "/app/v2/device/blt_get_beaconkey" -> {
                    val did = JSONObject(decryptedData).getString("did")
                    queriedBeaconDids += did
                    val key = if (did == "blt.3.s400") "0123456789abcdef0123456789abcdef" else "fedcba9876543210fedcba9876543210"
                    """{"code":0,"result":{"beaconkey":"$key"}}"""
                }
                else -> error("Unexpected Mi Home path: ${url.encodedPath}")
            }
            VendorHttpResponse(code = 200, headers = emptyMap(), bodyBytes = encryptXiaomiResponse(respJson, nonce, ssecurity))
        }

        val fetcher = XiaomiCloudKeyFetcher(transport)
        val devices = fetcher.fetchMiHomeDevices(session, MiHomeRegion.CN, targetMac = "aa:bb:cc:dd:ee:ff")
        assertEquals(2, seenHomeListPayloads.size)
        // Exact targetMac device must be queried FIRST; non-blt Wi-Fi lamp must be skipped.
        assertEquals(listOf("blt.3.s400", "blt.3.scale_other"), queriedBeaconDids)
        assertEquals(2, devices.size)
        assertEquals("Xiaomi Scale S400", devices[0].name)
        assertEquals("0123456789abcdef0123456789abcdef", devices[0].authKey)

        queriedBeaconDids.clear()
        transport.requests.clear()
        val automatic = fetcher.fetchMiHomeDevices(session, MiHomeRegion.AUTO, "aa:bb:cc:dd:ee:ff")
        assertEquals(devices.first(), automatic.single())
        assertEquals(listOf("blt.3.s400"), queriedBeaconDids)
        assertEquals(setOf("api.io.mi.com"), transport.requests.map { it.url.toHttpUrl().host }.toSet())
    }

    @Test
    fun autoFallsBackOnlyToSingleChinaRegionWithoutMultiRegionFanOut() = runTest {
        val secret = XiaomiCloudCrypto.encodeBase64(ByteArray(16))
        val session = XiaomiAuthSession("123", "", secret, "test")
        val target = "AA:BB:CC:DD:EE:FF"
        val requestedHosts = mutableSetOf<String>()
        val transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            requestedHosts += url.host
            val body = when (url.encodedPath.substringAfterLast('/')) {
                "gethome" -> """{"result":{"homelist":[{"id":1,"uid":123}]}}"""
                "get_device_cnt" -> """{"result":{}}"""
                "home_device_list" -> """{"result":{"device_info":[{"did":"blt.1","mac":"$target"}]}}"""
                "blt_get_beaconkey" -> """{"result":{"beaconkey":"0123456789abcdef0123456789abcdef"}}"""
                else -> error("Unexpected Mi Home request")
            }
            val nonce = req.formFields.orEmpty().toMap().getValue("_nonce")
            VendorHttpResponse(200, emptyMap(), encryptXiaomiResponse(body, nonce, secret))
        }
        val result = XiaomiCloudKeyFetcher(transport).fetchMiHomeDevices(session, MiHomeRegion.AUTO, target)
        assertEquals(target, result.single().mac)
        assertEquals(setOf("api.io.mi.com"), requestedHosts)
    }

    @Test
    fun miFitnessNullRegionQueriesOnlyDefaultHostWithoutFanOut() = runTest {
        val secret = XiaomiCloudCrypto.encodeBase64(ByteArray(16))
        val session = XiaomiAuthSession("123", "CU", secret, "test")
        val requestedHosts = mutableSetOf<String>()
        val transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            requestedHosts += url.host
            val nonce = req.formFields.orEmpty().toMap().getValue("_nonce")
            VendorHttpResponse(
                200,
                emptyMap(),
                encryptXiaomiResponse("""{"result":{"list":[]}}""", nonce, secret),
            )
        }
        val result = XiaomiCloudKeyFetcher(transport).fetchMiFitnessDevices(session, preferredRegion = null)
        assertTrue(result.isEmpty())
        assertEquals(setOf("hlth.io.mi.com"), requestedHosts)
    }

    @Test
    fun explicitSingleRegionQueriesOnlyThatRegionHost() = runTest {
        val secret = XiaomiCloudCrypto.encodeBase64(ByteArray(16))
        val session = XiaomiAuthSession("123", "", secret, "test")
        val requestedHosts = mutableSetOf<String>()
        val transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            requestedHosts += url.host
            val nonce = req.formFields.orEmpty().toMap().getValue("_nonce")
            VendorHttpResponse(200, emptyMap(), encryptXiaomiResponse("""{"result":{"homelist":[]}}""", nonce, secret))
        }
        val result = XiaomiCloudKeyFetcher(transport).fetchMiHomeDevices(session, MiHomeRegion.SG, "AA:BB:CC:DD:EE:FF")
        assertTrue(result.isEmpty())
        assertEquals(setOf("sg.api.io.mi.com"), requestedHosts)
    }

    @Test
    fun qrPollingSurvivesBackgroundIoAbortAndWakesOnResumeSignal() = runTest {
        val ssecurity = XiaomiCloudCrypto.encodeBase64("0123456789abcdef".toByteArray(StandardCharsets.UTF_8))
        var foreground = false
        var attempts = 0
        val resume = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            when (url.host) {
                "lp.account.xiaomi.com" -> {
                    attempts++
                    if (attempts <= 6) {
                        throw java.io.IOException("Software caused connection abort")
                    }
                    VendorHttpResponse(
                        200,
                        emptyMap(),
                        """&&&START&&&{"code":0,"userId":123,"cUserId":"CU","nonce":1,"ssecurity":"$ssecurity","location":"https://sts.api.io.mi.com/sts"}""".toByteArray(),
                    )
                }
                "sts.api.io.mi.com" -> VendorHttpResponse(
                    200,
                    mapOf("Set-Cookie" to listOf("serviceToken=SVC_AFTER_RESUME; Path=/; Secure")),
                    "ok".toByteArray(),
                )
                else -> error("Unexpected host ${url.host}")
            }
        }
        val challenge = QrChallenge("https://account.xiaomi.com/", "https://lp.account.xiaomi.com/lp/s", 120)
        val deferred = async {
            XiaomiCloudKeyFetcher(transport).awaitQrApproval(
                challenge = challenge,
                service = XiaomiCloudKeyFetcher.TargetService.MI_HOME,
                isForeground = { foreground },
                resumeSignal = resume,
            )
        }
        testScheduler.advanceTimeBy(1_000L)
        testScheduler.runCurrent()
        foreground = true
        resume.tryEmit(Unit)
        testScheduler.advanceUntilIdle()
        val session = deferred.await()
        assertEquals("SVC_AFTER_RESUME", session.serviceToken)
        assertTrue(attempts >= 7)
    }

    @Test
    fun qrPollingRetriesTransientForegroundIoAndFailsAfterBudget() = runTest {
        val ssecurity = XiaomiCloudCrypto.encodeBase64("0123456789abcdef".toByteArray(StandardCharsets.UTF_8))
        var attempts = 0
        val transportRecover = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            if (url.host == "lp.account.xiaomi.com") {
                attempts++
                if (attempts <= 2) throw java.io.IOException("Transient reset")
                VendorHttpResponse(
                    200,
                    emptyMap(),
                    """&&&START&&&{"code":0,"userId":123,"cUserId":"CU","nonce":1,"ssecurity":"$ssecurity","location":"https://sts.api.io.mi.com/sts"}""".toByteArray(),
                )
            } else {
                VendorHttpResponse(200, mapOf("Set-Cookie" to listOf("serviceToken=RECOVERED; Path=/; Secure")), "ok".toByteArray())
            }
        }
        val challenge = QrChallenge("https://account.xiaomi.com/", "https://lp.account.xiaomi.com/lp/s", 120)
        val recovered = XiaomiCloudKeyFetcher(transportRecover).awaitQrApproval(
            challenge, XiaomiCloudKeyFetcher.TargetService.MI_HOME,
        )
        assertEquals("RECOVERED", recovered.serviceToken)
        assertEquals(3, attempts)

        var failAttempts = 0
        val transportFail = FakeTransport {
            failAttempts++
            throw java.io.IOException("Persistent disconnect")
        }
        try {
            XiaomiCloudKeyFetcher(transportFail).awaitQrApproval(
                challenge, XiaomiCloudKeyFetcher.TargetService.MI_HOME,
            )
            error("Expected NetworkError after foreground retry budget")
        } catch (_: VendorAuthException.NetworkError) {
            assertEquals(5, failAttempts)
        }
    }

    @Test
    fun qrPollingRefreshesStalledSocketAfterForegroundResume() = runTest {
        val ssecurity = XiaomiCloudCrypto.encodeBase64("0123456789abcdef".toByteArray(StandardCharsets.UTF_8))
        val resume = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        var attempts = 0
        val transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            if (url.host == "lp.account.xiaomi.com") {
                attempts++
                if (attempts == 1) {
                    kotlinx.coroutines.awaitCancellation()
                }
                VendorHttpResponse(
                    200,
                    emptyMap(),
                    """&&&START&&&{"code":0,"userId":123,"cUserId":"CU","nonce":1,"ssecurity":"$ssecurity","location":"https://sts.api.io.mi.com/sts"}""".toByteArray(),
                )
            } else {
                VendorHttpResponse(
                    200,
                    mapOf("Set-Cookie" to listOf("serviceToken=FRESH_AFTER_STALL; Path=/; Secure")),
                    "ok".toByteArray(),
                )
            }
        }
        val challenge = QrChallenge("https://account.xiaomi.com/", "https://lp.account.xiaomi.com/lp/s", 120)
        val deferred = async {
            XiaomiCloudKeyFetcher(transport).awaitQrApproval(
                challenge = challenge,
                service = XiaomiCloudKeyFetcher.TargetService.MI_HOME,
                isForeground = { true },
                resumeSignal = resume,
                resumeGraceMs = 50L,
            )
        }
        testScheduler.runCurrent()
        assertEquals(1, attempts)
        resume.tryEmit(Unit)
        testScheduler.advanceTimeBy(60L)
        testScheduler.advanceUntilIdle()
        val session = deferred.await()
        assertEquals("FRESH_AFTER_STALL", session.serviceToken)
        assertEquals(2, attempts)
    }

    @Test
    fun exchangeServiceTokenRejectsMoreThanEightRedirects() = runTest {
        val ssecurity = XiaomiCloudCrypto.encodeBase64("0123456789abcdef".toByteArray(StandardCharsets.UTF_8))
        var hop = 0
        val transport = FakeTransport {
            hop++
            VendorHttpResponse(
                code = 302,
                headers = mapOf("Location" to listOf("https://sts-hlth.io.mi.com/healthapp/sts?hop=$hop")),
                bodyBytes = ByteArray(0),
            )
        }
        val fetcher = XiaomiCloudKeyFetcher(transport)
        var rejected = false
        try {
            fetcher.exchangeServiceToken(
                location = "https://sts-hlth.io.mi.com/healthapp/sts?hop=0",
                nonce = "",
                ssecurity = ssecurity,
            )
        } catch (e: VendorAuthException.UntrustedRedirect) {
            rejected = true
        }
        assertTrue("Redirect chain exceeding 8 hops must throw UntrustedRedirect", rejected)
    }
}
