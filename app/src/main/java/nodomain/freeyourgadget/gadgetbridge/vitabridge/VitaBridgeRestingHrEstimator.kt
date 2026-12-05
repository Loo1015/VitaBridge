package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import org.slf4j.LoggerFactory
import java.time.Instant
import kotlin.math.roundToInt

internal object VitaBridgeRestingHrEstimator {
    private val log = LoggerFactory.getLogger(VitaBridgeRestingHrEstimator::class.java)

    // Use the RestingHeartRateRecord range for supplied values and exclude missing readings.
    fun isValid(bpm: Int) = bpm in 1..300

    suspend fun resolve(deviceBpm: Int?, readHealthConnect: suspend () -> Int?, samples: List<Int>): Int? =
        deviceBpm?.takeIf(::isValid) ?: readHealthConnect()?.takeIf(::isValid) ?: estimate(samples)

    fun estimate(samples: List<Int>): Int? {
        val sorted = samples.filter(::isValid).sorted()
        if (sorted.isEmpty()) return null
        // P10 is VitaBridge's fallback heuristic for limiting the influence of daytime activity.
        val rank = sorted.lastIndex * 0.10
        val index = rank.toInt()
        val next = sorted[minOf(index + 1, sorted.lastIndex)]
        return (sorted[index] + (next - sorted[index]) * (rank - index)).roundToInt()
    }

    suspend fun readHealthConnect(context: Context, startSec: Long, endSec: Long): Int? = try {
        val client = HealthConnectClientProvider.healthConnectInit(context)
        val permission = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
        if (client == null || permission !in client.permissionController.getGrantedPermissions()) {
            null
        } else {
            val range = TimeRangeFilter.between(Instant.ofEpochSecond(startSec), Instant.ofEpochSecond(endSec))
            var latest: RestingHeartRateRecord? = null
            var pageToken: String? = null
            do {
                val response = client.readRecords(ReadRecordsRequest(RestingHeartRateRecord::class, range, pageToken = pageToken))
                for (record in response.records) {
                    if (isValid(record.beatsPerMinute.toInt()) && (latest == null || record.time > latest.time)) {
                        latest = record
                    }
                }
                pageToken = response.pageToken
            } while (pageToken != null)
            latest?.beatsPerMinute?.toInt()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("Unable to read resting heart rate from Health Connect", e)
        null
    }
}
