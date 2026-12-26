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
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.R
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

data class CloudV1Session(
    val server: String,
    val accountId: String,
    val accessToken: String,
    val refreshToken: String,
    val mcpToken: String? = null,
    val mcpTokenPrefix: String? = null,
    val recoveryCode: String? = null,
    val emailMasked: String? = null,
    val authMode: String = if (!emailMasked.isNullOrBlank()) AUTH_MODE_EMAIL else AUTH_MODE_ANONYMOUS,
    val retentionDays: Int = 30,
    val backfillRetentionDays: Int = 7,
    val encryptionEnabled: Boolean = false,
    val emailFull: String? = null,
    val mcpTokenLabel: String? = null,
) {
    val isEmailAccount: Boolean
        get() = authMode == AUTH_MODE_EMAIL || displayEmail != null

    val displayEmail: String?
        get() = emailFull?.takeIf { it.isNotBlank() } ?: emailMasked?.takeIf { it.isNotBlank() }

    val displayLabel: String
        get() = emailMasked?.takeIf { it.isNotBlank() } ?: accountId

    companion object {
        const val AUTH_MODE_EMAIL = "email"
        const val AUTH_MODE_ANONYMOUS = "anonymous"
    }
}

data class CloudAuthCapabilities(
    val emailEnabled: Boolean = true,
    val anonymousEnabled: Boolean = false,
    val inviteCodeRequired: Boolean = false,
    val passwordMinLength: Int = 8,
    val codeLength: Int = 6,
    val codeTtlSeconds: Int = 600,
    val resendCooldownSeconds: Int = 60,
    val registrationOpen: Boolean = true,
    val registrationFull: Boolean = false,
    val waitlistEnabled: Boolean = true,
    val maintenanceMode: Boolean = false,
    val maintenanceMessage: String = "",
)

data class CloudSendCodeResult(
    val expiresInSeconds: Int,
    val cooldownSeconds: Int,
)

data class CloudMcpCredentials(
    val accountId: String,
    val mcpUrl: String,
    val restBaseUrl: String,
    val restGuideUrl: String,
    val mcpTokenPrefix: String?,
    val lastUsedAt: String?,
    val retentionDays: Int,
    val backfillRetentionDays: Int,
    val encryptionEnabled: Boolean,
    val activeRecordCount: Int,
    val maxRecordsPerAccount: Int,
    val availableFrom: String?,
    val availableTo: String?,
    val emailMasked: String? = null,
    val authMode: String = CloudV1Session.AUTH_MODE_ANONYMOUS,
    val activeTokenCount: Int = 0,
)

data class CloudRotateMcpResult(
    val mcpToken: String,
    val mcpTokenPrefix: String,
    val mcpUrl: String,
    val restBaseUrl: String,
    val restGuideUrl: String,
)

data class CloudMcpTokenItem(
    val id: Int,
    val label: String,
    val tokenPrefix: String,
    val createdAt: String,
    val lastUsedAt: String?,
)

data class CloudMcpTokenList(
    val tokens: List<CloudMcpTokenItem>,
    val activeCount: Int,
    val maxTokens: Int,
    val mcpUrl: String,
    val restBaseUrl: String,
    val restGuideUrl: String,
)

data class CloudCreateMcpTokenResult(
    val id: Int,
    val label: String,
    val mcpToken: String,
    val mcpTokenPrefix: String,
    val createdAt: String,
    val mcpUrl: String,
    val restBaseUrl: String,
    val restGuideUrl: String,
)

data class CloudIngestResult(
    val deliveryId: String,
    val mode: String,
    val deduplicated: Boolean,
    val acceptedRecords: Int,
    val deletedRecords: Int,
    val acceptedEvents: Int,
    val ignoredEvents: Int,
    val activeRecordCount: Int,
    val maxRecordsPerAccount: Int,
    val retentionDays: Int,
)

data class CloudClearDataResult(
    val deletedRecords: Int,
    val deletedEvents: Int,
    val deletedDevices: Int,
)

