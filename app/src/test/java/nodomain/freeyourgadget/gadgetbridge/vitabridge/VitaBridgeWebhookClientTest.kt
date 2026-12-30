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

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeWebhookClientTest {

    private fun testEnvelope(kind: String = "event", eventType: String? = "scale_weighed") =
        VitaBridgeEnvelope(
            schemaVersion = 1,
            deliveryId = "550e8400-e29b-41d4-a716-446655440000",
            sentAt = "2026-11-29T07:54:07+08:00",
            timezone = "Asia/Shanghai",
            kind = kind,
            event = eventType?.let {
                EventPayload(
                    type = it,
                    occurredAt = "2026-11-29T07:54:05+08:00",
                    device = EventDeviceInfo(name = "MIBCS", type = "scale"),
                    payload = mapOf("weight_kg" to 70.45)
                )
            }
        )

    private fun interceptingClient(
        statusCode: Int,
        responseBody: String = "{}",
        contentType: String = "application/json",
        onRequest: (Request, String) -> Unit = { _, _ -> }
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            onRequest(req, buf.readUtf8())
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(statusCode)
                .message("Mock")
                .body(responseBody.toResponseBody(contentType.toMediaType()))
                .build()
        }
        .build()

    @Test
    fun disabledFlavor_returnsSkippedWithoutNetworkCall() {
        val client = VitaBridgeWebhookClient(
            httpClient = interceptingClient(200),
            internetAccessEnabled = false
        )
        val outcome = client.send(
            url = "https://example.com/webhook",
            bearerToken = "tok",
            hmacSecret = "sec",
            envelope = testEnvelope()
        )
        assertTrue(outcome is DeliveryOutcome.Skipped)
    }

    @Test
    fun invalidUrl_returnsPermanentFailure() {
        val client = VitaBridgeWebhookClient(
            httpClient = interceptingClient(200),
            internetAccessEnabled = true
        )
        val outcome = client.send(
            url = "ftp://example.com/webhook",
            bearerToken = "",
            hmacSecret = "",
            envelope = testEnvelope()
        )
        assertTrue(outcome is DeliveryOutcome.PermanentFailure)
    }

    @Test
    fun validRequest_sendsHeadersBearerAndHmacSignature() {
        var capturedRequest: Request? = null
        var capturedBody = ""
        val fixedEpochSec = 1_764_374_047L
        val secret = "super-secret-key"

        val client = VitaBridgeWebhookClient(
            httpClient = interceptingClient(200) { req, body ->
                capturedRequest = req
                capturedBody = body
            },
            internetAccessEnabled = true,
            nowSecondsProvider = { fixedEpochSec }
        )

        val envelope = testEnvelope()
        val outcome = client.send(
            url = "https://example.com/webhook",
            bearerToken = "my-token",
            hmacSecret = secret,
            envelope = envelope
        )

        assertTrue(outcome is DeliveryOutcome.Success)
        val req = capturedRequest!!
        assertEquals("Bearer my-token", req.header("Authorization"))
        assertEquals("1", req.header(VitaBridgeWebhookClient.HEADER_SCHEMA))
        assertEquals("event", req.header(VitaBridgeWebhookClient.HEADER_KIND))
        assertEquals("scale_weighed", req.header(VitaBridgeWebhookClient.HEADER_EVENT))
        assertEquals(envelope.deliveryId, req.header(VitaBridgeWebhookClient.HEADER_DELIVERY))
        assertEquals(fixedEpochSec.toString(), req.header(VitaBridgeWebhookClient.HEADER_TIMESTAMP))
        assertEquals(
            VitaBridgeWebhookClient.computeHmacSignature(secret, fixedEpochSec, capturedBody),
            req.header(VitaBridgeWebhookClient.HEADER_SIGNATURE)
        )
        assertTrue(capturedBody.contains("\"scale_weighed\""))
    }

    @Test
    fun server5xx_returnsRetryableFailure_and4xx_returnsPermanentFailure() {
        val retryClient = VitaBridgeWebhookClient(
            httpClient = interceptingClient(503),
            internetAccessEnabled = true
        )
        assertTrue(
            retryClient.send("https://example.com/webhook", "", "", testEnvelope())
                is DeliveryOutcome.RetryableFailure
        )

        val authFailClient = VitaBridgeWebhookClient(
            httpClient = interceptingClient(401),
            internetAccessEnabled = true
        )
        assertTrue(
            authFailClient.send("https://example.com/webhook", "", "", testEnvelope())
                is DeliveryOutcome.PermanentFailure
        )
    }

    @Test
    fun http200_jsonOkFalse_isClassifiedAsFailureAndPreservesReason() {
        val retryClient = VitaBridgeWebhookClient(
            httpClient = interceptingClient(200, responseBody = """{"ok":false,"error":"lock timeout"}"""),
            internetAccessEnabled = true,
        )
        val retryOutcome = retryClient.send("https://example.com/webhook", "", "", testEnvelope())
        assertTrue(retryOutcome is DeliveryOutcome.RetryableFailure)
        assertTrue((retryOutcome as DeliveryOutcome.RetryableFailure).reason.contains("lock timeout"))

        val authClient = VitaBridgeWebhookClient(
            httpClient = interceptingClient(200, responseBody = """{"ok":false,"code":401,"message":"bad key"}"""),
            internetAccessEnabled = true,
        )
        val authOutcome = authClient.send("https://example.com/webhook", "", "", testEnvelope())
        assertTrue(authOutcome is DeliveryOutcome.PermanentFailure)
        assertEquals(SinkErrorKind.AUTH, (authOutcome as DeliveryOutcome.PermanentFailure).errorKind)
        assertTrue(authOutcome.reason.contains("bad key"))

        val nonRetryClient = VitaBridgeWebhookClient(
            httpClient = interceptingClient(200, responseBody = """{"ok":false,"retryable":false,"error":"schema mismatch"}"""),
            internetAccessEnabled = true,
        )
        assertTrue(
            nonRetryClient.send("https://example.com/webhook", "", "", testEnvelope())
                is DeliveryOutcome.PermanentFailure
        )

        // Compatible responses stay Success
        for ((body, type) in listOf(
            "" to "text/plain",
            "OK" to "text/plain",
            """{"ok":true}""" to "application/json",
            """{"status":"received"}""" to "application/json",
            """{"ok":"false"}""" to "application/json",
        )) {
            val okClient = VitaBridgeWebhookClient(
                httpClient = interceptingClient(200, responseBody = body, contentType = type),
                internetAccessEnabled = true,
            )
            assertTrue(
                "Expected Success for body=$body",
                okClient.send("https://example.com/webhook", "", "", testEnvelope()) is DeliveryOutcome.Success,
            )
        }
    }

    @Test
    fun syncRecords_withoutRecordTypes_excludesOnlySelectedArrays() {
        val records = SyncRecords(
            steps = listOf(StepsEntry("s1", null, "pkg", "2026-12-30T08:00:00Z", "2026-12-30T08:01:00Z", 120)),
            activeCaloriesBurned = listOf(CaloriesEntry("c1", null, "pkg", "2026-12-30T08:00:00Z", "2026-12-30T08:01:00Z", 8.5)),
            weight = listOf(WeightEntry("w1", null, "pkg", "2026-12-30T07:00:00Z", 65.0)),
        )
        val filtered = records.withoutRecordTypes(setOf("active_calories_burned", "heart_rate"))
        assertTrue(filtered.activeCaloriesBurned.isEmpty())
        assertEquals(1, filtered.steps.size)
        assertEquals(1, filtered.weight.size)

        val payload = SyncPayload(
            mode = VitaBridgeHealthReader.MODE_INCREMENTAL,
            windowEnd = "2026-12-30T09:00:00Z",
            records = records,
        )
        assertEquals(2, payload.withoutRecordTypes(setOf("active_calories_burned")).totalRecordCount())
        assertEquals(3, payload.withoutRecordTypes(emptySet()).totalRecordCount())
    }

    @Test
    fun buildSummaryWebhookPayload_producesValidSummaryEnvelopeJson() {
        val rec = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_DAILY_SUMMARY,
            recordKey = "daily:2026-12-30",
            localDate = "2026-12-30",
            recordedAt = "2026-12-30T23:59:59+08:00",
            payload = org.json.JSONObject().put("steps", 8420),
        )
        val dev = DeviceStatusSnapshot(
            name = "Band 10",
            type = "band",
            addressHash = "abcdef123456",
            batteryPercent = 76,
            state = "initialized",
        )
        val (envelope, rawJson) = VitaBridgeSyncCoordinator.buildSummaryWebhookPayload(
            windowDays = 7,
            startDate = java.time.LocalDate.of(2026, 12, 24),
            endDate = java.time.LocalDate.of(2026, 12, 30),
            records = listOf(rec),
            devices = listOf(dev),
            zoneId = java.time.ZoneId.of("Asia/Shanghai"),
            sentAt = java.time.Instant.parse("2026-12-30T16:00:00Z"),
        )
        assertEquals("summary", envelope.kind)
        val json = org.json.JSONObject(rawJson)
        assertEquals(1, json.getInt("schema_version"))
        assertEquals("summary", json.getString("kind"))
        val summary = json.getJSONObject("summary")
        assertEquals(7, summary.getInt("window_days"))
        assertEquals("2026-12-24", summary.getString("date_start"))
        assertEquals("2026-12-30", summary.getString("date_end"))
        assertEquals(1, summary.getJSONArray("records").length())
        assertEquals(8420, summary.getJSONArray("records").getJSONObject(0).getJSONObject("payload").getInt("steps"))
        assertEquals(1, json.getJSONArray("devices").length())
        assertEquals(76, json.getJSONArray("devices").getJSONObject(0).getInt("battery_percent"))
    }
}
