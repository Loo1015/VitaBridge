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

import java.util.Locale

enum class AuthKeyProvider(val id: String) {
    MI_FITNESS("mi_fitness"),
    ZEPP("zepp"),
    MI_HOME("mi_home");

    companion object {
        @JvmStatic
        fun fromId(id: String?): AuthKeyProvider? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }

        /**
         * Convenience default provider pre-selection based on device capability and manufacturer.
         * Users can always switch freely between all three channels in the UI.
         */
        @JvmStatic
        fun defaultForDevice(isScale: Boolean, manufacturer: String?): AuthKeyProvider {
            if (isScale) return MI_HOME
            val m = manufacturer?.lowercase(Locale.ROOT).orEmpty()
            if (m.contains("huami") || m.contains("amazfit") || m.contains("zepp")) {
                return ZEPP
            }
            return MI_FITNESS
        }
    }
}

enum class ZeppRegion(val id: String) {
    CHINA("cn"),
    GLOBAL("global");

    companion object {
        @JvmStatic
        fun fromId(id: String?): ZeppRegion? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

enum class MiHomeRegion(val id: String) {
    AUTO("auto"),
    CN("cn"),
    DE("de"),
    US("us"),
    RU("ru"),
    SG("sg"),
    TW("tw"),
    IN("in"),
    I2("i2");

    companion object {
        @JvmStatic
        fun fromId(id: String?): MiHomeRegion? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

enum class MiFitnessRegion(val id: String, val host: String) {
    DEFAULT("default", "hlth.io.mi.com"),
    DE("de", "de.hlth.io.mi.com"),
    SG("sg", "sg.hlth.io.mi.com"),
    US("us", "us.hlth.io.mi.com"),
    RU("ru", "ru.hlth.io.mi.com"),
    I2("i2", "i2.hlth.io.mi.com");

    companion object {
        @JvmStatic
        fun fromId(id: String?): MiFitnessRegion? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }

        val FALLBACK_INTERNATIONAL_REGIONS: List<MiFitnessRegion> = listOf(DE, SG, US, RU, I2)
    }
}

data class FetchedDeviceKey(
    val provider: AuthKeyProvider,
    val name: String,
    val mac: String,
    val authKey: String,
    val isActive: Boolean = true,
    val model: String? = null,
    val exactMacMatch: Boolean = false,
) {
    fun maskedKey(): String {
        val raw = authKey.trim()
        if (raw.length <= 8) return "****"
        val hasHexPrefix = raw.startsWith("0x", ignoreCase = true)
        val body = if (hasHexPrefix) raw.substring(2) else raw
        val is32Hex = body.length == 32 && body.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
        }
        return when {
            is32Hex -> "0x${body.take(4)}…${body.takeLast(4)}"
            hasHexPrefix && body.length > 8 -> "0x${body.take(4)}…${body.takeLast(4)}"
            raw.length >= 10 -> "${raw.take(3)}…${raw.takeLast(3)}"
            else -> "****"
        }
    }

    override fun toString(): String =
        "FetchedDeviceKey(provider=$provider, name=$name, mac=$mac, authKey=<redacted>, isActive=$isActive, model=$model, exactMacMatch=$exactMacMatch)"
}

data class XiaomiAuthSession(
    val userId: String,
    val cUserId: String,
    val ssecurity: String,
    val serviceToken: String,
    val yetAnotherServiceToken: String = "",
) {
    override fun toString(): String =
        "XiaomiAuthSession(userId=<redacted>, cUserId=<redacted>, ssecurity=<redacted>, serviceToken=<redacted>, yetAnotherServiceToken=<redacted>)"
}

data class XiaomiPendingPasswordState(
    val username: String,
    val passwordHash: CharArray,
    val qs: String,
    val sign: String,
    val callback: String,
    val sid: String,
    val locale: String,
) {
    fun wipe() {
        VendorAuthKeySecurity.zeroChars(passwordHash)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is XiaomiPendingPasswordState) return false
        return username == other.username &&
            passwordHash.contentEquals(other.passwordHash) &&
            qs == other.qs &&
            sign == other.sign &&
            callback == other.callback &&
            sid == other.sid &&
            locale == other.locale
    }

    override fun hashCode(): Int {
        var result = username.hashCode()
        result = 31 * result + passwordHash.contentHashCode()
        result = 31 * result + qs.hashCode()
        result = 31 * result + sign.hashCode()
        result = 31 * result + callback.hashCode()
        result = 31 * result + sid.hashCode()
        result = 31 * result + locale.hashCode()
        return result
    }

    override fun toString(): String =
        "XiaomiPendingPasswordState(sid=$sid, locale=$locale, username=<redacted>, passwordHash=<redacted>, sign=<redacted>)"
}

data class ZeppSession(
    val userId: String,
    val appToken: String,
    val loginToken: String,
    val mifitHost: String,
    val accountHost: String,
) {
    override fun toString(): String =
        "ZeppSession(userId=<redacted>, appToken=<redacted>, loginToken=<redacted>, mifitHost=$mifitHost, accountHost=$accountHost)"
}

data class QrChallenge(
    val loginUrl: String,
    val pollUrl: String,
    val timeoutSec: Int,
) {
    override fun toString(): String = "QrChallenge(timeoutSec=$timeoutSec, loginUrl=<redacted>, pollUrl=<redacted>)"
}

sealed class XiaomiLoginStepResult {
    data class Success(val session: XiaomiAuthSession) : XiaomiLoginStepResult() {
        override fun toString(): String = "XiaomiLoginStepResult.Success(session=$session)"
    }

