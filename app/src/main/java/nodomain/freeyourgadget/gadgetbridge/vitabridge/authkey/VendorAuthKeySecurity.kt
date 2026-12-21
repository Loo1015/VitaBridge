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

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/**
 * Purpose-scoped strict HTTPS host allowlists, redirect validation, and sensitive-memory scrubbing.
 */
object VendorAuthKeySecurity {
    const val MAX_REDIRECT_HOPS = 8
    private const val XIAOMI_JSON_PREFIX = "&&&START&&&"

    private val DOMAIN_LABEL_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")

    enum class UrlScope(
        val exactHosts: Set<String>,
        val wildcardSuffixes: Set<String>,
    ) {
        XIAOMI_AUTH(
            exactHosts = setOf("account.xiaomi.com", "c.id.mi.com"),
            wildcardSuffixes = setOf("account.xiaomi.com"),
        ),
        XIAOMI_STS(
            exactHosts = setOf(
                "sts-hlth.io.mi.com",
                "sts.hlth.io.mi.com",
                "sts.api.io.mi.com",
                "account.xiaomi.com",
            ),
            wildcardSuffixes = setOf(
                "sts-hlth.io.mi.com",
                "sts.api.io.mi.com",
                "sts.io.mi.com",
                "account.xiaomi.com",
            ),
        ),
        XIAOMI_API(
            exactHosts = setOf("hlth.io.mi.com", "api.io.mi.com"),
            wildcardSuffixes = setOf("hlth.io.mi.com", "api.io.mi.com"),
        ),
        XIAOMI_2FA_NAV(
            exactHosts = setOf("account.xiaomi.com", "c.id.mi.com"),
            wildcardSuffixes = setOf("account.xiaomi.com"),
        ),
        ZEPP_API(
            exactHosts = setOf(
                "api-user-us2.zepp.com",
                "api-mifit-us2.zepp.com",
                "api-user.zepp.com",
                "api-mifit.zepp.com",
                "api-mifit-cn.zepp.com",
                "api-mifit-cn.huami.com",
                "account.huami.com",
            ),
            wildcardSuffixes = setOf("zepp.com", "huami.com"),
        ),
    }

    /**
     * Validates that [url] is an HTTPS port-443 URL without credentials, trailing-dot host,
     * or IP literal, and that its host matches [scope].
     */
    @JvmStatic
    fun requireAllowedUrl(url: String, scope: UrlScope): HttpUrl {
        if (url.isBlank() || url.any { it.code < 0x20 || it.code == 0x7F }) {
            throw VendorAuthException.UntrustedRedirect("Rejected malformed URL for scope ${scope.name}")
        }
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) {
            throw VendorAuthException.UntrustedRedirect("Rejected URL without scheme for scope ${scope.name}")
        }
        val rawScheme = url.substring(0, schemeEnd).lowercase(Locale.ROOT)
        if (rawScheme != "https") {
            throw VendorAuthException.UntrustedRedirect("Rejected non-HTTPS scheme for scope ${scope.name}")
        }
        val authorityStart = schemeEnd + 3
        var authorityEnd = url.length
        for (i in authorityStart until url.length) {
            val ch = url[i]
            if (ch == '/' || ch == '?' || ch == '#') {
                authorityEnd = i
                break
            }
        }
        val rawAuthority = url.substring(authorityStart, authorityEnd)
        if (rawAuthority.isEmpty() || rawAuthority.contains('@') || rawAuthority.contains('\\')) {
            throw VendorAuthException.UntrustedRedirect("Rejected authority with userinfo for scope ${scope.name}")
        }
        val rawHost = rawAuthority.substringBefore(':')
        if (rawHost.isEmpty() || rawHost.endsWith(".") || rawHost.startsWith(".")) {
            throw VendorAuthException.UntrustedRedirect("Rejected raw host for scope ${scope.name}")
        }

