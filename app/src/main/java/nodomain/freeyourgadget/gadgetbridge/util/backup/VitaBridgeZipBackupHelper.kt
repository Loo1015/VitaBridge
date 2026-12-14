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
package nodomain.freeyourgadget.gadgetbridge.util.backup

import android.content.Context
import android.content.SharedPreferences
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeImportedHistorySync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.function.BooleanSupplier
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Exports and restores VitaBridge app-private assets under [Context.getFilesDir] and private
 * watchface metadata preferences while strictly excluding secrets, derived caches, and temp files.
 */
object VitaBridgeZipBackupHelper {
    private val LOG = LoggerFactory.getLogger(VitaBridgeZipBackupHelper::class.java)

    const val MANIFEST_ENTRY = "vitabridge/manifest.json"
    const val PRIVATE_FILES_PREFIX = "vitabridge/files/"
    const val IMPORTED_HISTORY_DB_ENTRY = "vitabridge/db/vb_imported_history.db"
    const val MANIFEST_KEY_IMPORTED_HISTORY_DB = "importedHistoryDb"
    const val WATCHFACES_PREFS_NAME = "vitabridge_watchfaces"
    const val WATCHFACES_PREFS_ENTRY = "preferences/vitabridge_watchfaces.json"
    const val HUB_SECRETS_PREFS_NAME = "vitabridge_hub_secrets"
    const val CLOUD_SECRETS_PREFS_NAME = "vitabridge_cloud_secrets"

    const val DIR_IMPORTED_WORKOUTS = "vb_imported_workouts"
    const val DIR_WATCHFACE_LIBRARY = "watchface-library"
    const val DIR_WATCHFACE_COVERS = "watchface-covers"
    const val FILE_PROFILE_AVATAR = "vitabridge_profile_avatar.jpg"
    const val MANIFEST_SCHEMA_VERSION = 1

    private const val COPY_BUFFER_BYTES = 8192
    private const val MAX_MANIFEST_BYTES = 1024 * 1024

    @JvmField
    val WHITELIST_DIRS = listOf(
        DIR_IMPORTED_WORKOUTS,
        DIR_WATCHFACE_LIBRARY,
        DIR_WATCHFACE_COVERS,
    )

    @JvmField
    val WHITELIST_FILES = listOf(
        FILE_PROFILE_AVATAR,
    )

    @JvmField
    val WHITELIST_PREFS = listOf(
        WATCHFACES_PREFS_NAME,
    )

    private data class ValidatedPath(
        val relativePath: String,
        val bucket: String,
        val isSingleFile: Boolean,
    )

    private data class ValidatedZipEntry(
        val entry: ZipEntry,
        val relativePath: String,
        val bucket: String,
        val isSingleFile: Boolean,
    )

