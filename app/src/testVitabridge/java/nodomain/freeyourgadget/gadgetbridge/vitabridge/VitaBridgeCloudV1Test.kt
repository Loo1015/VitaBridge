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

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.health.connect.client.records.SleepSessionRecord
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.zip.GZIPInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeCloudV1Test {

    private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun localizedContext(locale: Locale): Context {
        val base = RuntimeEnvironment.getApplication()
        val cfg = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(cfg)
    }

    @Test
    fun payloadBuilder_stripsGpsRouteAndRawArrays_alignsLocalDate_andGatesWorkoutNotes() {
        val records = SyncRecords(
            steps = listOf(
                StepsEntry("s1", null, "pkg.band", "2026-12-06T00:30:00+08:00", "2026-12-06T01:00:00+08:00", 500),
                StepsEntry("s2", null, "pkg.band", "2026-12-06T09:00:00+08:00", "2026-12-06T09:30:00+08:00", 2500),
            ),
            heartRate = listOf(
                HeartRateSeriesEntry(
                    hcId = "hr1",
                    dataOrigin = "pkg.band",
                    startTime = "2026-12-06T01:00:00+08:00",
                    endTime = "2026-12-06T08:00:00+08:00",
                    samples = listOf(
                        HeartRateSampleEntry("2026-12-06T02:00:00+08:00", 52),
                        HeartRateSampleEntry("2026-12-06T04:00:00+08:00", 56),
                        HeartRateSampleEntry("2026-12-06T07:30:00+08:00", 148),
                    ),
                ),
            ),
            sleepSessions = listOf(
                SleepSessionEntry(
                    hcId = "slp1",
                    dataOrigin = "pkg.band",
                    startTime = "2026-12-06T00:10:00+08:00",
                    endTime = "2026-12-06T06:50:00+08:00",
                    stages = listOf(
                        SleepStageEntry("2026-12-06T00:10:00+08:00", "2026-12-06T01:50:00+08:00", SleepSessionRecord.STAGE_TYPE_DEEP),
                        SleepStageEntry("2026-12-06T01:50:00+08:00", "2026-12-06T02:00:00+08:00", SleepSessionRecord.STAGE_TYPE_AWAKE),
                        SleepStageEntry("2026-12-06T02:00:00+08:00", "2026-12-06T05:00:00+08:00", SleepSessionRecord.STAGE_TYPE_LIGHT),
                        SleepStageEntry("2026-12-06T05:00:00+08:00", "2026-12-06T06:50:00+08:00", SleepSessionRecord.STAGE_TYPE_REM),
                    ),
                ),
            ),
            weight = listOf(
                WeightEntry("w1", null, "pkg.scale", "2026-12-06T07:05:00+08:00", 72.0),
            ),
            bodyFat = listOf(
                PercentageEntry("bf1", null, "pkg.scale", "2026-12-06T07:05:10+08:00", 18.2),
            ),
            exerciseSessions = listOf(
                ExerciseSessionEntry(
                    hcId = "ex1",
                    dataOrigin = "pkg.run",
                    startTime = "2026-12-06T07:15:00+08:00",
                    endTime = "2026-12-06T07:45:00+08:00",
                    exerciseType = 56,
                    title = "Morning Run",
                    notes = "Pull-Up\n8, 8, 8",
                    route = listOf(
                        ExerciseRoutePointEntry("2026-12-06T07:15:00+08:00", 31.2304, 121.4737),
                    ),
                ),
            ),
            distance = listOf(
                DistanceEntry("d1", null, "pkg.run", "2026-12-06T07:15:00+08:00", "2026-12-06T07:45:00+08:00", 5000.0),
            ),
            skinTemperature = listOf(
                SkinTemperatureEntry(
                    hcId = "sk1",
                    dataOrigin = "pkg.band",
                    startTime = "2026-12-06T00:00:00+08:00",
                    endTime = "2026-12-06T06:00:00+08:00",
                    baselineCelsius = 33.4,
                    measurementLocation = 0,
                    deltas = listOf(SkinTemperatureDeltaEntry("2026-12-06T01:00:00+08:00", 0.2)),
                ),
            ),
        )

        // Notes disabled (privacy-first default).
        val builtNoNotes = VitaBridgeCloudPayloadBuilder.fromSyncRecords(
            records = records,
            zoneId = shanghai,
            user = VitaBridgeCloudPayloadBuilder.UserContext(
                heightCm = 180,
                ageYears = 30,
                calibrationWaistCm = 80.5f,
                includeWorkoutNotes = false,
            ),
        )
        val daily = builtNoNotes.first { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_DAILY_SUMMARY }
        // 2026-12-06T00:30+08:00 is still 2026-12-05 in UTC, MUST stay 2026-12-06 locally!
        assertEquals("2026-12-06", daily.localDate)
        assertEquals(3000L, daily.payload.getLong("steps"))

        val sleep = builtNoNotes.first { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION }
        assertEquals(390, sleep.payload.getInt("total_sleep_minutes"))
        assertEquals(100, sleep.payload.getInt("deep_minutes"))
        assertEquals(1, sleep.payload.getInt("awake_count"))
        assertEquals(54.0, sleep.payload.getDouble("sleep_hr_avg"), 0.01)
        assertFalse(sleep.payload.getBoolean("is_nap"))

        val body = builtNoNotes.first { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION }
        assertEquals(22.2, body.payload.getDouble("bmi"), 0.05)
        assertEquals(18.2, body.payload.getDouble("body_fat_percent"), 0.01)
        assertEquals(80.5, body.payload.getDouble("calibration_waist_cm"), 0.05)

        val exOff = builtNoNotes.first { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION }
        val exOffStr = exOff.toJsonObject().toString()
        assertFalse("GPS latitude must never leave phone", exOffStr.contains("31.2304"))
        assertFalse("GPS route key must never leave phone", exOff.payload.has("route"))
        assertFalse("notes must be stripped when toggle is off", exOff.payload.has("notes"))
        assertFalse("strength_exercises must be stripped when toggle is off", exOff.payload.has("strength_exercises"))
        assertTrue(exOff.payload.has("hr_zones_minutes"))
        assertEquals(360, exOff.payload.getInt("avg_pace_sec_per_km"))

        val skin = builtNoNotes.first { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT }
        assertFalse("raw skin temp deltas must not be uploaded", skin.payload.has("deltas"))
        assertEquals(0.2, skin.payload.getDouble("delta_avg_celsius"), 0.01)

        // Notes enabled -> preserves notes + parsed strength exercises.
        val builtWithNotes = VitaBridgeCloudPayloadBuilder.fromSyncRecords(
            records = records,
            zoneId = shanghai,
            user = VitaBridgeCloudPayloadBuilder.UserContext(includeWorkoutNotes = true),
        )
        val exOn = builtWithNotes.first { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION }
        assertEquals("Pull-Up\n8, 8, 8", exOn.payload.getString("notes"))
        assertTrue(exOn.payload.has("strength_exercises"))
    }

    @Test
    fun chunkedIngestBodies_respectLimitsAndDropEventsInBackfillMode() {
        val recs = (1..7).map { i ->
            VitaBridgeCloudPayloadBuilder.CloudRecord(
                recordType = VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
                recordKey = "k:$i",
                localDate = "2026-12-06",
                recordedAt = "2026-12-06T08:00:00+08:00",
                payload = JSONObject().put("vital_type", "spo2").put("value", 98),
            )
        }
        val evts = listOf(
            VitaBridgeCloudPayloadBuilder.CloudEvent(
                clientEventId = "ev-1",
                eventType = "scale_weighed",
                localDate = "2026-12-06",
                occurredAt = "2026-12-06T07:00:00+08:00",
            ),
        )
        val chunks = VitaBridgeCloudPayloadBuilder.buildChunkedIngestBodies(
            deliveryIdPrefix = "bf:test",
            mode = VitaBridgeCloudPayloadBuilder.MODE_BACKFILL,
            timezone = "Asia/Shanghai",
            sentAt = "2026-12-06T09:00:00+08:00",
            records = recs,
            events = evts,
            maxItems = 3,
        )
        assertEquals(3, chunks.size)
        assertEquals(listOf(3, 3, 1), chunks.map { it.second })
        for ((jsonStr, _) in chunks) {
            val obj = JSONObject(jsonStr)
            assertEquals("backfill", obj.getString("mode"))
            assertEquals(0, obj.getJSONArray("events").length())
        }
    }

    @Test
    fun reverseDateSlices_areNewestFirstContiguousAndComplete() {
        val start = LocalDate.of(2026, 9, 1)
        val end = LocalDate.of(2026, 11, 15)
        val slices = VitaBridgeCloudCollector.reverseDateSlices(start, end, sliceDays = 30)
        assertEquals(3, slices.size)
        assertEquals(end, slices.first().second)
        assertEquals(start, slices.last().first)
        for (i in 0 until slices.lastIndex) {
            assertEquals(slices[i].first.minusDays(1), slices[i + 1].second)
        }
    }

    @Test
    fun cloudClient_validatesHttps_gzipsIngest_andAutoRefreshesOn401() {
        listOf(
            "http://api.example.com",
            "https://localhost:8000",
            "https://127.0.0.1/api",
            "https://user@api.example.com",
            "https://api.example.com?token=abc",
        ).forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) {
                VitaBridgeCloudClient.normalizeServer(bad)
            }
        }
        assertEquals("https://api.example.com", VitaBridgeCloudClient.normalizeServer(" https://api.example.com/ "))

        val ctx = RuntimeEnvironment.getApplication()
        val store = VitaBridgeSecretStore(ctx, ctx.getSharedPreferences("cloud-v1-test", Context.MODE_PRIVATE))
        store.saveCloudV1Session(
            CloudV1Session(
                server = "https://api.example.com",
                accountId = "vb_1234567890ab",
                accessToken = "expired-access",
                refreshToken = "old-refresh",
                mcpToken = "vb_mcp_initial",
                mcpTokenPrefix = "vb_mcp_initia",
            ),
        )

        var sawGzipEncoding = false
        var decompressedBody = ""
        var ingestAttempts = 0
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                val rawBytes = buf.readByteArray()
                val path = req.url.encodedPath
                when {
                    path == "/v1/ingest" && req.header("Authorization") == "Bearer expired-access" -> {
                        ingestAttempts++
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(401).message("Unauthorized")
                            .body("""{"code":"invalid_token","detail":"expired"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    path == "/v1/auth/refresh" -> {
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body("""{"account_id":"vb_1234567890ab","access_token":"fresh-access","access_expires_in":3600,"refresh_token":"rotated-refresh"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    path == "/v1/ingest" && req.header("Authorization") == "Bearer fresh-access" -> {
                        ingestAttempts++
                        sawGzipEncoding = req.header("Content-Encoding") == "gzip"
                        decompressedBody = GZIPInputStream(ByteArrayInputStream(rawBytes)).readBytes().toString(StandardCharsets.UTF_8)
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body("""{"status":"ok","delivery_id":"d1","mode":"live","deduplicated":false,"accepted_records":1,"deleted_records":0,"accepted_events":0,"ignored_events":0,"updated_devices":0,"retention_days":30,"active_record_count":1,"max_records_per_account":50000}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected request: $path")
                }
            }
            .build()

        val client = VitaBridgeCloudClient("https://api.example.com", httpClient = mockHttp, internetAccessEnabled = true)
        val res = client.executeWithAutoRefresh(store) { access ->
            client.ingest(access, """{"delivery_id":"d1","mode":"live","records":[]}""", gzip = true)
        }
        assertEquals(2, ingestAttempts)
        assertTrue(sawGzipEncoding)
        assertTrue(decompressedBody.contains("\"d1\""))
        assertEquals(1, res.acceptedRecords)
        val updated = store.cloudV1Session()!!
        assertEquals("fresh-access", updated.accessToken)
        assertEquals("rotated-refresh", updated.refreshToken)

        store.clearCloudV1Session()
        assertNull(store.cloudV1Session())
    }

    @Test
    fun assistantPromptTemplates_formatCleanlyInEnAndZh_andBackfillPercentBounds() {
        for (locale in listOf(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            val ctx = localizedContext(locale)
            val uni = VitaBridgeCloudClient.buildAssistantPrompt(
                ctx, AssistantPromptTemplate.UNIVERSAL, "https://api.example.com/", "vb_mcp_demo123", 30,
            )
            assertTrue(uni.contains("https://api.example.com/mcp"))
            assertTrue(uni.contains("https://api.example.com/v1/health/guide"))
            assertTrue(uni.contains("Authorization: Bearer vb_mcp_demo123"))
            assertTrue(uni.contains("~/vitabridge/.env"))
            assertTrue(uni.contains("available_from"))

            val mcpJson = VitaBridgeCloudClient.buildAssistantPrompt(
                ctx, AssistantPromptTemplate.MCP_JSON, "https://api.example.com", "vb_mcp_demo123",
            )
            val parsed = JSONObject(mcpJson)
            val serverObj = parsed.getJSONObject("mcpServers").getJSONObject("vitabridge")
            assertEquals("https://api.example.com/mcp", serverObj.getString("url"))
            assertEquals("Bearer vb_mcp_demo123", serverObj.getJSONObject("headers").getString("Authorization"))

            val rest = VitaBridgeCloudClient.buildAssistantPrompt(
                ctx, AssistantPromptTemplate.REST_ONLY, "https://api.example.com", "vb_mcp_demo123",
            )
            assertTrue(rest.contains("https://api.example.com/v1/health/overview?days=7"))
        }

        val mid = VitaBridgeCloudBackfillWorker.progressData(
            state = VitaBridgeCloudBackfillWorker.STATE_UPLOADING,
            range = VitaBridgeCloudBackfillWorker.RANGE_90D,
            uploaded = 50,
            total = 200,
            currentMonth = "2026-10",
            earliestDate = "2026-09-08",
        )
        assertEquals(25, mid.getInt(VitaBridgeCloudBackfillWorker.KEY_PERCENT, -1))
        val done = VitaBridgeCloudBackfillWorker.progressData(
            state = VitaBridgeCloudBackfillWorker.STATE_COMPLETED,
            range = VitaBridgeCloudBackfillWorker.RANGE_90D,
            uploaded = 200,
            total = 200,
            currentMonth = "2026-09",
            earliestDate = "2026-09-08",
        )
        assertEquals(100, done.getInt(VitaBridgeCloudBackfillWorker.KEY_PERCENT, -1))
    }

    @Test
    fun ingestEnvelopeAndRecordTypes_matchServerOpenApiV1Contract() {
        val sampleRecords = listOf(
            VitaBridgeCloudPayloadBuilder.TYPE_DAILY_SUMMARY,
            VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION,
            VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
        ).mapIndexed { idx, type ->
            VitaBridgeCloudPayloadBuilder.CloudRecord(
                recordType = type,
                recordKey = "$type:$idx",
                localDate = "2026-12-06",
                recordedAt = "2026-12-06T08:00:00+08:00",
                payload = JSONObject().put("sample_index", idx),
            )
        }
        val chunks = VitaBridgeCloudPayloadBuilder.buildChunkedIngestBodies(
            deliveryIdPrefix = "contract:v1",
            mode = VitaBridgeCloudPayloadBuilder.MODE_LIVE,
            timezone = "Asia/Shanghai",
            sentAt = "2026-12-06T09:00:00+08:00",
            records = sampleRecords,
            events = listOf(
                VitaBridgeCloudPayloadBuilder.CloudEvent(
                    clientEventId = "evt:1",
                    eventType = "scale_weighed",
                    localDate = "2026-12-06",
                    occurredAt = "2026-12-06T07:05:00+08:00",
                    device = JSONObject().put("name", "Mi Scale").put("type", "scale"),
                    payload = JSONObject().put("weight_kg", 72.0),
                ),
            ),
            deletions = listOf(
                VitaBridgeCloudPayloadBuilder.CloudDeletion(
                    recordKey = "vital:old:0",
                    recordType = VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
                ),
            ),
            devices = listOf(
                DeviceStatusSnapshot(
                    name = "Honor Band 10",
                    type = "band",
                    addressHash = "hash_a1b2c3d4",
                    batteryPercent = 82,
                    state = "connected",
                ),
            ),
        )
        assertEquals(1, chunks.size)
        val env = JSONObject(chunks.single().first)
        assertEquals(
            setOf(
                "schema_version",
                "delivery_id",
                "mode",
                "timezone",
                "sent_at",
                "records",
                "deletions",
                "events",
                "devices",
            ),
            env.keys().asSequence().toSet(),
        )
        assertEquals(1, env.getInt("schema_version"))
        assertEquals("live", env.getString("mode"))

        val recs = env.getJSONArray("records")
        assertEquals(5, recs.length())
        val recTypes = (0 until recs.length()).map { recs.getJSONObject(it).getString("record_type") }.toSet()
        assertEquals(
            setOf("daily_summary", "sleep_session", "body_composition", "exercise_session", "vital_point"),
            recTypes,
        )
        val firstRec = recs.getJSONObject(0)
        assertEquals(
            setOf("record_type", "record_key", "local_date", "recorded_at", "payload"),
            firstRec.keys().asSequence().toSet(),
        )
        assertEquals(
            setOf("record_type", "record_key"),
            env.getJSONArray("deletions").getJSONObject(0).keys().asSequence().toSet(),
        )
        assertEquals(
            setOf("client_event_id", "event_type", "local_date", "occurred_at", "device", "payload"),
            env.getJSONArray("events").getJSONObject(0).keys().asSequence().toSet(),
        )
        assertEquals(
            setOf("device_key", "name", "type", "state", "battery_percent"),
            env.getJSONArray("devices").getJSONObject(0).keys().asSequence().toSet(),
        )
    }

    @Test
    fun emailAuthClient_roundtripsCapabilitiesSendCodeRegisterLoginReset_andPersistsSession() {
        assertTrue(VitaBridgeCloudClient.isValidEmail("Alice.Test@Example.COM"))
        assertFalse(VitaBridgeCloudClient.isValidEmail("not-an-email"))
        assertFalse(VitaBridgeCloudClient.isValidEmail("a..b@example.com"))
        assertFalse(VitaBridgeCloudClient.isValidEmail("a@example.com\r\nBcc:x@y.com"))

        var sendCount = 0
        val capturedBodies = mutableMapOf<String, JSONObject>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                val bodyStr = buf.readUtf8()
                val path = req.url.encodedPath
                if (bodyStr.isNotBlank()) capturedBodies["${req.method} $path"] = JSONObject(bodyStr)
                val (code, json) = when (path) {
                    "/v1/auth/capabilities" -> 200 to """{"email_enabled":true,"anonymous_enabled":false,"invite_code_required":true,"password_min_length":8,"code_length":6,"code_ttl_seconds":600,"resend_cooldown_seconds":60}"""
                    "/v1/auth/email/send-code" -> {
                        sendCount++
                        if (sendCount == 1) {
                            200 to """{"status":"ok","expires_in":600,"cooldown_seconds":60}"""
                        } else {
                            429 to """{"code":"code_cooldown","detail":"wait","retry_after":42}"""
                        }
                    }
                    "/v1/auth/email/register" -> 201 to """{"account_id":"vb_email001","email_masked":"a***e@example.com","access_token":"acc-1","access_expires_in":3600,"refresh_token":"ref-1","mcp_token":"vb_mcp_raw123","mcp_token_prefix":"vb_mcp_raw123","mcp_url":"https://api.example.com/mcp","rest_base_url":"https://api.example.com/v1/health","rest_guide_url":"https://api.example.com/v1/health/guide","retention_days":30,"backfill_retention_days":7,"encryption_enabled":true}"""
                    "/v1/auth/email/login" -> 200 to """{"account_id":"vb_email001","email_masked":"a***e@example.com","access_token":"acc-2","access_expires_in":3600,"refresh_token":"ref-2","mcp_token_prefix":"vb_mcp_raw123","mcp_url":"https://api.example.com/mcp","rest_base_url":"https://api.example.com/v1/health","rest_guide_url":"https://api.example.com/v1/health/guide","retention_days":30,"backfill_retention_days":7,"encryption_enabled":true}"""
                    "/v1/auth/email/reset-password" -> 200 to """{"status":"ok"}"""
                    "/v1/mcp/credentials" -> 200 to """{"account_id":"vb_email001","email_masked":"a***e@example.com","auth_mode":"email","mcp_url":"https://api.example.com/mcp","rest_base_url":"https://api.example.com/v1/health","rest_guide_url":"https://api.example.com/v1/health/guide","mcp_token_prefix":"vb_mcp_raw123","last_used_at":null,"retention_days":30,"backfill_retention_days":7,"encryption_enabled":true,"active_record_count":0,"max_records_per_account":50000,"available_from":null,"available_to":null}"""
                    else -> error("Unexpected path: $path")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code < 300) "OK" else "ERR")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val client = VitaBridgeCloudClient("https://api.example.com", httpClient = mockHttp, internetAccessEnabled = true)
        val caps = client.getAuthCapabilities()
        assertTrue(caps.emailEnabled)
        assertFalse(caps.anonymousEnabled)
        assertTrue(caps.inviteCodeRequired)

        val sent = client.sendEmailCode("Alice@Example.com", VitaBridgeCloudClient.PURPOSE_REGISTER, inviteCode = "BETA", locale = "zh-CN")
        assertEquals(600, sent.expiresInSeconds)
        assertEquals("alice@example.com", capturedBodies["POST /v1/auth/email/send-code"]!!.getString("email"))
        assertEquals("BETA", capturedBodies["POST /v1/auth/email/send-code"]!!.getString("invite_code"))

        val cooldownErr = assertThrows(VitaBridgeCloudClient.ApiException::class.java) {
            client.sendEmailCode("alice@example.com", VitaBridgeCloudClient.PURPOSE_REGISTER)
        }
        assertEquals(429, cooldownErr.httpCode)
        assertEquals("code_cooldown", cooldownErr.errorCode)
        assertEquals(42, cooldownErr.retryAfterSeconds)

        val reg = client.registerWithEmail("Alice@Example.com", "123456", "StrongPass!1", "Asia/Shanghai", "Pixel", "BETA")
        assertEquals("vb_email001", reg.accountId)
        assertEquals("a***e@example.com", reg.emailMasked)
        assertEquals("a***e@example.com", reg.displayLabel)
        assertTrue(reg.isEmailAccount)
        assertNull(reg.recoveryCode)

        val ctx = RuntimeEnvironment.getApplication()
        val store = VitaBridgeSecretStore(ctx, ctx.getSharedPreferences("cloud-v1-email-test", Context.MODE_PRIVATE))
        store.saveCloudV1Session(reg)
        val restored = store.cloudV1Session()!!
        assertEquals("a***e@example.com", restored.emailMasked)
        assertEquals(CloudV1Session.AUTH_MODE_EMAIL, restored.authMode)
        assertTrue(restored.isEmailAccount)

        val login = client.loginWithEmail("alice@example.com", "StrongPass!1", "Pixel")
        assertEquals("acc-2", login.accessToken)
        assertNull(login.mcpToken)
        assertEquals("a***e@example.com", login.emailMasked)

        val creds = client.getMcpCredentials("acc-2")
        assertEquals("email", creds.authMode)
        assertEquals("a***e@example.com", creds.emailMasked)

        client.resetPasswordWithEmail("alice@example.com", "654321", "NewPass!999")
        assertEquals("NewPass!999", capturedBodies["POST /v1/auth/email/reset-password"]!!.getString("new_password"))

        for (locale in listOf(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            val lctx = localizedContext(locale)
            val msg = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAccountActivity
                .formatCloudError(lctx, cooldownErr)
            assertTrue(msg.contains("42"))
        }
    }

    @Test
    fun defaultCloudServer_multiMcpTokens_andNewErrorMappings() {
        val ctx = RuntimeEnvironment.getApplication()
        val rawPrefs = ctx.getSharedPreferences("cloud-v1-default-srv-test", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()
        val prefs = VitaBridgePrefs(rawPrefs, ctx)
        assertEquals("https://api.vitabridge.org", prefs.cloudServer)
        assertFalse(prefs.isCloudServerCustomized)
        assertFalse(prefs.hasAnyActiveSink())

        prefs.cloudServer = "https://self.host.example"
        assertEquals("https://self.host.example", prefs.cloudServer)
        assertTrue(prefs.isCloudServerCustomized)

        prefs.cloudServer = VitaBridgePrefs.DEFAULT_CLOUD_SERVER
        assertEquals("https://api.vitabridge.org", prefs.cloudServer)
        assertFalse(prefs.isCloudServerCustomized)

        prefs.recordSyncStatus(VitaBridgePrefs.SINK_CLOUD, 123456L, "ok")
        assertEquals(123456L, prefs.getLastSyncTimeMillis(VitaBridgePrefs.SINK_CLOUD))
        prefs.clearSyncStatus(VitaBridgePrefs.SINK_CLOUD)
        assertEquals(0L, prefs.getLastSyncTimeMillis(VitaBridgePrefs.SINK_CLOUD))

        val store = VitaBridgeSecretStore(ctx, ctx.getSharedPreferences("cloud-v1-multikey-sec", Context.MODE_PRIVATE))
        store.saveCloudV1Session(
            CloudV1Session(
                server = "https://api.vitabridge.org",
                accountId = "vb_mk1",
                accessToken = "acc",
                refreshToken = "ref",
                mcpToken = "vb_mcp_secret_a",
                mcpTokenPrefix = "vb_mcp_aaaaaa",
            )
        )
        // Revoking a different prefix keeps cached plaintext untouched.
        store.clearCloudV1McpTokenIfPrefixMatches("vb_mcp_bbbbbb", "vb_mcp_aaaaaa")
        assertEquals("vb_mcp_secret_a", store.cloudV1Session()!!.mcpToken)
        // Revoking the matching prefix clears stale plaintext and records fallback prefix.
        store.clearCloudV1McpTokenIfPrefixMatches("vb_mcp_aaaaaa", "vb_mcp_cccccc")
        val afterRevoke = store.cloudV1Session()!!
        assertNull(afterRevoke.mcpToken)
        assertEquals("vb_mcp_cccccc", afterRevoke.mcpTokenPrefix)

        var createCount = 0
        val capturedLabels = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                val bodyStr = buf.readUtf8()
                val key = "${req.method} ${req.url.encodedPath}"
                val (code, json) = when (key) {
                    "GET /v1/mcp/tokens" -> 200 to """{"tokens":[{"id":2,"label":"Mac OpenClaw","token_prefix":"vb_mcp_222222","created_at":"2026-12-07T06:00:00+00:00","last_used_at":"2026-12-07T07:00:00+00:00"},{"id":1,"label":"Default","token_prefix":"vb_mcp_111111","created_at":"2026-12-07T05:00:00+00:00","last_used_at":null}],"active_count":2,"max_tokens":10,"mcp_url":"https://api.vitabridge.org/mcp","rest_base_url":"https://api.vitabridge.org/v1/health","rest_guide_url":"https://api.vitabridge.org/v1/health/guide"}"""
                    "POST /v1/mcp/tokens" -> {
                        createCount++
                        capturedLabels.add(JSONObject(bodyStr).getString("label"))
                        if (createCount == 1) {
                            201 to """{"id":3,"label":"Cloud Muse","mcp_token":"vb_mcp_333333_full","mcp_token_prefix":"vb_mcp_333333","created_at":"2026-12-07T07:10:00+00:00","mcp_url":"https://api.vitabridge.org/mcp","rest_base_url":"https://api.vitabridge.org/v1/health","rest_guide_url":"https://api.vitabridge.org/v1/health/guide"}"""
                        } else {
                            409 to """{"code":"mcp_token_limit_reached","detail":"limit reached"}"""
                        }
                    }
                    "DELETE /v1/mcp/tokens/2" -> 200 to """{"status":"ok","revoked_id":2}"""
                    else -> error("Unexpected request: $key")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code < 300) "OK" else "ERR")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val client = VitaBridgeCloudClient("https://api.vitabridge.org", httpClient = mockHttp, internetAccessEnabled = true)
        val listed = client.listMcpTokens("acc")
        assertEquals(2, listed.activeCount)
        assertEquals(10, listed.maxTokens)
        assertEquals("Mac OpenClaw", listed.tokens[0].label)
        assertNull(listed.tokens[1].lastUsedAt)

        val created = client.createMcpToken("acc", "  Cloud Muse  ")
        assertEquals(3, created.id)
        assertEquals("vb_mcp_333333_full", created.mcpToken)
        assertEquals("Cloud Muse", capturedLabels.single())

        val limitErr = assertThrows(VitaBridgeCloudClient.ApiException::class.java) {
            client.createMcpToken("acc", "Overflow")
        }
        assertEquals(409, limitErr.httpCode)
        assertEquals("mcp_token_limit_reached", limitErr.errorCode)

        client.revokeMcpToken("acc", 2)

        for (locale in listOf(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            val lctx = localizedContext(locale)
            for (err in listOf(
                VitaBridgeCloudClient.ApiException(429, "mail_daily_quota_reached", "quota"),
                VitaBridgeCloudClient.ApiException(503, "registration_capacity_reached", "full"),
                VitaBridgeCloudClient.ApiException(403, "email_domain_blocked", "blocked"),
                limitErr,
                VitaBridgeCloudClient.ApiException(404, "mcp_token_not_found", "missing"),
            )) {
                val formatted = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAccountActivity
                    .formatCloudError(lctx, err)
                assertFalse("Expected friendly message for ${err.errorCode} ($locale)", formatted.contains("HTTP "))
                assertTrue(formatted.isNotBlank())
            }
        }
    }

    @Test
    fun mergeAndDeduplicate_dropsSelfLoopback_keepsLocalBodyFatOnly_andMergesDailyAndSleep() {
        val selfPkg = "nodomain.freeyourgadget.vitabridge"

        val hcDaily = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_DAILY_SUMMARY,
            recordKey = "2026-12-06",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T23:59:00+08:00",
            payload = JSONObject()
                .put("steps", 1200) // partial HC delta should NOT overwrite local 8500
                .put("hrv_rmssd_ms", 58.4)
                .put("hydration_liters", 2.1)
                .put("elevation_gained_m", 45.0)
                .put("respiratory_rate_bpm", 14.5)
                .put("vo2_max", 47.2),
        )
        val localDaily = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_DAILY_SUMMARY,
            recordKey = "2026-12-06",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T23:59:00+08:00",
            payload = JSONObject()
                .put("steps", 8500)
                .put("stress_avg", 31)
                .put("active_minutes", 52),
        )

        val selfHcSleep = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "hc:slp-self",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:00:00+08:00",
            payload = JSONObject()
                .put("start_time", "2026-12-05T23:05:00+08:00")
                .put("end_time", "2026-12-06T07:00:00+08:00")
                .put("is_nap", false)
                .put("total_sleep_minutes", 450)
                .put("deep_minutes", 90)
                .put("light_minutes", 260)
                .put("rem_minutes", 100)
                .put("sleep_hr_avg", 53.2)
                .put("sleep_hr_min", 47)
                .put("sleep_hr_max", 68)
                .put("data_origin", selfPkg),
        )
        val extHcSleepDup = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "hc:slp-ext",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:05:00+08:00",
            payload = JSONObject()
                .put("start_time", "2026-12-05T23:00:00+08:00")
                .put("end_time", "2026-12-06T07:05:00+08:00")
                .put("is_nap", false)
                .put("total_sleep_minutes", 455)
                .put("deep_minutes", 95)
                .put("light_minutes", 255)
                .put("rem_minutes", 105)
                .put("data_origin", "com.external.health"),
        )
        val localSleep = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "local:sleep:1764947100000",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:00:00+08:00",
            payload = JSONObject()
                .put("start_time", "2026-12-05T23:05:00+08:00")
                .put("end_time", "2026-12-06T07:00:00+08:00")
                .put("is_nap", false)
                .put("total_sleep_minutes", 450)
                .put("deep_minutes", 92)
                .put("light_minutes", 258)
                .put("rem_minutes", 100)
                .put("source", "local_db"),
        )
        val localNap = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "local:nap:1764999000000",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T14:00:00+08:00",
            payload = JSONObject()
                .put("start_time", "2026-12-06T13:30:00+08:00")
                .put("end_time", "2026-12-06T14:00:00+08:00")
                .put("is_nap", true)
                .put("total_sleep_minutes", 30)
                .put("source", "local_db"),
        )
        val extHcNapDup = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "hc:nap-ext",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T14:02:00+08:00",
            payload = JSONObject()
                .put("start_time", "2026-12-06T13:32:00+08:00")
                .put("end_time", "2026-12-06T14:02:00+08:00")
                .put("is_nap", true)
                .put("total_sleep_minutes", 30)
                .put("data_origin", "com.external.health"),
        )

        val selfHcBody = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION,
            recordKey = "hc:wt-self-stale",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:10:00+08:00",
            payload = JSONObject()
                .put("time", "2026-12-06T07:10:00+08:00")
                .put("weight_kg", 70.5)
                .put("body_fat_percent", 22.8) // stale uncalibrated self write
                .put("data_origin", selfPkg),
        )
        val extHcBodySameWeighIn = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION,
            recordKey = "hc:wt-ext-same",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:11:30+08:00",
            payload = JSONObject()
                .put("time", "2026-12-06T07:11:30+08:00")
                .put("weight_kg", 70.6)
                .put("body_fat_percent", 21.9) // conflicting external algorithm
                .put("data_origin", "com.external.scale"),
        )
        val extHcBodySeparate = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION,
            recordKey = "hc:wt-ext-evening",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T20:00:00+08:00",
            payload = JSONObject()
                .put("time", "2026-12-06T20:00:00+08:00")
                .put("weight_kg", 71.2)
                .put("body_fat_percent", 18.0)
                .put("data_origin", "com.external.scale"),
        )
        val localBody = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION,
            recordKey = "local:wt:1764976200000",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:10:00+08:00",
            payload = JSONObject()
                .put("time", "2026-12-06T07:10:00+08:00")
                .put("weight_kg", 70.5)
                .put("body_fat_percent", 16.4) // calibrated stabilized local value
                .put("was_stabilized", true),
        )

        val localStrength = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "local:summary:99",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T18:00:00+08:00",
            payload = JSONObject()
                .put("category", "strength")
                .put("start_time", "2026-12-06T18:00:00+08:00")
                .put("end_time", "2026-12-06T19:00:00+08:00")
                .put("avg_heart_rate", 128),
        )
        val extHcStrengthDup = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "hc:ex-ext-str",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T18:01:00+08:00",
            payload = JSONObject()
                .put("exercise_type", 80) // WEIGHTLIFTING
                .put("start_time", "2026-12-06T18:01:00+08:00")
                .put("end_time", "2026-12-06T18:58:00+08:00")
                .put("active_calories_kcal", 340)
                .put("data_origin", "com.opengym"),
        )
        val extHcShortWarmup = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "hc:ex-ext-run",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T18:00:00+08:00",
            payload = JSONObject()
                .put("exercise_type", 56) // RUNNING, only 10m overlap with 60m strength
                .put("start_time", "2026-12-06T18:00:00+08:00")
                .put("end_time", "2026-12-06T18:10:00+08:00")
                .put("data_origin", "com.runner"),
        )

        val merged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicate(
            hcRecords = listOf(
                hcDaily,
                selfHcSleep,
                extHcSleepDup,
                extHcNapDup,
                selfHcBody,
                extHcBodySameWeighIn,
                extHcBodySeparate,
                extHcStrengthDup,
                extHcShortWarmup,
            ),
            localRecords = listOf(localDaily, localSleep, localNap, localBody, localStrength),
            selfPackageName = selfPkg,
        )

        val dailies = merged.filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_DAILY_SUMMARY }
        assertEquals(1, dailies.size)
        val dp = dailies.single().payload
        assertEquals(8500, dp.getInt("steps"))
        assertEquals(31, dp.getInt("stress_avg"))
        assertEquals(58.4, dp.getDouble("hrv_rmssd_ms"), 0.01)
        assertEquals(2.1, dp.getDouble("hydration_liters"), 0.01)
        assertEquals(45.0, dp.getDouble("elevation_gained_m"), 0.01)
        assertEquals(14.5, dp.getDouble("respiratory_rate_bpm"), 0.01)
        assertEquals(47.2, dp.getDouble("vo2_max"), 0.01)

        val sleeps = merged.filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION }
        assertEquals(2, sleeps.size) // 1 overnight + 1 standalone nap
        val mainSleep = sleeps.first { !it.payload.getBoolean("is_nap") }
        assertEquals("local:sleep:1764947100000", mainSleep.recordKey)
        assertEquals(53.2, mainSleep.payload.getDouble("sleep_hr_avg"), 0.01)
        assertEquals(47, mainSleep.payload.getInt("sleep_hr_min"))
        val nap = sleeps.first { it.payload.getBoolean("is_nap") }
        assertEquals("local:nap:1764999000000", nap.recordKey)

        val bodies = merged.filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION }
        assertEquals(2, bodies.size) // morning local + distinct evening external
        val morningBody = bodies.first { it.recordKey.startsWith("local:wt:") }
        assertEquals(16.4, morningBody.payload.getDouble("body_fat_percent"), 0.01)
        assertFalse(morningBody.payload.has("hc_body_fat_percent"))
        assertTrue(bodies.any { it.recordKey == "hc:wt-ext-evening" })

        val workouts = merged.filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION }
        assertEquals(2, workouts.size) // fused strength + distinct short warmup run
        val str = workouts.first { it.recordKey == "local:summary:99" }
        assertEquals(128, str.payload.getInt("avg_heart_rate"))
        assertEquals(340, str.payload.getInt("active_calories_kcal"))
        assertTrue(workouts.any { it.recordKey == "hc:ex-ext-run" })
    }

    @Test
    fun dailySummaryFromSnapshot_emitsLastNightHrvWithoutWeeklyAverage_andWeeklyWhenPresent() {
        val base = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot(
            day = LocalDate.of(2026, 12, 6),
            devices = emptyList(),
            availableIds = emptySet(),
            kcal = null,
            hr = null,
            sleep = null,
            hrv = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot.HrvData(
                weeklyAverage = 0,
                lastNight = 61,
            ),
            steps = null,
            distance = null,
            activeTime = null,
            stress = null,
            spo2 = null,
            weight = null,
            workout = null,
            goals = null,
        )
        val nightOnly = VitaBridgeCloudPayloadBuilder.dailySummaryFromSnapshot(base, shanghai)!!
        assertEquals(61, nightOnly.payload.getInt("hrv_rmssd_ms"))
        assertFalse(nightOnly.payload.has("hrv_weekly_avg_ms"))

        val withWeekly = VitaBridgeCloudPayloadBuilder.dailySummaryFromSnapshot(
            base.copy(
                hrv = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot.HrvData(
                    weeklyAverage = 57,
                    lastNight = 61,
                ),
            ),
            shanghai,
        )!!
        assertEquals(61, withWeekly.payload.getInt("hrv_rmssd_ms"))
        assertEquals(57, withWeekly.payload.getInt("hrv_weekly_avg_ms"))
    }
}
