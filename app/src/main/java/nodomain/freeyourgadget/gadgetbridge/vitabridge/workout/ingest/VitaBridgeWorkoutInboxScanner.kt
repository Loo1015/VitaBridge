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
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

enum class ScanStatus {
    OK,
    NOT_CONFIGURED,
    PERMISSION_REVOKED,
    THROTTLED,
}

data class ScanSummary(
    val status: ScanStatus,
    val scannedFiles: Int = 0,
    val importedCount: Int = 0,
    val duplicateCount: Int = 0,
    val errorCount: Int = 0,
)

/**
 * Incremental SAF folder auto-scanner that watches a user-picked directory (such as OpenTracks'
 * automatic GPX export folder) and ingests newly added `.gpx` / `.fit` files into
 * [VitaBridgeImportedWorkoutStore].
 */
object VitaBridgeWorkoutInboxScanner {
    private val LOG = LoggerFactory.getLogger(VitaBridgeWorkoutInboxScanner::class.java)

    const val DEFAULT_THROTTLE_MS = 60_000L
    const val MAX_DEPTH = 2
    const val MAX_FILES_PER_SCAN = 50
    const val MAX_FILE_BYTES = VitaBridgeImportedWorkoutStore.MAX_FILE_BYTES

    private val scanMutex = Mutex()

    internal data class CandidateEntry(
        val name: String,
        val lengthBytes: Long,
        val lastModifiedMs: Long,
        val readBytes: () -> ByteArray?,
    ) {
        val fingerprint: String
            get() = buildFingerprint(name, lengthBytes, lastModifiedMs)
    }

    suspend fun scanNow(
        context: Context,
        force: Boolean = false,
        throttleMs: Long = DEFAULT_THROTTLE_MS,
    ): ScanSummary = withContext(Dispatchers.IO) {
        scanMutex.withLock {
            val prefs = VitaBridgePrefs(context)
            scanWithPrefs(
                context = context,
                prefs = prefs,
                force = force,
                throttleMs = throttleMs,
                nowMs = System.currentTimeMillis(),
                hasReadPermission = { uri -> hasPersistedReadPermission(context, uri) },
                collectEntries = { uri -> collectDocumentEntries(context, uri) },
            )
        }
    }

    internal fun scanWithPrefs(
        context: Context,
        prefs: VitaBridgePrefs,
        force: Boolean = false,
        throttleMs: Long = DEFAULT_THROTTLE_MS,
        nowMs: Long = System.currentTimeMillis(),
        hasReadPermission: (Uri) -> Boolean = { uri -> hasPersistedReadPermission(context, uri) },
        collectEntries: (Uri) -> List<CandidateEntry>,
        importer: (Context, ByteArray, String) -> ImportResult = { ctx, bytes, name ->
            VitaBridgeImportedWorkoutStore.importBytes(ctx, bytes, name)
        },
    ): ScanSummary {
        val uriStr = prefs.workoutInboxTreeUri ?: return ScanSummary(ScanStatus.NOT_CONFIGURED)
        if (shouldThrottle(nowMs, prefs.workoutInboxLastScanMs, force, throttleMs)) {
            return ScanSummary(ScanStatus.THROTTLED)
        }

        val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull()
            ?: return ScanSummary(ScanStatus.PERMISSION_REVOKED)
        if (!hasReadPermission(treeUri)) {
            return ScanSummary(ScanStatus.PERMISSION_REVOKED)
        }

        return try {
            val entries = collectEntries(treeUri)
            val seen = prefs.workoutInboxSeenFingerprints.toMutableSet()
            var scannedFiles = 0
            var importedCount = 0
            var duplicateCount = 0
            var errorCount = 0

            for (entry in entries) {
                if (scannedFiles >= MAX_FILES_PER_SCAN) break
                if (!isSupportedTrackFile(entry.name, entry.lengthBytes)) continue
                val fp = entry.fingerprint
                if (fp in seen) continue

                scannedFiles++
                val bytes = runCatching { entry.readBytes() }.getOrNull()
                if (bytes == null || bytes.isEmpty()) {
                    errorCount++
                    continue
                }

                when (importer(context, bytes, entry.name)) {
                    is ImportResult.Imported -> {
                        importedCount++
                        seen.add(fp)
                    }
                    is ImportResult.Duplicate -> {
                        duplicateCount++
                        seen.add(fp)
                    }
                    is ImportResult.Invalid -> {
                        errorCount++
                    }
                }
            }

            prefs.workoutInboxSeenFingerprints = seen
            prefs.workoutInboxLastScanMs = nowMs

            ScanSummary(
                status = ScanStatus.OK,
                scannedFiles = scannedFiles,
                importedCount = importedCount,
                duplicateCount = duplicateCount,
                errorCount = errorCount,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            LOG.warn("SAF workout inbox permission revoked during scan", e)
            ScanSummary(ScanStatus.PERMISSION_REVOKED)
        } catch (e: Throwable) {
            LOG.warn("Failed scanning SAF workout inbox", e)
            ScanSummary(ScanStatus.OK, errorCount = 1)
        }
    }

    fun hasPersistedReadPermission(context: Context, treeUri: Uri): Boolean {
        return runCatching {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == treeUri && it.isReadPermission
            }
        }.getOrDefault(false)
    }

    internal fun shouldThrottle(
        nowMs: Long,
        lastScanMs: Long,
        force: Boolean,
        throttleMs: Long,
    ): Boolean {
        if (force || lastScanMs <= 0L || throttleMs <= 0L) return false
        val elapsed = nowMs - lastScanMs
        return elapsed in 0L until throttleMs
    }

    internal fun buildFingerprint(name: String, lengthBytes: Long, lastModifiedMs: Long): String =
        "$name|$lengthBytes|$lastModifiedMs"

    internal fun isSupportedTrackFile(name: String?, lengthBytes: Long): Boolean {
        if (name.isNullOrBlank()) return false
        if (lengthBytes > MAX_FILE_BYTES) return false
        val lower = name.trim().lowercase(Locale.ROOT)
        return lower.endsWith(".gpx") || lower.endsWith(".fit")
    }

    private fun collectDocumentEntries(context: Context, treeUri: Uri): List<CandidateEntry> {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        if (!root.exists() || !root.isDirectory || !root.canRead()) {
            return emptyList()
        }
        val out = mutableListOf<CandidateEntry>()
        walkTree(context, root, depth = 0, out = out)
        return out.sortedByDescending { it.lastModifiedMs }
    }

    private fun walkTree(
        context: Context,
        dir: DocumentFile,
        depth: Int,
        out: MutableList<CandidateEntry>,
    ) {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (child.isDirectory) {
                if (depth < MAX_DEPTH) {
                    walkTree(context, child, depth + 1, out)
                }
                continue
            }
            if (!child.isFile) continue
            val name = child.name ?: continue
            val len = child.length()
            if (!isSupportedTrackFile(name, len)) continue
            val mod = child.lastModified()
            val fileUri = child.uri
            out.add(
                CandidateEntry(
                    name = name,
                    lengthBytes = len,
                    lastModifiedMs = mod,
                    readBytes = {
                        context.contentResolver.openInputStream(fileUri)?.use { stream ->
                            readBoundedBytes(stream, MAX_FILE_BYTES)
                        }
                    },
                )
            )
        }
    }

    internal fun readBoundedBytes(input: InputStream, maxBytes: Int = MAX_FILE_BYTES): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}
