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
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.TreeSet

data class SanitizedEntrySummary(
    val sanitizedPath: String,
    val uncompressedSize: Long,
    val compressedSize: Long,
    val isEncrypted: Boolean,
    val encryptionMethod: String,
    val isDirectory: Boolean
)

data class SanitizedCsvSchema(
    val sanitizedPath: String,
    val columns: List<String>,
    val headerlessSuspected: Boolean
)

data class SanitizedJsonSchema(
    val sanitizedPath: String,
    val topLevelKeys: List<String>,
    val samplePointKeys: List<String>,
    val dynamicKeyCount: Int,
    val inspectedObjects: Int
)

data class VendorExportDiagnosticReport(
    val archiveName: String = "<ARCHIVE>",
    val detectedVendor: String?,
    val isEncrypted: Boolean,
    val encryptionMethods: List<String>,
    val contentInspectionSkippedReason: String?,
    val totalEntryCount: Int,
    val entries: List<SanitizedEntrySummary>,
    val csvSchemas: List<SanitizedCsvSchema>,
    val jsonSchemas: List<SanitizedJsonSchema>
) {
    fun toJsonString(): String {
        val root = JSONObject()
        root.put("archive_name", archiveName)
        root.put("detected_vendor", detectedVendor ?: JSONObject.NULL)
        root.put("is_encrypted", isEncrypted)
        root.put("encryption_methods", JSONArray(encryptionMethods))
        if (contentInspectionSkippedReason != null) {
            root.put("content_inspection_skipped_reason", contentInspectionSkippedReason)
        }
        root.put("total_entry_count", totalEntryCount)

        val entriesArr = JSONArray()
        for (e in entries) {
            val eo = JSONObject()
            eo.put("path", e.sanitizedPath)
            eo.put("uncompressed_size", e.uncompressedSize)
            eo.put("compressed_size", e.compressedSize)
            eo.put("is_encrypted", e.isEncrypted)
            eo.put("encryption_method", e.encryptionMethod)
            eo.put("is_directory", e.isDirectory)
            entriesArr.put(eo)
        }
        root.put("entries", entriesArr)

        val csvArr = JSONArray()
        for (c in csvSchemas) {
            val co = JSONObject()
            co.put("path", c.sanitizedPath)
            co.put("columns", JSONArray(c.columns))
            co.put("headerless_suspected", c.headerlessSuspected)
            csvArr.put(co)
        }
        root.put("csv_schemas", csvArr)

        val jsonArr = JSONArray()
        for (j in jsonSchemas) {
            val jo = JSONObject()
            jo.put("path", j.sanitizedPath)
            jo.put("top_level_keys", JSONArray(j.topLevelKeys))
            jo.put("sample_point_keys", JSONArray(j.samplePointKeys))
            jo.put("dynamic_key_count", j.dynamicKeyCount)
            jo.put("inspected_objects", j.inspectedObjects)
            jsonArr.put(jo)
        }
        root.put("json_schemas", jsonArr)
        return root.toString(2)
    }
}

/**
 * Builds strict allowlist-sanitized structural diagnostic reports for vendor export archives.
 *
 * Security & privacy invariants:
 * - Never throws on encrypted archives without a password; degrades to encryption + sanitized entry list.
 * - Replaces archive name with `<ARCHIVE>`; folds non-allowlisted directory segments to `<DIR_1>`, `<DIR_2>`, ...
 * - Scrubs emails (`<EMAIL>`), UUIDs (`<UUID>`), MAC/hex serials (`<HEX>`), and 5+ digit numbers (`<ID>`).
 * - CSV inspection reads ONLY row 1, redacts non-allowlisted columns as `<REDACTED_COL>`, and intercepts headerless CSVs.
 * - JSON inspection caps at 50 files, 4 MiB per file, 500 top-level objects; rejects dynamic/numeric keys as `<DYNAMIC_KEY>`,
 *   and never outputs any values, timestamps, or user identifiers.
 */
object VendorExportDiagnosticBuilder {
    const val MAX_INSPECTED_FILES: Int = 50
    const val MAX_CSV_COLUMNS: Int = 64
    const val MAX_JSON_SCAN_BYTES: Int = 4 * 1024 * 1024
    const val MAX_TOP_LEVEL_OBJECTS: Int = 500
    const val REDACTED_COL: String = "<REDACTED_COL>"
    const val DYNAMIC_KEY: String = "<DYNAMIC_KEY>"

