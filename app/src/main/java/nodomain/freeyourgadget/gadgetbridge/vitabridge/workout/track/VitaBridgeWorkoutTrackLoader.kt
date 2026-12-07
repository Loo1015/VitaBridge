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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.model.FitActivityTrackProvider
import nodomain.freeyourgadget.gadgetbridge.model.GPSCoordinate
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.util.gpx.GpxParser
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeWorkoutDeviceResolver
import org.slf4j.LoggerFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToInt

data class RawActivitySeriesSample(
    val timestampMs: Long,
    val heartRateBpm: Int? = null,
    val speedMps: Float? = null,
    val elevationMeters: Double? = null,
    val cadenceSpm: Int? = null,
)

sealed interface TrackLoadResult {
    data class Loaded(val summary: TrackSummary) : TrackLoadResult
    data class ConsentRequired(val hcSessionId: String) : TrackLoadResult
    object Unavailable : TrackLoadResult
}

/**
 * Unified, brand-neutral async track loader for:
 * 1. Imported local GPX / FIT files (`workout.importedTrackPath`)
 * 2. Local wearable DB tracks via `DeviceCoordinator.getActivityTrackProvider(...)`
 * 3. On-demand single Health Connect `ExerciseSessionRecord.exerciseRouteResult`
 */
object VitaBridgeWorkoutTrackLoader {
    private val LOG = LoggerFactory.getLogger(VitaBridgeWorkoutTrackLoader::class.java)

    private const val MAX_TRACK_FILE_BYTES = 20 * 1024 * 1024
    private const val HR_ENRICH_TOLERANCE_MS = 90_000L

    suspend fun loadTrack(context: Context, workout: UnifiedWorkout): TrackLoadResult =
        withContext(Dispatchers.IO) {
            try {
                // 1. Imported local GPX / FIT file (zero consent dialogs)
                workout.importedTrackPath?.takeIf { it.isNotBlank() }?.let { path ->
                    val samples = loadSamplesFromFile(File(path), workout.category, workout.title)
                    if (samples.isNotEmpty()) {
                        val enriched = enrichIfMissingHr(samples, workout)
                        VitaBridgeTrackAnalytics.analyze(enriched, workout.category)?.let {
                            return@withContext TrackLoadResult.Loaded(it)
                        }
                    }
                }

                // 2. Local wearable DB track via DeviceCoordinator (brand-neutral)
                if (workout.isLocalDb && workout.localSummaryId != null) {
                    val samples = loadSamplesFromLocalDb(context, workout)
                    if (samples.isNotEmpty()) {
                        val enriched = enrichIfMissingHr(samples, workout)
                        VitaBridgeTrackAnalytics.analyze(enriched, workout.category)?.let {
                            return@withContext TrackLoadResult.Loaded(it)
                        }
                    }
                }

                // 3. On-demand single Health Connect ExerciseRoute
                val hcId = workout.hcRecordId?.takeIf { it.isNotBlank() }
                if (hcId != null) {
                    val client = HealthConnectClientProvider.healthConnectInit(context)
                        ?: return@withContext TrackLoadResult.Unavailable
                    return@withContext loadHealthConnectTrack(
                        client = client,
                        hcSessionId = hcId,
                        category = workout.category,
                        loadLocalHr = { range -> readLocalBandHeartRates(range) }
                    )
                }

                TrackLoadResult.Unavailable
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                LOG.warn("Failed loading track for workout {}", workout.id, e)
                TrackLoadResult.Unavailable
            }
        }

