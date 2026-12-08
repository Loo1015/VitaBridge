/* SPDX-License-Identifier: AGPL-3.0-or-later */
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Application
import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudCollector.CollectionMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudCollector.SliceCollection
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.CloudDeletion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.CloudRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.TYPE_DAILY_SUMMARY
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.UserContext
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeCalibrationResyncTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val now = Instant.parse("2026-12-08T12:00:00Z")
    private val today = LocalDate.of(2026, 12, 8)
    private val older = today.minusDays(60)
    private val zone = ZoneOffset.UTC
    private val session = CloudV1Session("https://example.com", "vb_test", "access", "refresh", retentionDays = 45)

    @Test
    fun calibrationSchedulesCloudModeEvenWhenHealthConnectDeclinesTheRebuild() {
        val prefs = VitaBridgePrefs(context).apply { cloudEnabled = true }
        val manager = mockk<WorkManager>()
        val work = slot<OneTimeWorkRequest>()
        mockkObject(WorkManager.Companion, VitaBridgeHealthConnectMaintenance)
        try {
            every { WorkManager.getInstance(context) } returns manager
            every { VitaBridgeHealthConnectMaintenance.enqueueBodyCompositionResync(context) } returns false
            every {
                manager.enqueueUniqueWork(VitaBridgeScheduler.ONE_TIME_WORK_NAME, ExistingWorkPolicy.REPLACE, capture(work))
            } returns mockk()
            VitaBridgeBodyCalibrationResync.onCalibrationChanged(context)
            assertEquals(VitaBridgeSyncWorker.MODE_CLOUD, work.captured.workSpec.input.getString(VitaBridgeSyncWorker.INPUT_MODE))
            requireNotNull(prefs.cloudBodyCalibrationResyncRevision)
        } finally {
            unmockkObject(WorkManager.Companion, VitaBridgeHealthConnectMaintenance)
        }
    }

    @Test
    fun cloudResyncExpandsLiveWindowRetriesBackfillFailureAndClearsOnlyAfterBothModesSucceed() = runBlocking {
        val prefs = VitaBridgePrefs(context)
        val secrets = VitaBridgeSecretStore(context, context.getSharedPreferences("calibration-session", Context.MODE_PRIVATE))
        secrets.saveCloudV1Session(session)
        prefs.recordSyncSuccess(VitaBridgePrefs.SINK_CLOUD, now.minusSeconds(120).toEpochMilli())
        prefs.recordCloudBackfillDates(session, setOf(older.minusDays(10).toString()), now.minusSeconds(8 * 86400L))
        prefs.recordCloudBackfillDates(session, setOf(older.toString()), now.minusSeconds(60))
        assertTrue(prefs.recentCloudBackfillDates(session.copy(accountId = "vb_other"), now).isEmpty())
        assertEquals(setOf(older), prefs.recentCloudBackfillDates(session, now))

        VitaBridgeBodyCalibration.saveAndAnchor(
            context, 82f, null, null, listOf(VitaBridgeBodyCalibration.WeighInPoint(80f, 500)),
            VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, 175, 30),
        )
        VitaBridgeBodyCalibrationResync.onCalibrationChanged(context)
        val revision = requireNotNull(prefs.cloudBodyCalibrationResyncRevision)
        val requests = mutableListOf<JSONObject>()
        var failBackfill = true
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/v1/ingest", request.url.encodedPath)
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            val body = JSONObject(buffer.readByteArray().inputStream().buffered().let {
                java.util.zip.GZIPInputStream(it).bufferedReader().use { reader -> reader.readText() }
            })
            requests.add(body)
            val fail = failBackfill && body.getString("mode") == "backfill"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (fail) 503 else 200).message("test")
                .body("{}".toResponseBody()).build()
        }.build()
        val coordinator = VitaBridgeSyncCoordinator(
            context = context,
            prefs = prefs,
            secretStore = secrets,
            zoneId = zone,
            nowProvider = { now },
            cloudClientFactory = { VitaBridgeCloudClient(it, httpClient = http) },
        )
        val user = UserContext()
        val liveRecords = calibratedRecords(today.minusDays(2))
        val backfillRecords = calibratedRecords(older)
        val staleHc = CloudDeletion("hc:stale-weight-id", TYPE_BODY_COMPOSITION)
        val liveDates = mutableListOf<Set<LocalDate>>()
        val backfillDates = mutableListOf<Set<LocalDate>>()
        mockkObject(VitaBridgeCloudCollector)
        try {
            every { VitaBridgeCloudCollector.loadUserContext(context, prefs) } returns user
            coEvery {
                VitaBridgeCloudCollector.collectForDatesWithDeletions(
                    context, capture(liveDates), zone, user,
                    includeHealthConnect = false, includeHighResSeries = true, mode = CollectionMode.CALIBRATION_LIVE,
                )
            } returns SliceCollection(liveRecords, listOf(staleHc))
            coEvery {
                VitaBridgeCloudCollector.collectForDatesWithDeletions(
                    context, capture(backfillDates), zone, user,
                    includeHealthConnect = false, mode = CollectionMode.CALIBRATION_BACKFILL,
                )
            } returns SliceCollection(backfillRecords)

            assertTrue(coordinator.runSync(runCloud = true).shouldRetry)
            assertEquals(revision, prefs.cloudBodyCalibrationResyncRevision)
            assertEquals(listOf("live", "backfill"), requests.map { it.getString("mode") })
            assertEquals(45, liveDates.single().size)
            assertEquals(today.minusDays(44), liveDates.single().min())
            assertEquals(setOf(older), backfillDates.single())
            assertBatch(requests[0], liveRecords, listOf(staleHc))
            assertBatch(requests[1], backfillRecords, emptyList())

            failBackfill = false
            assertFalse(coordinator.runSync(runCloud = true).shouldRetry)
            assertEquals(4, requests.size)
            assertNull(prefs.cloudBodyCalibrationResyncRevision)

            // Reset takes the same resync path. A successful earlier revision cannot clear it.
            VitaBridgeBodyCalibration.reset(context)
            VitaBridgeBodyCalibrationResync.onCalibrationChanged(context)
            assertNotEquals(revision, prefs.cloudBodyCalibrationResyncRevision)
            prefs.finishCloudBodyCalibrationResync(revision, DeliveryOutcome.Success("old"))
            val resetRevision = requireNotNull(prefs.cloudBodyCalibrationResyncRevision)
            prefs.finishCloudBodyCalibrationResync(resetRevision, DeliveryOutcome.Skipped("empty"))
            assertNull(prefs.cloudBodyCalibrationResyncRevision)
            prefs.clearCloudHistorySyncState()
            assertTrue(prefs.recentCloudBackfillDates(session, now).isEmpty())
        } finally {
            unmockkObject(VitaBridgeCloudCollector)
        }
    }

    @Test
    fun typedHcDeletionsOnlyRemoveLoopbackAndSupersededWeightAnchors() {
        val local = calibratedRecords(today).first()
        fun hc(key: String, origin: String, weight: Double) = local.copy(
            recordKey = key,
            payload = JSONObject().put("weight_kg", weight).put("data_origin", origin),
        )
        val merged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicateWithSuperseded(
            hcRecords = listOf(
                hc("hc:self", "my.package", 90.0),
                hc("hc:matched", "external.package", 80.0),
                hc("hc:other", "external.package", 70.0),
            ),
            localRecords = listOf(local),
            selfPackageName = "my.package",
        )
        assertEquals(setOf(local.recordKey, "hc:other"), merged.records.map { it.recordKey }.toSet())
        assertEquals(setOf(CloudDeletion("hc:self", TYPE_BODY_COMPOSITION), CloudDeletion("hc:matched", TYPE_BODY_COMPOSITION)),
            merged.supersededDeletions)
    }

    @Test
    fun replacementDeletionsAlwaysArriveFirstAcrossItemAndByteBoundaries() {
        val record = calibratedRecords(today).last().copy(payload = JSONObject())
        val deletions = listOf(
            CloudDeletion("hc:old"), CloudDeletion("h".repeat(192), TYPE_BODY_COMPOSITION),
            CloudDeletion(record.recordKey, record.recordType),
        )
        for ((maxItems, maxBytes) in listOf(2 to 850_000, 300 to 510)) {
            val chunks = VitaBridgeCloudPayloadBuilder.buildChunkedIngestBodies(
                "cal:test", "live", "UTC", now.toString(), listOf(record), deletions,
                maxItems = maxItems, maxBytes = maxBytes,
            ).map { JSONObject(it.first) }
            assertTrue(chunks.size > 1)
            assertTrue(chunks.first().getJSONArray("records").length() == 0)
            val queue = buildList {
                for (chunk in chunks) {
                    val work = listOf("deletions", "records")
                    for (field in work) {
                        val entries = chunk.getJSONArray(field)
                        for (i in 0 until entries.length()) add(field to entries.getJSONObject(i).getString("record_key"))
                    }
                }
            }
            assertEquals(deletions.map { "deletions" to it.recordKey } + ("records" to record.recordKey), queue)
        }
    }

    @Test
    fun invalidationDropsCachedProfileAndPreventsAnInFlightOldProfileFromBeingStored() {
        val old = CalorieUserProfile(80.0, 175.0, 28, true, 25.0)
        val calibrated = old.copy(bodyFatPercent = 20.0)
        val loader = VitaBridgeTodaySnapshotLoader
        loader.invalidateCache()
        assertEquals(old, loader.getOrLoadCurrentProfile("today") { old })
        assertEquals(old, loader.getOrLoadCurrentProfile("today") { error("expected cached profile") })
        loader.invalidateCache()
        loader.getOrLoadCurrentProfile("today") { loader.invalidateCache(); old }
        assertEquals(calibrated, loader.getOrLoadCurrentProfile("today") { calibrated })
        loader.invalidateCache()
    }

    private fun calibratedRecords(day: LocalDate): List<CloudRecord> {
        val weight = 80f
        val fat = 20f
        val composition = VitaBridgeBodyCalibration.buildCompositionFromBodyFat(weight, fat)
        val sample = VitaBridgeBodyFatStabilizer.Output(
            day.atTime(8, 0).toInstant(zone).toEpochMilli(), weight, 500, null, composition, true, fat,
        )
        val body = VitaBridgeCloudPayloadBuilder.bodyCompositionFromStabilized(sample, zone, UserContext(), "scale")
        val energy = VitaBridgeCalorieEstimator.estimateDailyEnergy(
            day, CalorieUserProfile(weight.toDouble(), 175.0, 30, true, fat.toDouble()),
            1440, FloatArray(24) { 10f }, emptyList(), zone,
        )
        val daily = VitaBridgeCloudPayloadBuilder.dailySummaryFromSnapshot(
            TodaySnapshot(day, emptyList(), emptySet(), TodaySnapshot.KcalData(energy.totalKcal, energy.totalActiveKcal, energy.restingKcal),
                null, null, null, null, null, null, null, null, null, null, null),
            zone,
        )!!
        return listOf(body, daily)
    }

    private fun assertBatch(body: JSONObject, records: List<CloudRecord>, extraDeletions: List<CloudDeletion>) {
        val sent = body.getJSONArray("records")
        assertEquals(2, sent.length())
        assertEquals(1752, sent.getJSONObject(0).getJSONObject("payload").getInt("bmr_kcal"))
        val daily = sent.getJSONObject(1).getJSONObject("payload")
        assertEquals(1752, daily.getInt("resting_kcal"))
        assertTrue(daily.getInt("total_kcal") > 1752)
        val deletions = body.getJSONArray("deletions")
        val keys = (0 until deletions.length()).mapTo(HashSet()) { i ->
            val deletion = deletions.getJSONObject(i)
            CloudDeletion(deletion.getString("record_key"), deletion.getString("record_type"))
        }
        assertEquals(records.map { CloudDeletion(it.recordKey, it.recordType) }.toSet() + extraDeletions, keys)
    }
}
