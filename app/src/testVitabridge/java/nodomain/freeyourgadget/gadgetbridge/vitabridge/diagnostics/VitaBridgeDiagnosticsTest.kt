package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.app.Application
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnostics.Outcome
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnostics.Stage
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeDiagnosticsTest {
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
        repeat(50) { recording.record(start + 6, Stage.DRIVER, Outcome.OBSERVED, "target") }
        assertEquals(40, recording.events.size)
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
}
