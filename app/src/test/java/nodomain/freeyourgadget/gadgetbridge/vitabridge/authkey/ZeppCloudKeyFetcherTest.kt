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

import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class ZeppCloudKeyFetcherTest {

    private class FakeTransport(
        private val handler: suspend (VendorHttpRequest) -> VendorHttpResponse,
    ) : VendorHttpTransport {
        val requests = mutableListOf<VendorHttpRequest>()

        override suspend fun execute(request: VendorHttpRequest): VendorHttpResponse {
            VendorAuthKeySecurity.requireAllowedUrl(request.url, request.scope)
            requests += request
            return handler(request)
        }

        override fun exportCookiesForUrl(url: String): List<VendorCookie> = emptyList()
        override fun importCookieHeader(url: String, cookieHeader: String) = Unit
        override fun setCookie(url: String, name: String, value: String, path: String) = Unit
        override fun clearCookies() = Unit
    }

    private fun decryptZeppBody(cipherBytes: ByteArray): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec("xeNtBVqzDc6tuNTh".toByteArray(StandardCharsets.US_ASCII), "AES"),
            IvParameterSpec("MAAAYAAAAAAAAABg".toByteArray(StandardCharsets.US_ASCII)),
        )
        return String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
    }

    @Test
    fun globalFlowEncryptsPasswordParses303LocallyOmitsEkvOnLoginFiltersInvalidKeysAndAlwaysLogsOut() = runTest {
        var logoutCalled = false
        val transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            assertFalse("Must never issue outbound HTTP request to S3 redirect_uri", url.host.contains("amazonaws.com"))
            when (url.encodedPath) {
                "/v2/registrations/tokens" -> {
                    assertEquals("api-user-us2.zepp.com", url.host)
                    assertEquals("1", req.headers["x-hm-ekv"])
                    val plainForm = decryptZeppBody(req.rawBody!!)
                    assertTrue(plainForm.contains("emailOrPhone=user%40example.com"))
                    assertTrue(plainForm.contains("password=P%40ss%2B123"))
                    assertTrue(plainForm.contains("country_code=US"))
                    assertTrue(plainForm.contains("region=us-west-2"))
                    VendorHttpResponse(
                        code = 303,
                        headers = mapOf(
                            "Location" to listOf(
                                "https://s3-us-west-2.amazonaws.com/hm-registration/successsignin.html?region=us-west-2&access=ACCESS_GLOBAL_1",
                            ),
                        ),
                        bodyBytes = ByteArray(0),
                    )
                }

                "/v2/client/login" -> {
                    assertEquals("api-mifit-us2.zepp.com", url.host)
                    assertNull("x-hm-ekv must NEVER be sent to /v2/client/login", req.headers["x-hm-ekv"])
                    val form = req.formFields.orEmpty().toMap()
                    assertEquals("huami", form["third_name"])
                    assertEquals("access_token", form["grant_type"])
                    assertEquals("ACCESS_GLOBAL_1", form["code"])
                    VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = (
                            """{"token_info":{"user_id":"80001","app_token":"APP_T1","login_token":"LOG_T1"},""" +
                                """"domains":[{"host":"api-mifit.zepp.com","cnames":["api-mifit.huami.com"]}]}"""
                            ).toByteArray(StandardCharsets.UTF_8),
                    )
                }

                "/users/80001/devices" -> {
                    assertEquals("api-mifit.zepp.com", url.host)
                    assertEquals("true", url.queryParameter("enableMultiDevice"))
                    assertEquals("true", url.queryParameter("enableMultiDeviceOnMultiType"))
                    assertEquals("80001", url.queryParameter("userid"))
                    assertEquals("425432909", url.queryParameter("appid"))
                    assertEquals("a100900101016", url.queryParameter("channel"))
                    assertEquals("2.0", url.queryParameter("v"))
                    assertNotNull(url.queryParameter("r"))
                    assertNotNull(url.queryParameter("cv"))
                    assertEquals("APP_T1", req.headers["apptoken"])
                    assertNotNull(req.headers["x-request-id"])
                    VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = (
                            """{"items":[""" +
                                """{"macAddress":"AA:BB:CC:DD:EE:FF","activeStatus":1,"additionalInfo":"{\"product_name\":\"Amazfit GTR 4\",\"auth_key\":\"0123456789ABCDEF0123456789ABCDEF\"}"},""" +
                                """{"macAddress":"11:22:33:44:55:66","activeStatus":0,"additionalInfo":"{\"product_name\":\"Invalid Key Band\",\"auth_key\":\"??\"}"}""" +
                                """]}"""
                            ).toByteArray(StandardCharsets.UTF_8),
                    )
                }

                "/v1/client/logout" -> {
                    logoutCalled = true
                    assertEquals("api-mifit-us2.zepp.com", url.host)
                    val form = req.formFields.orEmpty().toMap()
                    assertEquals("LOG_T1", form["login_token"])
                    assertEquals("vnull", form["os_verison"])
                    VendorHttpResponse(code = 200, headers = emptyMap(), bodyBytes = "{}".toByteArray(StandardCharsets.UTF_8))
                }

                else -> error("Unexpected request: ${req.url}")
            }
        }

        val pwd = "P@ss+123".toCharArray()
        val devices = ZeppCloudKeyFetcher(transport).fetchDevices(ZeppRegion.GLOBAL, "user@example.com", pwd)
        assertTrue("Password CharArray must be zeroed", pwd.all { it == '\u0000' })
        assertTrue("Logout must be called in finally", logoutCalled)
        assertEquals(1, devices.size)
        assertEquals("Amazfit GTR 4", devices[0].name)
        assertEquals("0123456789abcdef0123456789abcdef", devices[0].authKey)
    }

    @Test
    fun chinaPhonePrependsPlus86UsesHuamiPhoneAndCnDefaultHostsAndObjectDomains() = runTest {
        var logoutHost = ""
        val transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            when (url.encodedPath) {
                "/v2/registrations/tokens" -> {
                    assertEquals("api-user.zepp.com", url.host)
                    assertEquals("1", req.headers["x-hm-ekv"])
                    val plain = decryptZeppBody(req.rawBody!!)
                    assertTrue("11-digit CN mobile must get +86 prefix", plain.contains("emailOrPhone=%2B8613812345678"))
                    assertTrue(plain.contains("country_code=CN"))
                    VendorHttpResponse(
                        code = 303,
                        headers = mapOf(
                            "Location" to listOf(
                                "https://s3-us-west-2.amazonaws.com/hm-registration/successsignin.html?access=ACC_CN_1",
                            ),
                        ),
                        bodyBytes = ByteArray(0),
                    )
                }

                "/v2/client/login" -> {
                    assertEquals("account.huami.com", url.host)
                    assertNull(req.headers["x-hm-ekv"])
                    assertEquals("huami_phone", req.formFields.orEmpty().toMap()["third_name"])
                    // Test JSONObject domains shape including an untrusted host that must be ignored.
                    VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = (
                            """{"token_info":{"user_id":"90001","app_token":"CN_APP","login_token":"CN_LOG"},""" +
                                """"domains":{"api-mifit":"https://evil.example.com","account":"account.huami.com"}}"""
                            ).toByteArray(StandardCharsets.UTF_8),
                    )
                }

                "/users/90001/devices" -> {
                    // Untrusted domain was ignored -> falls back to CN default api-mifit-cn.huami.com (NEVER global!).
                    assertEquals("api-mifit-cn.huami.com", url.host)
                    VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = """{"items":[{"macAddress":"AA:11:22:33:44:55","activeStatus":1,"additionalInfo":{"product_name":"Zepp Band","auth_key":"abcdef0123456789abcdef0123456789"}}]}"""
                            .toByteArray(StandardCharsets.UTF_8),
                    )
                }

                "/v1/client/logout" -> {
                    logoutHost = url.host
                    VendorHttpResponse(code = 200, headers = emptyMap(), bodyBytes = "{}".toByteArray(StandardCharsets.UTF_8))
                }

                else -> error("Unexpected request: ${req.url}")
            }
        }

        val devices = ZeppCloudKeyFetcher(transport).fetchDevices(ZeppRegion.CHINA, "13812345678", "secret".toCharArray())
        assertEquals("account.huami.com", logoutHost)
        assertEquals(1, devices.size)
        assertEquals("abcdef0123456789abcdef0123456789", devices[0].authKey)
    }

    @Test
    fun chinaEmailFallsBackFromEmailToHuamiAndLogsOutEvenWhenDevicesFail() = runTest {
        val seenThirdNames = mutableListOf<String>()
        var logoutCalled = false
        val transport = FakeTransport { req ->
            val url = req.url.toHttpUrl()
            when (url.encodedPath) {
                "/v2/registrations/tokens" -> VendorHttpResponse(
                    code = 303,
                    headers = mapOf("Location" to listOf("https://s3-us-west-2.amazonaws.com/hm-registration/successsignin.html?access=ACC_EMAIL")),
                    bodyBytes = ByteArray(0),
                )

                "/v2/client/login" -> {
                    val tn = req.formFields.orEmpty().toMap().getValue("third_name")
                    seenThirdNames += tn
                    if (tn == "email") {
                        VendorHttpResponse(code = 500, headers = emptyMap(), bodyBytes = ByteArray(0))
                    } else {
                        VendorHttpResponse(
                            code = 200,
                            headers = emptyMap(),
                            bodyBytes = """{"token_info":{"user_id":"90002","app_token":"T2","login_token":"L2"}}"""
                                .toByteArray(StandardCharsets.UTF_8),
                        )
                    }
                }

                "/users/90002/devices" -> throw IOException("simulated device query failure")

                "/v1/client/logout" -> {
                    logoutCalled = true
                    VendorHttpResponse(code = 200, headers = emptyMap(), bodyBytes = "{}".toByteArray(StandardCharsets.UTF_8))
                }

                else -> error("Unexpected: ${req.url}")
            }
        }

        var caughtNetwork = false
        try {
            ZeppCloudKeyFetcher(transport).fetchDevices(ZeppRegion.CHINA, "cn-user@example.com", "pwd123".toCharArray())
        } catch (_: VendorAuthException.NetworkError) {
            caughtNetwork = true
        }
        assertEquals(listOf("email", "huami"), seenThirdNames)
        assertTrue("Network failure must propagate", caughtNetwork)
        assertTrue("Logout must STILL be called in finally when devices call fails", logoutCalled)
    }

    @Test
    fun zeroableByteArrayOutputStreamScrubsOldArrayOnResizeAndWipesCurrentArray() {
        val out = ZeroableByteArrayOutputStream(512)
        val initialBuffer = out.rawBuffer()
        assertEquals(512, initialBuffer.size)

        val chunk = "S".repeat(600).toByteArray(StandardCharsets.US_ASCII)
        out.writeBytes(chunk)
        val grownBuffer = out.rawBuffer()
        assertTrue("Buffer must have resized past 512 bytes", grownBuffer !== initialBuffer && grownBuffer.size >= 600)
        assertTrue("Old buffer must be completely zeroed on resize", initialBuffer.all { it == 0.toByte() })

        out.wipe()
        assertEquals(0, out.size)
        assertTrue("Current buffer must be completely zeroed on wipe()", grownBuffer.all { it == 0.toByte() })
    }
}
