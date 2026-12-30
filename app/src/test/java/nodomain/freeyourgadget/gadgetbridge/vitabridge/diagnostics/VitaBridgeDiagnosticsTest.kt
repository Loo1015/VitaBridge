package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnostics.Outcome
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnostics.Phase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnostics.Stage
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.IOException
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeDiagnosticsTest {
    private lateinit var context: Application

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        VitaBridgeDiagnostics.resetForTesting(context)
    }

    @After
    fun tearDown() {
        VitaBridgeDiagnostics.resetForTesting(context)
    }

    @Test
    fun recordingIsScopedAndBounded() {
        val start = 1_000L
        val recording = VitaBridgeDiagnostics.Recording(true, null, start)
        recording.record(start + 1, Stage.SCAN, Outcome.STARTED, null)
        recording.record(start + 2, Stage.CONNECTION, Outcome.SUCCESS, "target")
        recording.address = "target"
        recording.record(start + 3, Stage.SCAN, Outcome.OBSERVED, null)
        recording.record(start + 4, Stage.CONNECTION, Outcome.SUCCESS, "other")
        recording.record(start + 5, Stage.PAIR, Outcome.FAILED, "target")
        recording.record(start + VitaBridgeDiagnostics.WINDOW_MS, Stage.SYNC, Outcome.STARTED, "target")
        assertEquals(listOf(Stage.SCAN, Stage.PAIR), recording.events.map { it.stage })
        assertEquals(setOf("stage", "outcome", "elapsed_ms"), recording.events.last().json().keys().asSequence().toSet())
        repeat(120) { recording.record(start + 6 + it, Stage.DRIVER, Outcome.OBSERVED, "target") }
        recording.record(start + 200, Stage.CONNECTION, Outcome.FAILED, "target")
        assertEquals(VitaBridgeDiagnostics.MAX_EVENTS, recording.events.size)
        assertEquals(Stage.SCAN, recording.events.first().stage)
        assertEquals(Stage.CONNECTION, recording.events.last().stage)
        assertEquals(Outcome.FAILED, recording.events.last().outcome)
    }

    @Test
    fun retryAfterReopeningSendsSameBodyAndClearsOnlyOnMatchingAcknowledgement() = runBlocking {
        val id = UUID.randomUUID().toString()
        val report = """{"report_id":"$id"}"""
        val bodies = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("${VitaBridgePrefs.DEFAULT_CLOUD_SERVER}/v1/diagnostics/reports", request.url.toString())
            assertEquals("POST", request.method)
            assertNull(request.header("Authorization"))
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            bodies.add(buffer.readUtf8())
            if (bodies.size == 1) throw IOException("offline")
            val acknowledgedId = if (bodies.size == 2) UUID.randomUUID().toString() else id
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"report_id":"$acknowledgedId"}""".toResponseBody()).build()
        }.build()
        val context = RuntimeEnvironment.getApplication()
        val first = VitaBridgeDiagnosticsUpload(context, client)
        assertTrue(runCatching { first.send(report) }.isFailure)
        val reopened = VitaBridgeDiagnosticsUpload(context, client)
        assertEquals(report, reopened.read())
        assertTrue(runCatching { reopened.send(report) }.isFailure)
        assertEquals(report, reopened.read())
        assertEquals(id, reopened.send(report))
        assertEquals(listOf(report, report, report), bodies)
        assertNull(reopened.read())
    }

    @Test
    fun nonDestructiveLifecycleRetainsCaptureUntilClearedAndDeletesBackup() {
        val addr = "AA:BB:CC:DD:EE:01"
        val startWall = 1_700_000_000_000L
        val startElapsed = SystemClock.elapsedRealtime()

        val begun = VitaBridgeDiagnostics.begin(
            context,
            pairing = false,
            address = addr,
            model = "Test Band",
            firmware = "1.2.3",
            nowWallMs = startWall,
            nowElapsedMs = startElapsed,
        )
        assertEquals(Phase.RECORDING, begun.phase)
        assertEquals("Test Band", begun.model)
        assertEquals("1.2.3", begun.firmware)

        VitaBridgeDiagnostics.record(Stage.CONNECTION, Outcome.STARTED, addr)
        VitaBridgeDiagnostics.record(Stage.CONNECTION, Outcome.OBSERVED, addr)
        VitaBridgeDiagnostics.record(Stage.CONNECTION, Outcome.FAILED, addr)

        val stopped = VitaBridgeDiagnostics.stopRecording(
            context,
            nowWallMs = startWall + 15_000L,
            nowElapsedMs = startElapsed + 15_000L,
        )
        assertTrue(stopped.fromRecording)
        assertEquals(3, stopped.events.length())
        assertEquals(15_000L, stopped.durationMs)
        assertEquals("Test Band", stopped.model)
        assertEquals("1.2.3", stopped.firmware)

        val snapReady = VitaBridgeDiagnostics.snapshot(
            context,
            nowWallMs = startWall + 20_000L,
            nowElapsedMs = startElapsed + 20_000L,
        )
        assertEquals(Phase.READY, snapReady.phase)
        assertEquals(3, snapReady.eventCount)
        assertEquals(0L, snapReady.remainingMs(startElapsed + 20_000L))

        // Repeated peekCapture calls are non-destructive and return identical events
        val peek1 = VitaBridgeDiagnostics.peekCapture(context, startWall + 21_000L, startElapsed + 21_000L)
        val peek2 = VitaBridgeDiagnostics.peekCapture(context, startWall + 22_000L, startElapsed + 22_000L)
        assertNotNull(peek1)
        assertNotNull(peek2)
        assertEquals(stopped.events.toString(), peek1!!.events.toString())
        assertEquals(stopped.events.toString(), peek2!!.events.toString())
        assertEquals(15_000L, peek2.durationMs)

        // Create a stray .bak file alongside the session file and ensure clearSession deletes both via AtomicFile
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        val sessionFile = File(context.noBackupFilesDir, "vitabridge-diagnostics-session.json")
        val backupFile = File("${sessionFile.path}.bak")
        backupFile.writeText("{}")
        assertTrue(sessionFile.exists())
        assertTrue(backupFile.exists())

        VitaBridgeDiagnostics.clearSession(context)
        VitaBridgeDiagnostics.flushPersistenceForTesting()

        assertFalse(sessionFile.exists())
        assertFalse(backupFile.exists())
        assertEquals(Phase.IDLE, VitaBridgeDiagnostics.snapshot(context).phase)
        assertNull(VitaBridgeDiagnostics.peekCapture(context))
    }

    @Test
    fun steadyStateSnapshotNeverBroadcastsAndAutoSealBroadcastsOnce() {
        var broadcasts = 0
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                broadcasts++
            }
        }
        val lbm = LocalBroadcastManager.getInstance(context)
        lbm.registerReceiver(receiver, IntentFilter(VitaBridgeDiagnostics.ACTION_STATE_CHANGED))
        try {
            val startWall = 1_700_000_000_000L
            val startElapsed = 10_000L

            // Steady-state IDLE reads produce zero broadcasts
            assertEquals(Phase.IDLE, VitaBridgeDiagnostics.snapshot(context, startWall, startElapsed).phase)
            assertEquals(Phase.IDLE, VitaBridgeDiagnostics.snapshot(context, startWall + 1_000L, startElapsed + 1_000L).phase)
            ShadowLooper.idleMainLooper()
            assertEquals(0, broadcasts)

            // begin broadcasts once
            VitaBridgeDiagnostics.begin(context, pairing = false, address = "AA:BB:CC:DD:EE:02", nowWallMs = startWall, nowElapsedMs = startElapsed)
            ShadowLooper.idleMainLooper()
            assertEquals(1, broadcasts)

            // Repeated steady-state RECORDING reads produce zero additional broadcasts
            assertEquals(Phase.RECORDING, VitaBridgeDiagnostics.snapshot(context, startWall + 5_000L, startElapsed + 5_000L).phase)
            assertEquals(Phase.RECORDING, VitaBridgeDiagnostics.snapshot(context, startWall + 10_000L, startElapsed + 10_000L).phase)
            ShadowLooper.idleMainLooper()
            assertEquals(1, broadcasts)

            // Auto-seal RECORDING -> READY broadcasts exactly once
            val sealedSnap = VitaBridgeDiagnostics.snapshot(
                context,
                nowWallMs = startWall + VitaBridgeDiagnostics.WINDOW_MS,
                nowElapsedMs = startElapsed + VitaBridgeDiagnostics.WINDOW_MS,
            )
            assertEquals(Phase.READY, sealedSnap.phase)
            ShadowLooper.idleMainLooper()
            assertEquals(2, broadcasts)

            // Repeated steady-state READY reads produce zero additional broadcasts
            assertEquals(Phase.READY, VitaBridgeDiagnostics.snapshot(context, startWall + VitaBridgeDiagnostics.WINDOW_MS + 1_000L, startElapsed + VitaBridgeDiagnostics.WINDOW_MS + 1_000L).phase)
            assertEquals(Phase.READY, VitaBridgeDiagnostics.snapshot(context, startWall + VitaBridgeDiagnostics.WINDOW_MS + 2_000L, startElapsed + VitaBridgeDiagnostics.WINDOW_MS + 2_000L).phase)
            ShadowLooper.idleMainLooper()
            assertEquals(2, broadcasts)
        } finally {
            lbm.unregisterReceiver(receiver)
        }
    }

    @Test
    fun monotonicClockImmuneToWallClockJumpAndAutoSealsAtWindowBoundary() {
        val addr = "AA:BB:CC:DD:EE:03"
        val startWall = 1_700_000_000_000L
        val startElapsed = SystemClock.elapsedRealtime()

        VitaBridgeDiagnostics.begin(context, pairing = false, address = addr, nowWallMs = startWall, nowElapsedMs = startElapsed)
        VitaBridgeDiagnostics.record(Stage.SYNC, Outcome.STARTED, addr)

        // Jump wall clock ahead by 48 hours while monotonic clock only advanced 10s
        val jumpedSnap = VitaBridgeDiagnostics.snapshot(
            context,
            nowWallMs = startWall + 2L * VitaBridgeDiagnostics.READY_SESSION_TTL_MS,
            nowElapsedMs = startElapsed + 10_000L,
        )
        assertEquals(Phase.RECORDING, jumpedSnap.phase)
        assertEquals(VitaBridgeDiagnostics.WINDOW_MS - 10_000L, jumpedSnap.remainingMs(startElapsed + 10_000L))
        assertEquals(1, jumpedSnap.eventCount)

        // Monotonic clock hits WINDOW_MS -> auto-seals to READY while keeping recorded events
        val expiredSnap = VitaBridgeDiagnostics.snapshot(
            context,
            nowWallMs = startWall + VitaBridgeDiagnostics.WINDOW_MS,
            nowElapsedMs = startElapsed + VitaBridgeDiagnostics.WINDOW_MS,
        )
        assertEquals(Phase.READY, expiredSnap.phase)
        assertEquals(VitaBridgeDiagnostics.WINDOW_MS, expiredSnap.durationMs)
        assertEquals(1, expiredSnap.eventCount)
    }

    @Test
    fun persistenceRestoresRecordingWithinWindowAcrossProcessDeath() {
        val addr = "AA:BB:CC:DD:EE:04"
        val startWall = 1_700_000_000_000L
        val startElapsed = SystemClock.elapsedRealtime()

        VitaBridgeDiagnostics.begin(
            context,
            pairing = false,
            address = addr,
            model = "Band X",
            firmware = "2.0.1",
            nowWallMs = startWall,
            nowElapsedMs = startElapsed,
        )
        VitaBridgeDiagnostics.record(Stage.CONNECTION, Outcome.STARTED, addr)
        VitaBridgeDiagnostics.flushPersistenceForTesting()

        VitaBridgeDiagnostics.simulateProcessRestartForTesting()

        val restored = VitaBridgeDiagnostics.snapshot(
            context,
            nowWallMs = startWall + 30_000L,
            nowElapsedMs = startElapsed + 30_000L,
        )
        assertEquals(Phase.RECORDING, restored.phase)
        assertEquals(1, restored.eventCount)
        assertEquals("Band X", restored.model)
        assertEquals("2.0.1", restored.firmware)
        assertEquals(VitaBridgeDiagnostics.WINDOW_MS - 30_000L, restored.remainingMs(startElapsed + 30_000L))
    }

    @Test
    fun persistenceAutoSealsExpiredRecordingOnReloadAndPrunesIfOlderThan24h() {
        val addr = "AA:BB:CC:DD:EE:05"
        val startWall = 1_700_000_000_000L
        val startElapsed = SystemClock.elapsedRealtime()

        VitaBridgeDiagnostics.begin(context, pairing = false, address = addr, nowWallMs = startWall, nowElapsedMs = startElapsed)
        VitaBridgeDiagnostics.record(Stage.DRIVER, Outcome.SUCCESS, addr)
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        VitaBridgeDiagnostics.simulateProcessRestartForTesting()

        // Same boot, 5 minutes later (past 2-min window, within 24h TTL) -> READY
        val ready = VitaBridgeDiagnostics.snapshot(
            context,
            nowWallMs = startWall + 300_000L,
            nowElapsedMs = startElapsed + 300_000L,
        )
        assertEquals(Phase.READY, ready.phase)
        assertEquals(1, ready.eventCount)
        assertEquals(VitaBridgeDiagnostics.WINDOW_MS, ready.durationMs)

        // Now start a fresh unsealed recording, simulate process restart > 24h later -> pruned to IDLE
        VitaBridgeDiagnostics.begin(context, pairing = false, address = addr, nowWallMs = startWall, nowElapsedMs = startElapsed)
        VitaBridgeDiagnostics.record(Stage.DRIVER, Outcome.SUCCESS, addr)
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        VitaBridgeDiagnostics.simulateProcessRestartForTesting()

        val tooOldWall = startWall + VitaBridgeDiagnostics.WINDOW_MS + VitaBridgeDiagnostics.READY_SESSION_TTL_MS + 1_000L
        val tooOldElapsed = startElapsed + VitaBridgeDiagnostics.WINDOW_MS + VitaBridgeDiagnostics.READY_SESSION_TTL_MS + 1_000L
        val pruned = VitaBridgeDiagnostics.snapshot(context, nowWallMs = tooOldWall, nowElapsedMs = tooOldElapsed)
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        assertEquals(Phase.IDLE, pruned.phase)
        assertFalse(File(context.noBackupFilesDir, "vitabridge-diagnostics-session.json").exists())
    }

    @Test
    fun persistenceSealsCleanlyOnSimulatedRebootAndPrunesRebootOlderThan24h() {
        val addr = "AA:BB:CC:DD:EE:06"
        val startWall = 1_700_000_000_000L
        val startElapsed = 500_000L

        VitaBridgeDiagnostics.begin(context, pairing = false, address = addr, nowWallMs = startWall, nowElapsedMs = startElapsed)
        // Manually persist an event via simulate? Or use SystemClock.elapsedRealtime() for startElapsed!
        VitaBridgeDiagnostics.resetForTesting(context)

        val liveStartElapsed = SystemClock.elapsedRealtime().coerceAtLeast(10_000L)
        // Write a valid persisted session with started_at_elapsed_ms = 500_000 and an event at 4_200 ms
        val sessionFile = File(context.noBackupFilesDir, "vitabridge-diagnostics-session.json")
        sessionFile.writeText(
            """
            {
              "pairing": false,
              "address": "$addr",
              "model": "Reboot Band",
              "firmware": "3.1",
              "started_at_wall_ms": $startWall,
              "started_at_elapsed_ms": ${liveStartElapsed + 500_000L},
              "ended_at_wall_ms": null,
              "duration_ms": 0,
              "sealed": false,
              "events": [
                {"stage": "connection", "outcome": "started", "elapsed_ms": 4200}
              ]
            }
            """.trimIndent()
        )

        // Rebooted (nowElapsed < started_at_elapsed_ms), within 24h -> seals cleanly to READY with duration 4200ms
        val rebooted = VitaBridgeDiagnostics.snapshot(
            context,
            nowWallMs = startWall + 60_000L,
            nowElapsedMs = 1_000L,
        )
        assertEquals(Phase.READY, rebooted.phase)
        assertEquals(4_200L, rebooted.durationMs)
        assertEquals(1, rebooted.eventCount)
        assertEquals(0L, rebooted.remainingMs(1_000L))

        // Rebooted AND > 24h old -> pruned to IDLE
        VitaBridgeDiagnostics.resetForTesting(context)
        sessionFile.writeText(
            """
            {
              "pairing": false,
              "address": "$addr",
              "model": "Old Reboot Band",
              "firmware": null,
              "started_at_wall_ms": $startWall,
              "started_at_elapsed_ms": 500000,
              "ended_at_wall_ms": null,
              "duration_ms": 0,
              "sealed": false,
              "events": [
                {"stage": "connection", "outcome": "started", "elapsed_ms": 4200}
              ]
            }
            """.trimIndent()
        )
        val staleRebooted = VitaBridgeDiagnostics.snapshot(
            context,
            nowWallMs = startWall + 4_200L + VitaBridgeDiagnostics.READY_SESSION_TTL_MS + 1_000L,
            nowElapsedMs = 1_000L,
        )
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        assertEquals(Phase.IDLE, staleRebooted.phase)
        assertFalse(sessionFile.exists())
    }

    @Test
    fun corruptSessionAndStaleReadySessionAreDeletedSafely() {
        val sessionFile = File(context.noBackupFilesDir, "vitabridge-diagnostics-session.json")

        // Corrupt JSON
        sessionFile.writeText("{not valid json")
        assertEquals(Phase.IDLE, VitaBridgeDiagnostics.snapshot(context).phase)
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        assertFalse(sessionFile.exists())

        // Invalid enum value in persisted JSON
        VitaBridgeDiagnostics.resetForTesting(context)
        sessionFile.writeText(
            """
            {
              "pairing": false,
              "address": "AA:BB:CC:DD:EE:07",
              "started_at_wall_ms": 1700000000000,
              "started_at_elapsed_ms": 1000,
              "ended_at_wall_ms": 1700000010000,
              "duration_ms": 10000,
              "sealed": true,
              "events": [
                {"stage": "unknown_stage", "outcome": "failed", "elapsed_ms": 100}
              ]
            }
            """.trimIndent()
        )
        assertEquals(Phase.IDLE, VitaBridgeDiagnostics.snapshot(context).phase)
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        assertFalse(sessionFile.exists())

        // Stale READY session > 24h
        VitaBridgeDiagnostics.resetForTesting(context)
        val startWall = 1_700_000_000_000L
        VitaBridgeDiagnostics.begin(context, pairing = false, address = "AA:BB:CC:DD:EE:07", nowWallMs = startWall, nowElapsedMs = 1_000L)
        VitaBridgeDiagnostics.stopRecording(context, nowWallMs = startWall + 10_000L, nowElapsedMs = 11_000L)
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        VitaBridgeDiagnostics.simulateProcessRestartForTesting()

        val stale = VitaBridgeDiagnostics.snapshot(
            context,
            nowWallMs = startWall + 10_000L + VitaBridgeDiagnostics.READY_SESSION_TTL_MS + 1L,
            nowElapsedMs = 20_000L,
        )
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        assertEquals(Phase.IDLE, stale.phase)
        assertFalse(sessionFile.exists())
    }

    @Test
    fun pairingStartedPersistsAddressAndModelEvenWhenEventBufferIsFull() {
        val startWall = 1_700_000_000_000L
        val startElapsed = SystemClock.elapsedRealtime()
        VitaBridgeDiagnostics.begin(context, pairing = true, address = null, nowWallMs = startWall, nowElapsedMs = startElapsed)
        repeat(105) {
            VitaBridgeDiagnostics.record(Stage.SCAN, Outcome.OBSERVED, null)
        }
        VitaBridgeDiagnostics.pairingStarted("AA:BB:CC:DD:EE:08", "Honor Band 10")
        VitaBridgeDiagnostics.flushPersistenceForTesting()
        VitaBridgeDiagnostics.simulateProcessRestartForTesting()

        val restored = VitaBridgeDiagnostics.snapshot(context, startWall + 5_000L, startElapsed + 5_000L)
        assertEquals(Phase.RECORDING, restored.phase)
        assertEquals("AA:BB:CC:DD:EE:08", restored.address)
        assertEquals("Honor Band 10", restored.model)
        assertEquals(VitaBridgeDiagnostics.MAX_EVENTS, restored.eventCount)
    }

    @Test
    fun autoSealTriggersPromptOnceWhileManualStopDoesNot() {
        VitaBridgeDiagnosticsPrompt.resetForTesting()
        val prompts = mutableListOf<Pair<Long, Int>>()
        VitaBridgeDiagnosticsPrompt.testPromptListener = { gen, count -> prompts += gen to count }
        try {
            val addr = "AA:BB:CC:DD:EE:20"
            val startWall = 1_700_000_000_000L
            val startElapsed = SystemClock.elapsedRealtime()

            // Manual stop must not fire auto-seal prompt
            VitaBridgeDiagnostics.begin(context, pairing = false, address = addr, nowWallMs = startWall, nowElapsedMs = startElapsed)
            VitaBridgeDiagnostics.record(Stage.CONNECTION, Outcome.STARTED, addr)
            VitaBridgeDiagnostics.stopRecording(context, nowWallMs = startWall + 5_000L, nowElapsedMs = startElapsed + 5_000L)
            assertTrue("Manual stop must not trigger auto-seal dialog prompt", prompts.isEmpty())

            // Auto-seal on expiry fires prompt exactly once
            VitaBridgeDiagnostics.begin(context, pairing = false, address = addr, nowWallMs = startWall, nowElapsedMs = startElapsed)
            VitaBridgeDiagnostics.record(Stage.SYNC, Outcome.STARTED, addr)
            VitaBridgeDiagnostics.snapshot(context, nowWallMs = startWall + VitaBridgeDiagnostics.WINDOW_MS, nowElapsedMs = startElapsed + VitaBridgeDiagnostics.WINDOW_MS)
            VitaBridgeDiagnostics.snapshot(context, nowWallMs = startWall + VitaBridgeDiagnostics.WINDOW_MS + 1_000L, nowElapsedMs = startElapsed + VitaBridgeDiagnostics.WINDOW_MS + 1_000L)
            assertEquals(1, prompts.size)
            assertEquals(1, prompts.single().second)
        } finally {
            VitaBridgeDiagnosticsPrompt.resetForTesting()
        }
    }

    @Test
    fun wireJsonEventsMatchServerContractStrictly() {
        val validStages = setOf("scan", "pair", "connection", "sync", "driver")
        val validOutcomes = setOf("started", "success", "failed", "observed")
        val addr = "AA:BB:CC:DD:EE:09"
        val startWall = 1_700_000_000_000L
        val startElapsed = SystemClock.elapsedRealtime()

        VitaBridgeDiagnostics.begin(context, pairing = true, address = null, nowWallMs = startWall, nowElapsedMs = startElapsed)
        VitaBridgeDiagnostics.record(Stage.SCAN, Outcome.STARTED, null)
        VitaBridgeDiagnostics.pairingStarted(addr, "Device Model")
        VitaBridgeDiagnostics.record(Stage.DRIVER, Outcome.SUCCESS, addr)
        VitaBridgeDiagnostics.record(Stage.CONNECTION, Outcome.OBSERVED, addr)
        VitaBridgeDiagnostics.record(Stage.CONNECTION, Outcome.FAILED, addr)
        VitaBridgeDiagnostics.record(Stage.SYNC, Outcome.STARTED, addr)

        val capture = VitaBridgeDiagnostics.stopRecording(context, startWall + 5_000L, startElapsed + 5_000L)
        assertTrue(capture.events.length() in 1..100)
        for (i in 0 until capture.events.length()) {
            val event = capture.events.getJSONObject(i)
            assertEquals(setOf("stage", "outcome", "elapsed_ms"), event.keys().asSequence().toSet())
            assertTrue(event.getString("stage") in validStages)
            assertTrue(event.getString("outcome") in validOutcomes)
            val elapsed = event.getLong("elapsed_ms")
            assertTrue(elapsed in 0L..86_400_000L)
        }
    }

    @Test
    fun notifierPostsOngoingWithDistinctPendingIntentsInRecordingNonOngoingInReadyAndCancelsInIdle() {
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val shadowNm = shadowOf(notificationManager)
        val addr = "AA:BB:CC:DD:EE:10"
        val startWall = 1_700_000_000_000L
        val startElapsed = SystemClock.elapsedRealtime()

        VitaBridgeDiagnostics.begin(context, pairing = false, address = addr, nowWallMs = startWall, nowElapsedMs = startElapsed)
        // Rapid event recording exercises the throttle guard without Long.MIN_VALUE subtraction overflow
        VitaBridgeDiagnostics.record(Stage.CONNECTION, Outcome.STARTED, addr)
        VitaBridgeDiagnostics.record(Stage.CONNECTION, Outcome.OBSERVED, addr)

        val recordingNotif = shadowNm.getNotification(GB.NOTIFICATION_ID_DIAGNOSTICS)
        assertNotNull(recordingNotif)
        assertTrue((recordingNotif.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertEquals(1, recordingNotif.actions?.size ?: 0)

        val openPi = recordingNotif.contentIntent
        val stopPi = recordingNotif.actions[0].actionIntent
        assertNotNull(openPi)
        assertNotNull(stopPi)
        val shadowOpen = shadowOf(openPi)
        val shadowStop = shadowOf(stopPi)
        assertEquals(VitaBridgeDiagnosticsNotifier.REQUEST_CODE_OPEN, shadowOpen.requestCode)
        assertEquals(VitaBridgeDiagnosticsNotifier.REQUEST_CODE_STOP, shadowStop.requestCode)
        assertNotEquals(shadowOpen.requestCode, shadowStop.requestCode)
        assertFalse(shadowOpen.savedIntent.getBooleanExtra(VitaBridgeDiagnosticsActivity.EXTRA_STOP_AND_EDIT, true))
        assertTrue(shadowStop.savedIntent.getBooleanExtra(VitaBridgeDiagnosticsActivity.EXTRA_STOP_AND_EDIT, false))

        VitaBridgeDiagnostics.stopRecording(context, startWall + 10_000L, startElapsed + 10_000L)
        val readyNotif = shadowNm.getNotification(GB.NOTIFICATION_ID_DIAGNOSTICS)
        assertNotNull(readyNotif)
        assertTrue((readyNotif.flags and Notification.FLAG_ONGOING_EVENT) == 0)
        assertEquals(0, readyNotif.actions?.size ?: 0)

        VitaBridgeDiagnostics.clearSession(context)
        assertNull(shadowNm.getNotification(GB.NOTIFICATION_ID_DIAGNOSTICS))
    }
}
