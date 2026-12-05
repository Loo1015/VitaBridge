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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest

import android.content.Context
import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.GarminSport
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitActivity
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitFileId
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitSession
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitSport
import nodomain.freeyourgadget.gadgetbridge.util.gpx.GpxParser
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectWorkoutSync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CalorieUserProfile
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCalorieEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeCalendarSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSample
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeTrackAnalytics
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeWorkoutTrackLoader
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

data class ImportedWorkoutRecord(
    val id: String,
    val sha256: String,
    val fileName: String,
    val format: String,
    val trackFileName: String,
    val sourceLabel: String,
    val title: String,
    val category: WorkoutCategory,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val distanceMeters: Double? = null,
    val avgSpeedMps: Double? = null,
    val elevationGainMeters: Double? = null,
    val avgCadenceSpm: Int? = null,
    val avgHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    val hrSeries: List<Float> = emptyList(),
    val hrSampleCount: Int = hrSeries.size,
    val activeCaloriesKcal: Int? = null,
    val importedAtMs: Long,
)

sealed interface ImportResult {
    data class Imported(val record: ImportedWorkoutRecord) : ImportResult
    data class Duplicate(val existing: ImportedWorkoutRecord) : ImportResult
    data class Invalid(val reason: String) : ImportResult
}

/**
 * Local file-backed store for externally imported GPX/FIT workouts.
 * Keeps zero schema modifications in upstream GreenDAO tables by archiving raw tracks under
 * `filesDir/vb_imported_workouts/tracks/` alongside an atomically written `index.json`.
 */
object VitaBridgeImportedWorkoutStore {
    private val LOG = LoggerFactory.getLogger(VitaBridgeImportedWorkoutStore::class.java)

    const val MAX_FILE_BYTES = 20 * 1024 * 1024 // 20 MB hard cap
    private const val STORE_DIR_NAME = "vb_imported_workouts"
    private const val TRACKS_DIR_NAME = "tracks"
    private const val INDEX_FILE_NAME = "index.json"
    private const val MAX_HR_SERIES_POINTS = 48

    private val lock = Any()

    fun importBytes(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        sourceHint: String? = null,
    ): ImportResult {
        if (bytes.isEmpty()) {
            return ImportResult.Invalid("Empty file")
        }
        if (bytes.size > MAX_FILE_BYTES) {
            return ImportResult.Invalid("File exceeds 20 MB limit")
        }

        val format = detectFormat(bytes)
            ?: return ImportResult.Invalid("Unsupported file format (expected GPX or FIT)")

        val sha256 = sha256Hex(bytes)
        val id = "import_${sha256.take(16)}"

        synchronized(lock) {
            val existing = readIndexLocked(context).firstOrNull { it.sha256 == sha256 || it.id == id }
            if (existing != null) {
                val archived = getTrackFile(context, existing)
                if (!archived.exists()) {
                    writeBytesAtomically(archived, bytes)
                }
                return ImportResult.Duplicate(existing)
            }
        }

        val cleanFileName = fileName.trim().ifBlank { "$id.$format" }
        val parsed = when (format) {
            "gpx" -> parseGpxImport(bytes, cleanFileName, sourceHint)
            "fit" -> parseFitImport(bytes, cleanFileName, sourceHint)
            else -> null
        } ?: return ImportResult.Invalid("No usable GPS track or valid timestamps found")

        val nowMs = System.currentTimeMillis()
        val trackFileName = "${sha256.take(16)}.$format"
        val calories = parsed.activeCaloriesKcal?.takeIf { it > 0 } ?: estimateNetCalories(
            context = context,
            category = parsed.category,
            startTimeMs = parsed.startTimeMs,
            endTimeMs = parsed.endTimeMs,
            avgHeartRate = parsed.avgHeartRate,
        )

        val record = ImportedWorkoutRecord(
            id = id,
            sha256 = sha256,
            fileName = cleanFileName,
            format = format,
            trackFileName = trackFileName,
            sourceLabel = parsed.sourceLabel,
            title = parsed.title,
            category = parsed.category,
            startTimeMs = parsed.startTimeMs,
            endTimeMs = parsed.endTimeMs,
            distanceMeters = parsed.distanceMeters,
            avgSpeedMps = parsed.avgSpeedMps,
            elevationGainMeters = parsed.elevationGainMeters,
            avgCadenceSpm = parsed.avgCadenceSpm,
            avgHeartRate = parsed.avgHeartRate,
            maxHeartRate = parsed.maxHeartRate,
            hrSeries = parsed.hrSeries,
            hrSampleCount = parsed.hrSampleCount,
            activeCaloriesKcal = calories,
            importedAtMs = nowMs,
        )

        val inserted = synchronized(lock) {
            val current = readIndexLocked(context)
            val existing = current.firstOrNull { it.sha256 == sha256 || it.id == id }
            if (existing != null) {
                return ImportResult.Duplicate(existing)
            }
            val trackFile = getTrackFile(context, record)
            writeBytesAtomically(trackFile, bytes)
            writeIndexLocked(context, (current + record).sortedByDescending { it.startTimeMs })
            true
        }

        if (inserted) {
            notifyDataChanged(context)
            VitaBridgeImportedWorkoutHcBridge.writeBackAsync(context, record, parsed.samples)
        }
        return ImportResult.Imported(record)
    }