    internal suspend fun loadHealthConnectTrack(
        client: HealthConnectClient,
        hcSessionId: String,
        category: WorkoutCategory,
        loadLocalHr: (LongRange) -> List<Pair<Long, Int>> = { emptyList() },
    ): TrackLoadResult {
        return try {
            val granted = client.permissionController.getGrantedPermissions()
            val canReadExercise = HealthPermission.getReadPermission(ExerciseSessionRecord::class) in granted
            if (!canReadExercise) {
                return TrackLoadResult.Unavailable
            }
            val record = client.readRecord(ExerciseSessionRecord::class, hcSessionId).record
            val result = record.exerciseRouteResult
            if (result is ExerciseRouteResult.Data) {
                val samples = routeToSamples(result.exerciseRoute)
                if (samples.isEmpty()) return TrackLoadResult.Unavailable
                val enriched = if (samples.none { (it.heartRateBpm ?: 0) > 0 }) {
                    val range = computeEnrichRange(samples, record.startTime.toEpochMilli(), record.endTime.toEpochMilli())
                    if (range != null) enrichTrackHeartRates(samples, loadLocalHr(range)) else samples
                } else {
                    samples
                }
                val summary = VitaBridgeTrackAnalytics.analyze(enriched, category)
                if (summary != null) TrackLoadResult.Loaded(summary) else TrackLoadResult.Unavailable
            } else {
                mapExerciseRouteResult(result, hcSessionId, category)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            LOG.warn("Missing HC permission reading route for {}", hcSessionId, e)
            TrackLoadResult.Unavailable
        } catch (e: Throwable) {
            LOG.warn("Failed reading HC route for {}", hcSessionId, e)
            TrackLoadResult.Unavailable
        }
    }

    fun mapExerciseRouteResult(
        result: ExerciseRouteResult,
        hcSessionId: String,
        category: WorkoutCategory,
    ): TrackLoadResult = when (result) {
        is ExerciseRouteResult.Data -> {
            val summary = analyzeExerciseRoute(result.exerciseRoute, category)
            if (summary != null) TrackLoadResult.Loaded(summary) else TrackLoadResult.Unavailable
        }
        is ExerciseRouteResult.ConsentRequired -> TrackLoadResult.ConsentRequired(hcSessionId)
        else -> TrackLoadResult.Unavailable
    }

    fun analyzeExerciseRoute(route: ExerciseRoute, category: WorkoutCategory): TrackSummary? {
        val samples = routeToSamples(route)
        if (samples.isEmpty()) return null
        return VitaBridgeTrackAnalytics.analyze(samples, category)
    }

    fun parseGpxTrackSamples(xmlBytes: ByteArray): List<TrackSample> {
        if (xmlBytes.isEmpty() || !hasGpxSignature(xmlBytes)) return emptyList()

        // Reuse upstream GpxParser when Android resources/context are available.
        val gpxParserSamples: List<TrackSample>? = runCatching {
            if (GBApplication.appOrNull() == null) return@runCatching null
            val gpxFile = GpxParser.parseGpx(xmlBytes) ?: return@runCatching null
            gpxFile.points.map { pt ->
                TrackSample(
                    lat = pt.latitude,
                    lon = pt.longitude,
                    elevationMeters = pt.altitude.takeIf { it > GPSCoordinate.UNKNOWN_ALTITUDE && it.isFinite() },
                    timestampMs = pt.time?.time,
                    heartRateBpm = pt.heartRate.takeIf { it in 30..240 },
                    cadenceSpm = pt.cadence.takeIf { it > 0 },
                    speedMps = pt.speed.takeIf { it > 0f && it.isFinite() },
                )
            }
        }.getOrNull()

        val needsExtensionFallback = gpxParserSamples == null ||
            (gpxParserSamples.isNotEmpty() &&
                gpxParserSamples.all { it.heartRateBpm == null && it.cadenceSpm == null })

        if (!needsExtensionFallback) {
            return gpxParserSamples
        }

        val domSamples = parseGpxWithDom(xmlBytes)
        if (gpxParserSamples == null || gpxParserSamples.isEmpty()) {
            return domSamples
        }
        if (domSamples.size == gpxParserSamples.size) {
            return gpxParserSamples.mapIndexed { idx, base ->
                val ext = domSamples[idx]
                base.copy(
                    heartRateBpm = base.heartRateBpm ?: ext.heartRateBpm,
                    cadenceSpm = base.cadenceSpm ?: ext.cadenceSpm,
                    speedMps = base.speedMps ?: ext.speedMps,
                    elevationMeters = base.elevationMeters ?: ext.elevationMeters,
                    timestampMs = base.timestampMs ?: ext.timestampMs,
                )
            }
        }
        return if (domSamples.isNotEmpty()) domSamples else gpxParserSamples
    }

    fun parseFitTrackSamples(
        fitBytes: ByteArray,
        category: WorkoutCategory = WorkoutCategory.RUNNING,
        title: String = "Workout",
    ): List<TrackSample> {
        if (!isFitBytes(fitBytes)) return emptyList()
        return runCatching {
            val fitFile = FitFile.parseIncoming(fitBytes)
            val syntheticSummary = BaseActivitySummary().apply {
                name = title
                activityKind = categoryToActivityKind(category).code
            }
            val track = FitActivityTrackProvider().getActivityTrack(syntheticSummary, fitFile)
                ?: return emptyList()
            activityTrackToSamples(track)
        }.onFailure { e ->
            LOG.warn("Failed parsing FIT track bytes", e)
        }.getOrDefault(emptyList())
    }

    private fun loadSamplesFromFile(file: File, category: WorkoutCategory, title: String): List<TrackSample> {
        if (!file.exists() || !file.isFile) return emptyList()
        val len = file.length()
        if (len <= 0L || len > MAX_TRACK_FILE_BYTES) return emptyList()
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return emptyList()
        val lower = file.name.lowercase()
        return when {
            isFitBytes(bytes) || lower.endsWith(".fit") -> parseFitTrackSamples(bytes, category, title)
            hasGpxSignature(bytes) || lower.endsWith(".gpx") -> parseGpxTrackSamples(bytes)
            else -> emptyList()
        }
    }

    private fun loadSamplesFromLocalDb(context: Context, workout: UnifiedWorkout): List<TrackSample> {
        val summaryId = workout.localSummaryId ?: return emptyList()
        val app = GBApplication.appOrNull() ?: return emptyList()
        return try {
            val summary = GBApplication.acquireDbReadOnly().use { db ->
                db.daoSession.baseActivitySummaryDao.load(summaryId)
            } ?: return emptyList()

            val devices = app.deviceManager.devices
            val decision = VitaBridgeWorkoutDeviceResolver.resolve(
                isLocalDb = workout.isLocalDb,
                localSummaryId = summaryId,
                localDeviceAddress = workout.localDeviceAddress ?: summary.device?.identifier,
                devices = devices,
                addressOf = { it.address }
            )
            if (decision !is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_FOUND) {
                return emptyList()
            }
            val device = decision.device
            val provider = device.deviceCoordinator.getActivityTrackProvider(device, context)
                ?: return emptyList()
            val track = provider.getActivityTrack(summary) ?: return emptyList()
            activityTrackToSamples(track)
        } catch (e: Throwable) {
            LOG.warn("Failed loading local DB track for summaryId={}", summaryId, e)
            emptyList()
        }
    }

    private fun activityTrackToSamples(track: ActivityTrack): List<TrackSample> {
        val points = track.allPoints ?: return emptyList()
        return points.mapNotNull { point ->
            val loc = point.location ?: return@mapNotNull null
            TrackSample(
                lat = loc.latitude,
                lon = loc.longitude,
                elevationMeters = point.altitude.takeIf { it > GPSCoordinate.UNKNOWN_ALTITUDE && it.isFinite() },
                timestampMs = point.time?.time,
                heartRateBpm = point.heartRate.takeIf { it in 30..240 },
                cadenceSpm = point.cadence.takeIf { it > 0 },
                speedMps = point.speed.takeIf { it > 0f && it.isFinite() },
            )
        }
    }

    private fun routeToSamples(route: ExerciseRoute): List<TrackSample> =
        route.route.map { loc ->
            TrackSample(
                lat = loc.latitude,
                lon = loc.longitude,
                elevationMeters = loc.altitude?.inMeters?.takeIf { it.isFinite() },
                timestampMs = loc.time.toEpochMilli(),
            )
        }

    private fun enrichIfMissingHr(samples: List<TrackSample>, workout: UnifiedWorkout): List<TrackSample> {
        if (samples.isEmpty() || samples.any { (it.heartRateBpm ?: 0) > 0 }) return samples
        val range = computeEnrichRange(samples, workout.startTimeMs, workout.endTimeMs) ?: return samples
        val bandHr = readLocalBandHeartRates(range)
        return enrichTrackHeartRates(samples, bandHr)
    }

    private fun computeEnrichRange(
        samples: List<TrackSample>,
        fallbackStartMs: Long,
        fallbackEndMs: Long,
    ): LongRange? {
        val times = samples.mapNotNull { it.timestampMs }
        if (times.isEmpty()) return null
        val start = minOf(fallbackStartMs, times.minOrNull()!!) - HR_ENRICH_TOLERANCE_MS
        val end = maxOf(fallbackEndMs, times.maxOrNull()!!) + HR_ENRICH_TOLERANCE_MS
        return if (start <= end) start..end else null
    }

    /**
     * Loads timestamped sensor points from a local DB `ActivityTrack` even when GPS coordinates
     * are absent (e.g. indoor treadmill / strength / cycling workouts). Brand-neutral.
     */
    suspend fun loadRawLocalActivitySeries(
        context: Context,
        workout: UnifiedWorkout,
    ): List<RawActivitySeriesSample> = withContext(Dispatchers.IO) {
        val summaryId = workout.localSummaryId ?: return@withContext emptyList()
        val app = GBApplication.appOrNull() ?: return@withContext emptyList()
        if (!workout.isLocalDb) return@withContext emptyList()
        try {
            val summary = GBApplication.acquireDbReadOnly().use { db ->
                db.daoSession.baseActivitySummaryDao.load(summaryId)
            } ?: return@withContext emptyList()
            val decision = VitaBridgeWorkoutDeviceResolver.resolve(
                isLocalDb = workout.isLocalDb,
                localSummaryId = summaryId,
                localDeviceAddress = workout.localDeviceAddress ?: summary.device?.identifier,
                devices = app.deviceManager.devices,
                addressOf = { it.address },
            )
            if (decision !is VitaBridgeWorkoutDeviceResolver.Decision.DEVICE_FOUND) {
                return@withContext emptyList()
            }
            val device = decision.device
            val provider = device.deviceCoordinator.getActivityTrackProvider(device, context)
                ?: return@withContext emptyList()
            val track = provider.getActivityTrack(summary) ?: return@withContext emptyList()
            val points = track.allPoints ?: return@withContext emptyList()
            points.mapNotNull { pt ->
                val ts = pt.time?.time ?: return@mapNotNull null
                val hr = pt.heartRate.takeIf { it in 30..240 }
                val spd = pt.speed.takeIf { it > 0f && it.isFinite() }
                val ele = pt.altitude.takeIf { it > GPSCoordinate.UNKNOWN_ALTITUDE && it.isFinite() }
                val cad = pt.cadence.takeIf { it > 0 }
                if (hr == null && spd == null && ele == null && cad == null) return@mapNotNull null
                RawActivitySeriesSample(
                    timestampMs = ts,
                    heartRateBpm = hr,
                    speedMps = spd,
                    elevationMeters = ele,
                    cadenceSpm = cad,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            LOG.debug("Failed loading raw local activity series for summaryId={}", summaryId, e)
            emptyList()
        }
    }

    internal fun readLocalBandHeartRates(window: LongRange): List<Pair<Long, Int>> {
        val app = GBApplication.appOrNull() ?: return emptyList()
        return try {
            val devices = app.deviceManager.devices
            val out = mutableListOf<Pair<Long, Int>>()
            GBApplication.acquireDbReadOnly().use { db ->
                val fromSec = (window.first / 1_000L).toInt()
                val toSec = (window.last / 1_000L).toInt()
                for (device in devices) {
                    val coordinator = device.deviceCoordinator
                    if (!coordinator.supportsHeartRateMeasurement(device)) continue
                    runCatching {
                        val provider = coordinator.getSampleProvider(device, db.daoSession) ?: return@runCatching
                        val samples = if (provider.hasHighResData()) {
                            provider.getAllActivitySamplesHighRes(fromSec, toSec)
                        } else {
                            provider.getAllActivitySamples(fromSec, toSec)
                        }
                        for (sample in samples) {
                            val timeMs = sample.timestamp * 1_000L
                            if (timeMs in window && sample.heartRate in 30..240) {
                                out.add(timeMs to sample.heartRate)
                            }
                        }
                    }
                }
            }
            out.sortBy { it.first }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    internal fun enrichTrackHeartRates(
        samples: List<TrackSample>,
        hrPoints: List<Pair<Long, Int>>,
    ): List<TrackSample> {
        if (samples.isEmpty() || hrPoints.isEmpty() || samples.any { (it.heartRateBpm ?: 0) > 0 }) {
            return samples
        }
        val validHr = hrPoints.filter { it.second in 30..240 }.sortedBy { it.first }
        if (validHr.isEmpty()) return samples

        return samples.map { sample ->
            val ts = sample.timestampMs ?: return@map sample
            val nearest = findNearestHr(validHr, ts) ?: return@map sample
            sample.copy(heartRateBpm = nearest)
        }
    }

    private fun findNearestHr(sortedHr: List<Pair<Long, Int>>, targetMs: Long): Int? {
        var low = 0
        var high = sortedHr.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val midTime = sortedHr[mid].first
            when {
                midTime < targetMs -> low = mid + 1
                midTime > targetMs -> high = mid - 1
                else -> return sortedHr[mid].second
            }
        }
        var bestBpm: Int? = null
        var bestDelta = Long.MAX_VALUE
        for (idx in listOf(low - 1, low)) {
            if (idx in sortedHr.indices) {
                val delta = abs(sortedHr[idx].first - targetMs)
                if (delta <= HR_ENRICH_TOLERANCE_MS && delta < bestDelta) {
                    bestDelta = delta
                    bestBpm = sortedHr[idx].second
                }
            }
        }
        return bestBpm
    }

    private fun parseGpxWithDom(xmlBytes: ByteArray): List<TrackSample> {
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
            val trkpts = doc.getElementsByTagNameNS("*", "trkpt")
            val nodeList = if (trkpts.length > 0) trkpts else doc.getElementsByTagName("trkpt")
            val result = ArrayList<TrackSample>(nodeList.length)

            for (i in 0 until nodeList.length) {
                val elem = nodeList.item(i) as? Element ?: continue
                val lat = elem.getAttribute("lat").toDoubleOrNull() ?: continue
                val lon = elem.getAttribute("lon").toDoubleOrNull() ?: continue

                var ele: Double? = null
                var timeMs: Long? = null
                var hr: Int? = null
                var cad: Int? = null
                var speed: Float? = null

                val children = elem.childNodes
                for (c in 0 until children.length) {
                    val child = children.item(c)
                    if (child.nodeType != Node.ELEMENT_NODE) continue
                    val local = (child.localName ?: child.nodeName).substringAfter(':').lowercase()
                    when (local) {
                        "ele" -> ele = child.textContent?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
                        "time" -> timeMs = parseIsoTimestampMs(child.textContent?.trim())
                        "extensions" -> {
                            val ext = parseExtensionValues(child)
                            if (ext.hr != null) hr = ext.hr
                            if (ext.cad != null) cad = ext.cad
                            if (ext.speed != null) speed = ext.speed
                        }
                    }
                }

                result.add(
                    TrackSample(
                        lat = lat,
                        lon = lon,
                        elevationMeters = ele,
                        timestampMs = timeMs,
                        heartRateBpm = hr,
                        cadenceSpm = cad,
                        speedMps = speed,
                    )
                )
            }
            result
        }.getOrDefault(emptyList())
    }

    private data class ExtensionMetrics(
        val hr: Int? = null,
        val cad: Int? = null,
        val speed: Float? = null,
    )

    private fun parseExtensionValues(node: Node): ExtensionMetrics {
        var hr: Int? = null
        var cad: Int? = null
        var speed: Float? = null

        val stack = ArrayDeque<Node>()
        stack.add(node)
        while (stack.isNotEmpty()) {
            val curr = stack.removeFirst()
            val children = curr.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child.nodeType != Node.ELEMENT_NODE) continue
                val local = (child.localName ?: child.nodeName).substringAfter(':').lowercase()
                when (local) {
                    "hr", "heartrate" -> {
                        val parsed = parseNumericInt(child.textContent)
                        if (parsed != null && parsed in 30..240) hr = parsed
                    }
                    "cad", "cadence" -> {
                        val parsed = parseNumericInt(child.textContent)
                        if (parsed != null && parsed > 0) cad = parsed
                    }
                    "speed" -> {
                        val parsed = child.textContent?.trim()?.toFloatOrNull()
                        if (parsed != null && parsed.isFinite() && parsed >= 0f) speed = parsed
                    }
                    else -> stack.add(child)
                }
            }
        }
        return ExtensionMetrics(hr = hr, cad = cad, speed = speed)
    }

    private fun parseNumericInt(raw: String?): Int? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return text.toIntOrNull() ?: text.toDoubleOrNull()?.takeIf { it.isFinite() }?.roundToInt()
    }

