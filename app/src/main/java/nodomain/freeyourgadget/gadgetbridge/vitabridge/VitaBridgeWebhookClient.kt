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
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.Instant
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

sealed class DeliveryOutcome {
    data class Success(
        val details: String,
        val httpCode: Int? = null
    ) : DeliveryOutcome()

    data class RetryableFailure(
        val reason: String,
        val httpCode: Int? = null,
        val errorKind: SinkErrorKind = SinkErrorKind.UNKNOWN
    ) : DeliveryOutcome()

    data class PermanentFailure(
        val reason: String,
        val httpCode: Int? = null,
        val errorKind: SinkErrorKind = SinkErrorKind.UNKNOWN
    ) : DeliveryOutcome()

    data class Skipped(val reason: String) : DeliveryOutcome()
}

/**
 * HTTP Webhook transport implementing the VitaBridge v1 single-URL contract.
 */
class VitaBridgeWebhookClient(
    private val httpClient: OkHttpClient = defaultClient(),
    private val internetAccessEnabled: Boolean = BuildConfig.INTERNET_ACCESS,
    private val nowSecondsProvider: () -> Long = { Instant.now().epochSecond },
    private val defaultContext: Context? = null,
) {
    @JvmOverloads
    fun send(
        url: String,
        bearerToken: String,
        hmacSecret: String,
        envelope: VitaBridgeEnvelope,
        rawJson: String = VitaBridgeJson.toJson(envelope),
        followRedirects: Boolean = true,
        context: Context? = defaultContext,
    ): DeliveryOutcome {
        if (!internetAccessEnabled) {
            return DeliveryOutcome.Skipped(
                context?.getString(R.string.vb_r2_hc_webhook_network_disabled)
                    ?: "Internet access is disabled in this build"
            )
        }
        val trimmedUrl = url.trim()
        if (!isValidWebhookUrl(trimmedUrl)) {
            return DeliveryOutcome.PermanentFailure(
                reason = context?.getString(R.string.vb_r2_hc_webhook_invalid_url)
                    ?: "Invalid endpoint URL; must start with https:// or http://",
                errorKind = SinkErrorKind.CONFIG
            )
        }

        val timestampSeconds = nowSecondsProvider()
        val requestBuilder = Request.Builder()
            .url(trimmedUrl)
            .post(rawJson.toRequestBody(JSON_MEDIA_TYPE))
            .header(HEADER_SCHEMA, envelope.schemaVersion.toString())
            .header(HEADER_KIND, envelope.kind)
            .header(HEADER_DELIVERY, envelope.deliveryId)
            .header(HEADER_TIMESTAMP, timestampSeconds.toString())

        val eventType = envelope.event?.type
        if (!eventType.isNullOrBlank()) {
            requestBuilder.header(HEADER_EVENT, eventType)
        }
        if (bearerToken.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${bearerToken.trim()}")
        }
        if (hmacSecret.isNotBlank()) {
            val signature = computeHmacSignature(hmacSecret.trim(), timestampSeconds, rawJson)
            requestBuilder.header(HEADER_SIGNATURE, signature)
        }

        return try {
            val client = if (followRedirects) httpClient else httpClient.newBuilder()
                .followRedirects(false).followSslRedirects(false).build()
            client.newCall(requestBuilder.build()).execute().use { response ->
                val code = response.code
                if (code in 200..299) {
                    val peekedBody = runCatching { response.peekBody(65_536L).string() }.getOrNull()
                    evaluateSuccessBody(code, peekedBody, context)
                } else if (code == 408 || code == 429 || code in 500..599) {
                    DeliveryOutcome.RetryableFailure("HTTP $code ${response.message}", httpCode = code, errorKind = SinkErrorKind.SERVER)
                } else if (code == 401 || code == 403) {
                    DeliveryOutcome.PermanentFailure("HTTP $code ${response.message}", httpCode = code, errorKind = SinkErrorKind.AUTH)
                } else {
                    DeliveryOutcome.PermanentFailure("HTTP $code ${response.message}", httpCode = code, errorKind = SinkErrorKind.SERVER)
                }
            }
        } catch (e: IOException) {
            LOG.warn("Webhook request failed due to network error: {}", e.message)
            DeliveryOutcome.RetryableFailure(
                context?.getString(R.string.vb_r2_hc_webhook_network_error)
                    ?: "Network connection failed; please retry later",
                errorKind = SinkErrorKind.NETWORK,
            )
        } catch (e: Exception) {
            LOG.error("Unexpected Webhook request error", e)
            DeliveryOutcome.PermanentFailure(
                context?.getString(R.string.vb_r2_hc_webhook_unknown_error)
                    ?: "Push failed; check configuration and retry"
            )
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeWebhookClient::class.java)
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        const val HEADER_SCHEMA = "X-VitaBridge-Schema"
        const val HEADER_KIND = "X-VitaBridge-Kind"
        const val HEADER_EVENT = "X-VitaBridge-Event"
        const val HEADER_DELIVERY = "X-VitaBridge-Delivery"
        const val HEADER_TIMESTAMP = "X-VitaBridge-Timestamp"
        const val HEADER_SIGNATURE = "X-VitaBridge-Signature"

        fun isValidWebhookUrl(url: String): Boolean {
            val lower = url.trim().lowercase()
            return lower.startsWith("https://") || lower.startsWith("http://")
        }

        fun computeHmacSignature(secret: String, timestampSeconds: Long, rawBody: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
            val signingInput = "$timestampSeconds.$rawBody".toByteArray(StandardCharsets.UTF_8)
            val digest = mac.doFinal(signingInput)
            val hex = buildString(digest.size * 2) {
                for (b in digest) {
                    append(String.format("%02x", b))
                }
            }
            return "sha256=$hex"
        }

        internal fun evaluateSuccessBody(
            httpCode: Int,
            rawBody: String?,
            context: Context? = null,
        ): DeliveryOutcome {
            val trimmed = rawBody?.trim().orEmpty()
            if (trimmed.startsWith("{")) {
                val json = runCatching { org.json.JSONObject(trimmed) }.getOrNull()
                if (json != null && json.has("ok") && !json.isNull("ok") && json.opt("ok") == false) {
                    val msg = (json.optString("error").takeIf { it.isNotBlank() }
                        ?: json.optString("message").takeIf { it.isNotBlank() }
                        ?: "ok=false").take(160)
                    val bodyCode = if (json.has("code") && !json.isNull("code")) {
                        json.optInt("code", -1).takeIf { it > 0 }
                    } else {
                        null
                    }
                    val retryable = if (json.has("retryable") && !json.isNull("retryable")) {
                        json.opt("retryable") as? Boolean
                    } else {
                        null
                    }
                    return when {
                        bodyCode == 401 || bodyCode == 403 -> DeliveryOutcome.PermanentFailure(
                            "HTTP $httpCode ($bodyCode): $msg",
                            httpCode = bodyCode,
                            errorKind = SinkErrorKind.AUTH,
                        )
                        retryable == false || (bodyCode != null && bodyCode in 400..499 && bodyCode != 408 && bodyCode != 429) ->
                            DeliveryOutcome.PermanentFailure(
                                "HTTP $httpCode: $msg",
                                httpCode = bodyCode ?: httpCode,
                                errorKind = SinkErrorKind.SERVER,
                            )
                        else -> DeliveryOutcome.RetryableFailure(
                            "HTTP $httpCode: $msg",
                            httpCode = bodyCode ?: httpCode,
                            errorKind = SinkErrorKind.SERVER,
                        )
                    }
                }
            }
            return DeliveryOutcome.Success(
                context?.getString(R.string.vb_r2_hc_webhook_success_http, httpCode)
                    ?: "Success (HTTP $httpCode)",
                httpCode = httpCode,
            )
        }

        private val sharedDefaultClient: OkHttpClient by lazy {
            VitaBridgeHttp.derive(
                connectTimeoutMs = 15_000L,
                readTimeoutMs = 30_000L,
                writeTimeoutMs = 30_000L,
                followRedirects = true,
            )
        }

        private fun defaultClient(): OkHttpClient = sharedDefaultClient
    }
}