    fun listInRange(context: Context, fromMs: Long, toMs: Long): List<ImportedWorkoutRecord> {
        synchronized(lock) {
            return readIndexLocked(context)
                .filter { it.endTimeMs >= fromMs && it.startTimeMs < toMs }
                .sortedByDescending { it.startTimeMs }
        }
    }

    fun listAll(context: Context): List<ImportedWorkoutRecord> {
        synchronized(lock) {
            return readIndexLocked(context).sortedByDescending { it.startTimeMs }
        }
    }

    fun getTrackFile(context: Context, record: ImportedWorkoutRecord): File =
        File(tracksDir(context), record.trackFileName)

    fun delete(context: Context, id: String): Boolean =
        deleteByIdOrTrackPath(context, id, trackPath = null)

    fun deleteByIdOrTrackPath(context: Context, id: String, trackPath: String?): Boolean {
        val removed = synchronized(lock) {
            val current = readIndexLocked(context)
            val target = current.firstOrNull { rec ->
                rec.id == id || (trackPath != null && getTrackFile(context, rec).absolutePath == trackPath)
            } ?: return false
            val remaining = current.filterNot { it.id == target.id }
            writeIndexLocked(context, remaining)
            runCatching { getTrackFile(context, target).delete() }
            true
        }
        if (removed) {
            notifyDataChanged(context)
        }
        return removed
    }

    fun toUnifiedWorkout(context: Context, record: ImportedWorkoutRecord): UnifiedWorkout {
        val durationMinutes = ((record.endTimeMs - record.startTimeMs) / 60_000L)
            .toInt()
            .coerceAtLeast(1)
        return UnifiedWorkout(
            id = record.id,
            title = record.title,
            category = record.category,
            startTimeMs = record.startTimeMs,
            endTimeMs = record.endTimeMs,
            durationMinutes = durationMinutes,
            sourcePackage = "vitabridge.import.${record.format}",
            sourceLabel = record.sourceLabel,
            isLocalDb = false,
            localSummaryId = null,
            localDeviceAddress = null,
            mergedSourceCount = 1,
            avgHeartRate = record.avgHeartRate,
            maxHeartRate = record.maxHeartRate,
            hrSeries = record.hrSeries,
            hrSourceLabel = null,
            hrLinkedByTimeWindow = false,
            activeCaloriesKcal = record.activeCaloriesKcal,
            distanceMeters = record.distanceMeters,
            avgSpeedMps = record.avgSpeedMps,
            elevationGainMeters = record.elevationGainMeters,
            importedTrackPath = getTrackFile(context, record).absolutePath,
            avgCadenceSpm = record.avgCadenceSpm,
        )
    }

    private data class ParsedImport(
        val sourceLabel: String,
        val title: String,
        val category: WorkoutCategory,
        val startTimeMs: Long,
        val endTimeMs: Long,
        val distanceMeters: Double?,
        val avgSpeedMps: Double?,
        val elevationGainMeters: Double?,
        val avgCadenceSpm: Int?,
        val avgHeartRate: Int?,
        val maxHeartRate: Int?,
        val hrSeries: List<Float>,
        val hrSampleCount: Int,
        val activeCaloriesKcal: Int?,
        val samples: List<TrackSample>,
    )

