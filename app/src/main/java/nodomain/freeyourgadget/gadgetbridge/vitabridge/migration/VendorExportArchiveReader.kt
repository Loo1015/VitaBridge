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

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.DataFormatException

class ArchivePasswordRequiredException(
    message: String = "Archive contains encrypted entries and requires a password",
    cause: Throwable? = null
) : IOException(message, cause)

class ArchiveWrongPasswordException(
    message: String = "Incorrect archive password",
    cause: Throwable? = null
) : IOException(message, cause)

class ArchiveLimitExceededException(
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

class ArchiveInvalidException(
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

class ArchiveInsufficientSpaceException(
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

class ArchiveUnrecognizedVendorException(
    message: String = "Archive does not match any supported vendor export layout"
) : IOException(message)

data class ArchiveEntryMeta(
    val normalizedPath: String,
    val uncompressedSize: Long,
    val compressedSize: Long,
    val isEncrypted: Boolean,
    val encryptionMethod: String,
    val isDirectory: Boolean
)

data class ArchiveLimits(
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    val maxEntryBytes: Long = DEFAULT_MAX_ENTRY_BYTES,
    val maxArchiveTotalBytes: Long = DEFAULT_MAX_ARCHIVE_TOTAL_BYTES,
    val ratioCheckThresholdBytes: Long = DEFAULT_RATIO_CHECK_THRESHOLD_BYTES,
    val maxCompressionRatio: Long = DEFAULT_MAX_COMPRESSION_RATIO,
    val maxNestedDepth: Int = DEFAULT_MAX_NESTED_DEPTH
) {
    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 10_000
        const val DEFAULT_MAX_ENTRY_BYTES: Long = 512L * 1024L * 1024L
        const val DEFAULT_MAX_ARCHIVE_TOTAL_BYTES: Long = 1024L * 1024L * 1024L
        const val DEFAULT_RATIO_CHECK_THRESHOLD_BYTES: Long = 10L * 1024L * 1024L
        const val DEFAULT_MAX_COMPRESSION_RATIO: Long = 100L
        const val DEFAULT_MAX_NESTED_DEPTH: Int = 2
    }
}

interface ExportArchiveSource : Closeable {
    fun listEntries(): List<ArchiveEntryMeta>
    fun openEntry(normalizedPath: String): InputStream
}

/**
 * Pure Zip-Slip path validator and normalizer.
 *
 * Unifies path separators to `/`, rejects NUL bytes and Windows drive prefixes (e.g. `C:`),
 * and rejects any path segment equal to `..`, `.`, or empty while permitting legitimate names
 * containing double dots such as `data..1.json`.
 */
object ArchivePathSanitizer {
    fun normalizeAndValidate(rawPath: String, isDirectory: Boolean = false): String {
        if (rawPath.isEmpty()) {
            throw ArchiveInvalidException("Archive entry path is empty")
        }
        if (rawPath.indexOf('\u0000') >= 0) {
            throw ArchiveInvalidException("Archive entry path contains NUL byte")
        }
        val unified = rawPath.replace('\\', '/')
        if (unified.length >= 2 && unified[0].isLetter() && unified[1] == ':') {
            throw ArchiveInvalidException("Archive entry path contains drive prefix")
        }
        val candidate = if (isDirectory && unified.endsWith("/")) {
            unified.dropLast(1)
        } else {
            unified
        }
        if (candidate.isEmpty()) {
            throw ArchiveInvalidException("Archive entry path resolves to empty")
        }
        val segments = candidate.split('/')
        if (segments.any { it == ".." || it == "." || it.isEmpty() }) {
            throw ArchiveInvalidException("Unsafe archive entry path rejected")
        }
        return candidate
    }
}

/**
 * Counts actual decompressed bytes read from an archive entry and enforces per-entry,
 * per-archive session total, and compression-ratio zip-bomb circuit breakers.
 */
internal class BoundedEntryInputStream(
    delegate: InputStream,
    private val compressedSize: Long,
    private val limits: ArchiveLimits,
    private val sessionBytesRead: AtomicLong
) : FilterInputStream(delegate) {
    private var entryBytesRead: Long = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) {
            accountBytes(1L)
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) {
            accountBytes(n.toLong())
        }
        return n
    }

    override fun skip(n: Long): Long {
        if (n <= 0L) return 0L
        val buf = ByteArray(minOf(n, 8192L).toInt())
        var remaining = n
        var skipped = 0L
        while (remaining > 0L) {
            val read = read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
            if (read < 0) break
            skipped += read
            remaining -= read
        }
        return skipped
    }

    private fun accountBytes(delta: Long) {
        entryBytesRead += delta
        if (entryBytesRead > limits.maxEntryBytes) {
            throw ArchiveLimitExceededException(
                "Archive entry exceeded uncompressed size limit (${limits.maxEntryBytes} bytes)"
            )
        }
        val total = sessionBytesRead.addAndGet(delta)
        if (total > limits.maxArchiveTotalBytes) {
            throw ArchiveLimitExceededException(
                "Archive session exceeded total uncompressed limit (${limits.maxArchiveTotalBytes} bytes)"
            )
        }
        if (compressedSize > 0L && entryBytesRead > limits.ratioCheckThresholdBytes) {
            val ratio = entryBytesRead / compressedSize
            if (ratio > limits.maxCompressionRatio) {
                throw ArchiveLimitExceededException(
                    "Archive entry exceeded compression ratio limit (${ratio}x > ${limits.maxCompressionRatio}x)"
                )
            }
        }
    }
}

