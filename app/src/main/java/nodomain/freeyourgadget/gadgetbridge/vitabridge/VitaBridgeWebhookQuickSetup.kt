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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.R
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/**
 * Pure, R8-safe helper for beginner-friendly AI Webhook setup:
 * - Builds the localized onboarding prompt grounded in the VitaBridge v1 envelope contract.
 * - Parses pasted Webhook configs from raw JSON, fenced code blocks inside full AI replies,
 *   labeled plain-text lines, or a bare HTTP(S) URL.
 * - Validates endpoint URLs and blocks loopback hosts (`localhost`, `127.0.0.0/8`, `::1`, `0.0.0.0`)
 *   that resolve to the phone itself instead of the user's server or PC.
 * - Masks secrets for confirmation previews and maps HTTP/network failures to plain-language hints.
 */
object VitaBridgeWebhookQuickSetup {

    val SUPPORTED_INTERVAL_MINUTES: List<Int> = listOf(15, 30, 60, 180, 360, 720)
    const val DEFAULT_INTERVAL_MINUTES: Int = 60

    private val WRAPPER_KEYS = listOf("vitabridge_webhook", "vitabridge", "webhook", "config")
    private val URL_KEYS = listOf("url", "webhook_url", "webhookUrl", "endpoint", "endpoint_url", "endpointUrl")
    private val TOKEN_KEYS = listOf("token", "bearer_token", "bearerToken", "bearer", "auth_token", "authToken")
    private val HMAC_KEYS = listOf("hmac", "hmac_secret", "hmacSecret", "signing_secret", "signingSecret", "secret")
    private val INTERVAL_KEYS = listOf("interval", "interval_minutes", "intervalMinutes", "push_interval", "pushInterval")

    private val FENCED_BLOCK_REGEX = Regex("""```(?:[a-zA-Z0-9_-]+)?\s*([\s\S]*?)```""")
    private val LABELED_LINE_REGEX = Regex("""^\s*(?:[-*•]+|\d+[.)、])\s*(.+?)\s*[:：]\s*(.*)$|^\s*([^:：]{1,40})\s*[:：]\s*(.*)$""")
    private val NUMBER_REGEX = Regex("""(\d+)""")
    private val HOUR_UNIT_REGEX = Regex("""\d+\s*(?:h|hr|hrs|hour|hours|小时|钟头)\b|\d+\s*(?:小时|钟头)""", RegexOption.IGNORE_CASE)

    private val PLACEHOLDER_HOSTS = setOf(
        "your-host",
        "your-host.com",
        "your-domain",
        "your-domain.com",
        "your-server",
        "your-server.com",
        "your-webhook-host",
        "replace-me",
    )

    private val EMPTY_TEXT_PLACEHOLDERS = setOf(
        "",
        "-",
        "--",
        "—",
        "none",
        "null",
        "nil",
        "n/a",
        "na",
        "empty",
        "blank",
        "leave blank",
        "not set",
        "disabled",
        "optional",
        "无",
        "空",
        "留空",
        "不填",
        "未启用",
        "未设置",
        "可选",
    )

    enum class UrlValidationError {
        INVALID_FORMAT,
        LOOPBACK_HOST,
        PLACEHOLDER_HOST,
    }

    enum class FailureReason {
        EMPTY,
        NO_CONFIG_FOUND,
        MISSING_URL,
        INVALID_URL,
        LOOPBACK_URL,
        PLACEHOLDER_URL,
    }

    enum class FriendlyFailureKind {
        AUTH,
        NOT_FOUND,
        METHOD_NOT_ALLOWED,
        SERVER_RETRYABLE,
        NETWORK,
        CONFIG,
        GENERIC,
    }

    data class ParsedWebhookConfig(
        val url: String,
        val hostDisplay: String,
        val isCleartextHttp: Boolean,
        val bearerToken: String,
        val hmacSecret: String,
        val intervalMinutes: Int,
        val rawIntervalMinutes: Int? = null,
    ) {
        val isIntervalSnapped: Boolean
            get() = rawIntervalMinutes != null && rawIntervalMinutes != intervalMinutes
    }

    sealed class ParseResult {
        data class Success(val config: ParsedWebhookConfig) : ParseResult()
        data class Failure(val reason: FailureReason) : ParseResult()
    }