    private fun parseIsoTimestampMs(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    }

    private fun hasGpxSignature(bytes: ByteArray): Boolean {
        if (GpxParser.isGpxFile(bytes)) return true
        var offset = 0
        val limit = minOf(bytes.size, 64)
        while (offset < limit) {
            val b = bytes[offset]
            if (b == ' '.code.toByte() || b == '\t'.code.toByte() || b == '\r'.code.toByte() || b == '\n'.code.toByte()) {
                offset++
            } else {
                break
            }
        }
        if (offset == 0 || offset >= bytes.size) return false
        val trimmed = bytes.copyOfRange(offset, minOf(bytes.size, offset + 16))
        return GpxParser.isGpxFile(trimmed)
    }

    private fun isFitBytes(bytes: ByteArray): Boolean =
        bytes.size > 13 &&
            bytes[8] == '.'.code.toByte() &&
            bytes[9] == 'F'.code.toByte() &&
            bytes[10] == 'I'.code.toByte() &&
            bytes[11] == 'T'.code.toByte()

    private fun categoryToActivityKind(category: WorkoutCategory): ActivityKind = when (category) {
        WorkoutCategory.RUNNING -> ActivityKind.RUNNING
        WorkoutCategory.WALKING -> ActivityKind.WALKING
        WorkoutCategory.CYCLING -> ActivityKind.CYCLING
        WorkoutCategory.SWIMMING -> ActivityKind.SWIMMING
        WorkoutCategory.STRENGTH -> ActivityKind.STRENGTH_TRAINING
        WorkoutCategory.OTHER -> ActivityKind.ACTIVITY
    }
}
