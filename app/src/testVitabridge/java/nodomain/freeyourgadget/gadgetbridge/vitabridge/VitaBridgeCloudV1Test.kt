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
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator.BodyComposition
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSample
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeTrackAnalytics
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.StressData
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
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
        val stages = sleep.payload.getJSONArray("stages")
        assertEquals(4, stages.length())
        assertEquals("deep", stages.getJSONObject(0).getString("stage"))
        assertEquals("awake", stages.getJSONObject(1).getString("stage"))
        assertEquals("light", stages.getJSONObject(2).getString("stage"))
        assertEquals("rem", stages.getJSONObject(3).getString("stage"))

        val body = builtNoNotes.first { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION }
        assertEquals(22.2, body.payload.getDouble("bmi"), 0.05)
        assertEquals(18.2, body.payload.getDouble("body_fat_percent"), 0.01)
        assertFalse(
            "Third-party Health Connect body_composition must never be stamped with calibration_waist_cm",
            body.payload.has("calibration_waist_cm"),
        )

        val exOff = builtNoNotes.first { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION }
        val exOffStr = exOff.toJsonObject().toString()
        assertFalse("GPS latitude must never leave phone when opt-in route is off", exOffStr.contains("31.2304"))
        assertFalse("GPS route key must never leave phone", exOff.payload.has("route"))
        assertFalse("route_points must be omitted when includeWorkoutRoutes is off", exOff.payload.has("route_points"))
        assertFalse("notes must be stripped when toggle is off", exOff.payload.has("notes"))
        assertTrue("strength_exercises must upload by default even when notes toggle is off", exOff.payload.has("strength_exercises"))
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
            VitaBridgeCloudPayloadBuilder.TYPE_INTRADAY_SERIES,
            VitaBridgeCloudPayloadBuilder.TYPE_WORKOUT_SERIES,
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
        assertEquals(7, recs.length())
        val recTypes = (0 until recs.length()).map { recs.getJSONObject(it).getString("record_type") }.toSet()
        assertEquals(
            setOf(
                "daily_summary",
                "sleep_session",
                "body_composition",
                "exercise_session",
                "vital_point",
                "intraday_series",
                "workout_series",
            ),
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

        val reg = client.registerWithEmail(" Alice@Example.com ", "123456", "StrongPass!1", "Asia/Shanghai", "Pixel", "BETA")
        assertEquals("vb_email001", reg.accountId)
        assertEquals("a***e@example.com", reg.emailMasked)
        assertEquals("a***e@example.com", reg.displayLabel)
        assertEquals("alice@example.com", reg.emailFull)
        assertEquals("alice@example.com", reg.displayEmail)
        assertEquals("a***e@example.com", reg.copy(emailFull = " ").displayEmail)
        assertTrue(reg.copy(authMode = CloudV1Session.AUTH_MODE_ANONYMOUS, emailMasked = null).isEmailAccount)
        assertTrue(reg.isEmailAccount)
        assertNull(reg.recoveryCode)

        val ctx = RuntimeEnvironment.getApplication()
        val rawPrefs = ctx.getSharedPreferences("cloud-v1-email-test", Context.MODE_PRIVATE)
        val store = VitaBridgeSecretStore(ctx, rawPrefs)
        store.saveCloudV1Session(reg)
        val restored = store.cloudV1Session()!!
        assertEquals("a***e@example.com", restored.emailMasked)
        assertEquals("alice@example.com", restored.emailFull)
        assertEquals(CloudV1Session.AUTH_MODE_EMAIL, restored.authMode)
        assertTrue(restored.isEmailAccount)
        store.updateCloudV1Tokens("new-access", "new-refresh")
        store.updateCloudV1McpToken("new-mcp", "new-prefix")
        store.updateCloudV1ServerPolicy(35, 9, false)
        store.clearCloudV1McpTokenIfPrefixMatches("new-prefix", null)
        assertEquals("alice@example.com", store.cloudV1Session()?.displayEmail)
        assertEquals("new-access", store.cloudV1Session()?.accessToken)
        assertEquals(35, store.cloudV1Session()?.retentionDays)
        assertNull(store.cloudV1Session()?.mcpToken)
        store.clearCloudV1Session()
        assertFalse(rawPrefs.contains("cloud_v1_email_full"))
        assertNull(store.cloudV1Session())
        store.saveCloudV1Session(reg.copy(emailFull = null))
        assertEquals("a***e@example.com", store.cloudV1Session()?.displayEmail)

        val login = client.loginWithEmail(" ALICE@example.COM ", "StrongPass!1", "Pixel")
        assertEquals("acc-2", login.accessToken)
        assertNull(login.mcpToken)
        assertEquals("a***e@example.com", login.emailMasked)
        assertEquals("alice@example.com", login.emailFull)
        assertEquals("alice@example.com", capturedBodies["POST /v1/auth/email/login"]!!.getString("email"))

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

        prefs.recordSyncStatus(VitaBridgePrefs.SINK_CLOUD, 123456L, "retry: timeout")
        assertEquals(123456L, prefs.getLastSyncTimeMillis(VitaBridgePrefs.SINK_CLOUD))
        assertEquals(0L, prefs.getLastSuccessTimeMillis(VitaBridgePrefs.SINK_CLOUD))
        prefs.recordSyncSuccess(VitaBridgePrefs.SINK_CLOUD, 234567L)
        assertEquals(234567L, prefs.getLastSuccessTimeMillis(VitaBridgePrefs.SINK_CLOUD))
        prefs.clearSyncStatus(VitaBridgePrefs.SINK_CLOUD)
        assertEquals(0L, prefs.getLastSyncTimeMillis(VitaBridgePrefs.SINK_CLOUD))
        assertEquals(0L, prefs.getLastSuccessTimeMillis(VitaBridgePrefs.SINK_CLOUD))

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
                .put("exercise_type", ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING)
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

    @Test
    fun strengthExercises_defaultOnWithDropSetParts_whileFreeTextNotesStayOff() {
        val rawNotes = "Bench Press\n80×8↘60×10↘40×12 D, 80×6 F\n\nFelt tired after poor sleep"
        val workout = UnifiedWorkout(
            id = "wo-str-1",
            title = "Upper Body",
            category = WorkoutCategory.STRENGTH,
            startTimeMs = 1_765_015_200_000L,
            endTimeMs = 1_765_018_800_000L,
            durationMinutes = 60,
            sourcePackage = "ch.duartesantos.opengym",
            sourceLabel = "OpenGym",
            isLocalDb = false,
            localSummaryId = null,
            localDeviceAddress = null,
            mergedSourceCount = 1,
            avgHeartRate = 122,
            maxHeartRate = 154,
            hrSeries = listOf(115f, 128f, 142f),
            hrSourceLabel = null,
            hrLinkedByTimeWindow = false,
            activeCaloriesKcal = 320,
            distanceMeters = null,
            avgSpeedMps = null,
            elevationGainMeters = null,
            notes = rawNotes,
            notesSourcePackage = "ch.duartesantos.opengym",
            hcRecordId = "og-1",
        )

        val recOff = VitaBridgeCloudPayloadBuilder.exerciseFromUnifiedWorkout(
            workout = workout,
            zoneId = shanghai,
            user = VitaBridgeCloudPayloadBuilder.UserContext(includeWorkoutNotes = false),
        )
        assertFalse(recOff.payload.has("notes"))
        assertFalse("Free-text personal note must not leak", recOff.toJsonObject().toString().contains("Felt tired"))
        val exercises = recOff.payload.getJSONArray("strength_exercises")
        assertEquals(1, exercises.length())
        val bench = exercises.getJSONObject(0)
        assertEquals("Bench Press", bench.getString("name"))
        assertEquals(2, bench.getInt("set_count"))
        val dropSet = bench.getJSONArray("sets").getJSONObject(0)
        assertEquals(80.0, dropSet.getDouble("weight"), 0.01)
        assertEquals(30, dropSet.getInt("reps"))
        assertEquals("D", dropSet.getString("tag"))
        val parts = dropSet.getJSONArray("parts")
        assertEquals(3, parts.length())
        assertEquals(80.0, parts.getJSONObject(0).getDouble("weight"), 0.01)
        assertEquals(8, parts.getJSONObject(0).getInt("reps"))
        assertEquals(60.0, parts.getJSONObject(1).getDouble("weight"), 0.01)
        assertEquals(10, parts.getJSONObject(1).getInt("reps"))
        assertEquals(40.0, parts.getJSONObject(2).getDouble("weight"), 0.01)
        assertEquals(12, parts.getJSONObject(2).getInt("reps"))
        val straightSet = bench.getJSONArray("sets").getJSONObject(1)
        assertEquals(80.0, straightSet.getDouble("weight"), 0.01)
        assertEquals(6, straightSet.getInt("reps"))
        assertFalse("Single-part set stays compact without redundant parts", straightSet.has("parts"))

        val recOn = VitaBridgeCloudPayloadBuilder.exerciseFromUnifiedWorkout(
            workout = workout,
            zoneId = shanghai,
            user = VitaBridgeCloudPayloadBuilder.UserContext(includeWorkoutNotes = true),
        )
        assertEquals(rawNotes, recOn.payload.getString("notes"))
        assertTrue(recOn.payload.has("strength_exercises"))
    }

    @Test
    fun sleepStages_normalizesMergesCapsAt300_andCopiesFromHcOnMerge() {
        val t0 = 1_764_946_800_000L
        val rawSegments = listOf(
            TodaySnapshot.SleepStageSegment("deep", t0, t0), // zero duration -> skip
            TodaySnapshot.SleepStageSegment("deep", t0 + 60_000L, t0), // negative -> skip
            TodaySnapshot.SleepStageSegment("unknown_stage", t0, t0 + 60_000L), // invalid -> skip
            TodaySnapshot.SleepStageSegment("DEEP", t0, t0 + 60_000L),
            TodaySnapshot.SleepStageSegment("deep", t0 + 60_000L, t0 + 180_000L), // contiguous -> merge
            TodaySnapshot.SleepStageSegment("rem", t0 + 180_000L, t0 + 300_000L),
        )
        val snapSleep = TodaySnapshot.SleepData(
            totalMinutes = 5,
            score = 80,
            deepMinutes = 3,
            lightMinutes = 0,
            remMinutes = 2,
            awakeMinutes = 0,
            startEpochMs = t0,
            endEpochMs = t0 + 300_000L,
            awakeCount = 0,
            stages = rawSegments,
        )
        val built = VitaBridgeCloudPayloadBuilder.sleepFromSnapshot(LocalDate.of(2026, 12, 6), snapSleep, shanghai)!!
        val stages = built.payload.getJSONArray("stages")
        assertEquals(2, stages.length())
        assertEquals("deep", stages.getJSONObject(0).getString("stage"))
        assertEquals("rem", stages.getJSONObject(1).getString("stage"))

        // Defensive 300-entry cap on alternating stages.
        val alternating = (0 until 360).map { i ->
            TodaySnapshot.SleepStageSegment(
                stage = if (i % 2 == 0) "light" else "deep",
                startEpochMs = t0 + i * 60_000L,
                endEpochMs = t0 + (i + 1) * 60_000L,
            )
        }
        val capped = VitaBridgeCloudPayloadBuilder.sleepFromSnapshot(
            LocalDate.of(2026, 12, 6),
            snapSleep.copy(stages = alternating),
            shanghai,
        )!!
        assertEquals(300, capped.payload.getJSONArray("stages").length())

        // Merge fallback: local has numeric stage minutes but lacks `stages` timeline -> copies from HC.
        val localNoTimeline = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "local:sleep:$t0",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:00:00+08:00",
            payload = JSONObject()
                .put("start_time", "2026-12-05T23:00:00+08:00")
                .put("end_time", "2026-12-06T07:00:00+08:00")
                .put("is_nap", false)
                .put("total_sleep_minutes", 460)
                .put("deep_minutes", 100)
                .put("light_minutes", 260)
                .put("rem_minutes", 100),
        )
        val hcWithTimeline = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "hc:slp-timeline",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:00:00+08:00",
            payload = JSONObject()
                .put("start_time", "2026-12-05T23:00:00+08:00")
                .put("end_time", "2026-12-06T07:00:00+08:00")
                .put("is_nap", false)
                .put("total_sleep_minutes", 460)
                .put("data_origin", "com.external.band")
                .put(
                    "stages",
                    JSONArray().put(
                        JSONObject()
                            .put("stage", "deep")
                            .put("start", "2026-12-05T23:00:00+08:00")
                            .put("end", "2026-12-06T00:40:00+08:00"),
                    ),
                ),
        )
        val merged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicate(
            hcRecords = listOf(hcWithTimeline),
            localRecords = listOf(localNoTimeline),
            selfPackageName = "nodomain.freeyourgadget.vitabridge",
        )
        assertEquals(1, merged.size)
        assertEquals(1, merged.single().payload.getJSONArray("stages").length())
    }

    @Test
    fun localVitalPoints_selfOriginHcDrop_andDenseDailyDownsampling() {
        val ts = 1_764_979_200_000L // 2026-12-06T08:00:00+08:00
        val selfPkg = "nodomain.freeyourgadget.vitabridge"

        val bodyTemp = VitaBridgeCloudPayloadBuilder.localBodyTemperatureVital(ts, 36.65, shanghai, "Band")!!
        val skinTemp = VitaBridgeCloudPayloadBuilder.localSkinTemperatureVital(ts, 33.4, shanghai, "Band")!!
        val resp = VitaBridgeCloudPayloadBuilder.localRespiratoryRateVital(ts, 14.5, shanghai, "Band")!!
        val bp = VitaBridgeCloudPayloadBuilder.localBloodPressureVital(ts, 118.0, 76.0, shanghai, "Cuff")!!
        val glucose = VitaBridgeCloudPayloadBuilder.localBloodGlucoseVital(ts, 99.1, shanghai, "Meter")!!
        val vo2 = VitaBridgeCloudPayloadBuilder.localVo2MaxVital(ts, 48.2, shanghai, "Watch")!!

        assertEquals("local:vital:body_temperature:$ts", bodyTemp.recordKey)
        assertEquals(36.65, bodyTemp.payload.getDouble("temperature_celsius"), 0.01)
        assertEquals("local:vital:skin_temperature:$ts", skinTemp.recordKey)
        assertEquals(33.4, skinTemp.payload.getDouble("baseline_celsius"), 0.01)
        assertEquals("local:vital:respiratory_rate:$ts", resp.recordKey)
        assertEquals("local:vital:blood_pressure:$ts", bp.recordKey)
        assertEquals(118.0, bp.payload.getDouble("systolic_mmhg"), 0.01)
        assertEquals("local:vital:blood_glucose:$ts", glucose.recordKey)
        assertEquals(5.5, glucose.payload.getDouble("level_mmol_l"), 0.02)
        assertEquals("local:vital:vo2_max:$ts", vo2.recordKey)
        assertNull(VitaBridgeCloudPayloadBuilder.localBodyTemperatureVital(ts, 99.0, shanghai))
        assertNull(VitaBridgeCloudPayloadBuilder.localBloodGlucoseVital(ts, 0.0, shanghai))

        // Self-origin HC vital is dropped even if local lacks that exact timestamp;
        // external HC duplicate in same minute is deduped; distinct external HC vital is kept.
        val selfHcVital = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
            recordKey = "hc:bp-self",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T09:30:00+08:00",
            payload = JSONObject()
                .put("vital_type", "blood_pressure")
                .put("systolic_mmhg", 120.0)
                .put("diastolic_mmhg", 80.0)
                .put("data_origin", selfPkg),
        )
        val extHcDup = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
            recordKey = "hc:bp-ext-dup",
            localDate = bp.localDate,
            recordedAt = bp.recordedAt,
            payload = JSONObject()
                .put("vital_type", "blood_pressure")
                .put("systolic_mmhg", 118.2)
                .put("diastolic_mmhg", 76.1)
                .put("data_origin", "com.external.cuff"),
        )
        val extHcDistinct = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
            recordKey = "hc:bp-ext-pm",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T20:00:00+08:00",
            payload = JSONObject()
                .put("vital_type", "blood_pressure")
                .put("systolic_mmhg", 124.0)
                .put("diastolic_mmhg", 79.0)
                .put("data_origin", "com.external.cuff"),
        )
        val merged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicate(
            hcRecords = listOf(selfHcVital, extHcDup, extHcDistinct),
            localRecords = listOf(bp),
            selfPackageName = selfPkg,
        )
        assertEquals(setOf(bp.recordKey, "hc:bp-ext-pm"), merged.map { it.recordKey }.toSet())

        // Dense stream (>48 pts/day) collapses to <= 24 hourly averages.
        val dense = (0 until 120).map { i -> (ts + i * 60_000L) to (33.0 + (i % 5) * 0.1) }
        val collapsed = VitaBridgeCloudCollector.downsampleDenseDailyPoints(dense, shanghai)
        assertEquals(2, collapsed.size)
        val sparse = dense.take(10)
        assertEquals(10, VitaBridgeCloudCollector.downsampleDenseDailyPoints(sparse, shanghai).size)
    }

    @Test
    fun kmSplits_defaultOnWithoutCoords_andOptInRoutePointsSimplifiedAndTrimmed() {
        val t0 = 1_764_979_200_000L
        // 600 points (~2.4 km curved north-south route, ~4 m step, gentle oscillation so DP must prune).
        val samples = (0 until 600).map { i ->
            val lat = 31.23000 + i * 0.000036 // ~4.0 m per step -> ~2400 m total
            val lon = 121.47000 + kotlin.math.sin(i * 0.25) * 0.00018
            TrackSample(
                lat = lat,
                lon = lon,
                elevationMeters = 10.0 + (i * 0.02),
                timestampMs = t0 + i * 1_500L,
                heartRateBpm = 145 + (i % 15),
                cadenceSpm = 174,
            )
        }
        val summary = VitaBridgeTrackAnalytics.analyze(samples, WorkoutCategory.RUNNING)!!
        val wo = UnifiedWorkout(
            id = "run-1",
            title = "Park Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = t0,
            endTimeMs = t0 + 599 * 1_500L,
            durationMinutes = 15,
            sourcePackage = null,
            sourceLabel = "Band",
            isLocalDb = true,
            localSummaryId = 42L,
            localDeviceAddress = null,
            mergedSourceCount = 1,
            avgHeartRate = 152,
            maxHeartRate = 165,
            hrSeries = listOf(145f, 155f),
            hrSourceLabel = null,
            hrLinkedByTimeWindow = false,
            activeCaloriesKcal = 190,
            distanceMeters = summary.totalDistanceMeters,
            avgSpeedMps = null,
            elevationGainMeters = null,
        )

        // Default OFF: km_splits present with ZERO coordinates; route_points completely absent.
        val recOff = VitaBridgeCloudPayloadBuilder.exerciseFromUnifiedWorkout(
            workout = wo,
            zoneId = shanghai,
            user = VitaBridgeCloudPayloadBuilder.UserContext(includeWorkoutRoutes = false),
            trackSummary = summary,
        )
        val offJson = recOff.toJsonObject().toString()
        assertTrue(recOff.payload.has("km_splits"))
        val splits = recOff.payload.getJSONArray("km_splits")
        assertTrue(splits.length() >= 2)
        val s1 = splits.getJSONObject(0)
        assertEquals(1, s1.getInt("km"))
        assertTrue(s1.getInt("pace_sec_per_km") > 0)
        assertFalse(s1.has("lat"))
        assertFalse(s1.has("lng"))
        assertFalse(recOff.payload.has("route_points"))
        assertFalse(recOff.payload.has("route_trimmed_meters"))
        assertFalse("Coordinates must not leak when routes are off", offJson.contains("31.23"))

        // Opt-in ON with default 200 m endpoint trim: <= 300 points, start/end trimmed by ~200 m.
        val recOn = VitaBridgeCloudPayloadBuilder.exerciseFromUnifiedWorkout(
            workout = wo,
            zoneId = shanghai,
            user = VitaBridgeCloudPayloadBuilder.UserContext(
                includeWorkoutRoutes = true,
                hideRouteEndpoints = true,
            ),
            trackSummary = summary,
        )
        val routePts = recOn.toJsonObject().getJSONObject("payload").getJSONArray("route_points")
        assertTrue("Expected <= 300 simplified points, got ${routePts.length()}", routePts.length() in 2..300)
        assertEquals(200, recOn.payload.getInt("route_trimmed_meters"))
        val firstPt = routePts.getJSONArray(0)
        val lastPt = routePts.getJSONArray(routePts.length() - 1)
        assertEquals(4, firstPt.length()) // [lat, lng, ele, offset_sec]
        val startTrimDist = VitaBridgeTrackAnalytics.haversineMeters(
            samples.first().lat,
            samples.first().lon,
            firstPt.getDouble(0),
            firstPt.getDouble(1),
        )
        val endTrimDist = VitaBridgeTrackAnalytics.haversineMeters(
            samples.last().lat,
            samples.last().lon,
            lastPt.getDouble(0),
            lastPt.getDouble(1),
        )
        assertTrue("Start endpoint must be trimmed (dist=$startTrimDist m)", startTrimDist >= 100.0)
        assertTrue("End endpoint must be trimmed (dist=$endTrimDist m)", endTrimDist >= 100.0)

        // Short <400 m walk around home must emit NO route_points when hideRouteEndpoints = true.
        val shortTrack = samples.take(40) // ~160 m
        assertNull(
            VitaBridgeCloudPayloadBuilder.buildRoutePointsJson(shortTrack, t0, hideEndpoints = true),
        )
        val shortUntrimmed = VitaBridgeCloudPayloadBuilder.buildRoutePointsJson(
            shortTrack,
            t0,
            hideEndpoints = false,
        )
        assertTrue(shortUntrimmed != null && shortUntrimmed.second == 0)
    }

    @Test
    fun narrowedBlacklist_stripsIdentityCommsEverywhere_andScopesRoutePoints() {
        val raw = JSONObject()
            .put("category", "running")
            .put("route_points", JSONArray().put(JSONArray().put(31.23041).put(121.47371)))
            .put("mac_address", "AA:BB:CC:DD:EE:FF")
            .put("bluetooth_address", "11:22:33:44:55:66")
            .put("email", "alice@example.com")
            .put("phone", "13800138000")
            .put("phone_number", "13800138000")
            .put("real_name", "Alice")
            .put("notification_body", "OTP 123456")
            .put("notification_text", "hi")
            .put("alarms", JSONArray().put("07:00"))
            .put("watchface_files", JSONArray().put("a.bin"))
            .put("route", JSONArray())
            .put("hr_series", JSONArray().put(120))

        val exRec = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "local:summary:1",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T08:00:00+08:00",
            payload = raw,
        ).toJsonObject().getJSONObject("payload")
        assertTrue(exRec.has("route_points"))
        for (forbidden in listOf(
            "mac_address",
            "bluetooth_address",
            "email",
            "phone",
            "phone_number",
            "real_name",
            "notification_body",
            "notification_text",
            "alarms",
            "watchface_files",
            "route",
            "hr_series",
        )) {
            assertFalse("Must strip $forbidden", exRec.has(forbidden))
        }

        val slpRec = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "local:sleep:1",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:00:00+08:00",
            payload = JSONObject(raw.toString()),
        ).toJsonObject().getJSONObject("payload")
        assertFalse("route_points must be stripped outside exercise_session", slpRec.has("route_points"))
        assertFalse(slpRec.has("mac_address"))
    }

    @Test
    fun intradaySeries_compactEncoding_dst25hDay_andEmptySkip() {
        val day = LocalDate.of(2026, 12, 6)
        val dayStartMs = day.atStartOfDay(shanghai).toInstant().toEpochMilli()

        // Empty / invalid-only returns null.
        assertNull(
            VitaBridgeCloudPayloadBuilder.buildIntradaySeriesRecord(
                day, "hr", listOf(dayStartMs to 10, dayStartMs + 60_000L to 300), shanghai,
            ),
        )
        assertNull(
            VitaBridgeCloudPayloadBuilder.buildIntradaySeriesRecord(
                day, "steps", listOf(dayStartMs to 0, dayStartMs + 60_000L to 0), shanghai,
            ),
        )

        // HR with leading gap (offset_min = 480 -> 08:00), two samples in same minute averaged, interior null.
        val hrRec = VitaBridgeCloudPayloadBuilder.buildIntradaySeriesRecord(
            day = day,
            metric = "hr",
            samples = listOf(
                (dayStartMs + 480 * 60_000L) to 60,
                (dayStartMs + 480 * 60_000L + 30_000L) to 64, // avg 62
                (dayStartMs + 482 * 60_000L) to 70,
            ),
            zoneId = shanghai,
        )!!
        assertEquals("local:intraday:2026-12-06:hr", hrRec.recordKey)
        assertEquals(480, hrRec.payload.getInt("offset_min"))
        assertEquals(2, hrRec.payload.getInt("valid_count"))
        assertEquals(62, hrRec.payload.getInt("min"))
        assertEquals(70, hrRec.payload.getInt("max"))
        val vals = hrRec.toJsonObject().getJSONObject("payload").getJSONArray("values")
        assertEquals(3, vals.length())
        assertEquals(62, vals.getInt(0))
        assertTrue(vals.isNull(1))
        assertEquals(70, vals.getInt(2))

        // Steps sums same-minute readings and exposes total.
        val stRec = VitaBridgeCloudPayloadBuilder.buildIntradaySeriesRecord(
            day = day,
            metric = "steps",
            samples = listOf(
                dayStartMs to 12,
                (dayStartMs + 15_000L) to 18,
                (dayStartMs + 60_000L) to 45,
            ),
            zoneId = shanghai,
        )!!
        assertFalse(stRec.payload.has("offset_min"))
        assertEquals(75L, stRec.payload.getLong("total"))
        assertEquals(30, stRec.payload.getJSONArray("values").getInt(0))

        // 25-hour DST fallback day (1500 minutes) fits within MAX_INTRADAY_MINUTES.
        val ny = ZoneId.of("America/New_York")
        val dstDay = LocalDate.of(2026, 11, 1)
        val dstStart = dstDay.atStartOfDay(ny).toInstant().toEpochMilli()
        val dstRec = VitaBridgeCloudPayloadBuilder.buildIntradaySeriesRecord(
            day = dstDay,
            metric = "hr",
            samples = listOf(dstStart to 55, (dstStart + 1499 * 60_000L) to 65),
            zoneId = ny,
        )!!
        assertEquals(1500, dstRec.payload.getJSONArray("values").length())
    }

    @Test
    fun workoutSeries_encoding_over4hDownsampling_andMergeKeyRemap() {
        val t0 = 1_764_979_200_000L
        val selfPkg = "nodomain.freeyourgadget.vitabridge"

        // 5-hour 1 Hz workout (18,000 points) MUST auto-downsample to <= 3600 points.
        val fiveHoursMs = 5 * 3600 * 1000L
        val densePts = (0 until 18_000).map { sec ->
            VitaBridgeCloudPayloadBuilder.WorkoutSeriesPoint(
                timeMs = t0 + sec * 1000L,
                hrBpm = 110 + (sec % 40),
                altitudeM = 20.0 + sec * 0.001,
            )
        }
        val rec = VitaBridgeCloudPayloadBuilder.buildWorkoutSeriesRecord(
            workoutRecordKey = "local:summary:99",
            startTimeMs = t0,
            endTimeMs = t0 + fiveHoursMs,
            points = densePts,
            zoneId = shanghai,
        )!!
        assertEquals(VitaBridgeCloudPayloadBuilder.TYPE_WORKOUT_SERIES, rec.recordType)
        assertEquals("local:summary:99", rec.recordKey)
        assertEquals(3600, rec.payload.getInt("point_count"))
        val tArr = rec.payload.getJSONArray("t_sec")
        assertEquals(3600, tArr.length())
        assertEquals(0, tArr.getInt(0))
        assertEquals(17_999, tArr.getInt(3599))
        assertTrue(rec.payload.has("hr"))
        assertTrue(rec.payload.has("altitude_m"))
        assertFalse("Empty pace channel must be omitted", rec.payload.has("pace_sec_per_km"))
        assertFalse("Empty cadence channel must be omitted", rec.payload.has("cadence_spm"))
        val bytes = rec.toJsonObject().toString().toByteArray(StandardCharsets.UTF_8).size
        assertTrue("Expected compact serialized workout_series (< 100 KB), got $bytes", bytes < 100_000)

        // Merge remaps external HC workout_series key when parent HC exercise merges into local summary.
        val localEx = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "local:summary:99",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T08:00:00+08:00",
            payload = JSONObject()
                .put("category", "running")
                .put("start_time", "2026-12-06T08:00:00+08:00")
                .put("end_time", "2026-12-06T08:30:00+08:00"),
        )
        val extHcEx = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "hc:ext-run-1",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T08:00:00+08:00",
            payload = JSONObject()
                .put("exercise_type", 56)
                .put("start_time", "2026-12-06T08:00:00+08:00")
                .put("end_time", "2026-12-06T08:30:00+08:00")
                .put("data_origin", "com.external.run"),
        )
        val extHcSeries = VitaBridgeCloudPayloadBuilder.buildWorkoutSeriesRecord(
            workoutRecordKey = "hc:ext-run-1",
            startTimeMs = t0,
            endTimeMs = t0 + 1800_000L,
            points = listOf(
                VitaBridgeCloudPayloadBuilder.WorkoutSeriesPoint(t0, hrBpm = 135),
                VitaBridgeCloudPayloadBuilder.WorkoutSeriesPoint(t0 + 5_000L, hrBpm = 142),
            ),
            zoneId = shanghai,
            dataOrigin = "com.external.run",
        )!!
        val selfHcSeries = VitaBridgeCloudPayloadBuilder.buildWorkoutSeriesRecord(
            workoutRecordKey = "hc:self-run-2",
            startTimeMs = t0,
            endTimeMs = t0 + 1800_000L,
            points = listOf(
                VitaBridgeCloudPayloadBuilder.WorkoutSeriesPoint(t0, hrBpm = 130),
                VitaBridgeCloudPayloadBuilder.WorkoutSeriesPoint(t0 + 5_000L, hrBpm = 132),
            ),
            zoneId = shanghai,
            dataOrigin = selfPkg,
        )!!
        val merged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicate(
            hcRecords = listOf(extHcEx, extHcSeries, selfHcSeries),
            localRecords = listOf(localEx),
            selfPackageName = selfPkg,
        )
        val ws = merged.filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_WORKOUT_SERIES }
        assertEquals(1, ws.size)
        assertEquals("local:summary:99", ws.single().recordKey)
        assertEquals("local:summary:99", ws.single().payload.getString("workout_record_key"))
    }

    @Test
    fun dailyExtrasGoalsAndStressBounds_defaultPrefs_andBilingualCopy() {
        val snap = TodaySnapshot(
            day = LocalDate.of(2026, 12, 6),
            devices = emptyList(),
            availableIds = emptySet(),
            kcal = null,
            hr = null,
            sleep = null,
            hrv = null,
            steps = TodaySnapshot.StepsData(total = 8200, goal = 10_000),
            distance = TodaySnapshot.DistanceData(meters = 6100f, goalMeters = 8000),
            activeTime = TodaySnapshot.ActiveTimeData(minutes = 45, goalMinutes = 60),
            stress = StressData(value = 34, ranges = intArrayOf(29, 59, 79, 99), totalTime = IntArray(5)),
            spo2 = null,
            weight = null,
            workout = null,
            goals = null,
            stressMin = 18,
            stressMax = 72,
        )
        val daily = VitaBridgeCloudPayloadBuilder.dailySummaryFromSnapshot(snap, shanghai)!!
        assertEquals(34, daily.payload.getInt("stress_avg"))
        assertEquals(18, daily.payload.getInt("stress_min"))
        assertEquals(72, daily.payload.getInt("stress_max"))
        val goals = daily.payload.getJSONObject("goals")
        assertEquals(10_000, goals.getInt("steps_goal"))
        assertEquals(8000, goals.getInt("distance_goal_m"))
        assertEquals(60, goals.getInt("active_minutes_goal"))

        val ctx = RuntimeEnvironment.getApplication()
        val rawPrefs = ctx.getSharedPreferences("cloud-b2-prefs-test", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()
        val prefs = VitaBridgePrefs(rawPrefs, ctx)
        assertFalse(prefs.cloudSyncWorkoutNotes)
        assertFalse(prefs.cloudSyncWorkoutRoutes)
        assertTrue(prefs.cloudHideRouteEndpoints)

        val en = localizedContext(Locale.US)
        assertTrue(en.getString(R.string.vb_cloud_notes_subtitle).contains("ONLY controls"))
        assertTrue(en.getString(R.string.vb_cloud_routes_title).contains("GPS"))
        val zh = localizedContext(Locale.SIMPLIFIED_CHINESE)
        assertTrue(zh.getString(R.string.vb_cloud_notes_subtitle).contains("仅控制"))
        assertTrue(zh.getString(R.string.vb_cloud_routes_title).contains("GPS"))
    }

    @Test
    fun batch1ReviewRegressions_exerciseTypes_sleepNapSeparation_keyStability_andVitalWindow() {
        // P1-1: 55% overlap STRENGTH_TRAINING (70) merges; HANDBALL (35) & WATER_POLO (80) do NOT.
        val localStr = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "local:summary:10",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T18:00:00+08:00",
            payload = JSONObject()
                .put("category", "strength")
                .put("start_time", "2026-12-06T18:00:00+08:00")
                .put("end_time", "2026-12-06T19:00:00+08:00"),
        )
        val hcStr55 = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "hc:str-55",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T18:27:00+08:00",
            payload = JSONObject()
                .put("exercise_type", ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING)
                .put("start_time", "2026-12-06T18:27:00+08:00")
                .put("end_time", "2026-12-06T19:27:00+08:00")
                .put("active_calories_kcal", 310)
                .put("data_origin", "com.opengym"),
        )
        val hcHandball55 = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "hc:handball-55",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T18:27:00+08:00",
            payload = JSONObject()
                .put("exercise_type", ExerciseSessionRecord.EXERCISE_TYPE_HANDBALL)
                .put("start_time", "2026-12-06T18:27:00+08:00")
                .put("end_time", "2026-12-06T19:27:00+08:00")
                .put("data_origin", "com.sport"),
        )
        val hcWaterPolo55 = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION,
            recordKey = "hc:wp-55",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T17:33:00+08:00",
            payload = JSONObject()
                .put("exercise_type", ExerciseSessionRecord.EXERCISE_TYPE_WATER_POLO)
                .put("start_time", "2026-12-06T17:33:00+08:00")
                .put("end_time", "2026-12-06T18:33:00+08:00")
                .put("data_origin", "com.swim"),
        )
        val exMerged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicate(
            hcRecords = listOf(hcStr55, hcHandball55, hcWaterPolo55),
            localRecords = listOf(localStr),
        ).filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION }
        assertEquals(3, exMerged.size)
        assertEquals(310, exMerged.first { it.recordKey == "local:summary:10" }.payload.getInt("active_calories_kcal"))
        assertTrue(exMerged.any { it.recordKey == "hc:handball-55" })
        assertTrue(exMerged.any { it.recordKey == "hc:wp-55" })

        // P1-3: sleepFromSnapshot prefers mainTotalMinutes over summed total+nap minutes.
        val slpData = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot.SleepData(
            totalMinutes = 480,
            score = 84,
            deepMinutes = 100,
            lightMinutes = 280,
            remMinutes = 100,
            awakeMinutes = 20,
            startEpochMs = 1_764_946_800_000L,
            endEpochMs = 1_764_975_600_000L,
            awakeCount = 3,
            mainTotalMinutes = 450,
            mainDeepMinutes = 95,
            mainLightMinutes = 255,
            mainRemMinutes = 100,
            mainAwakeMinutes = 15,
            mainAwakeCount = 2,
        )
        val mainRec = VitaBridgeCloudPayloadBuilder.sleepFromSnapshot(LocalDate.of(2026, 12, 6), slpData, shanghai)!!
        assertEquals(450, mainRec.payload.getInt("total_sleep_minutes"))
        assertEquals(95, mainRec.payload.getInt("deep_minutes"))
        assertEquals(2, mainRec.payload.getInt("awake_count"))

        // P1-4: single external afternoon nap mislabeled is_nap=false must NOT match overnight sleep.
        val overnight = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "local:sleep:night",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:00:00+08:00",
            payload = JSONObject()
                .put("is_nap", false)
                .put("start_time", "2026-12-05T23:00:00+08:00")
                .put("end_time", "2026-12-06T07:00:00+08:00")
                .put("total_sleep_minutes", 450),
        )
        val mislabeledHcNap = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION,
            recordKey = "hc:nap-solo",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T14:00:00+08:00",
            payload = JSONObject()
                .put("is_nap", false)
                .put("start_time", "2026-12-06T13:20:00+08:00")
                .put("end_time", "2026-12-06T14:00:00+08:00")
                .put("total_sleep_minutes", 40)
                .put("sleep_hr_avg", 64.0)
                .put("data_origin", "com.external.sleep"),
        )
        val slpMerged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicate(
            hcRecords = listOf(mislabeledHcNap),
            localRecords = listOf(overnight),
        ).filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION }
        assertEquals(2, slpMerged.size)
        assertFalse(slpMerged.first { it.recordKey == "local:sleep:night" }.payload.has("sleep_hr_avg"))

        // P1-5: napsFromSnapshot emits ONLY pure local naps (external HC naps stay under hc:<id>).
        val emittedNaps = VitaBridgeCloudPayloadBuilder.napsFromSnapshot(
            LocalDate.of(2026, 12, 6),
            listOf(
                nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot.NapData(
                    startEpochMs = 1_764_998_400_000L,
                    endEpochMs = 1_765_000_200_000L,
                    durationMinutes = 30,
                    source = "band",
                    isLocal = true,
                ),
                nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot.NapData(
                    startEpochMs = 1_765_005_600_000L,
                    endEpochMs = 1_765_007_400_000L,
                    durationMinutes = 30,
                    source = "com.external.sleep",
                    isLocal = false,
                ),
            ),
            shanghai,
        )
        assertEquals(1, emittedNaps.size)
        assertEquals("local:nap:1764998400000", emittedNaps.single().recordKey)

        // P1-6: workoutRecordKey prefers localSummaryId over hcRecordId; internal local dedup remaps workout_series.
        val fusedLocalWo = UnifiedWorkout(
            id = "u1",
            title = "Strength",
            category = WorkoutCategory.STRENGTH,
            startTimeMs = 1_765_015_200_000L,
            endTimeMs = 1_765_018_800_000L,
            durationMinutes = 60,
            sourcePackage = "nodomain.freeyourgadget.vitabridge",
            sourceLabel = "Band",
            isLocalDb = true,
            localSummaryId = 77L,
            localDeviceAddress = null,
            mergedSourceCount = 2,
            avgHeartRate = 126,
            maxHeartRate = 160,
            hrSeries = emptyList(),
            hrSourceLabel = null,
            hrLinkedByTimeWindow = false,
            activeCaloriesKcal = 300,
            distanceMeters = null,
            avgSpeedMps = null,
            elevationGainMeters = null,
            notes = null,
            notesSourcePackage = null,
            hcRecordId = "self-hc-uuid",
        )
        assertEquals("local:summary:77", VitaBridgeCloudPayloadBuilder.workoutRecordKey(fusedLocalWo))

        val localHcDup = hcStr55.copy(recordKey = "hc:unmerged-55")
        val localHcSeries = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_WORKOUT_SERIES,
            recordKey = "hc:unmerged-55",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T18:27:00+08:00",
            payload = JSONObject()
                .put("workout_record_key", "hc:unmerged-55")
                .put("point_count", 2),
        )
        val internalMerged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicate(
            hcRecords = emptyList(),
            localRecords = listOf(localStr, localHcDup, localHcSeries),
        )
        val internalEx = internalMerged.filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION }
        assertEquals(1, internalEx.size)
        assertEquals("local:summary:10", internalEx.single().recordKey)
        val internalWs = internalMerged.filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_WORKOUT_SERIES }
        assertEquals(1, internalWs.size)
        assertEquals("local:summary:10", internalWs.single().recordKey)

        // P2-5: vital_point dedups cross-source across minute boundary, keeps repeat same-origin BP >5s apart.
        val bp1 = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
            recordKey = "hc:bp-1",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T07:10:10+08:00",
            payload = JSONObject()
                .put("vital_type", "blood_pressure")
                .put("systolic_mmhg", 120.0)
                .put("diastolic_mmhg", 80.0)
                .put("data_origin", "com.bp.app"),
        )
        val bp2Repeat = bp1.copy(
            recordKey = "hc:bp-2",
            recordedAt = "2026-12-06T07:10:45+08:00",
        )
        val bpCrossMinLocal = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
            recordKey = "local:vital:bp:1",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T08:10:59+08:00",
            payload = JSONObject()
                .put("vital_type", "blood_pressure")
                .put("systolic_mmhg", 118.0)
                .put("diastolic_mmhg", 76.0)
                .put("source", "local_cuff"),
        )
        val bpCrossMinExt = VitaBridgeCloudPayloadBuilder.CloudRecord(
            recordType = VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
            recordKey = "hc:bp-cross",
            localDate = "2026-12-06",
            recordedAt = "2026-12-06T08:11:01+08:00",
            payload = JSONObject()
                .put("vital_type", "blood_pressure")
                .put("systolic_mmhg", 118.0)
                .put("diastolic_mmhg", 76.0)
                .put("data_origin", "com.other.bp"),
        )
        val vitalsMerged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicate(
            hcRecords = listOf(bp1, bp2Repeat, bpCrossMinExt),
            localRecords = listOf(bpCrossMinLocal),
        ).filter { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT }
        assertEquals(3, vitalsMerged.size)
        assertTrue(vitalsMerged.any { it.recordKey == "hc:bp-1" })
        assertTrue(vitalsMerged.any { it.recordKey == "hc:bp-2" })
        assertTrue(vitalsMerged.any { it.recordKey == "local:vital:bp:1" })

        // Batch 2 review P1-5: nap-only day does NOT emit a fake main sleep_session.
        assertNull(
            VitaBridgeCloudPayloadBuilder.sleepFromSnapshot(
                LocalDate.of(2026, 12, 6),
                slpData.copy(isNapOnly = true),
                shanghai,
            ),
        )

        // Batch 2 review P1-6b: mergeAndDeduplicateWithSuperseded surfaces absorbed hc:* workout keys.
        val supResult = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicateWithSuperseded(
            hcRecords = listOf(hcStr55),
            localRecords = listOf(localStr),
        )
        assertEquals(setOf("hc:str-55"), supResult.supersededRecordKeys)

        // Batch 2 review P1-6a: local-hour downsampling in half-hour timezone (Asia/Kolkata UTC+5:30)
        // produces anchored local hourStartMs and replaced raw timestamps <= maxRawPerDay.
        val kolkata = ZoneId.of("Asia/Kolkata")
        val dayStartMs = LocalDate.of(2026, 12, 6).atStartOfDay(kolkata).toInstant().toEpochMilli()
        val densePts = (0 until 60).map { i -> (dayStartMs + i * 60_000L) to (33.0 + i * 0.01) }
        val (hourly, replaced) = VitaBridgeCloudCollector.downsampleDenseDailyPointsWithReplaced(
            densePts,
            kolkata,
            maxRawPerDay = 48,
        )
        assertEquals(1, hourly.size)
        assertEquals(dayStartMs, hourly.single().first)
        assertEquals(47, replaced.size) // first 48 minus exact hourStartMs at index 0
        assertFalse(dayStartMs in replaced)
    }

    @Test
    fun guardrails_capabilitiesWaitlistMaintenanceAndOutageFeedback() {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val key = "${req.method} ${req.url.encodedPath}"
                val (code, json) = when (key) {
                    "GET /v1/auth/capabilities" -> 200 to """{"email_enabled":true,"anonymous_enabled":false,"invite_code_required":false,"password_min_length":8,"code_length":6,"code_ttl_seconds":600,"resend_cooldown_seconds":60,"registration_open":false,"registration_full":true,"waitlist_enabled":true,"maintenance_mode":false,"maintenance_message":""}"""
                    "POST /v1/auth/waitlist" -> 200 to """{"status":"ok","already_registered":false}"""
                    else -> error("Unexpected request: $key")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(json.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val client = VitaBridgeCloudClient("https://api.vitabridge.org", httpClient = mockHttp)
        val caps = client.getAuthCapabilities()
        assertFalse(caps.registrationOpen)
        assertTrue(caps.registrationFull)
        assertTrue(caps.waitlistEnabled)
        assertFalse(caps.maintenanceMode)
        assertFalse(client.joinWaitlist("tester@example.com", "zh-CN"))

        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)
        val maintOutcome = VitaBridgeCloudClient.outcomeFromThrowable(
            zhCtx,
            VitaBridgeCloudClient.ApiException(503, "cloud_maintenance", "Upgrading"),
        )
        assertTrue(maintOutcome is DeliveryOutcome.RetryableFailure)
        assertTrue((maintOutcome as DeliveryOutcome.RetryableFailure).reason.contains("本地"))

        val downOutcome = VitaBridgeCloudClient.outcomeFromThrowable(
            zhCtx,
            VitaBridgeCloudClient.ApiException(502, "http_error", "Bad Gateway"),
        )
        assertTrue(downOutcome is DeliveryOutcome.RetryableFailure)
        assertTrue((downOutcome as DeliveryOutcome.RetryableFailure).reason.contains("本地"))

        val netOutcome = VitaBridgeCloudClient.outcomeFromThrowable(
            zhCtx,
            java.net.ConnectException("Connection refused"),
        )
        assertTrue(netOutcome is DeliveryOutcome.RetryableFailure)
        assertTrue((netOutcome as DeliveryOutcome.RetryableFailure).reason.contains("本地"))

        val storageOutcome = VitaBridgeCloudClient.outcomeFromThrowable(
            zhCtx,
            VitaBridgeCloudClient.ApiException(429, "account_storage_quota_exceeded", "Full"),
        )
        assertTrue(storageOutcome is DeliveryOutcome.PermanentFailure)

        val rateOutcome = VitaBridgeCloudClient.outcomeFromThrowable(
            zhCtx,
            VitaBridgeCloudClient.ApiException(429, "ingest_rate_limited", "Limit"),
        )
        assertTrue(rateOutcome is DeliveryOutcome.RetryableFailure)

        val netErrText = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAccountActivity
            .formatCloudError(zhCtx, java.net.SocketTimeoutException("timeout"))
        assertTrue(netErrText.contains("本地功能不受影响"))
    }

    @Test
    fun bodyCompositionFromStabilized_scopesCalibrationWaistCmToCalibratedSamplesOnly() {
        val shanghai = ZoneId.of("Asia/Shanghai")
        val user = VitaBridgeCloudPayloadBuilder.UserContext(heightCm = 178, ageYears = 29, calibrationWaistCm = 99f)
        val baseComp = BodyComposition(18.5f, 56.0f, 54.5f, 3.1f, 1680)

        val calibratedSample = VitaBridgeBodyFatStabilizer.Output(
            timestampMs = 1_764_976_200_000L,
            weightKg = 74.0f,
            impedanceOhm = 490,
            rawComposition = baseComp,
            effectiveComposition = baseComp,
            wasStabilized = false,
            baselineBodyFatPercent = 17.8f,
            calibratedWaistCm = 81.2f,
        )
        val recCal = VitaBridgeCloudPayloadBuilder.bodyCompositionFromStabilized(calibratedSample, shanghai, user, "Mi Scale 2")
        assertEquals(81.2, recCal.payload.getDouble("calibration_waist_cm"), 0.05)

        val weightOnly = VitaBridgeBodyFatStabilizer.Output(
            timestampMs = 1_764_976_260_000L,
            weightKg = 74.0f,
            impedanceOhm = null,
            rawComposition = null,
            effectiveComposition = null,
            wasStabilized = false,
            baselineBodyFatPercent = null,
            calibratedWaistCm = null,
        )
        val recWeightOnly = VitaBridgeCloudPayloadBuilder.bodyCompositionFromStabilized(weightOnly, shanghai, user, "Mi Scale")
        assertFalse(recWeightOnly.payload.has("calibration_waist_cm"))

        val nonWhitelistedOrPreT0 = VitaBridgeBodyFatStabilizer.Output(
            timestampMs = 1_764_976_320_000L,
            weightKg = 74.0f,
            impedanceOhm = 500,
            rawComposition = baseComp,
            effectiveComposition = baseComp,
            wasStabilized = false,
            baselineBodyFatPercent = null,
            calibratedWaistCm = null,
        )
        val recSkip = VitaBridgeCloudPayloadBuilder.bodyCompositionFromStabilized(nonWhitelistedOrPreT0, shanghai, user, "QN-Scale")
        assertFalse(recSkip.payload.has("calibration_waist_cm"))
    }
}