enum class AssistantPromptTemplate {
    UNIVERSAL,
    MCP_JSON,
    REST_ONLY,
}

/**
 * R8-safe `/v1/` HTTP client for `vitabridge-server` (anonymous minimal accounts, gzipped batch
 * ingest, automatic 401 refresh-token rotation, and zero request-body/token logging).
 */
class VitaBridgeCloudClient(
    baseUrl: String,
    private val httpClient: OkHttpClient = defaultClient(),
    private val internetAccessEnabled: Boolean = BuildConfig.INTERNET_ACCESS,
    allowInsecureForTest: Boolean = false,
) {
    val server: String = if (allowInsecureForTest) {
        baseUrl.trim().trimEnd('/')
    } else {
        normalizeServer(baseUrl)
    }

    class ApiException(
        val httpCode: Int,
        val errorCode: String,
        val detail: String,
        val retryAfterSeconds: Int? = null,
    ) : IOException("Cloud API HTTP $httpCode ($errorCode)")

    fun getAuthCapabilities(): CloudAuthCapabilities {
        ensureInternetEnabled()
        val json = executeJson("GET", "/v1/auth/capabilities")
        val maintenanceMode = json.optBoolean("maintenance_mode", false)
        val registrationFull = json.optBoolean("registration_full", false)
        return CloudAuthCapabilities(
            emailEnabled = json.optBoolean("email_enabled", true),
            anonymousEnabled = json.optBoolean("anonymous_enabled", false),
            inviteCodeRequired = json.optBoolean("invite_code_required", false),
            passwordMinLength = json.optInt("password_min_length", 8).coerceAtLeast(8),
            codeLength = json.optInt("code_length", 6).coerceIn(4, 12),
            codeTtlSeconds = json.optInt("code_ttl_seconds", 600).coerceAtLeast(60),
            resendCooldownSeconds = json.optInt("resend_cooldown_seconds", 60).coerceAtLeast(1),
            registrationOpen = json.optBoolean("registration_open", !maintenanceMode && !registrationFull),
            registrationFull = registrationFull,
            waitlistEnabled = json.optBoolean("waitlist_enabled", true),
            maintenanceMode = maintenanceMode,
            maintenanceMessage = json.optString("maintenance_message", "").trim(),
        )
    }

    /** Joins the cloud beta waitlist when capacity is full. Returns true if email was already on the waitlist. */
    fun joinWaitlist(email: String, locale: String = "zh"): Boolean {
        ensureInternetEnabled()
        val body = JSONObject()
            .put("email", email.trim().lowercase())
            .put("locale", locale.trim().ifBlank { "zh" }.take(16))
        val json = executeJson("POST", "/v1/auth/waitlist", body = body.toString())
        return json.optBoolean("already_registered", false)
    }

    fun sendEmailCode(
        email: String,
        purpose: String,
        inviteCode: String? = null,
        locale: String = "zh",
    ): CloudSendCodeResult {
        ensureInternetEnabled()
        val body = JSONObject()
            .put("email", email.trim().lowercase())
            .put("purpose", purpose)
            .put("locale", locale.trim().ifBlank { "zh" }.take(16))
        val cleanedInvite = inviteCode?.trim().orEmpty()
        if (cleanedInvite.isNotEmpty()) {
            body.put("invite_code", cleanedInvite)
        }
        val json = executeJson("POST", "/v1/auth/email/send-code", body = body.toString())
        return CloudSendCodeResult(
            expiresInSeconds = json.optInt("expires_in", 600).coerceAtLeast(60),
            cooldownSeconds = json.optInt("cooldown_seconds", 60).coerceAtLeast(1),
        )
    }

    fun registerWithEmail(
        email: String,
        code: String,
        password: String,
        timezone: String,
        deviceLabel: String = "Android",
        inviteCode: String? = null,
    ): CloudV1Session {
        ensureInternetEnabled()
        val normalizedEmail = email.trim().lowercase()
        val body = JSONObject()
            .put("email", normalizedEmail)
            .put("code", code.trim())
            .put("password", password)
            .put("timezone", timezone.ifBlank { "UTC" })
            .put("device_label", deviceLabel.ifBlank { "Android" }.take(120))
        val cleanedInvite = inviteCode?.trim().orEmpty()
        if (cleanedInvite.isNotEmpty()) {
            body.put("invite_code", cleanedInvite)
        }
        val json = executeJson("POST", "/v1/auth/email/register", body = body.toString())
        return CloudV1Session(
            server = server,
            accountId = json.requireNonBlank("account_id"),
            accessToken = json.requireNonBlank("access_token"),
            refreshToken = json.requireNonBlank("refresh_token"),
            mcpToken = json.optNullableString("mcp_token"),
            mcpTokenPrefix = json.optNullableString("mcp_token_prefix"),
            recoveryCode = null,
            emailMasked = json.optNullableString("email_masked"),
            emailFull = normalizedEmail,
            authMode = CloudV1Session.AUTH_MODE_EMAIL,
            retentionDays = json.optInt("retention_days", 30).coerceAtLeast(1),
            backfillRetentionDays = json.optInt("backfill_retention_days", 7).coerceAtLeast(1),
            encryptionEnabled = json.optBoolean("encryption_enabled", false),
        )
    }

    fun loginWithEmail(
        email: String,
        password: String,
        deviceLabel: String = "Android",
    ): CloudV1Session {
        ensureInternetEnabled()
        val normalizedEmail = email.trim().lowercase()
        val body = JSONObject()
            .put("email", normalizedEmail)
            .put("password", password)
            .put("device_label", deviceLabel.ifBlank { "Android" }.take(120))
        val json = executeJson("POST", "/v1/auth/email/login", body = body.toString())
        return CloudV1Session(
            server = server,
            accountId = json.requireNonBlank("account_id"),
            accessToken = json.requireNonBlank("access_token"),
            refreshToken = json.requireNonBlank("refresh_token"),
            mcpToken = null,
            mcpTokenPrefix = json.optNullableString("mcp_token_prefix"),
            recoveryCode = null,
            emailMasked = json.optNullableString("email_masked"),
            emailFull = normalizedEmail,
            authMode = CloudV1Session.AUTH_MODE_EMAIL,
            retentionDays = json.optInt("retention_days", 30).coerceAtLeast(1),
            backfillRetentionDays = json.optInt("backfill_retention_days", 7).coerceAtLeast(1),
            encryptionEnabled = json.optBoolean("encryption_enabled", false),
        )
    }

    fun resetPasswordWithEmail(
        email: String,
        code: String,
        newPassword: String,
    ) {
        ensureInternetEnabled()
        val body = JSONObject()
            .put("email", email.trim().lowercase())
            .put("code", code.trim())
            .put("new_password", newPassword)
        executeJson("POST", "/v1/auth/email/reset-password", body = body.toString())
    }

    fun register(
        timezone: String,
        deviceLabel: String = "Android",
        inviteCode: String? = null,
    ): CloudV1Session {
        ensureInternetEnabled()
        val body = JSONObject()
            .put("timezone", timezone.ifBlank { "UTC" })
            .put("device_label", deviceLabel.ifBlank { "Android" }.take(120))
        val cleanedInvite = inviteCode?.trim().orEmpty()
        if (cleanedInvite.isNotEmpty()) {
            body.put("invite_code", cleanedInvite)
        }
        val json = executeJson("POST", "/v1/auth/register", body = body.toString())
        return CloudV1Session(
            server = server,
            accountId = json.requireNonBlank("account_id"),
            accessToken = json.requireNonBlank("access_token"),
            refreshToken = json.requireNonBlank("refresh_token"),
            mcpToken = json.optNullableString("mcp_token"),
            mcpTokenPrefix = json.optNullableString("mcp_token_prefix"),
            recoveryCode = json.optNullableString("recovery_code"),
            retentionDays = json.optInt("retention_days", 30).coerceAtLeast(1),
            backfillRetentionDays = json.optInt("backfill_retention_days", 7).coerceAtLeast(1),
            encryptionEnabled = json.optBoolean("encryption_enabled", false),
        )
    }

    fun login(
        accountId: String,
        recoveryCode: String,
        deviceLabel: String = "Android",
    ): CloudV1Session {
        ensureInternetEnabled()
        val body = JSONObject()
            .put("account_id", accountId.trim())
            .put("recovery_code", recoveryCode.trim())
            .put("device_label", deviceLabel.ifBlank { "Android" }.take(120))
        val json = executeJson("POST", "/v1/auth/login", body = body.toString())
        return CloudV1Session(
            server = server,
            accountId = json.requireNonBlank("account_id"),
            accessToken = json.requireNonBlank("access_token"),
            refreshToken = json.requireNonBlank("refresh_token"),
            mcpToken = null,
            mcpTokenPrefix = json.optNullableString("mcp_token_prefix"),
            recoveryCode = recoveryCode.trim(),
            retentionDays = json.optInt("retention_days", 30).coerceAtLeast(1),
            backfillRetentionDays = json.optInt("backfill_retention_days", 7).coerceAtLeast(1),
            encryptionEnabled = json.optBoolean("encryption_enabled", false),
        )
    }

    fun refresh(refreshToken: String): Pair<String, String> {
        ensureInternetEnabled()
        val body = JSONObject().put("refresh_token", refreshToken.trim())
        val json = executeJson("POST", "/v1/auth/refresh", body = body.toString())
        return json.requireNonBlank("access_token") to json.requireNonBlank("refresh_token")
    }

    fun logout(accessToken: String, refreshToken: String?) {
        ensureInternetEnabled()
        val body = JSONObject()
        if (!refreshToken.isNullOrBlank()) body.put("refresh_token", refreshToken.trim())
        executeJson("POST", "/v1/auth/logout", bearerToken = accessToken, body = body.toString())
    }

    fun getMcpCredentials(accessToken: String): CloudMcpCredentials {
        ensureInternetEnabled()
        val json = executeJson("GET", "/v1/mcp/credentials", bearerToken = accessToken)
        return CloudMcpCredentials(
            accountId = json.requireNonBlank("account_id"),
            mcpUrl = json.optString("mcp_url", "$server/mcp"),
            restBaseUrl = json.optString("rest_base_url", "$server/v1/health"),
            restGuideUrl = json.optString("rest_guide_url", "$server/v1/health/guide"),
            mcpTokenPrefix = json.optNullableString("mcp_token_prefix"),
            lastUsedAt = json.optNullableString("last_used_at"),
            retentionDays = json.optInt("retention_days", 30).coerceAtLeast(1),
            backfillRetentionDays = json.optInt("backfill_retention_days", 7).coerceAtLeast(1),
            encryptionEnabled = json.optBoolean("encryption_enabled", false),
            activeRecordCount = json.optInt("active_record_count", 0),
            maxRecordsPerAccount = json.optInt("max_records_per_account", 50_000),
            availableFrom = json.optNullableString("available_from"),
            availableTo = json.optNullableString("available_to"),
            emailMasked = json.optNullableString("email_masked"),
            authMode = json.optNullableString("auth_mode") ?: CloudV1Session.AUTH_MODE_ANONYMOUS,
            activeTokenCount = json.optInt("active_token_count", 0).coerceAtLeast(0),
        )
    }

    fun listMcpTokens(accessToken: String): CloudMcpTokenList {
        ensureInternetEnabled()
        val json = executeJson("GET", "/v1/mcp/tokens", bearerToken = accessToken)
        val arr = json.optJSONArray("tokens")
        val items = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    add(
                        CloudMcpTokenItem(
                            id = row.getInt("id"),
                            label = row.optString("label", "Default").ifBlank { "Default" },
                            tokenPrefix = row.requireNonBlank("token_prefix"),
                            createdAt = row.optString("created_at", ""),
                            lastUsedAt = row.optNullableString("last_used_at"),
                        )
                    )
                }
            }
        }
        return CloudMcpTokenList(
            tokens = items,
            activeCount = json.optInt("active_count", items.size).coerceAtLeast(0),
            maxTokens = json.optInt("max_tokens", 10).coerceAtLeast(1),
            mcpUrl = json.optString("mcp_url", "$server/mcp"),
            restBaseUrl = json.optString("rest_base_url", "$server/v1/health"),
            restGuideUrl = json.optString("rest_guide_url", "$server/v1/health/guide"),
        )
    }

    fun createMcpToken(accessToken: String, label: String): CloudCreateMcpTokenResult {
        ensureInternetEnabled()
        val cleaned = label.trim().ifEmpty { "Agent" }.take(80)
        val body = JSONObject().put("label", cleaned).toString()
        val json = executeJson("POST", "/v1/mcp/tokens", bearerToken = accessToken, body = body)
        return CloudCreateMcpTokenResult(
            id = json.getInt("id"),
            label = json.optString("label", cleaned).ifBlank { cleaned },
            mcpToken = json.requireNonBlank("mcp_token"),
            mcpTokenPrefix = json.requireNonBlank("mcp_token_prefix"),
            createdAt = json.optString("created_at", ""),
            mcpUrl = json.optString("mcp_url", "$server/mcp"),
            restBaseUrl = json.optString("rest_base_url", "$server/v1/health"),
            restGuideUrl = json.optString("rest_guide_url", "$server/v1/health/guide"),
        )
    }

    fun revokeMcpToken(accessToken: String, tokenId: Int) {
        ensureInternetEnabled()
        executeJson("DELETE", "/v1/mcp/tokens/$tokenId", bearerToken = accessToken)
    }

    fun rotateMcpToken(accessToken: String): CloudRotateMcpResult {
        ensureInternetEnabled()
        val json = executeJson("POST", "/v1/mcp/credentials/rotate", bearerToken = accessToken, body = "{}")
        return CloudRotateMcpResult(
            mcpToken = json.requireNonBlank("mcp_token"),
            mcpTokenPrefix = json.requireNonBlank("mcp_token_prefix"),
            mcpUrl = json.optString("mcp_url", "$server/mcp"),
            restBaseUrl = json.optString("rest_base_url", "$server/v1/health"),
            restGuideUrl = json.optString("rest_guide_url", "$server/v1/health/guide"),
        )
    }

    fun deleteAccountData(accessToken: String): CloudClearDataResult {
        ensureInternetEnabled()
        val json = executeJson("DELETE", "/v1/account/data", bearerToken = accessToken)
        return CloudClearDataResult(
            deletedRecords = json.optInt("deleted_records", 0),
            deletedEvents = json.optInt("deleted_events", 0),
            deletedDevices = json.optInt("deleted_devices", 0),
        )
    }

    fun deleteAccount(accessToken: String) {
        ensureInternetEnabled()
        executeJson("DELETE", "/v1/account", bearerToken = accessToken)
    }

    fun ingest(
        accessToken: String,
        payloadJson: String,
        gzip: Boolean = true,
    ): CloudIngestResult {
        ensureInternetEnabled()
        val rawBytes = payloadJson.toByteArray(StandardCharsets.UTF_8)
        if (rawBytes.size > MAX_INGEST_BYTES) {
            throw ApiException(413, "payload_too_large", "Payload exceeds 1 MiB limit")
        }
        val json = executeJson(
            method = "POST",
            path = "/v1/ingest",
            bearerToken = accessToken,
            body = payloadJson,
            gzip = gzip,
        )
        return CloudIngestResult(
            deliveryId = json.optString("delivery_id", ""),
            mode = json.optString("mode", "live"),
            deduplicated = json.optBoolean("deduplicated", false),
            acceptedRecords = json.optInt("accepted_records", 0),
            deletedRecords = json.optInt("deleted_records", 0),
            acceptedEvents = json.optInt("accepted_events", 0),
            ignoredEvents = json.optInt("ignored_events", 0),
            activeRecordCount = json.optInt("active_record_count", 0),
            maxRecordsPerAccount = json.optInt("max_records_per_account", 50_000),
            retentionDays = json.optInt("retention_days", 30),
        )
    }

    /**
     * Executes an authenticated call using the persisted [CloudV1Session]; on HTTP 401,
     * transparently rotates the refresh token once, persists it, and retries.
     */
    fun <T> executeWithAutoRefresh(
        secrets: VitaBridgeSecretStore,
        expectedSession: CloudV1Session? = null,
        action: (accessToken: String) -> T,
    ): T {
        fun currentSession(): CloudV1Session {
            val current = secrets.cloudV1Session()
                ?: throw ApiException(401, "not_signed_in", "Not signed in to VitaBridge cloud server")
            if (expectedSession != null &&
                (current.accountId != expectedSession.accountId || current.server != expectedSession.server)
            ) {
                throw ApiException(401, "account_changed", "Cloud account changed during sync")
            }
            return current
        }
        val initial = currentSession()
        return try {
            action(initial.accessToken)
        } catch (err: ApiException) {
            if (err.httpCode != 401) throw err
            val nextAccessToken = synchronized(REFRESH_LOCK) {
                val latest = currentSession()
                if (latest.accountId != initial.accountId || latest.server != initial.server) {
                    throw ApiException(401, "account_changed", "Cloud account changed during sync")
                }
                if (latest.accessToken != initial.accessToken && latest.accessToken.isNotBlank()) {
                    latest.accessToken
                } else {
                    if (latest.refreshToken.isBlank()) throw err
                    val (newAccess, newRefresh) = refresh(latest.refreshToken)
                    val after = currentSession()
                    if (after.accountId != latest.accountId || after.server != latest.server) {
                        throw ApiException(401, "account_changed", "Cloud account changed during sync")
                    }
                    secrets.updateCloudV1Tokens(newAccess, newRefresh)
                    newAccess
                }
            }
            action(nextAccessToken)
        }
    }

    private fun ensureInternetEnabled() {
        if (!internetAccessEnabled) {
            throw IOException("Internet access is disabled in this build")
        }
    }

    private fun executeJson(
        method: String,
        path: String,
        bearerToken: String? = null,
        body: String? = null,
        gzip: Boolean = false,
    ): JSONObject {
        val builder = Request.Builder()
            .url("$server$path")
            .header("Accept", "application/json")
        if (!bearerToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer ${bearerToken.trim()}")
        }
        val reqBody = if (body != null) {
            val raw = body.toByteArray(StandardCharsets.UTF_8)
            if (gzip) {
                builder.header("Content-Encoding", "gzip")
                gzipBytes(raw).toRequestBody(JSON_MEDIA_TYPE)
            } else {
                raw.toRequestBody(JSON_MEDIA_TYPE)
            }
        } else {
            null
        }
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(reqBody ?: ByteArray(0).toRequestBody(JSON_MEDIA_TYPE))
            "DELETE" -> if (reqBody != null) builder.delete(reqBody) else builder.delete()
            else -> builder.method(method, reqBody)
        }

        httpClient.newCall(builder.build()).execute().use { response ->
            val code = response.code
            val respText = response.body?.string().orEmpty()
            if (code !in 200..299) {
                val (errCode, detail, retryAfter) = parseErrorBody(respText, response.message)
                // Never log request bodies or tokens.
                LOG.warn("Cloud API {} {} failed: HTTP {} ({})", method, path, code, errCode)
                throw ApiException(code, errCode, detail, retryAfter)
            }
            if (respText.isBlank()) return JSONObject()
            return try {
                JSONObject(respText)
            } catch (e: Exception) {
                throw IOException("Invalid JSON response from cloud server", e)
            }
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeCloudClient::class.java)
        private val REFRESH_LOCK = Any()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val EMAIL_REGEX = Regex(
            "^[a-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}@[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$",
        )
        const val PURPOSE_REGISTER = "register"
        const val PURPOSE_RESET_PASSWORD = "reset_password"
        const val MAX_INGEST_BYTES = 1_048_576
        const val MAX_INGEST_ITEMS = 500
        const val SAFE_CHUNK_MAX_ITEMS = 300
        const val SAFE_CHUNK_MAX_BYTES = 850_000

        /**
         * Normalizes and strictly requires an `https://` base URL (rejects plaintext HTTP,
         * embedded credentials, query strings, fragments, and loopback hosts).
         */
        fun normalizeServer(value: String): String {
            val trimmed = value.trim()
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: throw IllegalArgumentException("Invalid HTTPS server URL")
            require(
                uri.scheme.equals("https", ignoreCase = true) &&
                    !uri.host.isNullOrBlank() &&
                    uri.rawUserInfo == null &&
                    uri.rawQuery == null &&
                    uri.rawFragment == null &&
                    uri.port in -1..65535 &&
                    uri.port != 0 &&
                    !VitaBridgeWebhookQuickSetup.isLoopbackHost(uri.host),
            ) { "Server URL must be a reachable https:// origin without credentials or query" }
            return uri.toASCIIString().trimEnd('/')
        }

        fun isValidServerUrl(value: String): Boolean =
            runCatching { normalizeServer(value) }.isSuccess

        fun isValidEmail(value: String): Boolean {
            if (value.contains('\r') || value.contains('\n') || value.contains('\u0000')) return false
            val cleaned = value.trim().lowercase()
            if (cleaned.length > 254 || cleaned.contains("..") || !EMAIL_REGEX.matches(cleaned)) return false
            val at = cleaned.indexOf('@')
            if (at <= 0) return false
            val local = cleaned.substring(0, at)
            val domain = cleaned.substring(at + 1)
            return !local.startsWith('.') && !local.endsWith('.') && domain.length <= 253
        }

        fun gzipBytes(raw: ByteArray): ByteArray {
            val bos = ByteArrayOutputStream(raw.size.coerceAtMost(65_536))
            GZIPOutputStream(bos).use { it.write(raw) }
            return bos.toByteArray()
        }

        fun outcomeFromThrowable(context: Context?, error: Throwable): DeliveryOutcome {
            if (error is ApiException) {
                val code = error.httpCode
                return when {
                    code == 401 || code == 403 -> DeliveryOutcome.PermanentFailure(
                        reason = context?.getString(R.string.vb_cloud_sync_err_auth, code)
                            ?: "HTTP $code auth failed",
                        httpCode = code,
                        errorKind = SinkErrorKind.AUTH,
                    )
                    code == 413 -> DeliveryOutcome.PermanentFailure(
                        reason = context?.getString(R.string.vb_cloud_sync_err_too_large)
                            ?: "HTTP 413 payload too large",
                        httpCode = code,
                        errorKind = SinkErrorKind.SERVER,
                    )
                    code == 429 && error.errorCode == "account_quota_exceeded" -> DeliveryOutcome.PermanentFailure(
                        reason = context?.getString(R.string.vb_cloud_sync_err_quota)
                            ?: "HTTP 429 cloud cache record quota reached",
                        httpCode = code,
                        errorKind = SinkErrorKind.SERVER,
                    )
                    code == 429 && error.errorCode == "account_storage_quota_exceeded" -> DeliveryOutcome.PermanentFailure(
                        reason = context?.getString(R.string.vb_cloud_sync_err_storage_quota)
                            ?: "HTTP 429 cloud storage quota reached",
                        httpCode = code,
                        errorKind = SinkErrorKind.SERVER,
                    )
                    code == 429 && error.errorCode == "ingest_rate_limited" -> DeliveryOutcome.RetryableFailure(
                        reason = context?.getString(R.string.vb_cloud_sync_err_rate_limited)
                            ?: "HTTP 429 hourly sync limit reached",
                        httpCode = code,
                        errorKind = SinkErrorKind.SERVER,
                    )
                    code == 503 && error.errorCode == "cloud_maintenance" -> DeliveryOutcome.RetryableFailure(
                        reason = context?.getString(R.string.vb_cloud_sync_err_maintenance)
                            ?: "Cloud sync under maintenance; local app data unaffected",
                        httpCode = code,
                        errorKind = SinkErrorKind.SERVER,
                    )
                    code in 500..599 -> DeliveryOutcome.RetryableFailure(
                        reason = context?.getString(R.string.vb_cloud_sync_err_server_down)
                            ?: "HTTP $code cloud server temporarily unavailable",
                        httpCode = code,
                        errorKind = SinkErrorKind.SERVER,
                    )
                    code == 408 || code == 429 -> DeliveryOutcome.RetryableFailure(
                        reason = "HTTP $code ${error.errorCode}",
                        httpCode = code,
                        errorKind = SinkErrorKind.SERVER,
                    )
                    else -> DeliveryOutcome.PermanentFailure(
                        reason = "HTTP $code ${error.errorCode}",
                        httpCode = code,
                        errorKind = SinkErrorKind.SERVER,
                    )
                }
            }
            if (error is IOException) {
                return DeliveryOutcome.RetryableFailure(
                    reason = context?.getString(R.string.vb_cloud_sync_err_network_down)
                        ?: "Cannot reach cloud server; local data unaffected",
                    errorKind = SinkErrorKind.NETWORK,
                )
            }
            return DeliveryOutcome.PermanentFailure(
                reason = context?.getString(R.string.vb_r2_hc_webhook_unknown_error)
                    ?: "Sync failed; check configuration and retry",
            )
        }

        fun buildAssistantPrompt(
            context: Context,
            template: AssistantPromptTemplate,
            serverBaseUrl: String,
            mcpToken: String,
            retentionDays: Int = 30,
        ): String {
            val base = serverBaseUrl.trim().trimEnd('/')
            val mcpUrl = "$base/mcp"
            val restBase = "$base/v1/health"
            val guideUrl = "$base/v1/health/guide"
            return when (template) {
                AssistantPromptTemplate.UNIVERSAL -> context.getString(
                    R.string.vb_cloud_prompt_universal,
                    mcpUrl,
                    guideUrl,
                    restBase,
                    mcpToken,
                    retentionDays,
                )
                AssistantPromptTemplate.MCP_JSON -> JSONObject()
                    .put(
                        "mcpServers",
                        JSONObject().put(
                            "vitabridge",
                            JSONObject()
                                .put("type", "http")
                                .put("url", mcpUrl)
                                .put("headers", JSONObject().put("Authorization", "Bearer $mcpToken")),
                        ),
                    )
                    .toString(2)
                AssistantPromptTemplate.REST_ONLY -> context.getString(
                    R.string.vb_cloud_prompt_rest_only,
                    restBase,
                    guideUrl,
                    mcpToken,
                )
            }
        }

        private fun parseErrorBody(respText: String, fallbackMsg: String): Triple<String, String, Int?> {
            val obj = runCatching { JSONObject(respText) }.getOrNull() ?: return Triple("http_error", fallbackMsg, null)
            val code = obj.optString("code", "").ifBlank { "http_error" }
            val detail = obj.optString("detail", "").ifBlank { fallbackMsg }
            val retryAfter = if (obj.has("retry_after") && !obj.isNull("retry_after")) {
                obj.optInt("retry_after", -1).takeIf { it > 0 }
            } else {
                null
            }
            return Triple(code, detail, retryAfter)
        }

        private fun JSONObject.requireNonBlank(key: String): String =
            optNullableString(key) ?: throw IOException("Missing cloud API field: $key")

        private fun JSONObject.optNullableString(key: String): String? =
            if (has(key) && !isNull(key)) optString(key, "").trim().takeIf { it.isNotEmpty() } else null

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