        val parsed = url.toHttpUrlOrNull()
            ?: throw VendorAuthException.UntrustedRedirect("Rejected unparseable URL for scope ${scope.name}")
        if (parsed.scheme != "https" || parsed.port != 443) {
            throw VendorAuthException.UntrustedRedirect("Rejected non-443 HTTPS URL for scope ${scope.name}")
        }
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            throw VendorAuthException.UntrustedRedirect("Rejected URL with credentials for scope ${scope.name}")
        }
        val host = parsed.host.lowercase(Locale.ROOT)
        if (!isAllowedHost(host, scope)) {
            throw VendorAuthException.UntrustedRedirect("Host not permitted for scope ${scope.name}")
        }
        return parsed
    }

    @JvmStatic
    fun isAllowedUrl(url: String, scope: UrlScope): Boolean = try {
        requireAllowedUrl(url, scope)
        true
    } catch (_: VendorAuthException.UntrustedRedirect) {
        false
    }

    // Xiaomi's mobile safety-phone page may signal the host by changing only its fragment.
    // It does this even on a failed confirmation. Only the approval response authenticates.
    fun isPhoneConfirmationClosed(url: String): Boolean {
        if (!isAllowedUrl(url, UrlScope.XIAOMI_AUTH)) return false
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.host == "account.xiaomi.com" && parsed.fragment == "closewebview" &&
            parsed.encodedPath.trimEnd('/').substringAfterLast('/') in setOf("verifyPhone", "verifyPhoneComplete")
    }

    /**
     * Validates a bare hostname against [scope]. Supports multi-level subdomains
     * (`host.endsWith(".$suffix")`) while rejecting empty hosts, trailing dots,
     * IPv4/IPv6 literals, and forged suffixes lacking a leading dot separator.
     */
    @JvmStatic
    fun isAllowedHost(rawHost: String, scope: UrlScope): Boolean {
        val host = rawHost.trim().lowercase(Locale.ROOT)
        if (host.isEmpty() || host.length > 253) return false
        if (host.startsWith(".") || host.endsWith(".") || host.contains("..")) return false
        if (host.contains(':') || host.contains('[') || host.contains(']') || host.contains('/')) return false

        val labels = host.split('.')
        if (labels.size < 2) return false
        if (labels.last().all { it.isDigit() }) return false // Rejects IPv4 and numeric pseudo-TLDs.
        if (labels.any { !DOMAIN_LABEL_REGEX.matches(it) }) return false

        if (host in scope.exactHosts) return true
        return scope.wildcardSuffixes.any { suffix ->
            host.endsWith(".$suffix") && host.length > suffix.length + 1
        }
    }

    /**
     * Resolves a potentially relative redirect [location] against [current] and validates the target
     * against [scope].
     */
    @JvmStatic
    fun resolveRedirectUrl(current: HttpUrl, location: String, scope: UrlScope): HttpUrl {
        val trimmed = location.trim()
        if (trimmed.isEmpty() || trimmed.any { it.code < 0x20 || it.code == 0x7F }) {
            throw VendorAuthException.UntrustedRedirect("Rejected empty or control redirect for scope ${scope.name}")
        }
        val resolved = current.resolve(trimmed)
            ?: throw VendorAuthException.UntrustedRedirect("Rejected unresolvable redirect for scope ${scope.name}")
        return requireAllowedUrl(resolved.toString(), scope)
    }

    @JvmStatic
    fun zeroChars(chars: CharArray?) {
        chars?.fill('\u0000')
    }

    @JvmStatic
    fun zeroBytes(bytes: ByteArray?) {
        bytes?.fill(0)
    }

    @JvmStatic
    fun stripXiaomiJsonPrefix(raw: String): String {
        val trimmed = raw.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return if (trimmed.startsWith(XIAOMI_JSON_PREFIX)) {
            trimmed.substring(XIAOMI_JSON_PREFIX.length).trim()
        } else {
            trimmed.trim()
        }
    }

    @JvmStatic
    fun isValid32HexKey(value: String?): Boolean {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val body = if (trimmed.startsWith("0x", ignoreCase = true)) trimmed.substring(2) else trimmed
        return body.length == 32 && body.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    @JvmStatic
    fun normalize32HexLower(value: String): String {
        val trimmed = value.trim()
        val body = if (trimmed.startsWith("0x", ignoreCase = true)) trimmed.substring(2) else trimmed
        return body.lowercase(Locale.ROOT)
    }

    @JvmStatic
    fun isValidMiFitnessKey(value: String?): Boolean {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        if (isValid32HexKey(trimmed)) return true
        // Accept plaintext numeric user IDs of length >= 5 (rejects sentinel "0"/"1").
        return trimmed.length >= 5 && trimmed.all { it in '0'..'9' }
    }
}
