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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel.UiState
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = GBTestApplication::class)
@OptIn(ExperimentalCoroutinesApi::class)
class VitaBridgeVendorAuthKeyFetchViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun miHomeQrLoginEnforcesCooldownAfterRateLimitAndDefaultsToExplicitRegion() = runTest(testDispatcher) {
        val hosts = mutableListOf<String>()
        var nowMs = 1_000_000L
        var persistedUntil = 0L
        var hitCount = 0
        var cleared = false
        val fake = object : VendorHttpTransport {
            override suspend fun execute(request: VendorHttpRequest): VendorHttpResponse {
                val url = request.url.toHttpUrl()
                hosts += url.host
                hitCount++
                if (url.encodedPath == "/longPolling/loginUrl") {
                    assertEquals("xiaomiio", url.queryParameter("sid"))
                    assertEquals("zh_CN", url.queryParameter("_locale"))
                    assertEquals("", url.queryParameter("serviceParam"))
                    return if (hitCount == 1) {
                        VendorHttpResponse(429, emptyMap(), ByteArray(0))
                    } else {
                        val body = """{"code":0,"loginUrl":"https://account.xiaomi.com/longPolling/login","lp":"https://lp.account.xiaomi.com/lp/s"}"""
                        VendorHttpResponse(200, emptyMap(), body.toByteArray())
                    }
                }
                kotlinx.coroutines.awaitCancellation()
            }

            override fun exportCookiesForUrl(url: String): List<VendorCookie> = emptyList()
            override fun importCookieHeader(url: String, cookieHeader: String) = Unit
            override fun setCookie(url: String, name: String, value: String, path: String) = Unit
            override fun clearCookies() { cleared = true }
        }
        val vm = VitaBridgeVendorAuthKeyFetchViewModel(
            transportFactory = { fake },
            ioDispatcher = testDispatcher,
            renderDispatcher = testDispatcher,
            deviceIdProvider = { "PERSISTENTID0001" },
            clockMs = { nowMs },
        )
        vm.configureDeviceIdentity(
            deviceIdProvider = { "PERSISTENTID0001" },
            getRateLimitUntilMs = { persistedUntil },
            setRateLimitUntilMs = { persistedUntil = it },
        )
        vm.initialize(AuthKeyProvider.MI_HOME, "AA:BB:CC:DD:EE:FF", "S400", ZeppRegion.CHINA)
        assertEquals(MiHomeRegion.CN, vm.options.value.miHomeRegion)
        assertEquals(MiFitnessRegion.DEFAULT, vm.options.value.miFitnessRegion)

        vm.startXiaomiLogin("zh_CN", openBrowserAfter = false)
        advanceUntilIdle()
        assertEquals(UiState.Error(VendorAuthException.ErrorKind.RATE_LIMITED), vm.uiState.value)
        assertTrue(cleared)
        assertEquals(1, hosts.size)
        assertEquals(nowMs + VitaBridgeVendorAuthKeyFetchViewModel.RATE_LIMIT_COOLDOWN_MS, persistedUntil)

        // Calling again during cooldown must NOT hit the network.
        vm.startXiaomiLogin("zh_CN", openBrowserAfter = true)
        advanceUntilIdle()
        assertEquals(UiState.Error(VendorAuthException.ErrorKind.RATE_LIMITED), vm.uiState.value)
        assertEquals(1, hosts.size)