    private data class ParsedManifest(
        val schemaVersion: Int,
        val includedDirs: Set<String>,
        val includedFiles: Set<String>,
        val includedPrefs: Set<String>,
        val importedHistoryDb: Boolean? = null,
    )

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun exportPrivateData(
        context: Context,
        zipOut: ZipOutputStream,
        abortCheck: BooleanSupplier = BooleanSupplier { false },
    ) {
        if (abortCheck.asBoolean) return

        val filesDir = context.filesDir
        val buffer = ByteArray(COPY_BUFFER_BYTES)

        for (dirName in WHITELIST_DIRS) {
            if (abortCheck.asBoolean) return
            val rootDir = File(filesDir, dirName)
            if (!rootDir.isDirectory) continue

            val relativeFiles = collectRelativeFiles(rootDir)
            for (rel in relativeFiles) {
                if (abortCheck.asBoolean) return
                val fullRelative = "$dirName/$rel"
                if (isExcludedRelativePath(fullRelative)) continue
                val sourceFile = File(rootDir, rel)
                if (!sourceFile.isFile) continue
                writeFileEntry(zipOut, "$PRIVATE_FILES_PREFIX$fullRelative", sourceFile, buffer)
            }
        }

        if (abortCheck.asBoolean) return

        val avatarFile = File(filesDir, FILE_PROFILE_AVATAR)
        if (avatarFile.isFile && !isExcludedRelativePath(FILE_PROFILE_AVATAR)) {
            writeFileEntry(zipOut, "$PRIVATE_FILES_PREFIX$FILE_PROFILE_AVATAR", avatarFile, buffer)
        }

        if (abortCheck.asBoolean) return

        val watchfacesPrefs = context.getSharedPreferences(WATCHFACES_PREFS_NAME, Context.MODE_PRIVATE)
        val prefsJson = exportSharedPreferencesSafely(watchfacesPrefs).toJson()
        val prefsEntry = ZipEntry(WATCHFACES_PREFS_ENTRY)
        zipOut.putNextEntry(prefsEntry)
        zipOut.write(prefsJson.toByteArray(StandardCharsets.UTF_8))
        zipOut.closeEntry()

        if (abortCheck.asBoolean) return

        var exportedImportedHistoryDb = false
        val historyDb = VitaBridgeImportedHistoryDb.getInstance(context)
        if (runCatching { historyDb.hasAnyData() }.getOrDefault(false)) {
            val stagingParent = context.cacheDir ?: filesDir.parentFile ?: filesDir
            if (!stagingParent.exists()) {
                stagingParent.mkdirs()
            }
            val tmpDb = File(stagingParent, "vb-imported-history-backup-${System.nanoTime()}.db")
            try {
                val exported = FileOutputStream(tmpDb).use { out ->
                    historyDb.exportForBackup(out)
                }
                if (exported && tmpDb.isFile && tmpDb.length() > 0L && !abortCheck.asBoolean) {
                    writeFileEntry(zipOut, IMPORTED_HISTORY_DB_ENTRY, tmpDb, buffer)
                    exportedImportedHistoryDb = true
                }
            } finally {
                tmpDb.delete()
            }
        }

        if (abortCheck.asBoolean) return

        val manifestBytes = buildManifestJson(importedHistoryDb = exportedImportedHistoryDb)
            .toString(2)
            .toByteArray(StandardCharsets.UTF_8)
        val manifestEntry = ZipEntry(MANIFEST_ENTRY)
        zipOut.putNextEntry(manifestEntry)
        zipOut.write(manifestBytes)
        zipOut.closeEntry()
    }