    fun buildOnboardingPrompt(context: Context): String =
        context.getString(R.string.vb_webhook_ai_prompt)

    /**
     * Validates an endpoint URL for user-facing entry (manual dialog and one-tap paste).
     * Uses OkHttp's canonical URL parser without performing any DNS lookups.
     */
    fun validateEndpointUrl(rawUrl: String): UrlValidationError? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return UrlValidationError.INVALID_FORMAT
        val lower = trimmed.lowercase(Locale.ROOT)
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return UrlValidationError.INVALID_FORMAT
        }
        val authority = trimmed.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.any { it in "<>{}\"\\^`| " || it.isWhitespace() }) {
            return UrlValidationError.INVALID_FORMAT
        }
        val parsed = trimmed.toHttpUrlOrNull() ?: return UrlValidationError.INVALID_FORMAT
        if (parsed.host.isBlank() || parsed.host.any { it in "<>{}" }) return UrlValidationError.INVALID_FORMAT
        if (isLoopbackHost(parsed.host)) return UrlValidationError.LOOPBACK_HOST
        if (isPlaceholderHost(parsed.host)) return UrlValidationError.PLACEHOLDER_HOST
        return null
    }

    fun isPlaceholderHost(host: String): Boolean {
        val normalized = host.trim().lowercase(Locale.ROOT)
        return normalized in PLACEHOLDER_HOSTS
    }

    fun isLoopbackHost(host: String): Boolean {
        val normalized = host.trim().trimStart('[').trimEnd(']').lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return false
        return normalized == "localhost" ||
            normalized.endsWith(".localhost") ||
            normalized == "0.0.0.0" ||
            normalized == "::1" ||
            normalized == "0:0:0:0:0:0:0:1" ||
            normalized == "::" ||
            normalized.startsWith("127.") ||
            normalized.startsWith("::ffff:127.")
    }

    fun normalizeIntervalMinutes(minutes: Int): Int {
        val clamped = minutes.coerceIn(SUPPORTED_INTERVAL_MINUTES.first(), SUPPORTED_INTERVAL_MINUTES.last())
        return SUPPORTED_INTERVAL_MINUTES.minByOrNull { abs(it - clamped) } ?: DEFAULT_INTERVAL_MINUTES
    }

    /**
     * Masks a secret for confirmation summaries without ever revealing the full value.
     */
    fun maskSecret(secret: String): String {
        val trimmed = secret.trim()
        return when {
            trimmed.isEmpty() -> ""
            trimmed.length <= 4 -> "••••"
            trimmed.length <= 8 -> "••••${trimmed.takeLast(2)}"
            else -> "••••${trimmed.takeLast(4)}"
        }
    }

    /**
     * Parses a pasted Webhook config from raw JSON, fenced code blocks, embedded JSON objects,
     * labeled plain-text lines, or a bare HTTP(S) URL.
     */
    fun parseConfig(rawInput: String): ParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ParseResult.Failure(FailureReason.EMPTY)

        var sawJsonMissingUrl = false
        var deferredFailure: FailureReason? = null
        val jsonCandidates = collectJsonCandidates(trimmed)
        for (candidate in jsonCandidates) {
            val obj = runCatching { JSONObject(candidate) }.getOrNull() ?: continue
            val target = unwrapConfigObject(obj)
            val hasUrlKey = firstKeyPresent(target, URL_KEYS) != null
            val hasOtherKnownKey = firstKeyPresent(target, TOKEN_KEYS) != null ||
                firstKeyPresent(target, HMAC_KEYS) != null ||
                firstKeyPresent(target, INTERVAL_KEYS) != null
            if (!hasUrlKey && !hasOtherKnownKey) continue
            val url = readJsonString(target, URL_KEYS)
            if (url.isEmpty()) {
                sawJsonMissingUrl = true
                continue
            }
            val token = readJsonString(target, TOKEN_KEYS)
            val hmac = readJsonString(target, HMAC_KEYS)
            val rawInterval = readJsonInterval(target, INTERVAL_KEYS)
            val built = buildSuccessOrUrlFailure(url, token, hmac, rawInterval)
            if (built is ParseResult.Success) return built
            val reason = (built as ParseResult.Failure).reason
            if (reason == FailureReason.PLACEHOLDER_URL) {
                if (deferredFailure == null) deferredFailure = reason
                continue
            }
            return built
        }

        // Fall back to labeled plain-text lines (e.g. "- 接收地址 (URL): https://...").
        val labeled = parseLabeledText(trimmed)
        if (labeled is ParseResult.Success) return labeled
        if (labeled != null && deferredFailure == null) return labeled

        // Finally, accept a bare single HTTP(S) URL for convenience.
        val cleanedSingle = stripWrappingDelimiters(trimmed)
        if (!cleanedSingle.any { it.isWhitespace() }) {
            val lower = cleanedSingle.lowercase(Locale.ROOT)
            if (lower.startsWith("https://") || lower.startsWith("http://")) {
                return buildSuccessOrUrlFailure(cleanedSingle, "", "", null)
            }
        }

        return ParseResult.Failure(
            deferredFailure ?: if (sawJsonMissingUrl) FailureReason.MISSING_URL else FailureReason.NO_CONFIG_FOUND,
        )
    }

    fun classifyFailure(errorKind: SinkErrorKind, httpCode: Int?): FriendlyFailureKind = when {
        httpCode == 401 || httpCode == 403 || errorKind == SinkErrorKind.AUTH -> FriendlyFailureKind.AUTH
        httpCode == 404 -> FriendlyFailureKind.NOT_FOUND
        httpCode == 405 -> FriendlyFailureKind.METHOD_NOT_ALLOWED
        httpCode == 408 || httpCode == 429 || (httpCode != null && httpCode in 500..599) -> FriendlyFailureKind.SERVER_RETRYABLE
        errorKind == SinkErrorKind.NETWORK -> FriendlyFailureKind.NETWORK
        errorKind == SinkErrorKind.CONFIG -> FriendlyFailureKind.CONFIG
        else -> FriendlyFailureKind.GENERIC
    }

    fun formatFriendlyFailure(context: Context, health: SinkHealth, fallback: String): String {
        val code = health.httpCode
        return when (classifyFailure(health.errorKind, code)) {
            FriendlyFailureKind.AUTH -> context.getString(R.string.vb_webhook_err_auth, code ?: 401)
            FriendlyFailureKind.NOT_FOUND -> context.getString(R.string.vb_webhook_err_not_found)
            FriendlyFailureKind.METHOD_NOT_ALLOWED -> context.getString(R.string.vb_webhook_err_method_not_allowed)
            FriendlyFailureKind.SERVER_RETRYABLE -> context.getString(R.string.vb_webhook_err_server_retry, code ?: 500)
            FriendlyFailureKind.NETWORK -> context.getString(R.string.vb_webhook_err_network)
            FriendlyFailureKind.CONFIG -> context.getString(R.string.vb_webhook_err_invalid_url)
            FriendlyFailureKind.GENERIC -> fallback
        }
    }

    fun urlValidationMessage(context: Context, error: UrlValidationError): CharSequence = when (error) {
        UrlValidationError.INVALID_FORMAT -> context.getString(R.string.vb_webhook_err_invalid_url)
        UrlValidationError.LOOPBACK_HOST -> context.getString(R.string.vb_webhook_err_loopback_url)
        UrlValidationError.PLACEHOLDER_HOST -> context.getString(R.string.vb_webhook_err_placeholder_url)
    }

    fun parseFailureMessage(context: Context, reason: FailureReason): CharSequence = when (reason) {
        FailureReason.EMPTY -> context.getString(R.string.vb_webhook_paste_err_empty)
        FailureReason.NO_CONFIG_FOUND -> context.getString(R.string.vb_webhook_paste_err_unrecognized)
        FailureReason.MISSING_URL -> context.getString(R.string.vb_webhook_paste_err_missing_url)
        FailureReason.INVALID_URL -> context.getString(R.string.vb_webhook_err_invalid_url)
        FailureReason.LOOPBACK_URL -> context.getString(R.string.vb_webhook_err_loopback_url)
        FailureReason.PLACEHOLDER_URL -> context.getString(R.string.vb_webhook_err_placeholder_url)
    }

    private fun buildSuccessOrUrlFailure(
        rawUrl: String,
        bearerToken: String,
        hmacSecret: String,
        rawInterval: Int?,
    ): ParseResult {
        val url = rawUrl.trim()
        when (validateEndpointUrl(url)) {
            UrlValidationError.INVALID_FORMAT -> return ParseResult.Failure(FailureReason.INVALID_URL)
            UrlValidationError.LOOPBACK_HOST -> return ParseResult.Failure(FailureReason.LOOPBACK_URL)
            UrlValidationError.PLACEHOLDER_HOST -> return ParseResult.Failure(FailureReason.PLACEHOLDER_URL)
            null -> Unit
        }
        val parsed = url.toHttpUrlOrNull() ?: return ParseResult.Failure(FailureReason.INVALID_URL)
        val defaultPort = if (parsed.isHttps) 443 else 80
        val hostDisplay = if (parsed.port == defaultPort) parsed.host else "${parsed.host}:${parsed.port}"
        val normalizedInterval = rawInterval?.let(::normalizeIntervalMinutes) ?: DEFAULT_INTERVAL_MINUTES
        return ParseResult.Success(
            ParsedWebhookConfig(
                url = url,
                hostDisplay = hostDisplay,
                isCleartextHttp = !parsed.isHttps,
                bearerToken = bearerToken.trim(),
                hmacSecret = hmacSecret.trim(),
                intervalMinutes = normalizedInterval,
                rawIntervalMinutes = rawInterval,
            ),
        )
    }

    private fun collectJsonCandidates(text: String): List<String> {
        val out = LinkedHashSet<String>()
        if (text.startsWith("{") && text.endsWith("}")) {
            out.add(text)
        }
        FENCED_BLOCK_REGEX.findAll(text).forEach { match ->
            val block = match.groupValues[1].trim()
            if (block.startsWith("{") && block.endsWith("}")) {
                out.add(block)
            }
            extractBalancedJsonObjects(block, out)
        }
        extractBalancedJsonObjects(text, out)
        return out.toList()
    }

    private fun extractBalancedJsonObjects(text: String, out: MutableSet<String>) {
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        for (i in text.indices) {
            val c = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && start >= 0) {
                            out.add(text.substring(start, i + 1))
                            start = -1
                        }
                    }
                }
            }
        }
    }

    private fun unwrapConfigObject(obj: JSONObject): JSONObject {
        for (wrapper in WRAPPER_KEYS) {
            val nested = obj.optJSONObject(wrapper)
            if (nested != null) return nested
        }
        return obj
    }

    private fun firstKeyPresent(obj: JSONObject, keys: List<String>): String? {
        for (key in keys) {
            if (obj.has(key)) return key
        }
        val names = obj.keys()
        val lowerWanted = keys.associateBy { it.lowercase(Locale.ROOT) }
        while (names.hasNext()) {
            val actual = names.next()
            if (actual.lowercase(Locale.ROOT) in lowerWanted) return actual
        }
        return null
    }

    private fun readJsonString(obj: JSONObject, keys: List<String>): String {
        val key = firstKeyPresent(obj, keys) ?: return ""
        if (obj.isNull(key)) return ""
        val value = obj.opt(key) ?: return ""
        return when (value) {
            is String -> value.trim()
            is Boolean, is JSONObject, is org.json.JSONArray -> ""
            else -> value.toString().trim()
        }
    }

    private fun readJsonInterval(obj: JSONObject, keys: List<String>): Int? {
        val key = firstKeyPresent(obj, keys) ?: return null
        if (obj.isNull(key)) return null
        val value = obj.opt(key) ?: return null
        return when (value) {
            is Number -> value.toInt().takeIf { it > 0 }
            is String -> parseIntervalMinutesText(value)
            else -> null
        }
    }

    private fun parseLabeledText(text: String): ParseResult? {
        var url: String? = null
        var token = ""
        var hmac = ""
        var interval: Int? = null
        var matchedAnyLabel = false

        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            i++
            if (line.isEmpty()) continue
            val match = LABELED_LINE_REGEX.matchEntire(line) ?: continue
            val rawLabel = (match.groupValues[1].ifEmpty { match.groupValues[3] })
                .replace("*", "")
                .replace("`", "")
                .trim()
            var rawValue = (if (match.groupValues[1].isNotEmpty()) match.groupValues[2] else match.groupValues[4]).trim()
            val labelLower = rawLabel.lowercase(Locale.ROOT)
            val isValueField = isUrlLabel(labelLower) || isHmacLabel(labelLower) || isTokenLabel(labelLower)
            if (rawValue.isEmpty() && isValueField && i < lines.size) {
                val nextLine = lines[i].trim()
                val nextCleaned = stripWrappingDelimiters(nextLine)
                if (nextCleaned.isNotEmpty() &&
                    !nextCleaned.any { it.isWhitespace() } &&
                    !nextLine.startsWith("#") &&
                    !nextLine.startsWith("-") &&
                    !nextLine.startsWith("*") &&
                    LABELED_LINE_REGEX.matchEntire(nextLine) == null
                ) {
                    rawValue = nextLine
                    i++
                }
            }
            val cleanedValue = stripWrappingDelimiters(rawValue)

            when {
                isUrlLabel(labelLower) -> {
                    matchedAnyLabel = true
                    if (!isEmptyTextPlaceholder(cleanedValue)) {
                        url = cleanedValue
                    }
                }
                isHmacLabel(labelLower) -> {
                    matchedAnyLabel = true
                    hmac = if (isEmptyTextPlaceholder(cleanedValue)) "" else cleanedValue
                }
                isTokenLabel(labelLower) -> {
                    matchedAnyLabel = true
                    token = if (isEmptyTextPlaceholder(cleanedValue)) "" else cleanedValue
                }
                isIntervalLabel(labelLower) -> {
                    matchedAnyLabel = true
                    interval = parseIntervalMinutesText(cleanedValue)
                }
            }
        }

        if (!matchedAnyLabel) return null
        val resolvedUrl = url?.trim().orEmpty()
        if (resolvedUrl.isEmpty()) return ParseResult.Failure(FailureReason.MISSING_URL)
        return buildSuccessOrUrlFailure(resolvedUrl, token, hmac, interval)
    }

    private fun isUrlLabel(label: String): Boolean =
        label.contains("接收地址") ||
            label.contains("接口地址") ||
            label.contains("推送地址") ||
            label == "地址" ||
            label == "url" ||
            label.contains("webhook url") ||
            label.contains("webhook_url") ||
            label.contains("(url)") ||
            label.contains("（url）") ||
            label.contains("endpoint")

    private fun isTokenLabel(label: String): Boolean =
        label.contains("bearer") ||
            label == "token" ||
            label.contains("auth_token") ||
            label.contains("访问令牌") ||
            label.contains("鉴权令牌") ||
            label.contains("令牌")

    private fun isHmacLabel(label: String): Boolean =
        label.contains("hmac") ||
            label.contains("signing") ||
            label.contains("签名密钥") ||
            label == "secret" ||
            label == "密钥"

    private fun isIntervalLabel(label: String): Boolean =
        label.contains("interval") ||
            label.contains("推送频率") ||
            label.contains("推送周期") ||
            label == "频率" ||
            label == "周期"

    private fun parseIntervalMinutesText(text: String): Int? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val digits = NUMBER_REGEX.find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (digits <= 0) return null
        return if (HOUR_UNIT_REGEX.containsMatchIn(trimmed)) digits * 60 else digits
    }

    private fun stripWrappingDelimiters(raw: String): String {
        var value = raw.trim()
        while (value.length >= 2) {
            if (value.length >= 4 && value.startsWith("**") && value.endsWith("**")) {
                value = value.substring(2, value.length - 2).trim()
                continue
            }
            val first = value.first()
            val last = value.last()
            val wrapped = (first == '`' && last == '`') ||
                (first == '"' && last == '"') ||
                (first == '\'' && last == '\'') ||
                (first == '「' && last == '」') ||
                (first == '<' && last == '>' && (value.startsWith("<http://", true) || value.startsWith("<https://", true)))
            if (wrapped) {
                value = value.substring(1, value.length - 1).trim()
            } else {
                break
            }
        }
        return value
    }

    private fun isEmptyTextPlaceholder(value: String): Boolean {
        val unwrapped = value.trim()
            .removePrefix("(").removeSuffix(")")
            .removePrefix("（").removeSuffix("）")
            .removePrefix("[").removeSuffix("]")
            .trim()
            .lowercase(Locale.ROOT)
        return unwrapped in EMPTY_TEXT_PLACEHOLDERS
    }
}