    private fun parseGpxImport(bytes: ByteArray, fileName: String, sourceHint: String?): ParsedImport? {
        val samples = VitaBridgeWorkoutTrackLoader.parseGpxTrackSamples(bytes)
        if (samples.isEmpty()) return null

        val meta = extractGpxMetadata(bytes)
        val initialCategory = mapCategoryString(meta.type) ?: WorkoutCategory.OTHER
        val firstPass = VitaBridgeTrackAnalytics.analyze(samples, initialCategory) ?: return null

        val span = extractTimeSpan(firstPass.validPoints, samples) ?: return null
        val (startMs, endMs) = span

        val rawDurationSec = ((endMs - startMs) / 1000.0).coerceAtLeast(1.0)
        val effectiveDurationSec = if (firstPass.movingDurationSeconds > 0) {
            firstPass.movingDurationSeconds.toDouble()
        } else {
            rawDurationSec
        }
        val initialAvgSpeed = if (firstPass.totalDistanceMeters > 0.0) {
            firstPass.totalDistanceMeters / effectiveDurationSec
        } else {
            null
        }

        val resolvedCategory = mapCategoryString(meta.type) ?: inferCategoryFromSpeed(initialAvgSpeed)
        val summary = if (resolvedCategory != initialCategory) {
            VitaBridgeTrackAnalytics.analyze(samples, resolvedCategory) ?: firstPass
        } else {
            firstPass
        }

        val summarySpeed = if (summary.totalDistanceMeters > 0.0) {
            val durSec = if (summary.movingDurationSeconds > 0) summary.movingDurationSeconds.toDouble() else rawDurationSec
            summary.totalDistanceMeters / durSec
        } else {
            null
        }

        val hrValues = summary.validPoints.mapNotNull { it.heartRateBpm?.takeIf { hr -> hr in 30..240 } }
        val sourceLabel = normalizeSourceLabel(meta.creator ?: meta.author ?: sourceHint, fallback = "GPX")
        val title = meta.trackName?.takeIf { it.isNotBlank() }
            ?: meta.metadataName?.takeIf { it.isNotBlank() }
            ?: cleanTitleFromFileName(fileName, resolvedCategory)

        return ParsedImport(
            sourceLabel = sourceLabel,
            title = title,
            category = resolvedCategory,
            startTimeMs = startMs,
            endTimeMs = endMs,
            distanceMeters = summary.totalDistanceMeters.takeIf { it > 0.0 },
            avgSpeedMps = summarySpeed,
            elevationGainMeters = summary.elevationGainMeters.takeIf { it >= 1.0 },
            avgCadenceSpm = summary.avgCadenceSpm,
            avgHeartRate = hrValues.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
            maxHeartRate = hrValues.maxOrNull(),
            hrSeries = downsampleFloats(hrValues.map { it.toFloat() }, MAX_HR_SERIES_POINTS),
            hrSampleCount = hrValues.size,
            activeCaloriesKcal = meta.caloriesKcal,
            samples = summary.validPoints,
        )
    }