    @JvmStatic
    @JvmOverloads
    fun importPrivateData(
        context: Context,
        zipFile: ZipFile,
        failedFiles: MutableList<String>,
        abortCheck: BooleanSupplier = BooleanSupplier { false },
    ) {
        if (abortCheck.asBoolean) return

        val filesDir = context.filesDir
        var manifestEntry: ZipEntry? = null
        var watchfacesPrefsEntry: ZipEntry? = null
        var importedHistoryDbEntry: ZipEntry? = null
        val validEntriesByBucket = linkedMapOf<String, MutableList<ValidatedZipEntry>>()

        val entries = zipFile.entries()
        while (entries.hasMoreElements() && !abortCheck.asBoolean) {
            val entry = entries.nextElement()
            val name = entry.name

            when {
                isSecretPreferenceEntry(name) -> {
                    LOG.warn("Ignoring excluded secret preference entry during import: {}", name)
                }
                name == WATCHFACES_PREFS_ENTRY -> {
                    if (!entry.isDirectory) {
                        watchfacesPrefsEntry = entry
                    }
                }
                name == MANIFEST_ENTRY -> {
                    if (!entry.isDirectory) {
                        manifestEntry = entry
                    }
                }
                name == IMPORTED_HISTORY_DB_ENTRY -> {
                    if (!entry.isDirectory) {
                        importedHistoryDbEntry = entry
                    }
                }
                name.startsWith(PRIVATE_FILES_PREFIX) -> {
                    if (entry.isDirectory || name.endsWith("/")) {
                        LOG.debug("Skipping directory entry in VitaBridge backup: {}", name)
                    } else {
                        val validated = validatePrivateFileEntry(name, filesDir)
                        if (validated == null) {
                            LOG.warn("Rejected unsafe or non-whitelisted VitaBridge entry: {}", name)
                            failedFiles.add(name)
                        } else {
                            validEntriesByBucket
                                .getOrPut(validated.bucket) { mutableListOf() }
                                .add(ValidatedZipEntry(entry, validated.relativePath, validated.bucket, validated.isSingleFile))
                        }
                    }
                }
                isMalformedVitabridgeEntry(name) -> {
                    if (!entry.isDirectory && !name.endsWith("/")) {
                        LOG.warn("Rejected unexpected or malformed VitaBridge entry: {}", name)
                        failedFiles.add(name)
                    }
                }
            }
        }

        if (abortCheck.asBoolean) return

        // Legacy/upstream ZIPs contain neither vitabridge/ entries nor vitabridge_watchfaces prefs.
        if (manifestEntry == null && watchfacesPrefsEntry == null && importedHistoryDbEntry == null && validEntriesByBucket.isEmpty()) {
            return
        }

        val manifest = if (manifestEntry != null) {
            parseManifest(zipFile, manifestEntry) ?: run {
                failedFiles.add(MANIFEST_ENTRY)
                return
            }
        } else {
            null
        }

        val dirsToReplace = if (manifest != null) {
            (manifest.includedDirs + validEntriesByBucket.keys.filter { it in WHITELIST_DIRS }).distinct()
        } else {
            validEntriesByBucket.keys.filter { it in WHITELIST_DIRS }
        }

        val replaceAvatar = (manifest != null && FILE_PROFILE_AVATAR in manifest.includedFiles) ||
            validEntriesByBucket.containsKey(FILE_PROFILE_AVATAR)

        if (!filesDir.exists() && !filesDir.mkdirs()) {
            LOG.warn("Could not create filesDir {}", filesDir)
        }

        val stagingParent = context.cacheDir ?: filesDir.parentFile ?: filesDir
        val stagingRoot = File(stagingParent, "vb-backup-staging-${System.nanoTime()}")
        val buffer = ByteArray(COPY_BUFFER_BYTES)

        try {
            for (dirName in dirsToReplace) {
                if (abortCheck.asBoolean) return
                val bucketEntries = validEntriesByBucket[dirName].orEmpty()
                restoreDirectoryBucket(
                    zipFile = zipFile,
                    filesDir = filesDir,
                    stagingRoot = stagingRoot,
                    dirName = dirName,
                    entries = bucketEntries,
                    buffer = buffer,
                    failedFiles = failedFiles,
                    abortCheck = abortCheck,
                )
            }

            if (replaceAvatar && !abortCheck.asBoolean) {
                val avatarEntry = validEntriesByBucket[FILE_PROFILE_AVATAR]?.lastOrNull()
                restoreSingleFile(
                    zipFile = zipFile,
                    filesDir = filesDir,
                    stagingRoot = stagingRoot,
                    fileName = FILE_PROFILE_AVATAR,
                    entry = avatarEntry?.entry,
                    buffer = buffer,
                    failedFiles = failedFiles,
                )
            }
        } finally {
            stagingRoot.deleteRecursively()
        }

        if (abortCheck.asBoolean) return

        val watchfacePrefs = context.getSharedPreferences(WATCHFACES_PREFS_NAME, Context.MODE_PRIVATE)
        if (watchfacesPrefsEntry != null) {
            try {
                val parsed = zipFile.getInputStream(watchfacesPrefsEntry).use { input ->
                    JsonBackupPreferences.fromJson(input)
                }
                if (parsed == null) {
                    LOG.warn("Watchface preferences backup was empty or null")
                    failedFiles.add(WATCHFACES_PREFS_ENTRY)
                } else if (!parsed.importInto(watchfacePrefs)) {
                    LOG.warn("Watchface preferences were not committed")
                }
            } catch (e: Exception) {
                LOG.error("Failed to restore watchface preferences", e)
                failedFiles.add(WATCHFACES_PREFS_ENTRY)
            }
        } else if (manifest != null && WATCHFACES_PREFS_NAME in manifest.includedPrefs) {
            if (!watchfacePrefs.edit().clear().commit()) {
                LOG.warn("Failed to clear watchface preferences per manifest")
            }
        }

        if (abortCheck.asBoolean) return

        val historyDb = VitaBridgeImportedHistoryDb.getInstance(context)
        var importedHistoryChanged = false
        when {
            importedHistoryDbEntry != null -> {
                try {
                    zipFile.getInputStream(importedHistoryDbEntry).use { input ->
                        historyDb.importFromBackup(input)
                    }
                    importedHistoryChanged = true
                } catch (e: Exception) {
                    LOG.error("Failed to restore imported history database", e)
                    failedFiles.add(IMPORTED_HISTORY_DB_ENTRY)
                }
            }
            manifest?.importedHistoryDb == true -> {
                LOG.warn("Manifest declares importedHistoryDb=true but entry {} is missing", IMPORTED_HISTORY_DB_ENTRY)
                failedFiles.add(IMPORTED_HISTORY_DB_ENTRY)
            }
            manifest?.importedHistoryDb == false -> {
                try {
                    historyDb.deleteAllForRestoreEmpty()
                    importedHistoryChanged = true
                } catch (e: Exception) {
                    LOG.error("Failed to clear imported history database on empty restore", e)
                    failedFiles.add(IMPORTED_HISTORY_DB_ENTRY)
                }
            }
            else -> {
                // Legacy backup (manifest == null or importedHistoryDb == null): preserve local imported history.
            }
        }
        if (importedHistoryChanged) {
            VitaBridgeImportedHistorySync.invalidateAllCaches(context)
        }
    }

