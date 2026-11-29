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
                .body("{}".toResponseBody("application/json".toMediaType()))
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
}
