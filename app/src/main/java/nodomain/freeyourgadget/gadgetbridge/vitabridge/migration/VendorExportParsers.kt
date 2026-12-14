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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.migration

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.BitSet
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Common interface for all streaming vendor export parsers.
 */
interface VendorExportParser {
    val vendor: ExportVendor
    fun parse(
        archive: ExportArchiveSource,
        sink: ParsedRecordSink,
        defaultZone: ZoneId = ZoneId.systemDefault()
    ): VendorParseReport
}

/**
 * Resolves the appropriate [VendorExportParser] for a detected [ExportVendor].
 */
object VendorExportParserRegistry {
    fun parserFor(vendor: ExportVendor): VendorExportParser = when (vendor) {
        ExportVendor.ZEPP_LIFE -> ZeppLifeExportParser
        ExportVendor.MI_FITNESS -> MiFitnessExportParser
        ExportVendor.HUAWEI_HEALTH -> HuaweiHealthExportParser
    }
}

/**
 * Automatically detects which supported vendor produced an export archive based on entry paths.
 */
object VendorExportDetector {
    fun detect(entries: List<ArchiveEntryMeta>): ExportVendor? {
        var hasMiFitness = false
        var hasZeppLife = false
        var hasHuawei = false

        for (entry in entries) {
            if (entry.isDirectory) continue
            if (VendorExportArchiveOpener.isMacOsMetadataPath(entry.normalizedPath)) continue
            val lowerBase = entry.normalizedPath.substringAfterLast('/').lowercase(Locale.ROOT)
            if (isMiFitnessFile(lowerBase)) {
                hasMiFitness = true
            } else if (isZeppLifeFile(lowerBase)) {
                hasZeppLife = true
            } else if (isHuaweiHealthFile(lowerBase)) {
                hasHuawei = true
            }
        }
        return when {
            hasMiFitness -> ExportVendor.MI_FITNESS
            hasZeppLife -> ExportVendor.ZEPP_LIFE
            hasHuawei -> ExportVendor.HUAWEI_HEALTH
            else -> null
        }
    }

    internal fun isMiFitnessFile(lowerBase: String): Boolean =
        lowerBase.endsWith("hlth_center_fitness_data.csv") ||
            lowerBase.endsWith("hlth_center_aggregated_fitness_data.csv")

    internal fun isZeppLifeFile(lowerBase: String): Boolean =
        lowerBase.endsWith(".csv") && (
            lowerBase.startsWith("body_") ||
                lowerBase.startsWith("sleep_") ||
                lowerBase.startsWith("activity_") ||
                lowerBase.startsWith("heartrate_auto_") ||
                lowerBase.startsWith("heartrate_")
            )

    internal fun isHuaweiHealthFile(lowerBase: String): Boolean =
        lowerBase.endsWith(".json") && (
            lowerBase.startsWith("health detail data") ||
                lowerBase.startsWith("sport per minute merged data")
            )
}

/**
 * Low-memory streaming aggregator for high-frequency vital signs (`HR`, `RHR`, `SpO2`, `Stress`).
 *
 * Uses a per-(localDate, metric) accumulator with fixed 96-slot 15-minute buckets and a
 * `BitSet(1440)` per-day minute deduplication bitmap (~2.8 MB total heap for 3 years × 3 metrics).
 */
class StreamingVitalAggregator {
    private data class DailyKey(
        val localDate: String,
        val metric: ImportedVitalMetric
    ) : Comparable<DailyKey> {
        override fun compareTo(other: DailyKey): Int {
            val d = localDate.compareTo(other.localDate)
            return if (d != 0) d else metric.ordinal.compareTo(other.metric.ordinal)
        }
    }

    private class DailyAcc(
        val offsetSeconds: Int
    ) {
        var count: Int = 0
        var sum: Double = 0.0
        var min: Int = Int.MAX_VALUE
        var max: Int = Int.MIN_VALUE
        var latestVal: Int = 0
        var latestTsMs: Long = Long.MIN_VALUE
        val bucketSums = DoubleArray(96)
        val bucketCounts = IntArray(96)
        val seenMinutes = BitSet(1440)
    }

    private val days = HashMap<DailyKey, DailyAcc>()

    fun add(
        metric: ImportedVitalMetric,
        timestampMs: Long,
        value: Int,
        zoneId: ZoneId
    ): Boolean {
        if (!VendorSanityBounds.isValidEpochMs(timestampMs)) return false
        val validVal = VendorSanityBounds.validVitalValueOrNull(metric, value) ?: return false
        val instant = Instant.ofEpochMilli(timestampMs)
        val zdt = instant.atZone(zoneId)
        val localDate = zdt.toLocalDate().toString()
        val minuteOfDay = (zdt.hour * 60 + zdt.minute).coerceIn(0, 1439)
        val bucket = minuteOfDay / 15

        val key = DailyKey(localDate, metric)
        val acc = days.getOrPut(key) { DailyAcc(zdt.offset.totalSeconds) }
        if (acc.seenMinutes.get(minuteOfDay)) {
            return false
        }
        acc.seenMinutes.set(minuteOfDay)
        acc.count++
        acc.sum += validVal
        if (validVal < acc.min) acc.min = validVal
        if (validVal > acc.max) acc.max = validVal
        if (timestampMs >= acc.latestTsMs) {
            acc.latestTsMs = timestampMs
            acc.latestVal = validVal
        }
        acc.bucketSums[bucket] += validVal
        acc.bucketCounts[bucket]++
        return true
    }

    fun flushTo(sink: ParsedRecordSink, vendor: ExportVendor) {
        val sortedKeys = days.keys.sorted()
        for (key in sortedKeys) {
            val acc = days[key] ?: continue
            if (acc.count <= 0) continue
            sink.onVitalDaily(
                ImportedVitalDailyRecord(
                    localDate = key.localDate,
                    metric = key.metric,
                    avgValue = (acc.sum / acc.count).toFloat(),
                    minValue = acc.min,
                    maxValue = acc.max,
                    latestValue = acc.latestVal,
                    latestTimestampMs = acc.latestTsMs,
                    sampleCount = acc.count,
                    sourceVendor = vendor
                )
            )
            val date = LocalDate.parse(key.localDate)
            val offset = ZoneOffset.ofTotalSeconds(acc.offsetSeconds)
            for (b in 0 until 96) {
                val cnt = acc.bucketCounts[b]
                if (cnt <= 0) continue
                val bucketTsMs = date.atTime(b / 4, (b % 4) * 15).toInstant(offset).toEpochMilli()
                val avgInt = (acc.bucketSums[b] / cnt).roundToInt()
                val clamped = VendorSanityBounds.validVitalValueOrNull(key.metric, avgInt) ?: continue
                sink.onVitalPoint(
                    ImportedVitalPointRecord(
                        localDate = key.localDate,
                        metric = key.metric,
                        timestampMs = bucketTsMs,
                        value = clamped,
                        sourceVendor = vendor
                    )
                )
            }
        }
        days.clear()
    }
}

/**
 * Strict RFC4180 single-line CSV parser with Mi Fitness naive outer-quote unwrapping.
 */
internal object VendorCsvReader {
    private const val UTF8_BOM = '\uFEFF'

    fun stripBom(line: String): String =
        if (line.isNotEmpty() && line[0] == UTF8_BOM) line.substring(1) else line