        // After cooldown expires, login proceeds and emits QrReady with autoOpenBrowser flag.
        nowMs = persistedUntil + 1L
        vm.startXiaomiLogin("zh_CN", openBrowserAfter = true)
        testScheduler.runCurrent()
        val state = vm.uiState.value
        assertTrue("Expected QrReady, got $state", state is UiState.QrReady)
        val qrReady = state as UiState.QrReady
        assertTrue(qrReady.autoOpenBrowser)
        assertEquals(nowMs + 300_000L, qrReady.expiresAtMs)
        assertEquals(listOf("account.xiaomi.com", "account.xiaomi.com", "lp.account.xiaomi.com"), hosts)
        vm.cancelFlow()
    }

    @Test
    fun backgroundReturnEventsEmitOnlyWhenNotForeground() = runTest(testDispatcher) {
        val ssecurity = XiaomiCloudCrypto.encodeBase64("0123456789abcdef".toByteArray(StandardCharsets.UTF_8))
        val fake = object : VendorHttpTransport {
            override suspend fun execute(request: VendorHttpRequest): VendorHttpResponse {
                val url = request.url.toHttpUrl()
                return when {
                    url.encodedPath == "/longPolling/loginUrl" -> VendorHttpResponse(
                        200,
                        emptyMap(),
                        """{"code":0,"loginUrl":"https://account.xiaomi.com/longPolling/login","lp":"https://lp.account.xiaomi.com/lp/s","timeout":180}""".toByteArray(),
                    )
                    url.host == "lp.account.xiaomi.com" -> VendorHttpResponse(
                        200,
                        emptyMap(),
                        """&&&START&&&{"code":0,"userId":123,"cUserId":"CU","nonce":1,"ssecurity":"$ssecurity","location":"https://sts.api.io.mi.com/sts"}""".toByteArray(),
                    )
                    url.host == "sts.api.io.mi.com" -> VendorHttpResponse(
                        200,
                        mapOf("Set-Cookie" to listOf("serviceToken=SVC_BG; Path=/; Secure")),
                        "ok".toByteArray(),
                    )
                    url.host == "api.io.mi.com" -> {
                        val reqNonce = request.formFields?.firstOrNull { it.first == "_nonce" }?.second.orEmpty()
                        val key = XiaomiCloudCrypto.deriveRc4Key(ssecurity, reqNonce)
                        val cipher = XiaomiCloudCrypto.makeRc4Drop1024(key)
                        val plain = """{"code":0,"result":{"homelist":[]}}"""
                        val body = XiaomiCloudCrypto.encodeBase64(cipher.process(plain.toByteArray(StandardCharsets.UTF_8)))
                        VendorHttpResponse(200, emptyMap(), body.toByteArray(StandardCharsets.UTF_8))
                    }
                    else -> VendorHttpResponse(404, emptyMap(), ByteArray(0))
                }
            }

            override fun exportCookiesForUrl(url: String): List<VendorCookie> = emptyList()
            override fun importCookieHeader(url: String, cookieHeader: String) = Unit
            override fun setCookie(url: String, name: String, value: String, path: String) = Unit
            override fun clearCookies() = Unit
        }
        val nowMs = 2_000_000L
        val vm = VitaBridgeVendorAuthKeyFetchViewModel(
            transportFactory = { fake },
            ioDispatcher = testDispatcher,
            renderDispatcher = testDispatcher,
            deviceIdProvider = { "PERSISTENTID0002" },
            clockMs = { nowMs },
        )
        vm.initialize(AuthKeyProvider.MI_HOME, "AA:BB:CC:DD:EE:FF", "S400", ZeppRegion.CHINA)

        val events = mutableListOf<VitaBridgeVendorAuthKeyFetchViewModel.BackgroundReturnNotice>()
        val collectJob = launch { vm.backgroundReturnEvents.toList(events) }
        vm.onHostForegroundChanged(false)
        vm.startXiaomiLogin("zh_CN", openBrowserAfter = true)
        advanceUntilIdle()
        collectJob.cancel()

        assertTrue(
            events.contains(VitaBridgeVendorAuthKeyFetchViewModel.BackgroundReturnNotice.ApprovedFetchingDevices),
        )
        assertTrue(
            events.contains(
                VitaBridgeVendorAuthKeyFetchViewModel.BackgroundReturnNotice.CompletedWithError(
                    VendorAuthException.ErrorKind.NO_DEVICES_FOUND,
                ),
            ),
        )

        val fgEvents = mutableListOf<VitaBridgeVendorAuthKeyFetchViewModel.BackgroundReturnNotice>()
        val fgCollectJob = launch { vm.backgroundReturnEvents.toList(fgEvents) }
        vm.onHostForegroundChanged(true)
        vm.startXiaomiLogin("zh_CN", openBrowserAfter = true)
        advanceUntilIdle()
        fgCollectJob.cancel()
        assertTrue("Expected no background return events while foregrounded, got $fgEvents", fgEvents.isEmpty())
    }

    @Test
    fun switchingProviderCancelsInFlightRequestAndClearsCookies() = runTest(testDispatcher) {
        var cancelled = false
        var cleared = false
        val fakeTransport = object : VendorHttpTransport {
            override suspend fun execute(request: VendorHttpRequest): VendorHttpResponse {
                return suspendCancellableCoroutine { cont ->
                    cont.invokeOnCancellation { cancelled = true }
                }
            }

            override fun exportCookiesForUrl(url: String): List<VendorCookie> = emptyList()
            override fun importCookieHeader(url: String, cookieHeader: String) = Unit
            override fun setCookie(url: String, name: String, value: String, path: String) = Unit
            override fun clearCookies() {
                cleared = true
            }
        }

        val vm = VitaBridgeVendorAuthKeyFetchViewModel(
            transportFactory = { fakeTransport },
            ioDispatcher = testDispatcher,
            renderDispatcher = testDispatcher,
        )
        vm.initialize(AuthKeyProvider.ZEPP, "AA:BB:CC:DD:EE:FF", "Watch", ZeppRegion.GLOBAL)
        assertEquals(MiFitnessRegion.SG, vm.options.value.miFitnessRegion)
        val pwd = "secret".toCharArray()
        vm.submitZeppLogin("user@example.com", pwd)
        testScheduler.runCurrent()
        assertTrue(vm.uiState.value is UiState.Working)

        // Switching provider must cancel the active request, wipe cookies, and return to Idle.
        vm.selectProvider(AuthKeyProvider.MI_FITNESS)
        advanceUntilIdle()
        assertTrue("Active request must be cancelled on provider switch", cancelled)
        assertTrue("Cookies must be cleared on provider switch", cleared)
        assertTrue("Password CharArray must be wiped", pwd.all { it == '\u0000' })
        assertEquals(UiState.Idle, vm.uiState.value)
    }

    @Test
    fun zeppLoginRanksTargetMacFirstAndClearsTransportCookiesAfterCompletion() = runTest(testDispatcher) {
        var clearedCount = 0
        val fakeTransport = object : VendorHttpTransport {
            override suspend fun execute(request: VendorHttpRequest): VendorHttpResponse {
                val path = request.url.toHttpUrl().encodedPath
                return when (path) {
                    "/v2/registrations/tokens" -> VendorHttpResponse(
                        code = 303,
                        headers = mapOf("Location" to listOf("https://s3-us-west-2.amazonaws.com/hm-registration/successsignin.html?access=A1")),
                        bodyBytes = ByteArray(0),
                    )
                    "/v2/client/login" -> VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = """{"token_info":{"user_id":"42","app_token":"AT","login_token":"LT"}}""".toByteArray(StandardCharsets.UTF_8),
                    )
                    "/users/42/devices" -> VendorHttpResponse(
                        code = 200,
                        headers = emptyMap(),
                        bodyBytes = (
                            """{"items":[""" +
                                """{"macAddress":"11:11:11:11:11:11","activeStatus":1,"additionalInfo":{"product_name":"Other","auth_key":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}},""" +
                                """{"macAddress":"aa:bb:cc:dd:ee:ff","activeStatus":0,"additionalInfo":{"product_name":"Matched Watch","auth_key":"0123456789abcdef0123456789abcdef"}}""" +
                                """]}"""
                            ).toByteArray(StandardCharsets.UTF_8),
                    )
                    "/v1/client/logout" -> VendorHttpResponse(code = 200, headers = emptyMap(), bodyBytes = "{}".toByteArray(StandardCharsets.UTF_8))
                    else -> error("Unexpected: $path")
                }
            }

            override fun exportCookiesForUrl(url: String): List<VendorCookie> = emptyList()
            override fun importCookieHeader(url: String, cookieHeader: String) = Unit
            override fun setCookie(url: String, name: String, value: String, path: String) = Unit
            override fun clearCookies() {
                clearedCount++
            }
        }

        val vm = VitaBridgeVendorAuthKeyFetchViewModel(
            transportFactory = { fakeTransport },
            ioDispatcher = testDispatcher,
            renderDispatcher = testDispatcher,
        )
        vm.initialize(AuthKeyProvider.ZEPP, "AA:BB:CC:DD:EE:FF", "Matched Watch", ZeppRegion.CHINA)
        vm.submitZeppLogin("13812345678", "pwd".toCharArray())
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue("Expected DevicesReady, got $state", state is UiState.DevicesReady)
        val ready = state as UiState.DevicesReady
        assertEquals(2, ready.devices.size)
        assertEquals("Matched Watch", ready.devices[0].name)
        assertTrue(ready.devices[0].exactMacMatch)
        assertTrue("Transport cookies must be cleared after completion", clearedCount > 0)
    }
}