    data class CaptchaRequired(
        val imageBytes: ByteArray,
        val pending: XiaomiPendingPasswordState,
        val isRetry: Boolean = false,
    ) : XiaomiLoginStepResult() {
        override fun toString(): String = "XiaomiLoginStepResult.CaptchaRequired(imageSize=${imageBytes.size}, isRetry=$isRetry, pending=$pending)"
    }

    data class TwoFactorRequired(
        val notificationUrl: String,
        val prefillCookies: List<VendorCookie>,
        val pending: XiaomiPendingPasswordState,
    ) : XiaomiLoginStepResult() {
        override fun toString(): String =
            "XiaomiLoginStepResult.TwoFactorRequired(cookieCount=${prefillCookies.size}, pending=$pending)"
    }
}

sealed class VendorAuthException(
    val kind: ErrorKind,
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message ?: kind.name, cause) {
    enum class ErrorKind {
        INVALID_CREDENTIALS,
        TWO_FACTOR_REQUIRED,
        CAPTCHA_REQUIRED,
        CAPTCHA_INVALID,
        QR_EXPIRED,
        QR_REFUSED,
        NETWORK_ERROR,
        RATE_LIMITED,
        UNEXPECTED_RESPONSE,
        NO_DEVICES_FOUND,
        UNTRUSTED_REDIRECT,
    }

    class InvalidCredentials(message: String? = null) : VendorAuthException(ErrorKind.INVALID_CREDENTIALS, message)
    class TwoFactorRequired(message: String? = null) : VendorAuthException(ErrorKind.TWO_FACTOR_REQUIRED, message)
    class CaptchaRequired(message: String? = null) : VendorAuthException(ErrorKind.CAPTCHA_REQUIRED, message)
    class CaptchaInvalid(message: String? = null) : VendorAuthException(ErrorKind.CAPTCHA_INVALID, message)
    class QrExpired(message: String? = null) : VendorAuthException(ErrorKind.QR_EXPIRED, message)
    class QrRefused(message: String? = null) : VendorAuthException(ErrorKind.QR_REFUSED, message)
    class NetworkError(message: String? = null, cause: Throwable? = null) : VendorAuthException(ErrorKind.NETWORK_ERROR, message, cause)
    class RateLimited(message: String? = null) : VendorAuthException(ErrorKind.RATE_LIMITED, message)
    class UnexpectedResponse(message: String? = null, cause: Throwable? = null) : VendorAuthException(ErrorKind.UNEXPECTED_RESPONSE, message, cause)
    class NoDevicesFound(message: String? = null) : VendorAuthException(ErrorKind.NO_DEVICES_FOUND, message)
    class UntrustedRedirect(message: String? = null) : VendorAuthException(ErrorKind.UNTRUSTED_REDIRECT, message)
}

object VendorAuthKeyMatcher {
    @JvmStatic
    fun normalizeMac(mac: String?): String =
        mac.orEmpty().replace(Regex("[\\s:-]+"), "").uppercase(Locale.ROOT)

    @JvmStatic
    fun rankForTarget(devices: List<FetchedDeviceKey>, targetMac: String?): List<FetchedDeviceKey> {
        val target = normalizeMac(targetMac)
        return devices.mapIndexed { index, device ->
            val matched = target.isNotEmpty() && normalizeMac(device.mac) == target
            index to device.copy(exactMacMatch = matched)
        }.sortedWith(
            compareByDescending<Pair<Int, FetchedDeviceKey>> { it.second.exactMacMatch }
                .thenByDescending { it.second.isActive }
                .thenBy { it.first },
        ).map { it.second }
    }
}