    fun normalizeHeaderName(raw: String): String {
        val stripped = stripBom(raw).trim().lowercase(Locale.ROOT)
        val sb = StringBuilder(stripped.length)
        for (ch in stripped) {
            if (ch != '_' && ch != ' ' && ch != '-') {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Strict RFC4180 CSV line parser.
     *
     * Rejects unclosed quotes, quotes inside unquoted fields, and non-comma characters
     * immediately following a closing quote. This guarantees that naively outer-quoted lines
     * like `"1001,2001,heart_rate,1772,"{""bpm"":59}",1773"` fail strict parsing so the caller
     * can safely strip the single outer quote pair and re-parse.
     */
    fun parseStrictRfc4180Line(line: String): List<String>? {
        if (line.isEmpty()) return emptyList()
        val fields = ArrayList<String>(12)
        val sb = StringBuilder(64)
        val len = line.length
        var i = 0
        while (true) {
            sb.setLength(0)
            if (i < len && line[i] == '"') {
                i++
                var closed = false
                while (i < len) {
                    val c = line[i]
                    if (c == '"') {
                        if (i + 1 < len && line[i + 1] == '"') {
                            sb.append('"')
                            i += 2
                        } else {
                            i++
                            closed = true
                            break
                        }
                    } else {
                        sb.append(c)
                        i++
                    }
                }
                if (!closed) return null
                fields.add(sb.toString())
                if (i == len) return fields
                if (line[i] != ',') return null
                i++
            } else {
                while (i < len) {
                    val c = line[i]
                    if (c == ',') break
                    if (c == '"') return null
                    sb.append(c)
                    i++
                }
                fields.add(sb.toString())
                if (i == len) return fields
                i++
            }
        }
    }

    fun parseLineWithNaiveUnwrap(rawLine: String): List<String>? {
        val strict = parseStrictRfc4180Line(rawLine)
        if (strict != null) {
            if (strict.size == 1 && strict[0].contains(',')) {
                return parseStrictRfc4180Line(strict[0]) ?: strict
            }
            return strict
        }
        if (rawLine.length >= 2 && rawLine.first() == '"' && rawLine.last() == '"') {
            return parseStrictRfc4180Line(rawLine.substring(1, rawLine.length - 1))
        }
        return null
    }
}

private fun cleanNullableToken(raw: String?): String? {
    if (raw == null) return null
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (
        trimmed.equals("null", ignoreCase = true) ||
        trimmed.equals("nan", ignoreCase = true) ||
        trimmed.equals("none", ignoreCase = true) ||
        trimmed == "-"
    ) {
        return null
    }
    return trimmed
}

private fun parseNullableFloat(raw: String?): Float? {
    val token = cleanNullableToken(raw) ?: return null
    val f = token.toFloatOrNull() ?: return null
    return f.takeIf { it.isFinite() }
}

private fun parseNullableDouble(raw: String?): Double? {
    val token = cleanNullableToken(raw) ?: return null
    val d = token.toDoubleOrNull() ?: return null
    return d.takeIf { it.isFinite() }
}

private fun parseNullableInt(raw: String?): Int? {
    val token = cleanNullableToken(raw) ?: return null
    token.toIntOrNull()?.let { return it }
    val d = token.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    return d.roundToInt()
}

private fun parseNullableLong(raw: String?): Long? {
    val token = cleanNullableToken(raw) ?: return null
    token.toLongOrNull()?.let { return it }
    val d = token.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    return d.toLong()
}

private fun JSONObject.optFlexDouble(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    val raw = opt(key) ?: return null
    val d = when (raw) {
        is Number -> raw.toDouble()
        is String -> cleanNullableToken(raw)?.toDoubleOrNull()
        else -> null
    }
    return d?.takeIf { it.isFinite() }
}

private fun JSONObject.optFlexFloat(key: String): Float? = optFlexDouble(key)?.toFloat()?.takeIf { it.isFinite() }

private fun JSONObject.optFlexLong(key: String): Long? {
    if (!has(key) || isNull(key)) return null
    val raw = opt(key) ?: return null
    return when (raw) {
        is Long -> raw
        is Int -> raw.toLong()
        is Number -> raw.toDouble().takeIf { it.isFinite() }?.toLong()
        is String -> parseNullableLong(raw)
        else -> null
    }
}

private fun JSONObject.optFlexInt(key: String): Int? = optFlexDouble(key)?.roundToInt()

private fun JSONObject.firstFlexDouble(vararg keys: String): Double? {
    for (k in keys) {
        val v = optFlexDouble(k)
        if (v != null) return v
    }
    return null
}

private fun JSONObject.firstFlexLong(vararg keys: String): Long? {
    for (k in keys) {
        val v = optFlexLong(k)
        if (v != null) return v
    }
    return null
}

private fun parseLenientJsonObject(raw: String?): JSONObject? {
    val trimmed = cleanNullableToken(raw) ?: return null
    if (!trimmed.startsWith("{")) return null
    try {
        return JSONObject(trimmed)
    } catch (_: Exception) {
        // Fallback to Gson JsonReader in LENIENT mode for non-standard keys or trailing commas.
    }
    return try {
        JsonReader(StringReader(trimmed)).use { reader ->
            reader.strictness = Strictness.LENIENT
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return null
            readJsonObjectFromReader(reader)
        }
    } catch (_: Exception) {
        null
    }
}

private fun readJsonObjectFromReader(reader: JsonReader): JSONObject {
    val obj = JSONObject()
    reader.beginObject()
    while (reader.hasNext()) {
        val name = reader.nextName()
        when (reader.peek()) {
            JsonToken.STRING -> obj.put(name, reader.nextString())
            JsonToken.NUMBER -> {
                val rawNum = reader.nextString()
                val asLong = rawNum.toLongOrNull()
                if (asLong != null) {
                    obj.put(name, asLong)
                } else {
                    val asDouble = rawNum.toDoubleOrNull()
                    if (asDouble != null && asDouble.isFinite()) {
                        obj.put(name, asDouble)
                    } else {
                        obj.put(name, rawNum)
                    }
                }
            }
            JsonToken.BOOLEAN -> obj.put(name, reader.nextBoolean())
            JsonToken.NULL -> {
                reader.nextNull()
                obj.put(name, JSONObject.NULL)
            }
            JsonToken.BEGIN_OBJECT -> obj.put(name, readJsonObjectFromReader(reader))
            JsonToken.BEGIN_ARRAY -> obj.put(name, readJsonArrayFromReader(reader))
            else -> reader.skipValue()
        }
    }
    reader.endObject()
    return obj
}

private fun readJsonArrayFromReader(reader: JsonReader): JSONArray {
    val arr = JSONArray()
    reader.beginArray()
    while (reader.hasNext()) {
        when (reader.peek()) {
            JsonToken.STRING -> arr.put(reader.nextString())
            JsonToken.NUMBER -> {
                val rawNum = reader.nextString()
                val asLong = rawNum.toLongOrNull()
                if (asLong != null) {
                    arr.put(asLong)
                } else {
                    val asDouble = rawNum.toDoubleOrNull()
                    if (asDouble != null && asDouble.isFinite()) arr.put(asDouble) else arr.put(rawNum)
                }
            }
            JsonToken.BOOLEAN -> arr.put(reader.nextBoolean())
            JsonToken.NULL -> {
                reader.nextNull()
                arr.put(JSONObject.NULL)
            }
            JsonToken.BEGIN_OBJECT -> arr.put(readJsonObjectFromReader(reader))
            JsonToken.BEGIN_ARRAY -> arr.put(readJsonArrayFromReader(reader))
            else -> reader.skipValue()
        }
    }
    reader.endArray()
    return arr
}

// =================================================================================================
// 1. Zepp Life (formerly Mi Fit) Export Parser
// =================================================================================================

object ZeppLifeExportParser : VendorExportParser {
    override val vendor: ExportVendor = ExportVendor.ZEPP_LIFE

    private val FMT_SPACE_OFFSET_NO_COLON = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ssZ", Locale.US)
    private val FMT_SPACE_OFFSET_COLON = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ssXXX", Locale.US)
    private val FMT_ISO_OFFSET_NO_COLON = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
    private val FMT_SPACE_SEC = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val FMT_SPACE_MIN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
    private val FMT_ISO_SEC = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
    private val FMT_ISO_MIN = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm", Locale.US)
    private val FMT_COMPACT_DATE = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US)

    override fun parse(
        archive: ExportArchiveSource,
        sink: ParsedRecordSink,
        defaultZone: ZoneId
    ): VendorParseReport {
        val entries = archive.listEntries()
            .filter { !it.isDirectory && !VendorExportArchiveOpener.isMacOsMetadataPath(it.normalizedPath) }
            .sortedBy { it.normalizedPath }

        val detectedFiles = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        var skippedMalformed = 0

        val weightsByTs = LinkedHashMap<Long, ImportedWeightRecord>()
        val activityByDate = LinkedHashMap<String, ImportedDailyActivityRecord>()
        val sleepsBySpan = LinkedHashMap<Pair<Long, Long>, ImportedSleepRecord>()
        val vitalAggregator = StreamingVitalAggregator()

        for (entry in entries) {
            val lowerBase = entry.normalizedPath.substringAfterLast('/').lowercase(Locale.ROOT)
            if (!lowerBase.endsWith(".csv")) continue
            when {
                lowerBase.startsWith("body_") -> {
                    detectedFiles.add(entry.normalizedPath)
                    skippedMalformed += parseBodyCsv(archive, entry.normalizedPath, defaultZone, weightsByTs)
                }
                lowerBase.startsWith("activity_") -> {
                    detectedFiles.add(entry.normalizedPath)
                    skippedMalformed += parseActivityCsv(archive, entry.normalizedPath, activityByDate)
                }
                lowerBase.startsWith("sleep_") -> {
                    detectedFiles.add(entry.normalizedPath)
                    skippedMalformed += parseSleepCsv(archive, entry.normalizedPath, defaultZone, sleepsBySpan)
                }
                lowerBase.startsWith("heartrate_auto_") || lowerBase.startsWith("heartrate_") -> {
                    detectedFiles.add(entry.normalizedPath)
                    skippedMalformed += parseHeartRateCsv(archive, entry.normalizedPath, defaultZone, vitalAggregator)
                }
            }
        }

        weightsByTs.values.sortedBy { it.timestampMs }.forEach { sink.onWeight(it) }
        activityByDate.values.sortedBy { it.localDate }.forEach { sink.onDailyActivity(it) }
        sleepsBySpan.values.sortedWith(compareBy<ImportedSleepRecord> { it.localDate }.thenBy { it.startMs })
            .forEach { sink.onSleep(it) }
        vitalAggregator.flushTo(sink, vendor)

        return VendorParseReport(
            vendor = vendor,
            detectedFiles = detectedFiles,
            warnings = warnings,
            skippedMalformedRows = skippedMalformed
        )
    }

    private fun forEachCsvRow(
        archive: ExportArchiveSource,
        path: String,
        onMalformed: () -> Unit,
        onRow: (headers: Map<String, Int>, fields: List<String>) -> Unit
    ) {
        archive.openEntry(path).use { stream ->
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 64 * 1024).use { reader ->
                var headerMap: Map<String, Int>? = null
                var lineNum = 0
                while (true) {
                    val rawLine = reader.readLine() ?: break
                    lineNum++
                    val line = if (lineNum == 1) VendorCsvReader.stripBom(rawLine) else rawLine
                    if (line.isBlank()) continue
                    val fields = VendorCsvReader.parseLineWithNaiveUnwrap(line)
                    if (fields == null) {
                        if (headerMap != null) onMalformed()
                        continue
                    }
                    if (headerMap == null) {
                        val map = HashMap<String, Int>(fields.size * 2)
                        fields.forEachIndexed { idx, col ->
                            val norm = VendorCsvReader.normalizeHeaderName(col)
                            if (norm.isNotEmpty() && !map.containsKey(norm)) {
                                map[norm] = idx
                            }
                        }
                        headerMap = map
                    } else {
                        onRow(headerMap, fields)
                    }
                }
            }
        }
    }

    private fun Map<String, Int>.getField(fields: List<String>, vararg aliases: String): String? {
        for (alias in aliases) {
            val idx = this[alias] ?: continue
            if (idx < fields.size) {
                val value = cleanNullableToken(fields[idx])
                if (value != null) return value
            }
        }
        return null
    }

    private fun parseBodyCsv(
        archive: ExportArchiveSource,
        path: String,
        zoneId: ZoneId,
        out: MutableMap<Long, ImportedWeightRecord>
    ): Int {
        var skipped = 0
        forEachCsvRow(archive, path, onMalformed = { skipped++ }) { headers, fields ->
            val rawTs = headers.getField(fields, "timestamp", "time", "datetime", "date")
            val tsMs = parseTimestampMs(rawTs, zoneId)
            val weightKg = VendorSanityBounds.validWeightKgOrNull(
                parseNullableFloat(headers.getField(fields, "weight", "bodyweight"))
            )
            if (tsMs == null || weightKg == null) {
                skipped++
                return@forEachCsvRow
            }
            val bodyFatPct = VendorSanityBounds.validBodyFatPctOrNull(
                parseNullableFloat(headers.getField(fields, "fatrate", "bodyfat", "bodyfatrate"))
            )
            val muscleMassCol = parseNullableFloat(headers.getField(fields, "musclemass", "muscle"))
            val muscleRateCol = parseNullableFloat(headers.getField(fields, "musclerate"))
            val muscleMassKg = VendorSanityBounds.resolveZeppMuscleMassKg(
                weightKg = weightKg,
                fatRatePct = bodyFatPct,
                muscleMassCol = muscleMassCol,
                muscleRateCol = muscleRateCol
            )
            val waterPct = VendorSanityBounds.validWaterPctOrNull(
                parseNullableFloat(headers.getField(fields, "waterrate", "water", "bodywater", "bodywaterrate"))
            )
            val boneMassKg = VendorSanityBounds.validBoneMassKgOrNull(
                parseNullableFloat(headers.getField(fields, "bonemass", "bone"))
            )
            val visceralFat = VendorSanityBounds.validVisceralFatOrNull(
                parseNullableFloat(headers.getField(fields, "visceralfat", "viscerafat", "visceralfatlevel"))
            )
            val bmrKcal = VendorSanityBounds.validBmrKcalOrNull(
                parseNullableInt(headers.getField(fields, "bmr", "metabolism", "basalmetabolism"))
            )
            val bmi = VendorSanityBounds.validBmiOrNull(
                parseNullableFloat(headers.getField(fields, "bmi"))
            )

            val candidate = ImportedWeightRecord(
                timestampMs = tsMs,
                weightKg = weightKg,
                bodyFatPct = bodyFatPct,
                muscleMassKg = muscleMassKg,
                waterPct = waterPct,
                boneMassKg = boneMassKg,
                visceralFat = visceralFat,
                bmrKcal = bmrKcal,
                bmi = bmi,
                sourceVendor = vendor
            )
            val existing = out[tsMs]
            if (existing == null || countWeightNonNullFields(candidate) >= countWeightNonNullFields(existing)) {
                out[tsMs] = candidate
            }
        }
        return skipped
    }

    private fun parseActivityCsv(
        archive: ExportArchiveSource,
        path: String,
        out: MutableMap<String, ImportedDailyActivityRecord>
    ): Int {
        var skipped = 0
        forEachCsvRow(archive, path, onMalformed = { skipped++ }) { headers, fields ->
            val localDate = parseLocalDate(headers.getField(fields, "date", "day", "localdate"))
            if (localDate == null) {
                skipped++
                return@forEachCsvRow
            }
            val steps = parseNullableInt(headers.getField(fields, "steps", "step")) ?: 0
            val distance = parseNullableInt(headers.getField(fields, "distance", "dist"))
                ?.takeIf { it in 1..VendorSanityBounds.MAX_DAILY_DISTANCE_M }
            val calories = parseNullableDouble(headers.getField(fields, "calories", "calorie", "activecalories"))
                ?.roundToInt()
                ?.takeIf { it in 1..VendorSanityBounds.MAX_DAILY_ACTIVE_KCAL }
            val activeMin = parseNullableInt(headers.getField(fields, "activeminutes", "activetime", "runtime"))
                ?.takeIf { it in 1..VendorSanityBounds.MAX_DAILY_ACTIVE_MINUTES }

            if (steps < 0 || steps > VendorSanityBounds.MAX_DAILY_STEPS) {
                skipped++
                return@forEachCsvRow
            }
            if (steps == 0 && calories == null && distance == null) {
                return@forEachCsvRow
            }

            val candidate = ImportedDailyActivityRecord(
                localDate = localDate,
                steps = steps,
                distanceMeters = distance,
                activeKcal = calories,
                activeMinutes = activeMin,
                sourceVendor = vendor
            )
            val existing = out[localDate]
            if (existing == null || candidate.steps >= existing.steps) {
                out[localDate] = candidate
            }
        }
        return skipped
    }

    private fun parseSleepCsv(
        archive: ExportArchiveSource,
        path: String,
        zoneId: ZoneId,
        out: MutableMap<Pair<Long, Long>, ImportedSleepRecord>
    ): Int {
        var skipped = 0
        forEachCsvRow(archive, path, onMalformed = { skipped++ }) { headers, fields ->
            val rawDate = parseLocalDate(headers.getField(fields, "date", "day"))
            val parsedStart = parseTimestampMs(headers.getField(fields, "start", "starttime", "bedtime"), zoneId)
            val parsedStop = parseTimestampMs(headers.getField(fields, "stop", "stoptime", "endtime", "wakeuptime"), zoneId)

            // Main sleep date is derived from `stop` wake day first, falling back to `date`.
            val mainLocalDate = if (parsedStop != null) {
                Instant.ofEpochMilli(parsedStop).atZone(zoneId).toLocalDate().toString()
            } else {
                rawDate
            }

            val deep = (parseNullableInt(headers.getField(fields, "deepsleeptime", "deep", "deepsleep")) ?: 0)
                .coerceAtLeast(0)
            val light = (parseNullableInt(headers.getField(fields, "shallowsleeptime", "lightsleeptime", "light", "shallow")) ?: 0)
                .coerceAtLeast(0)
            val rem = (parseNullableInt(headers.getField(fields, "remtime", "rem", "remsleeptime")) ?: 0)
                .coerceAtLeast(0)
            val awake = (parseNullableInt(headers.getField(fields, "waketime", "awaketime", "awake")) ?: 0)
                .coerceAtLeast(0)
            val totalMinutes = deep + light + rem

            if (mainLocalDate != null && totalMinutes in 1..VendorSanityBounds.MAX_SLEEP_MINUTES) {
                val (startMs, endMs) = if (parsedStart != null && parsedStop != null && parsedStop > parsedStart) {
                    parsedStart to parsedStop
                } else {
                    // Deterministic non-zero midnight anchor per localDate to avoid (batch_id, 0, 0) collisions.
                    val midnightMs = LocalDate.parse(mainLocalDate).atStartOfDay(zoneId).toInstant().toEpochMilli()
                    val spanMin = (totalMinutes + awake).coerceAtLeast(1)
                    midnightMs to (midnightMs + spanMin * 60_000L)
                }
                val score = parseNullableInt(headers.getField(fields, "score", "sleepscore"))
                    ?.takeIf { it in VendorSanityBounds.SLEEP_SCORE }
                val rec = ImportedSleepRecord(
                    localDate = mainLocalDate,
                    startMs = startMs,
                    endMs = endMs,
                    isNap = false,
                    totalMinutes = totalMinutes,
                    deepMinutes = deep,
                    lightMinutes = light,
                    remMinutes = rem,
                    awakeMinutes = awake,
                    score = score,
                    sourceVendor = vendor
                )
                out[startMs to endMs] = rec
            }

            // Parse `naps` column (supports both plain integer minutes and JSON array formats).
            val rawNaps = headers.getField(fields, "naps", "nap")
            val fallbackNapDate = rawDate ?: mainLocalDate
            if (rawNaps != null && fallbackNapDate != null) {
                parseZeppNaps(rawNaps, fallbackNapDate, zoneId, out)
            }
        }
        return skipped
    }

    private fun parseZeppNaps(
        rawNaps: String,
        fallbackDate: String,
        zoneId: ZoneId,
        out: MutableMap<Pair<Long, Long>, ImportedSleepRecord>
    ) {
        val trimmed = rawNaps.trim()
        if (trimmed.startsWith("[")) {
            try {
                val arr = JSONArray(trimmed)
                var syntheticIndex = 0
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val startMs = parseTimestampMs(
                        item.opt("start")?.toString()
                            ?: item.opt("startTime")?.toString()
                            ?: item.opt("nap_start")?.toString()
                            ?: item.opt("start_time")?.toString(),
                        zoneId
                    )
                    val endMs = parseTimestampMs(
                        item.opt("stop")?.toString()
                            ?: item.opt("end")?.toString()
                            ?: item.opt("endTime")?.toString()
                            ?: item.opt("nap_stop")?.toString()
                            ?: item.opt("end_time")?.toString(),
                        zoneId
                    )
                    val explicitDur = item.optFlexInt("nap")
                        ?: item.optFlexInt("duration")
                        ?: item.optFlexInt("total")
                        ?: item.optFlexInt("minutes")
                    val durMin = when {
                        explicitDur != null && explicitDur in 1..360 -> explicitDur
                        startMs != null && endMs != null && endMs > startMs ->
                            ((endMs - startMs) / 60_000.0).roundToInt().takeIf { it in 1..360 }
                        else -> null
                    } ?: continue

                    val napDate = if (endMs != null) {
                        Instant.ofEpochMilli(endMs).atZone(zoneId).toLocalDate().toString()
                    } else {
                        fallbackDate
                    }
                    val (resolvedStart, resolvedEnd) = if (startMs != null && endMs != null && endMs > startMs) {
                        startMs to endMs
                    } else {
                        val baseNoon = LocalDate.parse(napDate).atTime(13, 0).atZone(zoneId).toInstant().toEpochMilli() +
                            syntheticIndex * 60_000L
                        syntheticIndex++
                        baseNoon to (baseNoon + durMin * 60_000L)
                    }
                    out[resolvedStart to resolvedEnd] = ImportedSleepRecord(
                        localDate = napDate,
                        startMs = resolvedStart,
                        endMs = resolvedEnd,
                        isNap = true,
                        totalMinutes = durMin,
                        deepMinutes = 0,
                        lightMinutes = durMin,
                        remMinutes = 0,
                        awakeMinutes = 0,
                        sourceVendor = vendor
                    )
                }
            } catch (_: Exception) {
                // Malformed naps JSON is safely ignored.
            }
            return
        }

        val napMinutes = parseNullableInt(trimmed)
        if (napMinutes != null && napMinutes in 1..360) {
            val startMs = LocalDate.parse(fallbackDate).atTime(13, 0).atZone(zoneId).toInstant().toEpochMilli()
            val endMs = startMs + napMinutes * 60_000L
            out[startMs to endMs] = ImportedSleepRecord(
                localDate = fallbackDate,
                startMs = startMs,
                endMs = endMs,
                isNap = true,
                totalMinutes = napMinutes,
                deepMinutes = 0,
                lightMinutes = napMinutes,
                remMinutes = 0,
                awakeMinutes = 0,
                sourceVendor = vendor
            )
        }
    }