    @JvmStatic
    fun buildPostImportDialogMessage(context: Context, warnings: String?): String {
        val message = StringBuilder()
        message.append(
            context.getString(
                R.string.backup_restore_restart_summary,
                context.getString(R.string.app_name),
            )
        )
        message.append("\n\n")
        message.append(context.getString(R.string.vb_backup_restore_post_import_notice))
        if (!warnings.isNullOrBlank()) {
            message.append("\n\n").append(warnings)
        }
        return message.toString()
    }

    internal fun exportSharedPreferencesSafely(
        sharedPreferences: SharedPreferences,
    ): JsonBackupPreferences {
        val values = HashMap<String, JsonBackupPreferences.PreferenceValue>()
        for ((key, value) in sharedPreferences.all) {
            if (value == null) continue
            when (value) {
                is Boolean -> values[key] = JsonBackupPreferences.BooleanPreferenceValue(value)
                is Float -> values[key] = JsonBackupPreferences.FloatPreferenceValue(value)
                is Int -> values[key] = JsonBackupPreferences.IntegerPreferenceValue(value)
                is Long -> values[key] = JsonBackupPreferences.LongPreferenceValue(value)
                is String -> values[key] = JsonBackupPreferences.StringPreferenceValue(value)
                is Set<*> -> {
                    val stringSet = HashSet<String>(value.size)
                    for (item in value) {
                        if (item is String) {
                            stringSet.add(item)
                        }
                    }
                    values[key] = JsonBackupPreferences.StringSetPreferenceValue(stringSet)
                }
                else -> LOG.warn("Skipping unsupported preference type {} for key {}", value::class.java.name, key)
            }
        }
        return JsonBackupPreferences(values)
    }

    internal fun buildManifestJson(importedHistoryDb: Boolean = false): JSONObject = JSONObject().apply {
        put("schemaVersion", MANIFEST_SCHEMA_VERSION)
        put("includedDirs", JSONArray(WHITELIST_DIRS))
        put("includedFiles", JSONArray(WHITELIST_FILES))
        put("includedPrefs", JSONArray(WHITELIST_PREFS))
        put(MANIFEST_KEY_IMPORTED_HISTORY_DB, importedHistoryDb)
    }

    internal fun isSecretPreferenceEntry(entryName: String): Boolean {
        val normalized = entryName.replace('\\', '/').trimStart('/').lowercase(Locale.ROOT)
        if (!normalized.startsWith("preferences/")) return false
        return normalized.contains(HUB_SECRETS_PREFS_NAME) ||
            normalized.contains(CLOUD_SECRETS_PREFS_NAME)
    }