    private val KNOWN_VENDOR_DIRS: Set<String> = setOf(
        "body",
        "activity",
        "activity_stage",
        "activity_minute",
        "sleep",
        "heartrate",
        "heartrate_auto",
        "sport",
        "user",
        "sport per minute merged data & description",
        "health detail data & description",
        "motion path detail data & description",
        "personal data",
        "health data",
        "sport data",
        "mi_fitness",
        "mifitness",
        "zepp_life",
        "zepplife",
        "huawei_health",
        "huaweihealth"
    )

    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val UUID_REGEX = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val MAC_REGEX = Regex("(?<![0-9a-fA-F])(?:[0-9a-fA-F]{2}[:-]){5}[0-9a-fA-F]{2}(?![0-9a-fA-F])")
    private val HEX_SERIAL_REGEX = Regex("(?<![A-Za-z0-9])(?=[0-9a-fA-F]*[0-9])(?=[0-9a-fA-F]*[a-fA-F])[0-9a-fA-F]{8,}(?![A-Za-z0-9])")
    private val LONG_DIGITS_REGEX = Regex("\\d{5,}")
    private val NON_ASCII_REGEX = Regex("[^\\x20-\\x7E]+")

    private val SAFE_CSV_HEADER_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_ .-]{0,40}$")
    private val SAFE_JSON_KEY_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_.-]{0,63}$")
    private val DATE_LIKE_REGEX = Regex("^\\d{4}[-/]\\d{2}[-/]\\d{2}.*")
    private val PURE_NUMBER_REGEX = Regex("^[+-]?\\d+(?:\\.\\d+)?$")

    fun build(
        zipFile: File,
        password: CharArray? = null,
        limits: ArchiveLimits = ArchiveLimits()
    ): VendorExportDiagnosticReport {
        val passwordCopy = password?.copyOf()
        return try {
            Zip4jArchiveSource(
                file = zipFile,
                password = passwordCopy,
                limits = limits,
                verifyPassword = false
            ).use { source ->
                buildFromSource(source, hasPassword = passwordCopy != null && passwordCopy.isNotEmpty())
            }
        } finally {
            passwordCopy?.fill('\u0000')
        }
    }

    fun buildFromSource(
        source: ExportArchiveSource,
        hasPassword: Boolean = true
    ): VendorExportDiagnosticReport {
        val rawEntries = source.listEntries()
            .filter { !VendorExportArchiveOpener.isMacOsMetadataPath(it.normalizedPath) }
        val detectedVendor = VendorExportDetector.detect(rawEntries)?.id

        val dirAliases = LinkedHashMap<String, String>()
        val encryptionMethods = TreeSet<String>()
        var anyEncrypted = false

        val sanitizedEntries = ArrayList<SanitizedEntrySummary>(rawEntries.size)
        for (entry in rawEntries) {
            if (entry.isEncrypted && !entry.isDirectory) {
                anyEncrypted = true
                encryptionMethods.add(entry.encryptionMethod)
            }
            sanitizedEntries.add(
                SanitizedEntrySummary(
                    sanitizedPath = sanitizePath(entry.normalizedPath, entry.isDirectory, dirAliases),
                    uncompressedSize = entry.uncompressedSize,
                    compressedSize = entry.compressedSize,
                    isEncrypted = entry.isEncrypted,
                    encryptionMethod = entry.encryptionMethod,
                    isDirectory = entry.isDirectory
                )
            )
        }

        val csvSchemas = mutableListOf<SanitizedCsvSchema>()
        val jsonSchemas = mutableListOf<SanitizedJsonSchema>()
        var skippedReason: String? = null

        if (anyEncrypted && !hasPassword) {
            skippedReason = "encrypted_without_password"
        } else {
            var inspectedCount = 0
            for (entry in rawEntries) {
                if (entry.isDirectory) continue
                if (inspectedCount >= MAX_INSPECTED_FILES) break
                val lowerPath = entry.normalizedPath.lowercase(Locale.ROOT)
                val isCsv = lowerPath.endsWith(".csv")
                val isJson = lowerPath.endsWith(".json")
                if (!isCsv && !isJson) continue

                inspectedCount++
                val sanitizedPath = sanitizePath(entry.normalizedPath, isDirectory = false, dirAliases)
                try {
                    if (isCsv) {
                        inspectCsvHeader(source, entry.normalizedPath, sanitizedPath)?.let {
                            csvSchemas.add(it)
                        }
                    } else {
                        inspectJsonSchema(source, entry.normalizedPath, sanitizedPath)?.let {
                            jsonSchemas.add(it)
                        }
                    }
                } catch (_: ArchiveWrongPasswordException) {
                    skippedReason = "wrong_password"
                    break
                } catch (_: ArchivePasswordRequiredException) {
                    skippedReason = "encrypted_without_password"
                    break
                } catch (_: Exception) {
                    // Diagnostic inspection must stay resilient to malformed individual files.
                }
            }
        }

        return VendorExportDiagnosticReport(
            archiveName = "<ARCHIVE>",
            detectedVendor = detectedVendor,
            isEncrypted = anyEncrypted,
            encryptionMethods = encryptionMethods.toList(),
            contentInspectionSkippedReason = skippedReason,
            totalEntryCount = rawEntries.size,
            entries = sanitizedEntries,
            csvSchemas = csvSchemas,
            jsonSchemas = jsonSchemas
        )
    }

    internal fun sanitizePath(
        normalizedPath: String,
        isDirectory: Boolean,
        dirAliases: MutableMap<String, String>
    ): String {
        val segments = normalizedPath.split('/')
        val out = ArrayList<String>(segments.size)
        for (i in segments.indices) {
            val seg = segments[i]
            val isDirSegment = isDirectory || i < segments.lastIndex
            if (isDirSegment) {
                val lower = seg.lowercase(Locale.ROOT)
                if (lower in KNOWN_VENDOR_DIRS) {
                    out.add(seg)
                } else {
                    val alias = dirAliases.getOrPut(seg) { "<DIR_${dirAliases.size + 1}>" }
                    out.add(alias)
                }
            } else {
                out.add(sanitizeFileName(seg))
            }
        }
        return out.joinToString("/")
    }

    internal fun sanitizeFileName(fileName: String): String {
        var s = fileName
        s = EMAIL_REGEX.replace(s, "<EMAIL>")
        s = UUID_REGEX.replace(s, "<UUID>")
        s = MAC_REGEX.replace(s, "<HEX>")
        s = HEX_SERIAL_REGEX.replace(s, "<HEX>")
        s = LONG_DIGITS_REGEX.replace(s, "<ID>")
        s = NON_ASCII_REGEX.replace(s, "<NAME>")
        return s
    }

    private fun inspectCsvHeader(
        source: ExportArchiveSource,
        rawPath: String,
        sanitizedPath: String
    ): SanitizedCsvSchema? {
        val firstLine = source.openEntry(rawPath).use { stream ->
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 8192).use { reader ->
                var found: String? = null
                while (true) {
                    val candidate = reader.readLine() ?: break
                    val cleaned = VendorCsvReader.stripBom(candidate)
                    if (cleaned.isNotBlank()) {
                        found = cleaned
                        break
                    }
                }
                found
            }
        } ?: return null

        val rawCols = VendorCsvReader.parseLineWithNaiveUnwrap(firstLine)
            ?: return SanitizedCsvSchema(
                sanitizedPath = sanitizedPath,
                columns = listOf(REDACTED_COL),
                headerlessSuspected = true
            )

        val capped = rawCols.take(MAX_CSV_COLUMNS)
        if (capped.isEmpty()) return null

        var invalidCount = 0
        var hasJsonFragment = false
        val checked = ArrayList<Pair<String, Boolean>>(capped.size)

        for (rawCol in capped) {
            val trimmed = VendorCsvReader.stripBom(rawCol).trim()
            if (trimmed.contains('{') || trimmed.contains('}') || trimmed.contains('[') || trimmed.contains(']')) {
                hasJsonFragment = true
            }
            val looksLikeData = looksLikeCsvDataCell(trimmed)
            val isSafe = !looksLikeData &&
                SAFE_CSV_HEADER_REGEX.matches(trimmed) &&
                !LONG_DIGITS_REGEX.containsMatchIn(trimmed)
            if (!isSafe) invalidCount++
            checked.add(trimmed to isSafe)
        }

        val firstIsData = capped.isNotEmpty() && looksLikeCsvDataCell(VendorCsvReader.stripBom(capped[0]).trim())
        val headerlessSuspected = firstIsData ||
            hasJsonFragment ||
            (invalidCount * 2 >= capped.size)

        val sanitizedCols = if (headerlessSuspected) {
            List(capped.size) { REDACTED_COL }
        } else {
            checked.map { (col, safe) -> if (safe) col else REDACTED_COL }
        }

        return SanitizedCsvSchema(
            sanitizedPath = sanitizedPath,
            columns = sanitizedCols,
            headerlessSuspected = headerlessSuspected
        )
    }

    private fun looksLikeCsvDataCell(token: String): Boolean {
        if (token.isEmpty()) return false
        if (PURE_NUMBER_REGEX.matches(token)) return true
        if (DATE_LIKE_REGEX.matches(token)) return true
        if (token.contains('{') || token.contains('}') || token.contains('[') || token.contains(']') || token.contains(':')) {
            return true
        }
        if (EMAIL_REGEX.containsMatchIn(token) || UUID_REGEX.containsMatchIn(token)) {
            return true
        }
        return false
    }

    private fun inspectJsonSchema(
        source: ExportArchiveSource,
        rawPath: String,
        sanitizedPath: String
    ): SanitizedJsonSchema? {
        val topKeys = TreeSet<String>()
        val samplePointKeys = TreeSet<String>()
        var dynamicKeyCount = 0
        var inspectedObjects = 0

        fun recordKey(rawKey: String, dest: MutableSet<String>) {
            if (isSafeIdentifierKey(rawKey)) {
                dest.add(rawKey)
            } else {
                dynamicKeyCount++
            }
        }

        fun scanObject(reader: JsonReader, collectTopKeys: Boolean) {
            if (inspectedObjects >= MAX_TOP_LEVEL_OBJECTS) {
                reader.skipValue()
                return
            }
            inspectedObjects++
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                if (collectTopKeys) {
                    recordKey(key, topKeys)
                }
                if (key == "samplePoints" && reader.peek() == JsonToken.BEGIN_ARRAY) {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                val spField = reader.nextName()
                                if (spField == "key" && reader.peek() == JsonToken.STRING) {
                                    recordKey(reader.nextString().trim(), samplePointKeys)
                                } else {
                                    reader.skipValue()
                                }
                            }
                            reader.endObject()
                        } else {
                            reader.skipValue()
                        }
                    }
                    reader.endArray()
                } else if (
                    (key == "detailInfos" || key == "records" || key == "data") &&
                    reader.peek() == JsonToken.BEGIN_ARRAY
                ) {
                    reader.beginArray()
                    while (reader.hasNext() && inspectedObjects < MAX_TOP_LEVEL_OBJECTS) {
                        if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                            scanObject(reader, collectTopKeys = true)
                        } else {
                            reader.skipValue()
                        }
                    }
                    while (reader.hasNext()) reader.skipValue()
                    reader.endArray()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
        }

        source.openEntry(rawPath).use { stream ->
            val capped = SoftCappedInputStream(stream, MAX_JSON_SCAN_BYTES)
            JsonReader(BufferedReader(InputStreamReader(capped, StandardCharsets.UTF_8), 32 * 1024)).use { reader ->
                reader.strictness = Strictness.LENIENT
                try {
                    when (reader.peek()) {
                        JsonToken.BEGIN_ARRAY -> {
                            reader.beginArray()
                            while (reader.hasNext() && inspectedObjects < MAX_TOP_LEVEL_OBJECTS) {
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    scanObject(reader, collectTopKeys = true)
                                } else {
                                    reader.skipValue()
                                }
                            }
                        }
                        JsonToken.BEGIN_OBJECT -> {
                            scanObject(reader, collectTopKeys = true)
                        }
                        else -> Unit
                    }
                } catch (e: ArchiveWrongPasswordException) {
                    throw e
                } catch (e: ArchivePasswordRequiredException) {
                    throw e
                } catch (e: ArchiveLimitExceededException) {
                    throw e
                } catch (_: Exception) {
                    // Truncated at 4 MiB cap or malformed tail is expected; preserve keys collected so far.
                }
            }
        }

        val finalTopKeys = if (dynamicKeyCount > 0) {
            (topKeys.toList() + DYNAMIC_KEY)
        } else {
            topKeys.toList()
        }

        return SanitizedJsonSchema(
            sanitizedPath = sanitizedPath,
            topLevelKeys = finalTopKeys,
            samplePointKeys = samplePointKeys.toList(),
            dynamicKeyCount = dynamicKeyCount,
            inspectedObjects = inspectedObjects
        )
    }

    internal fun isSafeIdentifierKey(rawKey: String): Boolean {
        if (rawKey.isEmpty()) return false
        if (rawKey.contains('@') || rawKey.any { it.isWhitespace() }) return false
        if (PURE_NUMBER_REGEX.matches(rawKey)) return false
        if (LONG_DIGITS_REGEX.containsMatchIn(rawKey)) return false
        return SAFE_JSON_KEY_REGEX.matches(rawKey)
    }

    private class SoftCappedInputStream(
        delegate: InputStream,
        private val maxBytes: Int
    ) : FilterInputStream(delegate) {
        private var bytesRead: Int = 0

        override fun read(): Int {
            if (bytesRead >= maxBytes) return -1
            val b = super.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val remaining = maxBytes - bytesRead
            if (remaining <= 0) return -1
            val n = super.read(b, off, minOf(len, remaining))
            if (n > 0) bytesRead += n
            return n
        }
    }
}