    private fun parseHeartRateCsv(
        archive: ExportArchiveSource,
        path: String,
        zoneId: ZoneId,
        aggregator: StreamingVitalAggregator
    ): Int {
        var skipped = 0
        forEachCsvRow(archive, path, onMalformed = { skipped++ }) { headers, fields ->
            val hr = parseNullableInt(headers.getField(fields, "heartrate", "bpm", "hr", "value"))
            if (hr == null || hr !in VendorSanityBounds.HR_BPM) {
                skipped++
                return@forEachCsvRow
            }
            val dateCol = headers.getField(fields, "date")
            val timeCol = headers.getField(fields, "time")
            val tsCol = headers.getField(fields, "timestamp", "datetime")

            val tsMs = when {
                dateCol != null && timeCol != null && isClockTimeOnly(timeCol) -> {
                    parseTimestampMs("$dateCol $timeCol", zoneId)
                }
                tsCol != null -> parseTimestampMs(tsCol, zoneId)
                timeCol != null -> parseTimestampMs(timeCol, zoneId)
                dateCol != null -> parseTimestampMs(dateCol, zoneId)
                else -> null
            }
            if (tsMs == null) {
                skipped++
                return@forEachCsvRow
            }
            aggregator.add(ImportedVitalMetric.HEART_RATE, tsMs, hr, zoneId)
        }
        return skipped
    }

    private fun isClockTimeOnly(token: String): Boolean {
        if (token.length !in 4..8) return false
        return token.contains(':') && !token.contains('-') && !token.contains('/')
    }

    internal fun parseTimestampMs(raw: String?, zoneId: ZoneId): Long? {
        val token = cleanNullableToken(raw) ?: return null
        // 1. Numeric epoch (seconds or milliseconds)
        token.toLongOrNull()?.let { return VendorSanityBounds.normalizeEpochToMs(it) }
        if (token.all { it.isDigit() || it == '.' }) {
            token.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()?.let {
                return VendorSanityBounds.normalizeEpochToMs(it)
            }
        }

        val normalized = token.replace('/', '-')
        // 2. Offset / ISO-8601 formats
        val offsetFormatters = arrayOf(
            FMT_SPACE_OFFSET_NO_COLON,
            FMT_SPACE_OFFSET_COLON,
            FMT_ISO_OFFSET_NO_COLON
        )
        for (fmt in offsetFormatters) {
            try {
                val ms = OffsetDateTime.parse(normalized, fmt).toInstant().toEpochMilli()
                if (VendorSanityBounds.isValidEpochMs(ms)) return ms
            } catch (_: DateTimeParseException) {
            }
        }
        if (normalized.contains('T')) {
            try {
                val ms = Instant.parse(normalized).toEpochMilli()
                if (VendorSanityBounds.isValidEpochMs(ms)) return ms
            } catch (_: DateTimeParseException) {
            }
            try {
                val ms = OffsetDateTime.parse(normalized).toInstant().toEpochMilli()
                if (VendorSanityBounds.isValidEpochMs(ms)) return ms
            } catch (_: DateTimeParseException) {
            }
        }

        // 3. Local datetime without explicit offset
        val localFormatters = arrayOf(FMT_SPACE_SEC, FMT_SPACE_MIN, FMT_ISO_SEC, FMT_ISO_MIN)
        for (fmt in localFormatters) {
            try {
                val ldt = LocalDateTime.parse(normalized, fmt)
                val ms = ldt.atZone(zoneId).toInstant().toEpochMilli()
                if (VendorSanityBounds.isValidEpochMs(ms)) return ms
            } catch (_: DateTimeParseException) {
            }
        }
        return null
    }

    internal fun parseLocalDate(raw: String?): String? {
        val token = cleanNullableToken(raw) ?: return null
        val cleaned = token.replace('/', '-').substringBefore(' ').substringBefore('T')
        try {
            return LocalDate.parse(cleaned).toString()
        } catch (_: DateTimeParseException) {
        }
        if (cleaned.length == 8 && cleaned.all { it.isDigit() }) {
            try {
                return LocalDate.parse(cleaned, FMT_COMPACT_DATE).toString()
            } catch (_: DateTimeParseException) {
            }
        }
        return null
    }
}

private fun countWeightNonNullFields(r: ImportedWeightRecord): Int {
    var count = 0
    if (r.bodyFatPct != null) count++
    if (r.muscleMassKg != null) count++
    if (r.waterPct != null) count++
    if (r.boneMassKg != null) count++
    if (r.visceralFat != null) count++
    if (r.bmrKcal != null) count++
    if (r.bmi != null) count++
    return count
}

// =================================================================================================
// 2. Mi Fitness (Xiaomi Health) Export Parser
// =================================================================================================

object MiFitnessExportParser : VendorExportParser {
    override val vendor: ExportVendor = ExportVendor.MI_FITNESS

    private data class LowFreqDedupKey(
        val sid: String,
        val key: String,
        val timeSec: Long
    )

    private data class TimestampedJsonRow(
        val sid: String,
        val key: String,
        val rowTimeSec: Long,
        val updateTime: Long,
        val valueJson: JSONObject
    )

    private class DayActivityAcc {
        val stepsMax = IntArray(1440)
        var distMax: IntArray? = null
        var explicitCalMax: DoubleArray? = null
        var fallbackCalMax: DoubleArray? = null
        var hasExplicitCalories: Boolean = false

        fun addSteps(minuteOfDay: Int, steps: Int, distance: Int?, fallbackCalories: Double?) {
            if (steps > stepsMax[minuteOfDay]) {
                stepsMax[minuteOfDay] = steps
            }
            if (distance != null && distance > 0) {
                val arr = distMax ?: IntArray(1440).also { distMax = it }
                if (distance > arr[minuteOfDay]) arr[minuteOfDay] = distance
            }
            if (fallbackCalories != null && fallbackCalories > 0.0) {
                val arr = fallbackCalMax ?: DoubleArray(1440).also { fallbackCalMax = it }
                if (fallbackCalories > arr[minuteOfDay]) arr[minuteOfDay] = fallbackCalories
            }
        }

        fun addExplicitCalories(minuteOfDay: Int, calories: Double) {
            if (calories <= 0.0) return
            hasExplicitCalories = true
            val arr = explicitCalMax ?: DoubleArray(1440).also { explicitCalMax = it }
            if (calories > arr[minuteOfDay]) arr[minuteOfDay] = calories
        }
    }

    private data class AggDayFallback(
        var steps: Int = 0,
        var distance: Int = 0,
        var calories: Double = 0.0,
        var activeMinutes: Int = 0
    )

    private data class RawSleepItem(
        val startMs: Long,
        val endMs: Long,
        val rawState: Int
    )

    private data class RawSleepSegment(
        val sourceKey: String,
        val localDate: String,
        val startMs: Long,
        val endMs: Long,
        val summaryDeep: Int?,
        val summaryLight: Int?,
        val summaryRem: Int?,
        val summaryAwake: Int?,
        val explicitDuration: Int?,
        val awakeCount: Int?,
        val score: Int?,
        val items: List<RawSleepItem>
    )