/**
 * Wraps streams for encrypted ZIP entries so ZipCrypto CRC-32 / DEFLATE corruption
 * and AES HMAC verification failures during streaming are consistently mapped to
 * [ArchiveWrongPasswordException].
 */
internal class DecryptingGuardInputStream(
    delegate: InputStream
) : FilterInputStream(delegate) {
    override fun read(): Int = try {
        super.read()
    } catch (t: Throwable) {
        throw translateDecryptionError(t)
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int = try {
        super.read(b, off, len)
    } catch (t: Throwable) {
        throw translateDecryptionError(t)
    }

    override fun skip(n: Long): Long = try {
        super.skip(n)
    } catch (t: Throwable) {
        throw translateDecryptionError(t)
    }

    override fun close() {
        try {
            super.close()
        } catch (t: Throwable) {
            throw translateDecryptionError(t)
        }
    }
}

internal fun translateDecryptionError(t: Throwable): Throwable {
    if (t is ArchiveLimitExceededException || t is ArchiveWrongPasswordException || t is ArchivePasswordRequiredException) {
        return t
    }
    if (isWrongPasswordCause(t)) {
        return ArchiveWrongPasswordException("Archive decryption failed (wrong password or corrupted stream)", t)
    }
    return t
}

private fun isWrongPasswordCause(t: Throwable): Boolean {
    var current: Throwable? = t
    var depth = 0
    while (current != null && depth < 8) {
        if (current is ZipException && current.type == ZipException.Type.WRONG_PASSWORD) {
            return true
        }
        if (current is DataFormatException) {
            return true
        }
        val msg = current.message?.lowercase(Locale.ROOT).orEmpty()
        if (
            msg.contains("wrong password") ||
            msg.contains("crc") ||
            msg.contains("invalid stored block") ||
            msg.contains("invalid distance") ||
            msg.contains("invalid block type") ||
            msg.contains("invalid code lengths") ||
            msg.contains("incorrect data check") ||
            msg.contains("invalid literal/length") ||
            msg.contains("reached end of entry") ||
            msg.contains("mac") ||
            msg.contains("authentication")
        ) {
            return true
        }
        current = current.cause
        depth++
    }
    return false
}

/**
 * Streaming-only zip4j reader.
 *
 * Strictly uses `ZipFile` + `getFileHeaders()` + `getInputStream(FileHeader)` and never calls
 * `extractAll` or `extractFile`, avoiding `java.nio.file.Files` calls unsafe on minSdk 24.
 */
class Zip4jArchiveSource(
    file: File,
    password: CharArray? = null,
    private val limits: ArchiveLimits = ArchiveLimits(),
    verifyPassword: Boolean = true
) : ExportArchiveSource {

    private val internalPassword: CharArray? = password?.copyOf()
    private val zipFile: ZipFile
    private val headersByPath: LinkedHashMap<String, FileHeader>
    private val entries: List<ArchiveEntryMeta>
    private val sessionBytesRead = AtomicLong(0L)
    @Volatile
    private var closed = false

    init {
        var openedZip: ZipFile? = null
        try {
            if (!file.exists() || !file.isFile || file.length() <= 0L) {
                throw ArchiveInvalidException("Archive file does not exist or is empty")
            }
            val zf = if (internalPassword != null && internalPassword.isNotEmpty()) {
                ZipFile(file, internalPassword)
            } else {
                ZipFile(file)
            }
            openedZip = zf
            if (!zf.isValidZipFile) {
                throw ArchiveInvalidException("File is not a valid ZIP archive")
            }
            val rawHeaders = try {
                zf.fileHeaders ?: emptyList()
            } catch (e: ZipException) {
                throw ArchiveInvalidException("Failed to read ZIP central directory", e)
            }
            if (rawHeaders.size > limits.maxEntries) {
                throw ArchiveLimitExceededException(
                    "Archive entry count ${rawHeaders.size} exceeds limit ${limits.maxEntries}"
                )
            }

            val map = LinkedHashMap<String, FileHeader>(rawHeaders.size)
            val metaList = ArrayList<ArchiveEntryMeta>(rawHeaders.size)
            for (header in rawHeaders) {
                val normalized = ArchivePathSanitizer.normalizeAndValidate(
                    rawPath = header.fileName.orEmpty(),
                    isDirectory = header.isDirectory
                )
                map[normalized] = header
                metaList.add(
                    ArchiveEntryMeta(
                        normalizedPath = normalized,
                        uncompressedSize = header.uncompressedSize.coerceAtLeast(0L),
                        compressedSize = header.compressedSize.coerceAtLeast(0L),
                        isEncrypted = header.isEncrypted,
                        encryptionMethod = describeEncryptionMethod(header),
                        isDirectory = header.isDirectory
                    )
                )
            }

            zipFile = zf
            headersByPath = map
            entries = metaList

            val encryptedFiles = rawHeaders.filter { it.isEncrypted && !it.isDirectory }
            if (verifyPassword && encryptedFiles.isNotEmpty()) {
                if (internalPassword == null || internalPassword.isEmpty()) {
                    throw ArchivePasswordRequiredException()
                }
                verifyPasswordAgainstProbe(encryptedFiles)
            }
        } catch (t: Throwable) {
            internalPassword?.fill('\u0000')
            runCatching { openedZip?.close() }
            throw t
        }
    }

    private fun verifyPasswordAgainstProbe(encryptedFiles: List<FileHeader>) {
        val nonEmpty = encryptedFiles.filter { it.uncompressedSize > 0L }
        val smallNonEmpty = nonEmpty.filter { it.uncompressedSize <= PROBE_FULL_READ_CAP_BYTES }
        val probeHeader = smallNonEmpty.minByOrNull { it.uncompressedSize }
            ?: nonEmpty.minByOrNull { it.uncompressedSize }
            ?: encryptedFiles.first()

        val readToEof = probeHeader.uncompressedSize in 1L..PROBE_FULL_READ_CAP_BYTES ||
            probeHeader.uncompressedSize == 0L
        val maxProbeBytes = if (readToEof) PROBE_FULL_READ_CAP_BYTES else PROBE_LARGE_ENTRY_BYTES

        val probeCounter = AtomicLong(0L)
        val rawStream = try {
            zipFile.getInputStream(probeHeader)
        } catch (t: Throwable) {
            throw translateDecryptionError(t)
        }
        val guarded = DecryptingGuardInputStream(
            BoundedEntryInputStream(
                delegate = rawStream,
                compressedSize = probeHeader.compressedSize.coerceAtLeast(0L),
                limits = limits,
                sessionBytesRead = probeCounter
            )
        )
        guarded.use { input ->
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val toRead = if (readToEof) {
                    buf.size
                } else {
                    val rem = maxProbeBytes - total
                    if (rem <= 0L) break
                    minOf(buf.size.toLong(), rem).toInt()
                }
                val n = input.read(buf, 0, toRead)
                if (n < 0) break
                total += n
            }
        }
    }

    override fun listEntries(): List<ArchiveEntryMeta> {
        check(!closed) { "Archive source is closed" }
        return entries
    }

    override fun openEntry(normalizedPath: String): InputStream {
        check(!closed) { "Archive source is closed" }
        val validated = ArchivePathSanitizer.normalizeAndValidate(normalizedPath, isDirectory = false)
        val header = headersByPath[validated]
            ?: throw IOException("Archive entry not found: $validated")
        if (header.isDirectory) {
            throw IOException("Cannot open directory entry as stream: $validated")
        }
        if (header.isEncrypted && (internalPassword == null || internalPassword.isEmpty())) {
            throw ArchivePasswordRequiredException()
        }
        val rawStream = try {
            zipFile.getInputStream(header)
        } catch (t: Throwable) {
            if (header.isEncrypted) {
                throw translateDecryptionError(t)
            }
            throw IOException("Failed to open archive entry: $validated", t)
        }
        val bounded = BoundedEntryInputStream(
            delegate = rawStream,
            compressedSize = header.compressedSize.coerceAtLeast(0L),
            limits = limits,
            sessionBytesRead = sessionBytesRead
        )
        return if (header.isEncrypted) {
            DecryptingGuardInputStream(bounded)
        } else {
            bounded
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        internalPassword?.fill('\u0000')
        runCatching { zipFile.close() }
    }

    companion object {
        private const val PROBE_FULL_READ_CAP_BYTES = 1L * 1024L * 1024L
        private const val PROBE_LARGE_ENTRY_BYTES = 256L * 1024L

        private fun describeEncryptionMethod(header: FileHeader): String {
            if (!header.isEncrypted) return "NONE"
            return when (header.encryptionMethod) {
                EncryptionMethod.AES -> {
                    when (header.aesExtraDataRecord?.aesKeyStrength) {
                        AesKeyStrength.KEY_STRENGTH_128 -> "AES_128"
                        AesKeyStrength.KEY_STRENGTH_192 -> "AES_192"
                        AesKeyStrength.KEY_STRENGTH_256 -> "AES_256"
                        else -> "AES"
                    }
                }
                EncryptionMethod.ZIP_STANDARD -> "ZIP_CRYPTO"
                EncryptionMethod.ZIP_STANDARD_VARIANT_STRONG -> "ZIP_STANDARD_STRONG"
                else -> "UNKNOWN"
            }
        }
    }
}

/**
 * Opens a vendor export archive with automatic bounded nested ZIP unwrapping (up to `maxDepth = 2`).
 *
 * Guarantees that password errors (`ArchivePasswordRequiredException` / `ArchiveWrongPasswordException`)
 * from an encrypted nested ZIP inside an outer plaintext ZIP are propagated directly to callers
 * rather than being swallowed as an unrecognized archive.
 */
object VendorExportArchiveOpener {
    fun openForMigration(
        zipFile: File,
        password: CharArray? = null,
        tempRoot: File? = null,
        limits: ArchiveLimits = ArchiveLimits()
    ): ExportArchiveSource {
        val passwordCopy = password?.copyOf()
        val ownedNestedRoot = File(
            tempRoot ?: zipFile.parentFile ?: File(System.getProperty("java.io.tmpdir") ?: "."),
            "vb_nested_${UUID.randomUUID()}"
        )
        return try {
            val resolved = openRecursive(
                zipFile = zipFile,
                password = passwordCopy,
                nestedRoot = ownedNestedRoot,
                depth = 0,
                limits = limits
            ) ?: throw ArchiveInvalidException("Failed to open archive")
            if (ownedNestedRoot.exists()) {
                CleanupOnCloseArchiveSource(resolved, ownedNestedRoot)
            } else {
                resolved
            }
        } catch (t: Throwable) {
            ownedNestedRoot.deleteRecursively()
            throw t
        } finally {
            passwordCopy?.fill('\u0000')
        }
    }

    private fun openRecursive(
        zipFile: File,
        password: CharArray?,
        nestedRoot: File,
        depth: Int,
        limits: ArchiveLimits
    ): ExportArchiveSource? {
        val source = Zip4jArchiveSource(
            file = zipFile,
            password = password,
            limits = limits,
            verifyPassword = true
        )
        val entries = source.listEntries()
        if (VendorExportDetector.detect(entries) != null) {
            return source
        }
        if (depth >= limits.maxNestedDepth) {
            if (depth == 0) return source
            source.close()
            return null
        }

        val nestedCandidates = entries.filter { entry ->
            !entry.isDirectory &&
                !isMacOsMetadataPath(entry.normalizedPath) &&
                entry.normalizedPath.lowercase(Locale.ROOT).endsWith(".zip")
        }
        if (nestedCandidates.isEmpty()) {
            if (depth == 0) return source
            source.close()
            return null
        }

        var passwordError: IOException? = null
        var candidateIdx = 0
        try {
            for (candidate in nestedCandidates) {
                candidateIdx++
                if (!nestedRoot.exists()) {
                    nestedRoot.mkdirs()
                }
                val childFile = File(nestedRoot, "depth${depth + 1}_${candidateIdx}.zip")
                try {
                    source.openEntry(candidate.normalizedPath).use { input ->
                        FileOutputStream(childFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                } catch (e: ArchiveLimitExceededException) {
                    childFile.delete()
                    throw e
                } catch (e: ArchiveWrongPasswordException) {
                    childFile.delete()
                    throw e
                } catch (e: ArchivePasswordRequiredException) {
                    childFile.delete()
                    throw e
                } catch (_: IOException) {
                    childFile.delete()
                    continue
                }

                try {
                    val childOpened = openRecursive(
                        zipFile = childFile,
                        password = password,
                        nestedRoot = nestedRoot,
                        depth = depth + 1,
                        limits = limits
                    )
                    if (childOpened != null && VendorExportDetector.detect(childOpened.listEntries()) != null) {
                        source.close()
                        return childOpened
                    }
                    childOpened?.close()
                    childFile.delete()
                } catch (e: ArchiveWrongPasswordException) {
                    childFile.delete()
                    // Wrong password takes precedence over password-required if multiple zips exist.
                    passwordError = e
                } catch (e: ArchivePasswordRequiredException) {
                    childFile.delete()
                    if (passwordError !is ArchiveWrongPasswordException) {
                        passwordError = e
                    }
                } catch (e: ArchiveLimitExceededException) {
                    childFile.delete()
                    throw e
                } catch (_: ArchiveInvalidException) {
                    childFile.delete()
                }
            }
        } catch (t: Throwable) {
            source.close()
            throw t
        }

        if (passwordError != null) {
            source.close()
            throw passwordError
        }
        if (depth == 0) {
            return source
        }
        source.close()
        return null
    }

    internal fun isMacOsMetadataPath(normalizedPath: String): Boolean {
        val segments = normalizedPath.split('/')
        if (segments.any { it.equals("__MACOSX", ignoreCase = true) }) return true
        val base = segments.lastOrNull().orEmpty()
        return base.startsWith("._")
    }
}

private class CleanupOnCloseArchiveSource(
    private val delegate: ExportArchiveSource,
    private val tempDir: File
) : ExportArchiveSource by delegate {
    override fun close() {
        try {
            delegate.close()
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

data class StagedZipFile(
    val file: File,
    val displayName: String,
    val sha256: String,
    val sizeBytes: Long
)

/**
 * Stages a SAF [Uri] into `cacheDir/vb_migration_tmp/` with orphan cleanup, free-space guard,
 * bounded copy size, and single-pass SHA-256 digest computation.
 */
object VendorExportTempStaging {
    const val TEMP_DIR_NAME: String = "vb_migration_tmp"
    const val DEFAULT_MAX_COPY_BYTES: Long = 512L * 1024L * 1024L
    const val FREE_SPACE_SAFETY_MARGIN_BYTES: Long = 64L * 1024L * 1024L
    const val ORPHAN_MAX_AGE_MS: Long = 2L * 60L * 60L * 1000L

    fun cleanupOrphanTempFiles(
        tempDir: File,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = ORPHAN_MAX_AGE_MS
    ): Int {
        if (!tempDir.exists() || !tempDir.isDirectory) return 0
        val cutoff = nowMs - maxAgeMs
        var removed = 0
        tempDir.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) {
                if (child.deleteRecursively()) {
                    removed++
                }
            }
        }
        return removed
    }

    fun copyUriToTempZip(
        context: Context,
        uri: Uri,
        maxBytes: Long = DEFAULT_MAX_COPY_BYTES,
        nowMs: Long = System.currentTimeMillis()
    ): StagedZipFile {
        val tempDir = File(context.cacheDir, TEMP_DIR_NAME)
        if (!tempDir.exists()) {
            tempDir.mkdirs()
        }
        cleanupOrphanTempFiles(tempDir, nowMs = nowMs)

        var displayName = "export.zip"
        var estimatedSize = -1L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    val candidate = cursor.getString(nameIdx)
                    if (!candidate.isNullOrBlank()) displayName = candidate
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    estimatedSize = cursor.getLong(sizeIdx)
                }
            }
        }

        if (estimatedSize > maxBytes) {
            throw ArchiveLimitExceededException("Selected archive size ($estimatedSize bytes) exceeds limit ($maxBytes bytes)")
        }
        val requiredSpace = estimatedSize.coerceAtLeast(0L) + FREE_SPACE_SAFETY_MARGIN_BYTES
        val usableSpace = tempDir.usableSpace
        if (tempDir.exists() && usableSpace < requiredSpace) {
            throw ArchiveInsufficientSpaceException(
                "Insufficient temporary storage: usable=$usableSpace bytes, required=$requiredSpace bytes"
            )
        }

        val target = File(tempDir, "import_${UUID.randomUUID()}.zip")
        val digest = MessageDigest.getInstance("SHA-256")
        var totalWritten = 0L
        try {
            val rawInput = context.contentResolver.openInputStream(uri)
                ?: throw ArchiveInvalidException("Cannot open selected archive URI")
            DigestInputStream(rawInput, digest).use { input ->
                FileOutputStream(target).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        totalWritten += n
                        if (totalWritten > maxBytes) {
                            throw ArchiveLimitExceededException(
                                "Selected archive exceeded copy limit ($maxBytes bytes)"
                            )
                        }
                        output.write(buf, 0, n)
                    }
                    output.flush()
                }
            }
            if (totalWritten == 0L) {
                throw ArchiveInvalidException("Selected archive is empty")
            }
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        return StagedZipFile(
            file = target,
            displayName = displayName,
            sha256 = sha256,
            sizeBytes = totalWritten
        )
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * In-memory [ExportArchiveSource] implementation for deterministic unit tests and synthetic inputs.
 */
class InMemoryArchiveSource(
    rawEntries: Map<String, ByteArray>
) : ExportArchiveSource {
    private val normalizedData = LinkedHashMap<String, ByteArray>(rawEntries.size)
    private val meta = ArrayList<ArchiveEntryMeta>(rawEntries.size)

    init {
        for ((path, bytes) in rawEntries) {
            val norm = ArchivePathSanitizer.normalizeAndValidate(path, isDirectory = false)
            normalizedData[norm] = bytes
            meta.add(
                ArchiveEntryMeta(
                    normalizedPath = norm,
                    uncompressedSize = bytes.size.toLong(),
                    compressedSize = bytes.size.toLong(),
                    isEncrypted = false,
                    encryptionMethod = "NONE",
                    isDirectory = false
                )
            )
        }
    }

    override fun listEntries(): List<ArchiveEntryMeta> = meta

    override fun openEntry(normalizedPath: String): InputStream {
        val norm = ArchivePathSanitizer.normalizeAndValidate(normalizedPath, isDirectory = false)
        val bytes = normalizedData[norm]
            ?: throw IOException("Entry not found: $norm")
        return ByteArrayInputStream(bytes)
    }

    override fun close() = Unit
}