    internal fun isExcludedRelativePath(relativePath: String): Boolean {
        val normalized = relativePath.replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) return true
        val lower = normalized.lowercase(Locale.ROOT)
        val fileName = normalized.substringAfterLast('/')
        val firstSegment = normalized.substringBefore('/')
        return fileName.endsWith(".tmp", ignoreCase = true) ||
            fileName.startsWith("vitabridge_saf_shadow_", ignoreCase = true) ||
            fileName.startsWith("vitabridge_saf_day_", ignoreCase = true) ||
            firstSegment.equals("vb_wf_thumbs", ignoreCase = true) ||
            lower.contains(HUB_SECRETS_PREFS_NAME) ||
            lower.contains(CLOUD_SECRETS_PREFS_NAME)
    }

    private fun isMalformedVitabridgeEntry(entryName: String): Boolean {
        if (entryName == MANIFEST_ENTRY ||
            entryName == IMPORTED_HISTORY_DB_ENTRY ||
            entryName.startsWith(PRIVATE_FILES_PREFIX)
        ) {
            return false
        }
        val normalized = entryName.replace('\\', '/').trimStart('/').lowercase(Locale.ROOT)
        return normalized == "vitabridge" || normalized.startsWith("vitabridge/")
    }

    private fun validatePrivateFileEntry(entryName: String, filesDir: File): ValidatedPath? {
        if (!entryName.startsWith(PRIVATE_FILES_PREFIX)) return null
        val rel = entryName.removePrefix(PRIVATE_FILES_PREFIX)
        if (rel.isEmpty() || rel.endsWith("/") || rel.startsWith("/")) return null
        if (rel.contains('\u0000') || rel.contains('\\')) return null

        val segments = rel.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        if (isExcludedRelativePath(rel)) return null

        val bucket: String
        val isSingleFile: Boolean
        if (segments.size == 1) {
            if (segments[0] !in WHITELIST_FILES) return null
            bucket = segments[0]
            isSingleFile = true
        } else {
            if (segments[0] !in WHITELIST_DIRS) return null
            bucket = segments[0]
            isSingleFile = false
        }

        val canonicalPrefix = canonicalDirPrefix(filesDir) ?: return null
        val canonicalTarget = runCatching { File(filesDir, rel).canonicalPath }.getOrNull() ?: return null
        if (!canonicalTarget.startsWith(canonicalPrefix)) return null

        return ValidatedPath(rel, bucket, isSingleFile)
    }

    private fun canonicalDirPrefix(dir: File): String? {
        val canonical = runCatching { dir.canonicalPath }.getOrNull() ?: return null
        return if (canonical.endsWith(File.separator)) canonical else canonical + File.separator
    }

    private fun collectRelativeFiles(rootDir: File): List<String> {
        val rootPrefix = canonicalDirPrefix(rootDir) ?: return emptyList()
        val result = mutableListOf<String>()
        fun walk(currentDir: File, relativePrefix: String) {
            val children = currentDir.list()?.sorted() ?: return
            for (childName in children) {
                val child = File(currentDir, childName)
                val childRel = if (relativePrefix.isEmpty()) childName else "$relativePrefix/$childName"
                val childCanonical = runCatching { child.canonicalPath }.getOrNull() ?: continue
                if (!childCanonical.startsWith(rootPrefix)) continue

                if (child.isDirectory) {
                    if (!isExcludedRelativePath(childRel)) {
                        walk(child, childRel)
                    }
                } else if (child.isFile) {
                    if (!isExcludedRelativePath(childRel)) {
                        result.add(childRel)
                    }
                }
            }
        }
        walk(rootDir, "")
        return result
    }

    @Throws(IOException::class)
    private fun writeFileEntry(
        zipOut: ZipOutputStream,
        entryName: String,
        sourceFile: File,
        buffer: ByteArray,
    ) {
        val entry = ZipEntry(entryName)
        val lastModified = sourceFile.lastModified()
        if (lastModified > 0L) {
            entry.time = lastModified
        }
        zipOut.putNextEntry(entry)
        FileInputStream(sourceFile).use { input ->
            var read: Int
            while (input.read(buffer).also { read = it } > 0) {
                zipOut.write(buffer, 0, read)
            }
        }
        zipOut.closeEntry()
    }

    private fun parseManifest(zipFile: ZipFile, entry: ZipEntry): ParsedManifest? {
        return try {
            val raw = zipFile.getInputStream(entry).use { input ->
                val bytes = input.readBytesBounded(MAX_MANIFEST_BYTES)
                    ?: throw IOException("VitaBridge manifest exceeds size limit")
                String(bytes, StandardCharsets.UTF_8)
            }
            val json = JSONObject(raw)
            val schemaVersion = json.optInt("schemaVersion", MANIFEST_SCHEMA_VERSION)
            if (schemaVersion < 1) {
                throw IOException("Invalid schemaVersion $schemaVersion")
            }
            val dirs = readStringSet(json, "includedDirs", WHITELIST_DIRS)
            val files = readStringSet(json, "includedFiles", WHITELIST_FILES)
            val prefs = readStringSet(json, "includedPrefs", WHITELIST_PREFS)
            val importedHistoryDb = if (
                json.has(MANIFEST_KEY_IMPORTED_HISTORY_DB) &&
                !json.isNull(MANIFEST_KEY_IMPORTED_HISTORY_DB)
            ) {
                json.optBoolean(MANIFEST_KEY_IMPORTED_HISTORY_DB)
            } else {
                null
            }
            ParsedManifest(schemaVersion, dirs, files, prefs, importedHistoryDb)
        } catch (e: Exception) {
            LOG.error("Failed to parse {}", MANIFEST_ENTRY, e)
            null
        }
    }

    private fun readStringSet(
        json: JSONObject,
        key: String,
        whitelist: List<String>,
    ): Set<String> {
        if (!json.has(key) || json.isNull(key)) {
            return whitelist.toSet()
        }
        val arr = json.optJSONArray(key) ?: return whitelist.toSet()
        val allowed = whitelist.toSet()
        val out = linkedSetOf<String>()
        for (i in 0 until arr.length()) {
            val value = arr.optString(i, "")
            if (value in allowed) {
                out.add(value)
            }
        }
        return out
    }

    private fun restoreDirectoryBucket(
        zipFile: ZipFile,
        filesDir: File,
        stagingRoot: File,
        dirName: String,
        entries: List<ValidatedZipEntry>,
        buffer: ByteArray,
        failedFiles: MutableList<String>,
        abortCheck: BooleanSupplier,
    ) {
        val targetDir = File(filesDir, dirName)
        if (entries.isEmpty()) {
            if (targetDir.exists()) {
                targetDir.deleteRecursively()
            }
            return
        }

        val stagingBucketParent = File(stagingRoot, "bucket-$dirName")
        val stagingBucketDir = File(stagingBucketParent, dirName)
        if (!stagingBucketDir.mkdirs() && !stagingBucketDir.isDirectory) {
            LOG.error("Failed to create staging dir {}", stagingBucketDir)
            entries.forEach { failedFiles.add(it.entry.name) }
            return
        }

        val stagingPrefix = canonicalDirPrefix(stagingBucketParent) ?: run {
            entries.forEach { failedFiles.add(it.entry.name) }
            return
        }

        val restoredRelativeTimestamps = mutableListOf<Pair<String, Long>>()
        for (item in entries) {
            if (abortCheck.asBoolean) return
            val stagedFile = File(stagingBucketParent, item.relativePath)
            val stagedCanonical = runCatching { stagedFile.canonicalPath }.getOrNull()
            if (stagedCanonical == null || !stagedCanonical.startsWith(stagingPrefix)) {
                LOG.warn("Rejected staged path escape for {}", item.entry.name)
                failedFiles.add(item.entry.name)
                continue
            }
            val parent = stagedFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                LOG.error("Failed creating staged parent dirs for {}", item.entry.name)
                failedFiles.add(item.entry.name)
                continue
            }

            try {
                zipFile.getInputStream(item.entry).use { input ->
                    FileOutputStream(stagedFile).use { output ->
                        var read: Int
                        while (input.read(buffer).also { read = it } > 0) {
                            output.write(buffer, 0, read)
                        }
                    }
                }
                val relInsideDir = item.relativePath.removePrefix("$dirName/")
                restoredRelativeTimestamps.add(relInsideDir to item.entry.time)
            } catch (e: Exception) {
                LOG.error("Failed restoring private file {}", item.entry.name, e)
                stagedFile.delete()
                failedFiles.add(item.entry.name)
            }
        }

        if (abortCheck.asBoolean) return

        val backupDir = File(stagingRoot, "old-$dirName")
        var movedOld = false
        try {
            if (targetDir.exists()) {
                if (targetDir.renameTo(backupDir)) {
                    movedOld = true
                } else {
                    targetDir.deleteRecursively()
                }
            }
            moveOrCopyDirectory(stagingBucketDir, targetDir, buffer)
            if (movedOld) {
                backupDir.deleteRecursively()
            }
            for ((relInsideDir, zipTime) in restoredRelativeTimestamps) {
                if (zipTime > 0L) {
                    File(targetDir, relInsideDir).setLastModified(zipTime)
                }
            }
        } catch (e: Exception) {
            LOG.error("Failed replacing directory {}", targetDir, e)
            if (movedOld && !targetDir.exists()) {
                backupDir.renameTo(targetDir)
            }
            entries.forEach {
                if (!failedFiles.contains(it.entry.name)) {
                    failedFiles.add(it.entry.name)
                }
            }
        }
    }

    private fun restoreSingleFile(
        zipFile: ZipFile,
        filesDir: File,
        stagingRoot: File,
        fileName: String,
        entry: ZipEntry?,
        buffer: ByteArray,
        failedFiles: MutableList<String>,
    ) {
        val targetFile = File(filesDir, fileName)
        if (entry == null) {
            if (targetFile.exists()) {
                targetFile.delete()
            }
            return
        }

        if (!stagingRoot.exists() && !stagingRoot.mkdirs()) {
            LOG.error("Failed creating staging dir {}", stagingRoot)
            failedFiles.add(entry.name)
            return
        }

        val stagedFile = File(stagingRoot, fileName)
        try {
            zipFile.getInputStream(entry).use { input ->
                FileOutputStream(stagedFile).use { output ->
                    var read: Int
                    while (input.read(buffer).also { read = it } > 0) {
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (targetFile.exists() && !targetFile.delete()) {
                LOG.warn("Could not delete existing file {} before replace", targetFile)
            }
            if (!stagedFile.renameTo(targetFile)) {
                copyFile(stagedFile, targetFile, buffer)
                stagedFile.delete()
            }
            if (entry.time > 0L) {
                targetFile.setLastModified(entry.time)
            }
        } catch (e: Exception) {
            LOG.error("Failed restoring private file {}", entry.name, e)
            stagedFile.delete()
            failedFiles.add(entry.name)
        }
    }

    @Throws(IOException::class)
    private fun moveOrCopyDirectory(source: File, target: File, buffer: ByteArray) {
        if (source.renameTo(target)) return
        copyDirectoryRecursively(source, target, buffer)
    }

    @Throws(IOException::class)
    private fun copyDirectoryRecursively(source: File, target: File, buffer: ByteArray) {
        if (!target.exists() && !target.mkdirs()) {
            throw IOException("Failed to create target directory $target")
        }
        val children = source.listFiles() ?: return
        for (child in children) {
            val dest = File(target, child.name)
            if (child.isDirectory) {
                copyDirectoryRecursively(child, dest, buffer)
            } else if (child.isFile) {
                copyFile(child, dest, buffer)
                val ts = child.lastModified()
                if (ts > 0L) {
                    dest.setLastModified(ts)
                }
            }
        }
    }

    @Throws(IOException::class)
    private fun copyFile(source: File, target: File, buffer: ByteArray) {
        FileInputStream(source).use { input ->
            FileOutputStream(target).use { output ->
                var read: Int
                while (input.read(buffer).also { read = it } > 0) {
                    output.write(buffer, 0, read)
                }
            }
        }
    }

    private fun java.io.InputStream.readBytesBounded(maxBytes: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(2048)
        var total = 0
        while (true) {
            val n = read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