    override fun parse(
        archive: ExportArchiveSource,
        sink: ParsedRecordSink,
        defaultZone: ZoneId
    ): VendorParseReport {
        val entries = archive.listEntries()
            .filter { !it.isDirectory && !VendorExportArchiveOpener.isMacOsMetadataPath(it.normalizedPath) }
            .sortedBy { it.normalizedPath }

        val fitnessFiles = entries.filter {
            it.normalizedPath.substringAfterLast('/').lowercase(Locale.ROOT)
                .endsWith("hlth_center_fitness_data.csv")
        }
        val aggregatedFiles = entries.filter {
            it.normalizedPath.substringAfterLast('/').lowercase(Locale.ROOT)
                .endsWith("hlth_center_aggregated_fitness_data.csv")
        }

        val detectedFiles = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        var skippedMalformed = 0

        val vitalAggregator = StreamingVitalAggregator()
        val fineActivityByDay = HashMap<String, DayActivityAcc>()

        // Scoped UpdateTime deduplication ONLY for low-frequency records (weight, sleep, resting_heart_rate).
        // High-frequency streams (heart_rate / spo2 / stress) stream directly into StreamingVitalAggregator's BitSet(1440).
        val dedupWeights = HashMap<LowFreqDedupKey, TimestampedJsonRow>()
        val dedupRhr = HashMap<LowFreqDedupKey, TimestampedJsonRow>()
        val dedupSleeps = HashMap<LowFreqDedupKey, TimestampedJsonRow>()

        for (entry in fitnessFiles) {
            detectedFiles.add(entry.normalizedPath)
            skippedMalformed += parseFitnessCsv(
                archive = archive,
                path = entry.normalizedPath,
                defaultZone = defaultZone,
                vitalAggregator = vitalAggregator,
                fineActivityByDay = fineActivityByDay,
                dedupWeights = dedupWeights,
                dedupRhr = dedupRhr,
                dedupSleeps = dedupSleeps
            )
        }

        // Emit fine-grained daily activity first.
        val fineDates = HashSet<String>(fineActivityByDay.size * 2)
        for (date in fineActivityByDay.keys.sorted()) {
            val acc = fineActivityByDay[date] ?: continue
            var totalSteps = 0
            var activeMinutes = 0
            for (m in 0 until 1440) {
                val s = acc.stepsMax[m]
                if (s > 0) {
                    totalSteps += s
                    activeMinutes++
                }
            }
            val totalDist = acc.distMax?.sum()?.takeIf { it in 1..VendorSanityBounds.MAX_DAILY_DISTANCE_M }
            val calSumDouble = if (acc.hasExplicitCalories) {
                acc.explicitCalMax?.sum() ?: 0.0
            } else {
                acc.fallbackCalMax?.sum() ?: 0.0
            }
            val activeKcal = calSumDouble.roundToInt().takeIf { it in 1..VendorSanityBounds.MAX_DAILY_ACTIVE_KCAL }
            if (totalSteps > VendorSanityBounds.MAX_DAILY_STEPS) continue
            if (totalSteps == 0 && activeKcal == null && totalDist == null) continue
            fineDates.add(date)
            sink.onDailyActivity(
                ImportedDailyActivityRecord(
                    localDate = date,
                    steps = totalSteps,
                    distanceMeters = totalDist,
                    activeKcal = activeKcal,
                    activeMinutes = activeMinutes.takeIf { it > 0 },
                    sourceVendor = vendor
                )
            )
        }

        // Aggregated CSV fallback ONLY for `tag == "daily_report"` and ONLY for dates absent from fine-grained activity.
        if (aggregatedFiles.isNotEmpty()) {
            val aggFallbackByDay = HashMap<String, AggDayFallback>()
            for (entry in aggregatedFiles) {
                detectedFiles.add(entry.normalizedPath)
                skippedMalformed += parseAggregatedCsv(
                    archive = archive,
                    path = entry.normalizedPath,
                    defaultZone = defaultZone,
                    out = aggFallbackByDay
                )
            }
            for (date in aggFallbackByDay.keys.sorted()) {
                if (date in fineDates) continue
                val agg = aggFallbackByDay[date] ?: continue
                if (agg.steps > VendorSanityBounds.MAX_DAILY_STEPS) continue
                val kcal = agg.calories.roundToInt().takeIf { it in 1..VendorSanityBounds.MAX_DAILY_ACTIVE_KCAL }
                val dist = agg.distance.takeIf { it in 1..VendorSanityBounds.MAX_DAILY_DISTANCE_M }
                val actMin = agg.activeMinutes.takeIf { it in 1..VendorSanityBounds.MAX_DAILY_ACTIVE_MINUTES }
                if (agg.steps == 0 && kcal == null && dist == null) continue
                sink.onDailyActivity(
                    ImportedDailyActivityRecord(
                        localDate = date,
                        steps = agg.steps,
                        distanceMeters = dist,
                        activeKcal = kcal,
                        activeMinutes = actMin,
                        sourceVendor = vendor
                    )
                )
            }
        }

        // Process deduplicated resting heart rate into StreamingVitalAggregator.
        for (row in dedupRhr.values) {
            val bpm = row.valueJson.firstFlexDouble("bpm", "hr", "resting_hr")?.roundToInt() ?: continue
            val tsMs = resolveMiTimestampMs(row.valueJson, row.rowTimeSec) ?: continue
            val zone = resolveQuarterHourZone(row.valueJson.optFlexInt("timezone"), defaultZone)
            vitalAggregator.add(ImportedVitalMetric.RESTING_HR, tsMs, bpm, zone)
        }
        vitalAggregator.flushTo(sink, vendor)

        // Process deduplicated weights.
        val weightsByTs = LinkedHashMap<Long, Pair<Long, ImportedWeightRecord>>()
        for (row in dedupWeights.values) {
            val rec = parseMiWeight(row.valueJson, row.rowTimeSec) ?: continue
            val existing = weightsByTs[rec.timestampMs]
            if (existing == null || row.updateTime >= existing.first) {
                weightsByTs[rec.timestampMs] = row.updateTime to rec
            }
        }
        weightsByTs.values.map { it.second }.sortedBy { it.timestampMs }.forEach { sink.onWeight(it) }

        // Process deduplicated sleep rows with state 2/3 self-calibration + overlap deduplication.
        val sleepRecords = buildMiSleepRecords(dedupSleeps.values, defaultZone)
        sleepRecords.forEach { sink.onSleep(it) }

        return VendorParseReport(
            vendor = vendor,
            detectedFiles = detectedFiles,
            warnings = warnings,
            skippedMalformedRows = skippedMalformed
        )
    }