    private fun parseFitImport(bytes: ByteArray, fileName: String, sourceHint: String?): ParsedImport? {
        val fitFile = runCatching { FitFile.parseIncoming(bytes) }.getOrNull() ?: return null
        val fileId = fitFile.records.filterIsInstance<FitFileId>().firstOrNull()
        val session = fitFile.records.filterIsInstance<FitSession>().firstOrNull()
        val fitSport = fitFile.records.filterIsInstance<FitSport>().firstOrNull()
        val fitActivity = fitFile.records.filterIsInstance<FitActivity>().firstOrNull()

        val metaCategory = mapFitCategory(session, fitSport)
        val rawTitle = fitActivity?.name?.takeIf { it.isNotBlank() }
            ?: session?.sportProfileName?.takeIf { it.isNotBlank() }
            ?: fitSport?.name?.takeIf { it.isNotBlank() }
            ?: cleanTitleFromFileName(fileName, metaCategory ?: WorkoutCategory.OTHER)

        val samples = VitaBridgeWorkoutTrackLoader.parseFitTrackSamples(
            fitBytes = bytes,
            category = metaCategory ?: WorkoutCategory.RUNNING,
            title = rawTitle,
        )
        if (samples.isEmpty()) return null

        val firstPass = VitaBridgeTrackAnalytics.analyze(samples, metaCategory ?: WorkoutCategory.RUNNING)
            ?: return null

        val span = extractTimeSpan(firstPass.validPoints, samples)
            ?: extractFitSessionTimeSpan(session)
            ?: return null
        val (startMs, endMs) = span

        val rawDurationSec = ((endMs - startMs) / 1000.0).coerceAtLeast(1.0)
        val distanceM = firstPass.totalDistanceMeters.takeIf { it > 0.0 }
            ?: session?.totalDistance?.toDouble()?.takeIf { it > 0.0 }
        val sessionSpeed = session?.enhancedAvgSpeed?.toDouble()?.takeIf { it > 0.0 }
            ?: session?.avgSpeed?.toDouble()?.takeIf { it > 0.0 }
        val effectiveDurationSec = if (firstPass.movingDurationSeconds > 0) {
            firstPass.movingDurationSeconds.toDouble()
        } else {
            rawDurationSec
        }
        val initialSpeed = sessionSpeed ?: distanceM?.let { it / effectiveDurationSec }

        val resolvedCategory = metaCategory ?: inferCategoryFromSpeed(initialSpeed)
        val summary = if (resolvedCategory != (metaCategory ?: WorkoutCategory.RUNNING)) {
            VitaBridgeTrackAnalytics.analyze(samples, resolvedCategory) ?: firstPass
        } else {
            firstPass
        }

        val finalDistance = summary.totalDistanceMeters.takeIf { it > 0.0 } ?: distanceM
        val finalSpeed = if (summary.totalDistanceMeters > 0.0) {
            val durSec = if (summary.movingDurationSeconds > 0) summary.movingDurationSeconds.toDouble() else rawDurationSec
            summary.totalDistanceMeters / durSec
        } else {
            sessionSpeed
        }
        val finalElevation = summary.elevationGainMeters.takeIf { it >= 1.0 }
            ?: session?.totalAscent?.toDouble()?.takeIf { it >= 1.0 }

        val hrValues = summary.validPoints.mapNotNull { it.heartRateBpm?.takeIf { hr -> hr in 30..240 } }
        val avgHr = hrValues.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
            ?: session?.avgHeartRate?.takeIf { it in 30..240 }
        val maxHr = hrValues.maxOrNull()
            ?: session?.maxHeartRate?.takeIf { it in 30..240 }

        val fitCalories = session?.totalCalories?.let { total ->
            val metabolic = session.metabolicCalories ?: 0
            (total - metabolic).takeIf { it > 0 } ?: total.takeIf { it > 0 }
        }

        val avgCadence = summary.avgCadenceSpm ?: session?.avgCadence?.takeIf { it > 0 }?.let { raw ->
            if (resolvedCategory == WorkoutCategory.RUNNING || resolvedCategory == WorkoutCategory.WALKING) {
                raw * 2
            } else {
                raw
            }
        }

        val sourceLabel = resolveFitSourceLabel(fileId, sourceHint)
        val finalTitle = fitActivity?.name?.takeIf { it.isNotBlank() }
            ?: session?.sportProfileName?.takeIf { it.isNotBlank() }
            ?: fitSport?.name?.takeIf { it.isNotBlank() }
            ?: cleanTitleFromFileName(fileName, resolvedCategory)

        return ParsedImport(
            sourceLabel = sourceLabel,
            title = finalTitle,
            category = resolvedCategory,
            startTimeMs = startMs,
            endTimeMs = endMs,
            distanceMeters = finalDistance,
            avgSpeedMps = finalSpeed,
            elevationGainMeters = finalElevation,
            avgCadenceSpm = avgCadence,
            avgHeartRate = avgHr,
            maxHeartRate = maxHr,
            hrSeries = downsampleFloats(hrValues.map { it.toFloat() }, MAX_HR_SERIES_POINTS),
            hrSampleCount = hrValues.size,
            activeCaloriesKcal = fitCalories,
            samples = summary.validPoints,
        )
    }

    private fun extractTimeSpan(
        validPoints: List<TrackSample>,
        rawSamples: List<TrackSample>,
    ): Pair<Long, Long>? {
        val times = validPoints.mapNotNull { it.timestampMs }
            .ifEmpty { rawSamples.mapNotNull { it.timestampMs } }
        if (times.isEmpty()) return null
        val start = times.minOrNull() ?: return null
        val end = times.maxOrNull() ?: return null
        if (start <= 0L || end <= start) return null
        return start to end
    }

