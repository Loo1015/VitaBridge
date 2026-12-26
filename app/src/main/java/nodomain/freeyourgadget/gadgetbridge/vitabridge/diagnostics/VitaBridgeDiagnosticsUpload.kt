package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHttp
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class VitaBridgeDiagnosticsUpload(
    context: Context,
    private val httpClient: OkHttpClient = client,
) {
    private val pending = AtomicFile(File(context.noBackupFilesDir, "vitabridge-diagnostics-pending.json"))

    suspend fun read(): String? = lock.withLock { readPending() }

    private fun readPending(): String? = try {
        pending.readFully().toString(Charsets.UTF_8)
    } catch (_: FileNotFoundException) {
        null
    }

    suspend fun discard(report: String) = lock.withLock {
        if (readPending() == report) pending.delete()
    }

    suspend fun send(report: String): String = lock.withLock {
        val existing = readPending()
        if (existing != null && existing != report) throw IOException("Another report is pending")
        if (existing == null) {
            val stream = pending.startWrite()
            try {
                stream.write(report.toByteArray(Charsets.UTF_8))
                pending.finishWrite(stream)
            } catch (e: IOException) {
                pending.failWrite(stream)
                throw e
            }
        }

        val id = JSONObject(report).getString("report_id")
        val request = Request.Builder()
            .url("${VitaBridgePrefs.DEFAULT_CLOUD_SERVER}/v1/diagnostics/reports")
            .post(report.toRequestBody("application/json".toMediaType()))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful || JSONObject(response.body?.string().orEmpty()).optString("report_id") != id) {
                throw IOException("Report acknowledgement failed")
            }
        }
        pending.delete()
        id
    }

    companion object {
        private val lock = Mutex()
        private val client: OkHttpClient by lazy {
            VitaBridgeHttp.derive(followRedirects = false)
                .newBuilder()
                .retryOnConnectionFailure(false)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()
        }
    }
}