    private fun parseFitnessCsv(
        archive: ExportArchiveSource,
        path: String,
        defaultZone: ZoneId,
        vitalAggregator: StreamingVitalAggregator,
        fineActivityByDay: MutableMap<String, DayActivityAcc>,
        dedupWeights: MutableMap<LowFreqDedupKey, TimestampedJsonRow>,
        dedupRhr: MutableMap<LowFreqDedupKey, TimestampedJsonRow>,
        dedupSleeps: MutableMap<LowFreqDedupKey, TimestampedJsonRow>
    ): Int {
        var skipped = 0
        archive.openEntry(path).use { stream ->
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 64 * 1024).use { reader ->
                var colSid = -1
                var colKey = -1
                var colTime = -1
                var colValue = -1
                var colUpdateTime = -1
                var hasHeader = false
                var lineNum = 0

                while (true) {
                    val rawLine = reader.readLine() ?: break
                    lineNum++
                    val line = if (lineNum == 1) VendorCsvReader.stripBom(rawLine) else rawLine
                    if (line.isBlank()) continue
                    val fields = VendorCsvReader.parseLineWithNaiveUnwrap(line)
                    if (fields == null) {
                        if (hasHeader) skipped++
                        continue
                    }
                    if (!hasHeader) {
                        fields.forEachIndexed { idx, col ->
                            when (VendorCsvReader.normalizeHeaderName(col)) {
                                "sid" -> colSid = idx
                                "key" -> colKey = idx
                                "time" -> colTime = idx
                                "value" -> colValue = idx
                                "updatetime", "uptimedata" -> if (colUpdateTime < 0) colUpdateTime = idx
                            }
                        }
                        hasHeader = true
                        continue
                    }

                    val key = if (colKey in fields.indices) fields[colKey].trim().lowercase(Locale.ROOT) else ""
                    if (key.isEmpty()) {
                        skipped++
                        continue
                    }
                    val rowTimeSec = if (colTime in fields.indices) parseNullableLong(fields[colTime]) else null
                    val rawVal = if (colValue in fields.indices) fields[colValue] else null
                    val valueJson = parseLenientJsonObject(rawVal)
                    if (valueJson == null) {
                        skipped++
                        continue
                    }
                    val sid = if (colSid in fields.indices) fields[colSid].trim() else ""
                    val updateTime = if (colUpdateTime in fields.indices) {
                        parseNullableLong(fields[colUpdateTime]) ?: 0L
                    } else {
                        0L
                    }

                    when (key) {
                        "heart_rate", "single_heart_rate" -> {
                            val bpm = valueJson.firstFlexDouble("bpm", "hr")?.roundToInt()
                            if (bpm != null && bpm > 0) {
                                val tsMs = resolveMiTimestampMs(valueJson, rowTimeSec)
                                if (tsMs != null) {
                                    val zone = resolveQuarterHourZone(valueJson.optFlexInt("timezone"), defaultZone)
                                    vitalAggregator.add(ImportedVitalMetric.HEART_RATE, tsMs, bpm, zone)
                                }
                            }
                        }
                        "spo2" -> {
                            val spo2 = valueJson.firstFlexDouble("spo2", "blood_oxygen")?.roundToInt()
                            if (spo2 != null && spo2 > 0) {
                                val tsMs = resolveMiTimestampMs(valueJson, rowTimeSec)
                                if (tsMs != null) {
                                    val zone = resolveQuarterHourZone(valueJson.optFlexInt("timezone"), defaultZone)
                                    vitalAggregator.add(ImportedVitalMetric.SPO2, tsMs, spo2, zone)
                                }
                            }
                        }
                        "stress" -> {
                            val stress = valueJson.firstFlexDouble("stress", "score")?.roundToInt()
                            if (stress != null && stress > 0) {
                                val tsMs = resolveMiTimestampMs(valueJson, rowTimeSec)
                                if (tsMs != null) {
                                    val zone = resolveQuarterHourZone(valueJson.optFlexInt("timezone"), defaultZone)
                                    vitalAggregator.add(ImportedVitalMetric.STRESS, tsMs, stress, zone)
                                }
                            }
                        }
                        "steps" -> {
                            val steps = valueJson.optFlexDouble("steps")?.roundToInt() ?: 0
                            val distance = valueJson.optFlexDouble("distance")?.roundToInt()
                            val fallbackCal = valueJson.optFlexDouble("calories")
                            if (steps > 0 || (distance != null && distance > 0) || (fallbackCal != null && fallbackCal > 0.0)) {
                                val tsMs = resolveMiTimestampMs(valueJson, rowTimeSec)
                                if (tsMs != null) {
                                    val zone = resolveQuarterHourZone(valueJson.optFlexInt("timezone"), defaultZone)
                                    val zdt = Instant.ofEpochMilli(tsMs).atZone(zone)
                                    val day = zdt.toLocalDate().toString()
                                    val minuteOfDay = (zdt.hour * 60 + zdt.minute).coerceIn(0, 1439)
                                    val acc = fineActivityByDay.getOrPut(day) { DayActivityAcc() }
                                    acc.addSteps(minuteOfDay, steps.coerceAtLeast(0), distance, fallbackCal)
                                }
                            }
                        }
                        "calories" -> {
                            val cal = valueJson.optFlexDouble("calories")
                            if (cal != null && cal > 0.0) {
                                val tsMs = resolveMiTimestampMs(valueJson, rowTimeSec)
                                if (tsMs != null) {
                                    val zone = resolveQuarterHourZone(valueJson.optFlexInt("timezone"), defaultZone)
                                    val zdt = Instant.ofEpochMilli(tsMs).atZone(zone)
                                    val day = zdt.toLocalDate().toString()
                                    val minuteOfDay = (zdt.hour * 60 + zdt.minute).coerceIn(0, 1439)
                                    val acc = fineActivityByDay.getOrPut(day) { DayActivityAcc() }
                                    acc.addExplicitCalories(minuteOfDay, cal)
                                }
                            }
                        }
                        "weight" -> {
                            val dedupTime = rowTimeSec ?: valueJson.firstFlexLong("time", "date_time") ?: continue
                            putMaxUpdateTime(dedupWeights, LowFreqDedupKey(sid, key, dedupTime), TimestampedJsonRow(sid, key, dedupTime, updateTime, valueJson))
                        }
                        "resting_heart_rate" -> {
                            val dedupTime = rowTimeSec ?: valueJson.firstFlexLong("date_time", "time") ?: continue
                            putMaxUpdateTime(dedupRhr, LowFreqDedupKey(sid, key, dedupTime), TimestampedJsonRow(sid, key, dedupTime, updateTime, valueJson))
                        }
                        "sleep", "watch_night_sleep", "watch_daytime_sleep" -> {
                            val dedupTime = rowTimeSec ?: valueJson.firstFlexLong("bedtime", "time") ?: continue
                            putMaxUpdateTime(dedupSleeps, LowFreqDedupKey(sid, key, dedupTime), TimestampedJsonRow(sid, key, dedupTime, updateTime, valueJson))
                        }
                    }
                }
            }
        }
        return skipped
    }

    private fun putMaxUpdateTime(
        map: MutableMap<LowFreqDedupKey, TimestampedJsonRow>,
        dedupKey: LowFreqDedupKey,
        candidate: TimestampedJsonRow
    ) {
        val existing = map[dedupKey]
        if (existing == null || candidate.updateTime >= existing.updateTime) {
            map[dedupKey] = candidate
        }
    }

    private fun parseAggregatedCsv(
        archive: ExportArchiveSource,
        path: String,
        defaultZone: ZoneId,
        out: MutableMap<String, AggDayFallback>
    ): Int {
        var skipped = 0
        archive.openEntry(path).use { stream ->
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 64 * 1024).use { reader ->
                var colTag = -1
                var colKey = -1
                var colTime = -1
                var colValue = -1
                var hasHeader = false
                var lineNum = 0

                while (true) {
                    val rawLine = reader.readLine() ?: break
                    lineNum++
                    val line = if (lineNum == 1) VendorCsvReader.stripBom(rawLine) else rawLine
                    if (line.isBlank()) continue
                    val fields = VendorCsvReader.parseLineWithNaiveUnwrap(line)
                    if (fields == null) {
                        if (hasHeader) skipped++
                        continue
                    }
                    if (!hasHeader) {
                        fields.forEachIndexed { idx, col ->
                            when (VendorCsvReader.normalizeHeaderName(col)) {
                                "tag" -> colTag = idx
                                "key" -> colKey = idx
                                "time" -> colTime = idx
                                "value" -> colValue = idx
                            }
                        }
                        hasHeader = true
                        continue
                    }

                    val tag = if (colTag in fields.indices) fields[colTag].trim() else ""
                    if (!tag.equals("daily_report", ignoreCase = true)) {
                        continue
                    }
                    val key = if (colKey in fields.indices) fields[colKey].trim().lowercase(Locale.ROOT) else ""
                    if (key != "steps" && key != "calories") continue
                    val rowTimeSec = if (colTime in fields.indices) parseNullableLong(fields[colTime]) else null
                    val valueJson = parseLenientJsonObject(if (colValue in fields.indices) fields[colValue] else null)
                    if (valueJson == null) {
                        skipped++
                        continue
                    }
                    val tsMs = resolveMiTimestampMs(valueJson, rowTimeSec) ?: continue
                    val zone = resolveQuarterHourZone(valueJson.optFlexInt("timezone"), defaultZone)
                    val localDate = Instant.ofEpochMilli(tsMs).atZone(zone).toLocalDate().toString()
                    val acc = out.getOrPut(localDate) { AggDayFallback() }

                    when (key) {
                        "steps" -> {
                            val steps = valueJson.optFlexDouble("steps")?.roundToInt() ?: 0
                            val dist = valueJson.optFlexDouble("distance")?.roundToInt() ?: 0
                            val cal = valueJson.optFlexDouble("calories") ?: 0.0
                            val activeMin = valueJson.firstFlexDouble("active_time", "duration")?.roundToInt() ?: 0
                            if (steps > acc.steps) acc.steps = steps
                            if (dist > acc.distance) acc.distance = dist
                            if (cal > acc.calories) acc.calories = cal
                            if (activeMin > acc.activeMinutes) acc.activeMinutes = activeMin
                        }
                        "calories" -> {
                            val cal = valueJson.optFlexDouble("calories") ?: 0.0
                            if (cal > acc.calories) acc.calories = cal
                        }
                    }
                }
            }
        }
        return skipped
    }

    private fun parseMiWeight(valueJson: JSONObject, rowTimeSec: Long): ImportedWeightRecord? {
        val weightKg = VendorSanityBounds.validWeightKgOrNull(valueJson.optFlexFloat("weight")) ?: return null
        val tsMs = resolveMiTimestampMs(valueJson, rowTimeSec) ?: return null
        val bodyFatPct = VendorSanityBounds.validBodyFatPctOrNull(
            valueJson.firstFlexDouble("body_fat_rate", "body_fat", "fat_rate")?.toFloat()
        )
        val muscleRateKg = valueJson.optFlexDouble("muscle_rate")
            ?.takeIf { it in 10.0..90.0 }
            ?.let { (weightKg * it / 100.0).toFloat() }
        val muscleMassKg = VendorSanityBounds.validMuscleMassKgOrNull(
            valueJson.firstFlexDouble("muscle_mass", "muscle")?.toFloat() ?: muscleRateKg,
            weightKg
        )
        val waterPct = VendorSanityBounds.validWaterPctOrNull(
            valueJson.firstFlexDouble("water_rate", "moisture", "body_water_rate")?.toFloat()
        )
        val boneMassKg = VendorSanityBounds.validBoneMassKgOrNull(
            valueJson.firstFlexDouble("bone_mass", "bone_salt")?.toFloat()
        )
        val visceralFat = VendorSanityBounds.validVisceralFatOrNull(
            valueJson.firstFlexDouble("visceral_fat", "visceral_fat_level")?.toFloat()
        )
        val bmrKcal = VendorSanityBounds.validBmrKcalOrNull(
            valueJson.firstFlexDouble("bmr", "basal_metabolism")?.roundToInt()
        )
        val bmi = VendorSanityBounds.validBmiOrNull(valueJson.optFlexFloat("bmi"))
        return ImportedWeightRecord(
            timestampMs = tsMs,
            weightKg = weightKg,
            bodyFatPct = bodyFatPct,
            muscleMassKg = muscleMassKg,
            waterPct = waterPct,
            boneMassKg = boneMassKg,
            visceralFat = visceralFat,
            bmrKcal = bmrKcal,
            bmi = bmi,
            sourceVendor = vendor
        )
    }

    private fun buildMiSleepRecords(
        rows: Collection<TimestampedJsonRow>,
        defaultZone: ZoneId
    ): List<ImportedSleepRecord> {
        val rawSegments = ArrayList<RawSleepSegment>()
        for (row in rows) {
            val topJson = row.valueJson
            val topScore = topJson.optFlexInt("sleep_score")?.takeIf { it in VendorSanityBounds.SLEEP_SCORE }
            val topTz = topJson.optFlexInt("timezone")
            val segArray = topJson.optJSONArray("segment_details")
            if (segArray != null && segArray.length() > 0) {
                for (i in 0 until segArray.length()) {
                    val segObj = segArray.optJSONObject(i) ?: continue
                    val inheritedScore = if (segArray.length() == 1) topScore else null
                    extractMiSleepSegment(row.key, segObj, inheritedScore, topTz, defaultZone)?.let {
                        rawSegments.add(it)
                    }
                }
            } else {
                extractMiSleepSegment(row.key, topJson, topScore, topTz, defaultZone)?.let {
                    rawSegments.add(it)
                }
            }
        }
        if (rawSegments.isEmpty()) return emptyList()

        // Self-calibrate state 2 vs 3 mapping across all nights carrying both items[] and summary durations.
        // Official Mi Fitness CSV uses 2=deep, 3=light; some historical exports invert them (2=light, 3=deep).
        var errStandard = 0.0
        var errSwapped = 0.0
        for (seg in rawSegments) {
            val sumDeep = seg.summaryDeep ?: continue
            val sumLight = seg.summaryLight ?: continue
            if (sumDeep == 0 && sumLight == 0) continue
            if (seg.items.isEmpty()) continue
            var minState2 = 0.0
            var minState3 = 0.0
            var saw2Or3 = false
            for (it in seg.items) {
                val durMin = (it.endMs - it.startMs) / 60_000.0
                if (it.rawState == 2) {
                    minState2 += durMin
                    saw2Or3 = true
                } else if (it.rawState == 3) {
                    minState3 += durMin
                    saw2Or3 = true
                }
            }
            if (!saw2Or3) continue
            errStandard += abs(minState2 - sumDeep) + abs(minState3 - sumLight)
            errSwapped += abs(minState3 - sumDeep) + abs(minState2 - sumLight)
        }
        // Tie defaults to official CSV mapping (2=deep, 3=light).
        val state2IsLight = errSwapped < errStandard

        data class BuiltSegment(
            val sourceKey: String,
            val record: ImportedSleepRecord
        )

        val built = ArrayList<BuiltSegment>(rawSegments.size)
        for (seg in rawSegments) {
            val stages = ArrayList<ImportedSleepStage>(seg.items.size.coerceAtMost(VendorSanityBounds.MAX_SLEEP_STAGES_PER_SESSION))
            var itemDeepMs = 0L
            var itemLightMs = 0L
            var itemRemMs = 0L
            var itemAwakeMs = 0L
            var itemAwakeRuns = 0

            for (item in seg.items) {
                val stageName = when (item.rawState) {
                    2 -> if (state2IsLight) ImportedSleepStage.STAGE_LIGHT else ImportedSleepStage.STAGE_DEEP
                    3 -> if (state2IsLight) ImportedSleepStage.STAGE_DEEP else ImportedSleepStage.STAGE_LIGHT
                    4 -> ImportedSleepStage.STAGE_REM
                    5 -> ImportedSleepStage.STAGE_AWAKE
                    else -> null
                } ?: continue
                val durMs = item.endMs - item.startMs
                when (stageName) {
                    ImportedSleepStage.STAGE_DEEP -> itemDeepMs += durMs
                    ImportedSleepStage.STAGE_LIGHT -> itemLightMs += durMs
                    ImportedSleepStage.STAGE_REM -> itemRemMs += durMs
                    ImportedSleepStage.STAGE_AWAKE -> {
                        itemAwakeMs += durMs
                        itemAwakeRuns++
                    }
                }
                if (stages.size < VendorSanityBounds.MAX_SLEEP_STAGES_PER_SESSION) {
                    stages.add(ImportedSleepStage(stageName, item.startMs, item.endMs))
                }
            }

            val nightSpanMin = ((seg.endMs - seg.startMs) / 60_000L).toInt().coerceAtLeast(1)
            val sDeep = seg.summaryDeep?.takeIf { it in 0..(nightSpanMin + 5) }
            val sLight = seg.summaryLight?.takeIf { it in 0..(nightSpanMin + 5) }
            val sRem = seg.summaryRem?.takeIf { it in 0..(nightSpanMin + 5) }
            val sAwake = seg.summaryAwake?.takeIf { it in 0..(nightSpanMin + 5) }
            val summarySleepSum = (sDeep ?: 0) + (sLight ?: 0) + (sRem ?: 0)
            val useSummary = summarySleepSum > 0 && summarySleepSum <= nightSpanMin + 15

            var deepMin: Int
            var lightMin: Int
            var remMin: Int
            var awakeMin: Int

            if (useSummary) {
                deepMin = sDeep ?: 0
                lightMin = sLight ?: 0
                remMin = sRem ?: 0
                awakeMin = sAwake ?: (itemAwakeMs / 60_000.0).roundToInt()
            } else if (itemDeepMs + itemLightMs + itemRemMs > 0L) {
                deepMin = (itemDeepMs / 60_000.0).roundToInt()
                lightMin = (itemLightMs / 60_000.0).roundToInt()
                remMin = (itemRemMs / 60_000.0).roundToInt()
                awakeMin = (itemAwakeMs / 60_000.0).roundToInt()
            } else {
                val fallbackDur = seg.explicitDuration?.takeIf { it in 1..(nightSpanMin + 5) } ?: 0
                deepMin = 0
                lightMin = fallbackDur
                remMin = 0
                awakeMin = sAwake ?: 0
            }

            val totalMin = deepMin + lightMin + remMin
            if (totalMin <= 0 || totalMin > VendorSanityBounds.MAX_SLEEP_MINUTES) continue

            val awakeCount = seg.awakeCount?.takeIf { it >= 0 }
                ?: itemAwakeRuns.takeIf { it > 0 }

            built.add(
                BuiltSegment(
                    sourceKey = seg.sourceKey,
                    record = ImportedSleepRecord(
                        localDate = seg.localDate,
                        startMs = seg.startMs,
                        endMs = seg.endMs,
                        isNap = seg.sourceKey == "watch_daytime_sleep",
                        totalMinutes = totalMin,
                        deepMinutes = deepMin,
                        lightMinutes = lightMin,
                        remMinutes = remMin,
                        awakeMinutes = awakeMin,
                        awakeCount = awakeCount,
                        score = seg.score,
                        stages = stages,
                        sourceVendor = vendor
                    )
                )
            )
        }

        // Deduplicate overlapping segments (>= 50% overlap of the shorter segment), keeping the richer record.
        built.sortWith(compareBy<BuiltSegment> { it.record.startMs }.thenByDescending { richnessScore(it.record, it.sourceKey) })
        val deduped = ArrayList<BuiltSegment>(built.size)
        for (cand in built) {
            var mergedIntoIdx = -1
            for (i in deduped.indices) {
                val existing = deduped[i]
                if (overlapsAtLeastHalf(existing.record.startMs, existing.record.endMs, cand.record.startMs, cand.record.endMs)) {
                    mergedIntoIdx = i
                    break
                }
            }
            if (mergedIntoIdx < 0) {
                deduped.add(cand)
            } else {
                val existing = deduped[mergedIntoIdx]
                val winner = if (richnessScore(cand.record, cand.sourceKey) > richnessScore(existing.record, existing.sourceKey)) {
                    cand.copy(
                        record = cand.record.copy(
                            score = cand.record.score ?: existing.record.score,
                            awakeCount = cand.record.awakeCount ?: existing.record.awakeCount
                        )
                    )
                } else {
                    existing.copy(
                        record = existing.record.copy(
                            score = existing.record.score ?: cand.record.score,
                            awakeCount = existing.record.awakeCount ?: cand.record.awakeCount
                        )
                    )
                }
                deduped[mergedIntoIdx] = winner
            }
        }

        // Finalize isNap per localDate: daytime sleep key OR (< 180 min AND shorter than longest sleep that day).
        val maxTotalByDate = HashMap<String, Int>()
        for (b in deduped) {
            val prev = maxTotalByDate[b.record.localDate] ?: 0
            if (b.record.totalMinutes > prev) maxTotalByDate[b.record.localDate] = b.record.totalMinutes
        }

        return deduped
            .map { b ->
                val maxForDay = maxTotalByDate[b.record.localDate] ?: b.record.totalMinutes
                val isNap = b.sourceKey == "watch_daytime_sleep" ||
                    (b.record.totalMinutes < 180 && b.record.totalMinutes < maxForDay)
                b.record.copy(isNap = isNap)
            }
            .sortedWith(compareBy<ImportedSleepRecord> { it.localDate }.thenBy { it.startMs })
    }

    private fun extractMiSleepSegment(
        sourceKey: String,
        obj: JSONObject,
        inheritedScore: Int?,
        inheritedTz: Int?,
        defaultZone: ZoneId
    ): RawSleepSegment? {
        val startMs = VendorSanityBounds.normalizeEpochToMs(obj.firstFlexLong("bedtime", "start_time")) ?: return null
        val endMs = VendorSanityBounds.normalizeEpochToMs(obj.firstFlexLong("wake_up_time", "end_time")) ?: return null
        if (endMs <= startMs) return null

        val tz = obj.optFlexInt("timezone") ?: inheritedTz
        val zone = resolveQuarterHourZone(tz, defaultZone)
        val localDate = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDate().toString()

        val score = (obj.optFlexInt("sleep_score") ?: inheritedScore)
            ?.takeIf { it in VendorSanityBounds.SLEEP_SCORE }

        val itemsArr = obj.optJSONArray("items")
        val items = if (itemsArr != null && itemsArr.length() > 0) {
            val list = ArrayList<RawSleepItem>(itemsArr.length())
            for (i in 0 until itemsArr.length()) {
                val itObj = itemsArr.optJSONObject(i) ?: continue
                val ps = VendorSanityBounds.normalizeEpochToMs(itObj.optFlexLong("start_time")) ?: continue
                val pe = VendorSanityBounds.normalizeEpochToMs(itObj.optFlexLong("end_time")) ?: continue
                val st = itObj.optFlexInt("state") ?: continue
                if (pe > ps) {
                    list.add(RawSleepItem(ps, pe, st))
                }
            }
            list.sortBy { it.startMs }
            list
        } else {
            emptyList()
        }

        return RawSleepSegment(
            sourceKey = sourceKey,
            localDate = localDate,
            startMs = startMs,
            endMs = endMs,
            summaryDeep = obj.optFlexInt("sleep_deep_duration")?.takeIf { it >= 0 },
            summaryLight = obj.optFlexInt("sleep_light_duration")?.takeIf { it >= 0 },
            summaryRem = obj.optFlexInt("sleep_rem_duration")?.takeIf { it >= 0 },
            summaryAwake = obj.optFlexInt("sleep_awake_duration")?.takeIf { it >= 0 },
            explicitDuration = obj.firstFlexDouble("duration", "total_duration")?.roundToInt()?.takeIf { it > 0 },
            awakeCount = obj.optFlexInt("awake_count")?.takeIf { it >= 0 },
            score = score,
            items = items
        )
    }

    private fun overlapsAtLeastHalf(s1: Long, e1: Long, s2: Long, e2: Long): Boolean {
        val overlap = minOf(e1, e2) - maxOf(s1, s2)
        if (overlap <= 0L) return false
        val shorter = minOf(e1 - s1, e2 - s2).coerceAtLeast(1L)
        return overlap * 2L >= shorter
    }

    private fun richnessScore(rec: ImportedSleepRecord, sourceKey: String): Int {
        var score = 0
        if (rec.stages.isNotEmpty()) score += 100 + rec.stages.size.coerceAtMost(50)
        if (rec.score != null) score += 10
        if (rec.deepMinutes > 0 || rec.remMinutes > 0) score += 5
        if (rec.awakeCount != null) score += 2
        if (sourceKey == "sleep") score += 1
        return score
    }

    internal fun resolveQuarterHourZone(quarterHours: Int?, defaultZone: ZoneId): ZoneId {
        if (quarterHours == null || quarterHours !in VendorSanityBounds.QUARTER_HOUR_TZ_RANGE) {
            return defaultZone
        }
        return ZoneOffset.ofTotalSeconds(quarterHours * 15 * 60)
    }

    private fun resolveMiTimestampMs(valueJson: JSONObject, rowTimeSec: Long?): Long? {
        VendorSanityBounds.normalizeEpochToMs(valueJson.optFlexLong("time"))?.let { return it }
        VendorSanityBounds.normalizeEpochToMs(valueJson.optFlexLong("date_time"))?.let { return it }
        VendorSanityBounds.normalizeEpochToMs(rowTimeSec)?.let { return it }
        return null
    }
}

