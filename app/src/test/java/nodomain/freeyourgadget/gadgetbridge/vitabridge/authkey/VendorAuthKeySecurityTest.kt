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

import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorAuthKeySecurity.UrlScope
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorAuthKeySecurityTest {

    @Test
    fun onlyXiaomiPhonePageCanSignalClose() {
        val page = "https://account.xiaomi.com/fe/service/verifyPhone"
        assertTrue(VendorAuthKeySecurity.isPhoneConfirmationClosed("$page?skipBtnCloseView=true#closewebview"))
        assertTrue(VendorAuthKeySecurity.isPhoneConfirmationClosed("${page}Complete#closewebview"))
        assertFalse(VendorAuthKeySecurity.isPhoneConfirmationClosed("$page?redirect=closewebview"))
        assertFalse(VendorAuthKeySecurity.isPhoneConfirmationClosed("https://example.org/verifyPhone#closewebview"))
        assertFalse(VendorAuthKeySecurity.isPhoneConfirmationClosed("https://account.xiaomi.com/pass/login#closewebview"))
    }

    @Test
    fun allowlistsPermitOfficialHostsIncludingMultiLevelSubdomainsAndStsHlth() {
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://account.xiaomi.com/pass/serviceLogin", UrlScope.XIAOMI_AUTH))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://ak.lp.account.xiaomi.com/lp/s?id=1", UrlScope.XIAOMI_AUTH))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://c.id.mi.com/v1/captcha", UrlScope.XIAOMI_AUTH))

        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://sts-hlth.io.mi.com/healthapp/sts?d=1", UrlScope.XIAOMI_STS))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://de.sts-hlth.io.mi.com/healthapp/sts", UrlScope.XIAOMI_STS))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://sts.hlth.io.mi.com/healthapp/sts", UrlScope.XIAOMI_STS))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://sts.api.io.mi.com/sts", UrlScope.XIAOMI_STS))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://de.sts.api.io.mi.com/sts", UrlScope.XIAOMI_STS))

        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://hlth.io.mi.com/app/v1/source/get_source_list", UrlScope.XIAOMI_API))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://de.hlth.io.mi.com/app/v1/source/get_source_list", UrlScope.XIAOMI_API))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://api.io.mi.com/app/v2/homeroom/gethome", UrlScope.XIAOMI_API))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://sg.api.io.mi.com/app/v2/homeroom/gethome", UrlScope.XIAOMI_API))

        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://account.xiaomi.com/identity/authStart", UrlScope.XIAOMI_2FA_NAV))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://sub.account.xiaomi.com/identity/result/check", UrlScope.XIAOMI_2FA_NAV))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://c.id.mi.com/identity", UrlScope.XIAOMI_2FA_NAV))

        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://api-user-us2.zepp.com/v2/registrations/tokens", UrlScope.ZEPP_API))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://api-mifit-us2.zepp.com/v2/client/login", UrlScope.ZEPP_API))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://api-mifit-cn.huami.com/users/1/devices", UrlScope.ZEPP_API))
        assertTrue(VendorAuthKeySecurity.isAllowedUrl("https://account.huami.com/v1/client/logout", UrlScope.ZEPP_API))
    }

    @Test
    fun allowlistsRejectInsecureMalformedAndSpoofedUrls() {
        val rejected = listOf(
            "http://account.xiaomi.com/pass/serviceLogin" to UrlScope.XIAOMI_AUTH,
            "https://account.xiaomi.com./pass/serviceLogin" to UrlScope.XIAOMI_AUTH,
            "https://account.xiaomi.com:8443/pass/serviceLogin" to UrlScope.XIAOMI_AUTH,
            "https://user:pass@account.xiaomi.com/pass/serviceLogin" to UrlScope.XIAOMI_AUTH,
            "https://@account.xiaomi.com/pass/serviceLogin" to UrlScope.XIAOMI_AUTH,
            "https://evilaccount.xiaomi.com/pass/serviceLogin" to UrlScope.XIAOMI_AUTH,
            "https://account.xiaomi.com.evil.com/pass/serviceLogin" to UrlScope.XIAOMI_AUTH,
            "https://127.0.0.1/pass/serviceLogin" to UrlScope.XIAOMI_AUTH,
            "https://[::1]/pass/serviceLogin" to UrlScope.XIAOMI_AUTH,
            "javascript:alert(1)" to UrlScope.XIAOMI_2FA_NAV,
            "file:///etc/passwd" to UrlScope.XIAOMI_2FA_NAV,
            "https://sts-hlth.io.mi.com/healthapp/sts" to UrlScope.XIAOMI_AUTH,
            "https://s3-us-west-2.amazonaws.com/hm-registration/successsignin.html" to UrlScope.ZEPP_API,
            "https://evilzepp.com/v2/client/login" to UrlScope.ZEPP_API,
            "https://evilhuami.com/v1/client/logout" to UrlScope.ZEPP_API,
        )
        for ((url, scope) in rejected) {
            assertFalse("Expected rejection for $url in $scope", VendorAuthKeySecurity.isAllowedUrl(url, scope))
        }
    }

    @Test
    fun resolveRedirectUrlHandlesRelativePathsAndBlocksUntrustedTargets() {
        val base = "https://account.xiaomi.com/identity/result/check?ticket=1".toHttpUrl()
        val resolved = VendorAuthKeySecurity.resolveRedirectUrl(base, "/pass/serviceLoginAuth2/end?ok=1", UrlScope.XIAOMI_AUTH)
        assertEquals("https://account.xiaomi.com/pass/serviceLoginAuth2/end?ok=1", resolved.toString())

        var blocked = false
        try {
            VendorAuthKeySecurity.resolveRedirectUrl(base, "//evil.example.com/steal", UrlScope.XIAOMI_AUTH)
        } catch (_: VendorAuthException.UntrustedRedirect) {
            blocked = true
        }
        assertTrue("Scheme-relative redirect to untrusted host must throw", blocked)
    }

    @Test
    fun allFourCredentialAndSessionModelsRedactSecretsInToString() {
        val device = FetchedDeviceKey(
            provider = AuthKeyProvider.MI_FITNESS,
            name = "Band 8",
            mac = "AA:BB:CC:DD:EE:FF",
            authKey = "0123456789abcdef0123456789abcdef",
        )
        assertFalse(device.toString().contains("0123456789abcdef0123456789abcdef"))
        assertEquals("0x0123…cdef", device.maskedKey())

        val xiaomiSession = XiaomiAuthSession(
            userId = "987654321",
            cUserId = "SECRET_CUSER",
            ssecurity = "SECRET_SSEC==",
            serviceToken = "SECRET_SVC_TOKEN",
            yetAnotherServiceToken = "SECRET_YAST",
        )
        val xsStr = xiaomiSession.toString()
        listOf("987654321", "SECRET_CUSER", "SECRET_SSEC==", "SECRET_SVC_TOKEN", "SECRET_YAST").forEach { secret ->
            assertFalse("XiaomiAuthSession.toString leaked $secret", xsStr.contains(secret))
        }

        val pwdHash = "A1B2C3D4E5F60718293A4B5C6D7E8F90".toCharArray()
        val pending = XiaomiPendingPasswordState(
            username = "alice@example.com",
            passwordHash = pwdHash,
            qs = "%3Fsid%3Dmiothealth",
            sign = "SECRET_SIGN_123",
            callback = "https://sts-hlth.io.mi.com/healthapp/sts",
            sid = "miothealth",
            locale = "zh_CN",
        )
        val pStr = pending.toString()
        listOf("alice@example.com", "A1B2C3D4E5F60718293A4B5C6D7E8F90", "SECRET_SIGN_123").forEach { secret ->
            assertFalse("XiaomiPendingPasswordState.toString leaked $secret", pStr.contains(secret))
        }
        pending.wipe()
        assertTrue("wipe() must zero passwordHash", pwdHash.all { it == '\u0000' })

        val zeppSession = ZeppSession(
            userId = "555666777",
            appToken = "ZEPP_APP_TOKEN_SECRET",
            loginToken = "ZEPP_LOGIN_TOKEN_SECRET",
            mifitHost = "api-mifit-cn.huami.com",
            accountHost = "account.huami.com",
        )
        val zsStr = zeppSession.toString()
        listOf("555666777", "ZEPP_APP_TOKEN_SECRET", "ZEPP_LOGIN_TOKEN_SECRET").forEach { secret ->
            assertFalse("ZeppSession.toString leaked $secret", zsStr.contains(secret))
        }
    }

    @Test
    fun matcherRanksExactMacFirstThenActiveThenInactive() {
        val d1 = FetchedDeviceKey(AuthKeyProvider.ZEPP, "Old Inactive", "11:22:33:44:55:66", "a".repeat(32), isActive = false)
        val d2 = FetchedDeviceKey(AuthKeyProvider.ZEPP, "Active Other", "22:33:44:55:66:77", "b".repeat(32), isActive = true)
        val d3 = FetchedDeviceKey(AuthKeyProvider.ZEPP, "Target Watch", "aa-bb-cc-dd-ee-ff", "c".repeat(32), isActive = false)

        val ranked = VendorAuthKeyMatcher.rankForTarget(listOf(d1, d2, d3), "AA:BB:CC:DD:EE:FF")
        assertEquals(listOf("Target Watch", "Active Other", "Old Inactive"), ranked.map { it.name })
        assertTrue(ranked[0].exactMacMatch)
        assertFalse(ranked[1].exactMacMatch)
        assertFalse(ranked[2].exactMacMatch)
    }

    @Test
    fun defaultProviderRoutingMatchesScaleAndManufacturerRules() {
        assertEquals(AuthKeyProvider.MI_HOME, AuthKeyProvider.defaultForDevice(isScale = true, manufacturer = "Xiaomi"))
        assertEquals(AuthKeyProvider.ZEPP, AuthKeyProvider.defaultForDevice(isScale = false, manufacturer = "Amazfit"))
        assertEquals(AuthKeyProvider.ZEPP, AuthKeyProvider.defaultForDevice(isScale = false, manufacturer = "Huami"))
        assertEquals(AuthKeyProvider.ZEPP, AuthKeyProvider.defaultForDevice(isScale = false, manufacturer = "Zepp Health"))
        assertEquals(AuthKeyProvider.MI_FITNESS, AuthKeyProvider.defaultForDevice(isScale = false, manufacturer = "Xiaomi"))
        assertEquals(AuthKeyProvider.MI_FITNESS, AuthKeyProvider.defaultForDevice(isScale = false, manufacturer = null))
    }
}