    private fun extractFitSessionTimeSpan(session: FitSession?): Pair<Long, Long>? {
        val startSec = session?.startTime ?: return null
        val elapsedSec = session.totalElapsedTime?.toDouble()
            ?: session.totalTimerTime?.toDouble()
            ?: return null
        if (startSec <= 0L || elapsedSec <= 0.0) return null
        val startMs = startSec * 1000L
        val endMs = startMs + (elapsedSec * 1000.0).toLong()
        return if (endMs > startMs) startMs to endMs else null
    }

    private data class GpxMetadata(
        val creator: String? = null,
        val author: String? = null,
        val metadataName: String? = null,
        val trackName: String? = null,
        val type: String? = null,
        val caloriesKcal: Int? = null,
    )

    private fun extractGpxMetadata(xmlBytes: ByteArray): GpxMetadata {
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
            val root = doc.documentElement
            val creator = root?.getAttribute("creator")?.trim()?.takeIf { it.isNotEmpty() }

            var author: String? = null
            var metadataName: String? = null
            var trackName: String? = null
            var trackType: String? = null
            var caloriesKcal: Int? = null

            val rootChildren = root?.childNodes
            if (rootChildren != null) {
                for (i in 0 until rootChildren.length) {
                    val child = rootChildren.item(i)
                    if (child.nodeType != Node.ELEMENT_NODE) continue
                    val el = child as Element
                    when (localTagName(el)) {
                        "metadata" -> {
                            val metaChildren = el.childNodes
                            for (m in 0 until metaChildren.length) {
                                val mc = metaChildren.item(m) as? Element ?: continue
                                when (localTagName(mc)) {
                                    "name" -> if (metadataName == null) metadataName = mc.textContent?.trim()?.takeIf { it.isNotEmpty() }
                                    "author" -> if (author == null) author = extractAuthorName(mc)
                                }
                            }
                        }
                        "trk" -> {
                            val trkChildren = el.childNodes
                            for (t in 0 until trkChildren.length) {
                                val tc = trkChildren.item(t) as? Element ?: continue
                                when (localTagName(tc)) {
                                    "name" -> if (trackName == null) trackName = tc.textContent?.trim()?.takeIf { it.isNotEmpty() }
                                    "type" -> if (trackType == null) trackType = tc.textContent?.trim()?.takeIf { it.isNotEmpty() }
                                    "extensions" -> if (caloriesKcal == null) caloriesKcal = extractCaloriesExtension(tc)
                                }
                            }
                        }
                        "extensions" -> if (caloriesKcal == null) caloriesKcal = extractCaloriesExtension(el)
                    }
                }
            }

            GpxMetadata(
                creator = creator,
                author = author,
                metadataName = metadataName,
                trackName = trackName,
                type = trackType,
                caloriesKcal = caloriesKcal,
            )
        }.getOrDefault(GpxMetadata())
    }

    private fun extractAuthorName(authorEl: Element): String? {
        val children = authorEl.childNodes
        for (i in 0 until children.length) {
            val c = children.item(i) as? Element ?: continue
            if (localTagName(c) == "name") {
                return c.textContent?.trim()?.takeIf { it.isNotEmpty() }
            }
        }
        return authorEl.textContent?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractCaloriesExtension(extEl: Element): Int? {
        val stack = ArrayDeque<Element>()
        stack.add(extEl)
        while (stack.isNotEmpty()) {
            val curr = stack.removeFirst()
            val children = curr.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i) as? Element ?: continue
                when (localTagName(child)) {
                    "calories", "kcal", "activecalories" -> {
                        val v = child.textContent?.trim()?.toDoubleOrNull()?.roundToInt()
                        if (v != null && v > 0) return v
                    }
                    else -> stack.add(child)
                }
            }
        }
        return null
    }

    private fun localTagName(el: Element): String =
        (el.localName ?: el.nodeName).substringAfter(':').lowercase(Locale.ROOT)

    internal fun normalizeSourceLabel(rawCreator: String?, fallback: String): String {
        val trimmed = rawCreator?.trim()?.takeIf { it.isNotEmpty() } ?: return fallback
        val lower = trimmed.lowercase(Locale.ROOT)
        return when {
            "opentracks" in lower -> "OpenTracks"
            "fitotrack" in lower -> "FitoTrack"
            "runnerup" in lower -> "RunnerUp"
            "strava" in lower -> "Strava"
            "garmin" in lower -> "Garmin"
            "keep" in lower -> "Keep"
            "joyrun" in lower || "悦跑圈" in lower -> "Joyrun"
            "coros" in lower -> "Coros"
            "suunto" in lower -> "Suunto"
            "komoot" in lower -> "Komoot"
            "wahoo" in lower -> "Wahoo"
            "polar" in lower -> "Polar"
            "huawei" in lower -> "Huawei"
            "honor" in lower -> "Honor"
            "zepp" in lower || "amazfit" in lower -> "Zepp"
            else -> trimmed.take(32)
        }
    }

    private fun resolveFitSourceLabel(fileId: FitFileId?, sourceHint: String?): String {
        val manufacturer = fileId?.manufacturer
        val productName = fileId?.productName?.trim()?.takeIf { it.isNotEmpty() }
        val byManufacturer = when (manufacturer) {
            1 -> "Garmin"
            23 -> "Suunto"
            32 -> "Wahoo"
            260 -> "Zwift"
            265 -> "iGPSPORT"
            267 -> "Bryton"
            289 -> "Strava"
            294 -> "Coros"
            304 -> "Magene"
            else -> null
        }
        return byManufacturer
            ?: productName?.let { normalizeSourceLabel(it, it) }
            ?: sourceHint?.let { normalizeSourceLabel(it, "FIT") }
            ?: "FIT"
    }

    private fun mapFitCategory(session: FitSession?, fitSport: FitSport?): WorkoutCategory? {
        val sportCode = session?.sport ?: fitSport?.sport ?: return null
        val subSportCode = if (session?.sport != null) (session.subSport ?: 0) else (fitSport?.subSport ?: 0)
        val kind = GarminSport.fromCodes(sportCode, subSportCode)
            .or { GarminSport.fromCodes(sportCode, 0) }
            .orElse(null)
            ?.activityKind
            ?: return null
        return mapActivityKind(kind)
    }

    private fun mapActivityKind(kind: ActivityKind): WorkoutCategory? {
        val name = kind.name
        return when {
            name.contains("STRENGTH") || name.contains("WEIGHT") || name.contains("GYM") || name.contains("CORE") || name.contains("CALISTHENICS") ->
                WorkoutCategory.STRENGTH
            name.contains("RUN") || name.contains("TREADMILL") || name.contains("TRAIL") ->
                WorkoutCategory.RUNNING
            name.contains("CYCL") || name.contains("BIKE") || name.contains("SPIN") ->
                WorkoutCategory.CYCLING
            name.contains("WALK") || name.contains("HIKE") ->
                WorkoutCategory.WALKING
            name.contains("SWIM") ->
                WorkoutCategory.SWIMMING
            else -> null
        }
    }

    internal fun mapCategoryString(rawType: String?): WorkoutCategory? {
        val lower = rawType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            "run" in lower || "jog" in lower || "treadmill" in lower || "trail" in lower || "跑" in lower ->
                WorkoutCategory.RUNNING
            "cycl" in lower || "bike" in lower || "biking" in lower || "ride" in lower || "mtb" in lower || "骑" in lower ->
                WorkoutCategory.CYCLING
            "walk" in lower || "hike" in lower || "hiking" in lower || "走" in lower || "徒步" in lower ->
                WorkoutCategory.WALKING
            "swim" in lower || "游" in lower ->
                WorkoutCategory.SWIMMING
            "strength" in lower || "weight" in lower || "gym" in lower || "力量" in lower ->
                WorkoutCategory.STRENGTH
            else -> null
        }
    }

    internal fun inferCategoryFromSpeed(avgSpeedMps: Double?): WorkoutCategory {
        val v = avgSpeedMps ?: return WorkoutCategory.OTHER
        return when {
            v > 5.5 -> WorkoutCategory.CYCLING
            v >= 2.1 -> WorkoutCategory.RUNNING
            v > 0.3 -> WorkoutCategory.WALKING
            else -> WorkoutCategory.OTHER
        }
    }

    private fun cleanTitleFromFileName(fileName: String, category: WorkoutCategory): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
            .substringBeforeLast('.')
            .replace('_', ' ')
            .trim()
        if (base.isNotEmpty()) return base.take(64)
        return when (category) {
            WorkoutCategory.RUNNING -> "Outdoor Run"
            WorkoutCategory.CYCLING -> "Outdoor Ride"
            WorkoutCategory.WALKING -> "Walk"
            WorkoutCategory.SWIMMING -> "Swim"
            WorkoutCategory.STRENGTH -> "Strength"
            WorkoutCategory.OTHER -> "Workout"
        }
    }

    private fun estimateNetCalories(
        context: Context,
        category: WorkoutCategory,
        startTimeMs: Long,
        endTimeMs: Long,
        avgHeartRate: Int?,
    ): Int {
        val durationMin = ((endTimeMs - startTimeMs) / 60_000L).toInt().coerceAtLeast(1)
        val profile = if (GBApplication.appOrNull() != null) {
            runCatching { VitaBridgeCalorieEstimator.loadUserProfile(context) }.getOrNull()
        } else {
            null
        } ?: CalorieUserProfile(
            weightKg = 70.0,
            heightCm = 175.0,
            ageYears = 28,
            isMale = true,
        )
        return VitaBridgeCalorieEstimator.estimateWorkoutNetKcal(
            category = category,
            durationMinutes = durationMin,
            avgHrBpm = avgHeartRate,
            profile = profile,
        )
    }

    internal fun detectFormat(bytes: ByteArray): String? = when {
        isFitBytes(bytes) -> "fit"
        isGpxBytes(bytes) -> "gpx"
        else -> null
    }

    private fun isFitBytes(bytes: ByteArray): Boolean =
        bytes.size > 13 &&
            bytes[8] == '.'.code.toByte() &&
            bytes[9] == 'F'.code.toByte() &&
            bytes[10] == 'I'.code.toByte() &&
            bytes[11] == 'T'.code.toByte()

    private fun isGpxBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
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
        val slice = if (offset == 0) bytes else bytes.copyOfRange(offset, minOf(bytes.size, offset + 16))
        if (!GpxParser.isGpxFile(slice)) return false
        val head = String(bytes, 0, minOf(bytes.size, 2048), StandardCharsets.UTF_8)
        return head.contains("<gpx", ignoreCase = true) ||
            head.replace("\u0000", "").contains("<gpx", ignoreCase = true)
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        return sb.toString()
    }

    private fun downsampleFloats(values: List<Float>, maxPoints: Int): List<Float> {
        if (values.size <= maxPoints) return values
        val step = (values.size - 1).toDouble() / (maxPoints - 1).toDouble()
        return (0 until maxPoints).map { i ->
            val idx = (i * step).roundToInt().coerceIn(0, values.lastIndex)
            values[idx]
        }
    }

    private fun storeRoot(context: Context): File =
        File(context.filesDir, STORE_DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun tracksDir(context: Context): File =
        File(storeRoot(context), TRACKS_DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun indexFile(context: Context): File =
        File(storeRoot(context), INDEX_FILE_NAME)

    private fun readIndexLocked(context: Context): List<ImportedWorkoutRecord> {
        val file = indexFile(context)
        if (!file.isFile) return emptyList()
        return runCatching {
            val raw = file.readText(StandardCharsets.UTF_8)
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    parseRecordJson(arr.optJSONObject(i) ?: continue)?.let(::add)
                }
            }
        }.onFailure { e ->
            LOG.warn("Failed reading imported workout index", e)
        }.getOrDefault(emptyList())
    }

    private fun writeIndexLocked(context: Context, records: List<ImportedWorkoutRecord>) {
        val arr = JSONArray()
        for (rec in records) {
            arr.put(toRecordJson(rec))
        }
        val payload = arr.toString().toByteArray(StandardCharsets.UTF_8)
        writeBytesAtomically(indexFile(context), payload)
    }

    private fun writeBytesAtomically(target: File, bytes: ByteArray) {
        target.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        }
    }

    private fun toRecordJson(rec: ImportedWorkoutRecord): JSONObject = JSONObject().apply {
        put("id", rec.id)
        put("sha256", rec.sha256)
        put("fileName", rec.fileName)
        put("format", rec.format)
        put("trackFileName", rec.trackFileName)
        put("sourceLabel", rec.sourceLabel)
        put("title", rec.title)
        put("category", rec.category.name)
        put("startTimeMs", rec.startTimeMs)
        put("endTimeMs", rec.endTimeMs)
        rec.distanceMeters?.let { put("distanceMeters", it) }
        rec.avgSpeedMps?.let { put("avgSpeedMps", it) }
        rec.elevationGainMeters?.let { put("elevationGainMeters", it) }
        rec.avgCadenceSpm?.let { put("avgCadenceSpm", it) }
        rec.avgHeartRate?.let { put("avgHeartRate", it) }
        rec.maxHeartRate?.let { put("maxHeartRate", it) }
        put("hrSeries", JSONArray().apply { rec.hrSeries.forEach { put(it.toDouble()) } })
        put("hrSampleCount", rec.hrSampleCount)
        rec.activeCaloriesKcal?.let { put("activeCaloriesKcal", it) }
        put("importedAtMs", rec.importedAtMs)
    }

    private fun parseRecordJson(o: JSONObject): ImportedWorkoutRecord? {
        val id = o.optString("id", "").takeIf { it.isNotBlank() } ?: return null
        val sha256 = o.optString("sha256", "").takeIf { it.isNotBlank() } ?: return null
        val format = o.optString("format", "").takeIf { it == "gpx" || it == "fit" } ?: return null
        val trackFileName = o.optString("trackFileName", "").takeIf { it.isNotBlank() } ?: return null
        val startTimeMs = o.optLong("startTimeMs", 0L)
        val endTimeMs = o.optLong("endTimeMs", 0L)
        if (startTimeMs <= 0L || endTimeMs <= startTimeMs) return null

        val category = runCatching {
            WorkoutCategory.valueOf(o.optString("category", WorkoutCategory.OTHER.name))
        }.getOrDefault(WorkoutCategory.OTHER)

        val hrArr = o.optJSONArray("hrSeries")
        val hrSeries = if (hrArr != null) {
            buildList(hrArr.length()) {
                for (i in 0 until hrArr.length()) {
                    val v = hrArr.optDouble(i, Double.NaN)
                    if (v.isFinite()) add(v.toFloat())
                }
            }
        } else {
            emptyList()
        }

        return ImportedWorkoutRecord(
            id = id,
            sha256 = sha256,
            fileName = o.optString("fileName", trackFileName),
            format = format,
            trackFileName = trackFileName,
            sourceLabel = o.optString("sourceLabel", format.uppercase(Locale.US)),
            title = o.optString("title", "Workout"),
            category = category,
            startTimeMs = startTimeMs,
            endTimeMs = endTimeMs,
            distanceMeters = o.optDouble("distanceMeters", Double.NaN).takeIf { it.isFinite() },
            avgSpeedMps = o.optDouble("avgSpeedMps", Double.NaN).takeIf { it.isFinite() },
            elevationGainMeters = o.optDouble("elevationGainMeters", Double.NaN).takeIf { it.isFinite() },
            avgCadenceSpm = if (o.has("avgCadenceSpm") && !o.isNull("avgCadenceSpm")) o.optInt("avgCadenceSpm") else null,
            avgHeartRate = if (o.has("avgHeartRate") && !o.isNull("avgHeartRate")) o.optInt("avgHeartRate") else null,
            maxHeartRate = if (o.has("maxHeartRate") && !o.isNull("maxHeartRate")) o.optInt("maxHeartRate") else null,
            hrSeries = hrSeries,
            hrSampleCount = o.optInt("hrSampleCount", hrSeries.size),
            activeCaloriesKcal = if (o.has("activeCaloriesKcal") && !o.isNull("activeCaloriesKcal")) o.optInt("activeCaloriesKcal") else null,
            importedAtMs = o.optLong("importedAtMs", 0L),
        )
    }

    private fun notifyDataChanged(context: Context) {
        runCatching { VitaBridgeTodaySnapshotLoader.invalidateCache() }
        runCatching { VitaBridgeCalendarSheet.invalidateCache() }
        val appCtx = runCatching { context.applicationContext ?: context }.getOrNull() ?: return
        runCatching {
            val lbm = LocalBroadcastManager.getInstance(appCtx)
            lbm.sendBroadcast(Intent(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED))
            lbm.sendBroadcast(Intent(HealthConnectWorkoutSync.ACTION_STATE_CHANGED))
        }
    }
}