// =================================================================================================
// 3. Huawei / Honor Health Export Parser (experimental = true)
// =================================================================================================

object HuaweiHealthExportParser : VendorExportParser {
    override val vendor: ExportVendor = ExportVendor.HUAWEI_HEALTH

    private const val SLEEP_CODE_DEEP: Byte = 1
    private const val SLEEP_CODE_LIGHT: Byte = 2
    private const val SLEEP_CODE_REM: Byte = 3
    private const val SLEEP_CODE_WAKE: Byte = 4
    private const val SLEEP_CODE_BED: Byte = 5
    private const val SLEEP_CODE_NOON: Byte = 6
    private const val SLEEP_SESSION_GAP_MS: Long = 45L * 60L * 1000L

    private class MinuteMetricMax(
        var steps: Int = 0,
        var distance: Int = 0,
        var calorieMilli: Long = 0L
    )

    private class RawSamplePoint(
        val key: String,
        val startTime: Long?,
        val endTime: Long?,
        val valueRaw: String?,
        val valueObj: JSONObject?
    )

    /**
     * Compact primitive-array buffer for Huawei `PROFESSIONAL_SLEEP_*` intervals.
     * Avoids allocating per-interval objects across multi-year exports.
     */
    private class HuaweiSleepIntervalBuffer(initialCapacity: Int = 1024) {
        var size: Int = 0
            private set
        var starts = LongArray(initialCapacity)
            private set
        var ends = LongArray(initialCapacity)
            private set
        var codes = ByteArray(initialCapacity)
            private set
        var offsets = IntArray(initialCapacity)
            private set

        fun add(startMs: Long, endMs: Long, code: Byte, offsetSec: Int) {
            if (size == starts.size) {
                val nextCap = starts.size * 2
                starts = starts.copyOf(nextCap)
                ends = ends.copyOf(nextCap)
                codes = codes.copyOf(nextCap)
                offsets = offsets.copyOf(nextCap)
            }
            starts[size] = startMs
            ends[size] = endMs
            codes[size] = code
            offsets[size] = offsetSec
            size++
        }
    }

    override fun parse(
        archive: ExportArchiveSource,
        sink: ParsedRecordSink,
        defaultZone: ZoneId
    ): VendorParseReport {
        val entries = archive.listEntries()
            .filter { !it.isDirectory && !VendorExportArchiveOpener.isMacOsMetadataPath(it.normalizedPath) }
            .sortedBy { it.normalizedPath }

        val activityFiles = entries.filter {
            val base = it.normalizedPath.substringAfterLast('/').lowercase(Locale.ROOT)
            base.startsWith("sport per minute merged data") && base.endsWith(".json")
        }
        val healthDetailFiles = entries.filter {
            val base = it.normalizedPath.substringAfterLast('/').lowercase(Locale.ROOT)
            base.startsWith("health detail data") && base.endsWith(".json")
        }

        val detectedFiles = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        var skippedMalformed = 0
        var skippedSubUserWeights = 0

        // 1. Stream per-minute merged activity across all activity JSON files.
        val activityByDay = HashMap<String, HashMap<Long, MinuteMetricMax>>()
        for (entry in activityFiles) {
            detectedFiles.add(entry.normalizedPath)
            skippedMalformed += streamActivityFile(archive, entry.normalizedPath, activityByDay)
        }
        for (date in activityByDay.keys.sorted()) {
            val byMinute = activityByDay[date] ?: continue
            var totalSteps = 0
            var totalDist = 0
            var totalCalorieMilli = 0L
            var activeMinutes = 0
            for (m in byMinute.values) {
                totalSteps += m.steps
                totalDist += m.distance
                totalCalorieMilli += m.calorieMilli
                if (m.steps > 0) activeMinutes++
            }
            if (totalSteps > VendorSanityBounds.MAX_DAILY_STEPS) continue
            val activeKcal = (totalCalorieMilli / 1000.0).roundToInt()
                .takeIf { it in 1..VendorSanityBounds.MAX_DAILY_ACTIVE_KCAL }
            val dist = totalDist.takeIf { it in 1..VendorSanityBounds.MAX_DAILY_DISTANCE_M }
            if (totalSteps == 0 && activeKcal == null && dist == null) continue
            sink.onDailyActivity(
                ImportedDailyActivityRecord(
                    localDate = date,
                    steps = totalSteps,
                    distanceMeters = dist,
                    activeKcal = activeKcal,
                    activeMinutes = activeMinutes.takeIf { it > 0 },
                    sourceVendor = vendor
                )
            )
        }
        activityByDay.clear()

        // 2. Stream health detail files via Gson JsonReader (Strictness.LENIENT).
        val vitalAggregator = StreamingVitalAggregator()
        val weightsByTs = LinkedHashMap<Long, ImportedWeightRecord>()
        val sleepBuffer = HuaweiSleepIntervalBuffer()

        for (entry in healthDetailFiles) {
            detectedFiles.add(entry.normalizedPath)
            val result = streamHealthDetailFile(
                archive = archive,
                path = entry.normalizedPath,
                defaultZone = defaultZone,
                vitalAggregator = vitalAggregator,
                weightsByTs = weightsByTs,
                sleepBuffer = sleepBuffer
            )
            skippedMalformed += result.first
            skippedSubUserWeights += result.second
        }

        if (skippedSubUserWeights > 0) {
            warnings.add("Skipped $skippedSubUserWeights non-primary (subUser) weight records")
        }

        vitalAggregator.flushTo(sink, vendor)
        weightsByTs.values.sortedBy { it.timestampMs }.forEach { sink.onWeight(it) }
        buildHuaweiSleepSessions(sleepBuffer).forEach { sink.onSleep(it) }

        return VendorParseReport(
            vendor = vendor,
            detectedFiles = detectedFiles,
            warnings = warnings,
            skippedMalformedRows = skippedMalformed,
            skippedSubUserWeights = skippedSubUserWeights
        )
    }

