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
    val retentionDays: Int = 30,
    val backfillRetentionDays: Int = 7,
    val encryptionEnabled: Boolean = false,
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
)

data class CloudRotateMcpResult(
    val mcpToken: String,
    val mcpTokenPrefix: String,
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
    ) : IOException("Cloud API HTTP $httpCode ($errorCode)")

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
        )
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
        action: (accessToken: String) -> T,
    ): T {
        val current = secrets.cloudV1Session()
            ?: throw ApiException(401, "not_signed_in", "Not signed in to VitaBridge cloud server")
        return try {
            action(current.accessToken)
        } catch (err: ApiException) {
            if (err.httpCode != 401 || current.refreshToken.isBlank()) throw err
            val (newAccess, newRefresh) = refresh(current.refreshToken)
            secrets.updateCloudV1Tokens(newAccess, newRefresh)
            action(newAccess)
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
                val (errCode, detail) = parseErrorBody(respText, response.message)
                // Never log request bodies or tokens.
                LOG.warn("Cloud API {} {} failed: HTTP {} ({})", method, path, code, errCode)
                throw ApiException(code, errCode, detail)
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
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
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
                    code == 408 || code == 429 || code in 500..599 -> DeliveryOutcome.RetryableFailure(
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
                    reason = context?.getString(R.string.vb_r2_hc_webhook_network_error)
                        ?: "Network connection failed; please retry later",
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

        private fun parseErrorBody(respText: String, fallbackMsg: String): Pair<String, String> {
            val obj = runCatching { JSONObject(respText) }.getOrNull() ?: return "http_error" to fallbackMsg
            val code = obj.optString("code", "").ifBlank { "http_error" }
            val detail = obj.optString("detail", "").ifBlank { fallbackMsg }
            return code to detail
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