    private fun streamActivityFile(
        archive: ExportArchiveSource,
        path: String,
        activityByDay: MutableMap<String, HashMap<Long, MinuteMetricMax>>
    ): Int {
        var skipped = 0
        archive.openEntry(path).use { stream ->
            JsonReader(BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 64 * 1024)).use { reader ->
                reader.strictness = Strictness.LENIENT
                when (reader.peek()) {
                    JsonToken.BEGIN_ARRAY -> {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                skipped += readActivityDayObject(reader, activityByDay)
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endArray()
                    }
                    JsonToken.BEGIN_OBJECT -> {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            reader.nextName()
                            if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                reader.beginArray()
                                while (reader.hasNext()) {
                                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                        skipped += readActivityDayObject(reader, activityByDay)
                                    } else {
                                        reader.skipValue()
                                    }
                                }
                                reader.endArray()
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endObject()
                    }
                    else -> Unit
                }
            }
        }
        return skipped
    }

    private fun readActivityDayObject(
        reader: JsonReader,
        activityByDay: MutableMap<String, HashMap<Long, MinuteMetricMax>>
    ): Int {
        var skipped = 0
        var localDate: String? = null
        // Buffer minute tuples for THIS single day object in case `sportDataUserData` appears before `recordDay`.
        data class PendingMinute(val epochMinute: Long, val steps: Int, val dist: Int, val calMilli: Long)
        val pending = ArrayList<PendingMinute>()

        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            when (name) {
                "recordDay" -> {
                    localDate = ZeppLifeExportParser.parseLocalDate(readScalarAsString(reader))
                }
                "sportDataUserData" -> {
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                var startTimeMs: Long? = null
                                var sumSteps = 0
                                var sumDist = 0
                                var sumCalMilli = 0L

                                reader.beginObject()
                                while (reader.hasNext()) {
                                    when (reader.nextName()) {
                                        "startTime" -> {
                                            startTimeMs = VendorSanityBounds.normalizeEpochToMs(readScalarAsLong(reader))
                                        }
                                        "sportBasicInfos" -> {
                                            if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                                reader.beginArray()
                                                while (reader.hasNext()) {
                                                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                                        reader.beginObject()
                                                        while (reader.hasNext()) {
                                                            when (reader.nextName()) {
                                                                "steps" -> sumSteps += (readScalarAsLong(reader)?.toInt() ?: 0).coerceAtLeast(0)
                                                                "distance" -> sumDist += (readScalarAsLong(reader)?.toInt() ?: 0).coerceAtLeast(0)
                                                                "calorie" -> sumCalMilli += (readScalarAsLong(reader) ?: 0L).coerceAtLeast(0L)
                                                                else -> reader.skipValue()
                                                            }
                                                        }
                                                        reader.endObject()
                                                    } else {
                                                        reader.skipValue()
                                                    }
                                                }
                                                reader.endArray()
                                            } else {
                                                reader.skipValue()
                                            }
                                        }
                                        else -> reader.skipValue()
                                    }
                                }
                                reader.endObject()

                                if (startTimeMs != null && (sumSteps > 0 || sumDist > 0 || sumCalMilli > 0L)) {
                                    pending.add(PendingMinute(startTimeMs / 60_000L, sumSteps, sumDist, sumCalMilli))
                                }
                            } else {
                                reader.skipValue()
                                skipped++
                            }
                        }
                        reader.endArray()
                    } else {
                        reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        val resolvedDate = localDate
        if (resolvedDate != null && pending.isNotEmpty()) {
            val dayMap = activityByDay.getOrPut(resolvedDate) { HashMap() }
            for (pm in pending) {
                val acc = dayMap.getOrPut(pm.epochMinute) { MinuteMetricMax() }
                if (pm.steps > acc.steps) acc.steps = pm.steps
                if (pm.dist > acc.distance) acc.distance = pm.dist
                if (pm.calMilli > acc.calorieMilli) acc.calorieMilli = pm.calMilli
            }
        }
        return skipped
    }

    private fun streamHealthDetailFile(
        archive: ExportArchiveSource,
        path: String,
        defaultZone: ZoneId,
        vitalAggregator: StreamingVitalAggregator,
        weightsByTs: MutableMap<Long, ImportedWeightRecord>,
        sleepBuffer: HuaweiSleepIntervalBuffer
    ): Pair<Int, Int> {
        var skippedMalformed = 0
        var skippedSubUser = 0

        archive.openEntry(path).use { stream ->
            JsonReader(BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 64 * 1024)).use { reader ->
                reader.strictness = Strictness.LENIENT
                when (reader.peek()) {
                    JsonToken.BEGIN_ARRAY -> {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                val (m, s) = readHealthDetailRecord(
                                    reader, defaultZone, vitalAggregator, weightsByTs, sleepBuffer
                                )
                                skippedMalformed += m
                                skippedSubUser += s
                            } else {
                                reader.skipValue()
                                skippedMalformed++
                            }
                        }
                        reader.endArray()
                    }
                    JsonToken.BEGIN_OBJECT -> {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            val key = reader.nextName()
                            if (
                                (key == "detailInfos" || key == "records" || key == "data") &&
                                reader.peek() == JsonToken.BEGIN_ARRAY
                            ) {
                                reader.beginArray()
                                while (reader.hasNext()) {
                                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                        val (m, s) = readHealthDetailRecord(
                                            reader, defaultZone, vitalAggregator, weightsByTs, sleepBuffer
                                        )
                                        skippedMalformed += m
                                        skippedSubUser += s
                                    } else {
                                        reader.skipValue()
                                        skippedMalformed++
                                    }
                                }
                                reader.endArray()
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endObject()
                    }
                    else -> Unit
                }
            }
        }
        return skippedMalformed to skippedSubUser
    }

    private fun readHealthDetailRecord(
        reader: JsonReader,
        defaultZone: ZoneId,
        vitalAggregator: StreamingVitalAggregator,
        weightsByTs: MutableMap<Long, ImportedWeightRecord>,
        sleepBuffer: HuaweiSleepIntervalBuffer
    ): Pair<Int, Int> {
        var skippedMalformed = 0
        var skippedSubUser = 0
        var recordStartMs: Long? = null
        var recordEndMs: Long? = null
        var rawTimeZone: String? = null
        var recordSubUser: String? = null
        val samplePoints = ArrayList<RawSamplePoint>(4)

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "startTime" -> recordStartMs = VendorSanityBounds.normalizeEpochToMs(readScalarAsLong(reader))
                "endTime" -> recordEndMs = VendorSanityBounds.normalizeEpochToMs(readScalarAsLong(reader))
                "timeZone" -> rawTimeZone = readScalarAsString(reader)
                "subUser" -> recordSubUser = readScalarAsString(reader)
                "samplePoints" -> {
                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                samplePoints.add(readSamplePoint(reader))
                            } else {
                                reader.skipValue()
                                skippedMalformed++
                            }
                        }
                        reader.endArray()
                    } else {
                        reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        val zone = parseHuaweiTimeZone(rawTimeZone, defaultZone)

        for (sp in samplePoints) {
            val startMs = sp.startTime ?: recordStartMs
            val endMs = sp.endTime ?: recordEndMs ?: startMs
            val tsMs = endMs ?: startMs

            when {
                sp.key == "DATA_POINT_DYNAMIC_HEARTRATE" -> {
                    if (tsMs != null) {
                        val bpm = extractNumericSampleValue(sp, "bpm", "heartRate", "hr", "avgHeartRate", "value")
                        if (bpm != null) {
                            vitalAggregator.add(ImportedVitalMetric.HEART_RATE, tsMs, bpm.roundToInt(), zone)
                        }
                    }
                }
                sp.key == "DATA_POINT_NEW_REST_HEARTRATE" -> {
                    if (tsMs != null) {
                        val bpm = extractNumericSampleValue(
                            sp,
                            "restingHeartRate", "restHeartRate", "bpm", "heartRate", "hr", "value"
                        )
                        if (bpm != null) {
                            vitalAggregator.add(ImportedVitalMetric.RESTING_HR, tsMs, bpm.roundToInt(), zone)
                        }
                    }
                }
                sp.key == "BLOOD_OXYGEN_SATURATION" -> {
                    if (tsMs != null) {
                        val spo2 = extractNumericSampleValue(sp, "spo2", "bloodOxygen", "oxygenSaturation", "value")
                        if (spo2 != null) {
                            vitalAggregator.add(ImportedVitalMetric.SPO2, tsMs, spo2.roundToInt(), zone)
                        }
                    }
                }
                sp.key == "STRESS_DATA" -> {
                    if (tsMs != null) {
                        val score = extractNumericSampleValue(sp, "score", "stress", "stressScore", "value")
                        if (score != null) {
                            vitalAggregator.add(ImportedVitalMetric.STRESS, tsMs, score.roundToInt(), zone)
                        }
                    }
                }
                sp.key == "WEIGHT_BODYFAT_BROAD" || sp.key == "WEIGHT_BODYFAT" || sp.key == "BODY_WEIGHT" -> {
                    val obj = sp.valueObj ?: parseLenientJsonObject(sp.valueRaw)
                    if (obj == null) {
                        skippedMalformed++
                        continue
                    }
                    val subUser = recordSubUser ?: obj.opt("subUser")?.takeIf { it != JSONObject.NULL }?.toString()
                    if (!isPrimarySubUser(subUser)) {
                        skippedSubUser++
                        continue
                    }
                    val weightTsMs = sp.endTime ?: sp.startTime ?: recordEndMs ?: recordStartMs
                    if (weightTsMs == null) {
                        skippedMalformed++
                        continue
                    }
                    val weightKg = VendorSanityBounds.validWeightKgOrNull(
                        obj.firstFlexDouble("bodyWeight", "weight")?.toFloat()
                    ) ?: continue
                    val bodyFatPct = VendorSanityBounds.validBodyFatPctOrNull(
                        obj.firstFlexDouble("bodyFatRate", "fatRate")?.toFloat()
                    )
                    val muscleMassKg = VendorSanityBounds.validMuscleMassKgOrNull(
                        obj.firstFlexDouble("muscleMass", "muscle")?.toFloat(),
                        weightKg
                    )
                    val waterPct = VendorSanityBounds.validWaterPctOrNull(
                        obj.firstFlexDouble("moistureRate", "waterRate", "bodyWaterRate")?.toFloat()
                    )
                    val boneMassKg = VendorSanityBounds.validBoneMassKgOrNull(
                        obj.firstFlexDouble("boneSalt", "boneMass")?.toFloat()
                    )
                    val visceralFat = VendorSanityBounds.validVisceralFatOrNull(
                        obj.firstFlexDouble("visceralFatLevel", "visceralFat")?.toFloat()
                    )
                    val bmrKcal = VendorSanityBounds.validBmrKcalOrNull(
                        obj.firstFlexDouble("basalMetabolism", "bmr")?.roundToInt()
                    )
                    val bmi = VendorSanityBounds.validBmiOrNull(obj.optFlexFloat("bmi"))

                    val candidate = ImportedWeightRecord(
                        timestampMs = weightTsMs,
                        weightKg = weightKg,
                        bodyFatPct = bodyFatPct,
                        muscleMassKg = muscleMassKg,
                        waterPct = waterPct,
                        boneMassKg = boneMassKg,
                        visceralFat = visceralFat,
                        bmrKcal = bmrKcal,
                        bmi = bmi,
                        sourceVendor = vendor
                    )
                    val existing = weightsByTs[weightTsMs]
                    if (existing == null || countWeightNonNullFields(candidate) >= countWeightNonNullFields(existing)) {
                        weightsByTs[weightTsMs] = candidate
                    }
                }
                sp.key.startsWith("PROFESSIONAL_SLEEP_") -> {
                    val code = when (sp.key.removePrefix("PROFESSIONAL_SLEEP_")) {
                        "DEEP" -> SLEEP_CODE_DEEP
                        "SHALLOW", "ON" -> SLEEP_CODE_LIGHT
                        "NOON" -> SLEEP_CODE_NOON
                        "DREAM" -> SLEEP_CODE_REM
                        "WAKE" -> SLEEP_CODE_WAKE
                        "BED" -> SLEEP_CODE_BED
                        else -> 0.toByte()
                    }
                    if (code != 0.toByte() && startMs != null && endMs != null && endMs > startMs) {
                        val offsetSec = zone.rules.getOffset(Instant.ofEpochMilli(endMs)).totalSeconds
                        sleepBuffer.add(startMs, endMs, code, offsetSec)
                    }
                }
            }
        }
        return skippedMalformed to skippedSubUser
    }

    private fun readSamplePoint(reader: JsonReader): RawSamplePoint {
        var key = ""
        var startTime: Long? = null
        var endTime: Long? = null
        var valueRaw: String? = null
        var valueObj: JSONObject? = null

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "key" -> key = readScalarAsString(reader).orEmpty().trim()
                "startTime" -> startTime = VendorSanityBounds.normalizeEpochToMs(readScalarAsLong(reader))
                "endTime" -> endTime = VendorSanityBounds.normalizeEpochToMs(readScalarAsLong(reader))
                "value" -> {
                    when (reader.peek()) {
                        JsonToken.STRING, JsonToken.NUMBER -> valueRaw = reader.nextString()
                        JsonToken.BEGIN_OBJECT -> valueObj = readJsonObjectFromReader(reader)
                        JsonToken.NULL -> reader.nextNull()
                        else -> reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return RawSamplePoint(key, startTime, endTime, valueRaw, valueObj)
    }

    private fun extractNumericSampleValue(sp: RawSamplePoint, vararg jsonKeys: String): Double? {
        sp.valueObj?.let { obj ->
            return obj.firstFlexDouble(*jsonKeys)
        }
        val raw = cleanNullableToken(sp.valueRaw) ?: return null
        parseNullableDouble(raw)?.let { return it }
        val obj = parseLenientJsonObject(raw) ?: return null
        return obj.firstFlexDouble(*jsonKeys)
    }

    private fun isPrimarySubUser(subUser: String?): Boolean {
        if (subUser == null) return true
        val trimmed = subUser.trim()
        return trimmed.isEmpty() ||
            trimmed.equals("null", ignoreCase = true) ||
            trimmed == "0"
    }

    private fun buildHuaweiSleepSessions(buffer: HuaweiSleepIntervalBuffer): List<ImportedSleepRecord> {
        val n = buffer.size
        if (n == 0) return emptyList()

        // Sort indices by (startMs, endMs, code).
        val indices = IntArray(n) { it }
        sortSleepIndices(indices, buffer)

        // Deduplicate exact (startMs, endMs, code) triples across adjacent files.
        val dedupIndices = IntArray(n)
        var dedupCount = 0
        for (k in 0 until n) {
            val idx = indices[k]
            if (dedupCount > 0) {
                val prev = dedupIndices[dedupCount - 1]
                if (
                    buffer.starts[idx] == buffer.starts[prev] &&
                    buffer.ends[idx] == buffer.ends[prev] &&
                    buffer.codes[idx] == buffer.codes[prev]
                ) {
                    continue
                }
            }
            dedupIndices[dedupCount++] = idx
        }

        // Partition into sessions separated by > 45 minutes gap.
        data class AssembledSession(
            val isNoonDominant: Boolean,
            val record: ImportedSleepRecord
        )

        val assembled = ArrayList<AssembledSession>()
        var sessionStart = 0
        var currentMaxEnd = buffer.ends[dedupIndices[0]]

        for (i in 1..dedupCount) {
            val splitHere = if (i == dedupCount) {
                true
            } else {
                val nextStart = buffer.starts[dedupIndices[i]]
                nextStart - currentMaxEnd > SLEEP_SESSION_GAP_MS
            }
            if (splitHere) {
                assembleSingleHuaweiSession(buffer, dedupIndices, sessionStart, i)?.let {
                    assembled.add(AssembledSession(it.first, it.second))
                }
                if (i < dedupCount) {
                    sessionStart = i
                    currentMaxEnd = buffer.ends[dedupIndices[i]]
                }
            } else {
                val endVal = buffer.ends[dedupIndices[i]]
                if (endVal > currentMaxEnd) currentMaxEnd = endVal
            }
        }

        val maxTotalByDate = HashMap<String, Int>()
        for (s in assembled) {
            val prev = maxTotalByDate[s.record.localDate] ?: 0
            if (s.record.totalMinutes > prev) maxTotalByDate[s.record.localDate] = s.record.totalMinutes
        }

        return assembled
            .map { s ->
                val maxDay = maxTotalByDate[s.record.localDate] ?: s.record.totalMinutes
                val isNap = s.isNoonDominant || (s.record.totalMinutes < 180 && s.record.totalMinutes < maxDay)
                s.record.copy(isNap = isNap)
            }
            .sortedWith(compareBy<ImportedSleepRecord> { it.localDate }.thenBy { it.startMs })
    }

    private fun assembleSingleHuaweiSession(
        buffer: HuaweiSleepIntervalBuffer,
        indices: IntArray,
        fromIdx: Int,
        toIdx: Int
    ): Pair<Boolean, ImportedSleepRecord>? {
        data class ClippedRun(var startMs: Long, var endMs: Long, val code: Byte)

        val clipped = ArrayList<ClippedRun>(toIdx - fromIdx)
        for (i in fromIdx until toIdx) {
            val idx = indices[i]
            val s = buffer.starts[idx]
            val e = buffer.ends[idx]
            val c = buffer.codes[idx]
            if (e <= s) continue
            if (clipped.isNotEmpty()) {
                val prev = clipped[clipped.lastIndex]
                if (prev.endMs > s) {
                    prev.endMs = s
                    if (prev.endMs <= prev.startMs) {
                        clipped.removeAt(clipped.lastIndex)
                    }
                }
            }
            clipped.add(ClippedRun(s, e, c))
        }
        if (clipped.isEmpty()) return null

        // Strip leading and trailing BED / WAKE boundary markers.
        var left = 0
        while (left < clipped.size && (clipped[left].code == SLEEP_CODE_BED || clipped[left].code == SLEEP_CODE_WAKE)) {
            left++
        }
        var right = clipped.lastIndex
        while (right >= left && (clipped[right].code == SLEEP_CODE_BED || clipped[right].code == SLEEP_CODE_WAKE)) {
            right--
        }
        if (left > right) return null

        var noonMs = 0L
        var nonNoonSleepMs = 0L

        data class MergedRun(val stage: String, var startMs: Long, var endMs: Long)
        val mergedRuns = ArrayList<MergedRun>()

        for (i in left..right) {
            val r = clipped[i]
            val durMs = r.endMs - r.startMs
            if (durMs <= 0L) continue
            val stage = when (r.code) {
                SLEEP_CODE_DEEP -> {
                    nonNoonSleepMs += durMs
                    ImportedSleepStage.STAGE_DEEP
                }
                SLEEP_CODE_LIGHT -> {
                    nonNoonSleepMs += durMs
                    ImportedSleepStage.STAGE_LIGHT
                }
                SLEEP_CODE_NOON -> {
                    noonMs += durMs
                    ImportedSleepStage.STAGE_LIGHT
                }
                SLEEP_CODE_REM -> {
                    nonNoonSleepMs += durMs
                    ImportedSleepStage.STAGE_REM
                }
                SLEEP_CODE_WAKE, SLEEP_CODE_BED -> ImportedSleepStage.STAGE_AWAKE
                else -> continue
            }
            if (mergedRuns.isNotEmpty()) {
                val prev = mergedRuns[mergedRuns.lastIndex]
                if (prev.stage == stage && r.startMs <= prev.endMs) {
                    if (r.endMs > prev.endMs) prev.endMs = r.endMs
                    continue
                }
            }
            mergedRuns.add(MergedRun(stage, r.startMs, r.endMs))
        }
        if (mergedRuns.isEmpty()) return null

        var deepMs = 0L
        var lightMs = 0L
        var remMs = 0L
        var awakeMs = 0L
        var awakeCount = 0
        val stages = ArrayList<ImportedSleepStage>(mergedRuns.size.coerceAtMost(VendorSanityBounds.MAX_SLEEP_STAGES_PER_SESSION))

        for (run in mergedRuns) {
            val durMs = run.endMs - run.startMs
            when (run.stage) {
                ImportedSleepStage.STAGE_DEEP -> deepMs += durMs
                ImportedSleepStage.STAGE_LIGHT -> lightMs += durMs
                ImportedSleepStage.STAGE_REM -> remMs += durMs
                ImportedSleepStage.STAGE_AWAKE -> {
                    awakeMs += durMs
                    awakeCount++
                }
            }
            if (stages.size < VendorSanityBounds.MAX_SLEEP_STAGES_PER_SESSION) {
                stages.add(ImportedSleepStage(run.stage, run.startMs, run.endMs))
            }
        }

        val deepMin = (deepMs / 60_000.0).roundToInt()
        val lightMin = (lightMs / 60_000.0).roundToInt()
        val remMin = (remMs / 60_000.0).roundToInt()
        val awakeMin = (awakeMs / 60_000.0).roundToInt()
        val totalMin = deepMin + lightMin + remMin
        if (totalMin <= 0 || totalMin > VendorSanityBounds.MAX_SLEEP_MINUTES) return null

        val sessionStartMs = mergedRuns.first().startMs
        val sessionEndMs = mergedRuns.last().endMs
        val lastOffsetSec = buffer.offsets[indices[toIdx - 1]]
        val localDate = Instant.ofEpochMilli(sessionEndMs)
            .atOffset(ZoneOffset.ofTotalSeconds(lastOffsetSec))
            .toLocalDate()
            .toString()
        val isNoonDominant = noonMs > 0L && noonMs >= nonNoonSleepMs

        return isNoonDominant to ImportedSleepRecord(
            localDate = localDate,
            startMs = sessionStartMs,
            endMs = sessionEndMs,
            isNap = isNoonDominant,
            totalMinutes = totalMin,
            deepMinutes = deepMin,
            lightMinutes = lightMin,
            remMinutes = remMin,
            awakeMinutes = awakeMin,
            awakeCount = awakeCount.takeIf { it > 0 },
            stages = stages,
            sourceVendor = vendor
        )
    }

    private fun sortSleepIndices(indices: IntArray, buffer: HuaweiSleepIntervalBuffer) {
        // Iterative mergesort on primitive index array to avoid boxing overhead and stack overflow.
        val n = indices.size
        if (n <= 1) return
        val aux = IntArray(n)
        var width = 1
        while (width < n) {
            var left = 0
            while (left < n) {
                val mid = minOf(left + width, n)
                val right = minOf(left + 2 * width, n)
                var i = left
                var j = mid
                var k = left
                while (i < mid && j < right) {
                    if (compareSleepInterval(indices[i], indices[j], buffer) <= 0) {
                        aux[k++] = indices[i++]
                    } else {
                        aux[k++] = indices[j++]
                    }
                }
                while (i < mid) aux[k++] = indices[i++]
                while (j < right) aux[k++] = indices[j++]
                System.arraycopy(aux, left, indices, left, right - left)
                left += 2 * width
            }
            width *= 2
        }
    }

    private fun compareSleepInterval(a: Int, b: Int, buffer: HuaweiSleepIntervalBuffer): Int {
        val cs = buffer.starts[a].compareTo(buffer.starts[b])
        if (cs != 0) return cs
        val ce = buffer.ends[a].compareTo(buffer.ends[b])
        if (ce != 0) return ce
        return buffer.codes[a].compareTo(buffer.codes[b])
    }

    internal fun parseHuaweiTimeZone(raw: String?, defaultZone: ZoneId): ZoneId {
        val token = cleanNullableToken(raw) ?: return defaultZone
        val cleaned = when {
            token.startsWith("GMT", ignoreCase = true) -> token.substring(3).trim()
            token.startsWith("UTC", ignoreCase = true) -> token.substring(3).trim()
            else -> token
        }
        if (cleaned.isEmpty() || cleaned.equals("Z", ignoreCase = true)) {
            return ZoneOffset.UTC
        }
        // Compact offset like +0800 or -0530
        if (cleaned.length == 5 && (cleaned[0] == '+' || cleaned[0] == '-') && cleaned.substring(1).all { it.isDigit() }) {
            val sign = if (cleaned[0] == '+') 1 else -1
            val hours = cleaned.substring(1, 3).toIntOrNull()
            val mins = cleaned.substring(3, 5).toIntOrNull()
            if (hours != null && mins != null && hours in 0..18 && mins in 0..59) {
                return try {
                    ZoneOffset.ofHoursMinutes(sign * hours, sign * mins)
                } catch (_: Exception) {
                    defaultZone
                }
            }
        }
        return try {
            ZoneId.of(cleaned)
        } catch (_: Exception) {
            defaultZone
        }
    }

    private fun readScalarAsString(reader: JsonReader): String? = when (reader.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
        JsonToken.BOOLEAN -> reader.nextBoolean().toString()
        JsonToken.NULL -> {
            reader.nextNull()
            null
        }
        else -> {
            reader.skipValue()
            null
        }
    }

    private fun readScalarAsLong(reader: JsonReader): Long? = when (reader.peek()) {
        JsonToken.NUMBER, JsonToken.STRING -> parseNullableLong(reader.nextString())
        JsonToken.NULL -> {
            reader.nextNull()
            null
        }
        else -> {
            reader.skipValue()
            null
        }
    }
}
