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

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.DataFormatException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VendorExportArchiveReaderAndDiagnosticTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildZip(
        name: String,
        entries: Map<String, ByteArray>,
        password: String? = null,
        encryptionMethod: EncryptionMethod = EncryptionMethod.NONE
    ): File {
        val file = File(tempFolder.root, name)
        val zf = if (password != null) ZipFile(file, password.toCharArray()) else ZipFile(file)
        zf.use { zip ->
            for ((path, bytes) in entries) {
                val params = ZipParameters().apply {
                    fileNameInZip = path
                    compressionMethod = CompressionMethod.DEFLATE
                    compressionLevel = CompressionLevel.NORMAL
                    if (password != null && encryptionMethod != EncryptionMethod.NONE) {
                        isEncryptFiles = true
                        this.encryptionMethod = encryptionMethod
                        if (encryptionMethod == EncryptionMethod.AES) {
                            aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                        }
                    }
                }
                zip.addStream(ByteArrayInputStream(bytes), params)
            }
        }
        return file
    }

    private fun sampleMiCsv(): ByteArray = """
        Uid,Sid,Key,Time,Value,UpdateTime
        1000000001,2000000001,weight,1772953200,"{""weight"":72.4,""timezone"":32}",1772953300
    """.trimIndent().toByteArray(StandardCharsets.UTF_8)

    @Test
    fun `reads plaintext zip cleanly`() {
        val zip = buildZip(
            "plain.zip",
            mapOf("20260308_1000000001_MiFitness_hlth_center_fitness_data.csv" to sampleMiCsv())
        )
        VendorExportArchiveOpener.openForMigration(zip).use { source ->
            assertEquals(ExportVendor.MI_FITNESS, VendorExportDetector.detect(source.listEntries()))
            val content = source.openEntry("20260308_1000000001_MiFitness_hlth_center_fitness_data.csv")
                .bufferedReader().use { it.readText() }
            assertTrue(content.contains("72.4"))
        }
    }

    @Test
    fun `handles ZipCrypto encrypted zip with missing, wrong, and correct passwords`() {
        val payload = "date,steps,distance,calories\n2026-06-01,8500,6000,320\n".repeat(40)
            .toByteArray(StandardCharsets.UTF_8)
        val zip = buildZip(
            "zipcrypto.zip",
            mapOf("ACTIVITY/ACTIVITY_20260601.csv" to payload),
            password = "secret-zipcrypto-pass",
            encryptionMethod = EncryptionMethod.ZIP_STANDARD
        )

        // Missing password -> ArchivePasswordRequiredException
        try {
            Zip4jArchiveSource(zip, password = null).close()
            fail("Expected ArchivePasswordRequiredException")
        } catch (_: ArchivePasswordRequiredException) {
            // expected
        }

        // Wrong password -> ArchiveWrongPasswordException
        try {
            Zip4jArchiveSource(zip, password = "wrong-password-123".toCharArray()).close()
            fail("Expected ArchiveWrongPasswordException")
        } catch (_: ArchiveWrongPasswordException) {
            // expected
        }

        // Correct password -> succeeds and reads exact content
        val passChars = "secret-zipcrypto-pass".toCharArray()
        Zip4jArchiveSource(zip, password = passChars).use { source ->
            passChars.fill('\u0000') // caller can wipe its copy immediately
            assertEquals(ExportVendor.ZEPP_LIFE, VendorExportDetector.detect(source.listEntries()))
            val meta = source.listEntries().first { !it.isDirectory }
            assertEquals("ZIP_CRYPTO", meta.encryptionMethod)
            val text = source.openEntry(meta.normalizedPath).bufferedReader().use { it.readText() }
            assertTrue(text.contains("8500"))
        }
    }

    @Test
    fun `DecryptingGuardInputStream translates DataFormatException and CRC IOException to ArchiveWrongPasswordException`() {
        val crcFailingStream = DecryptingGuardInputStream(object : InputStream() {
            override fun read(): Int = throw IOException("CRC mismatch while inflating entry")
        })
        try {
            crcFailingStream.read()
            fail("Expected ArchiveWrongPasswordException for CRC error")
        } catch (_: ArchiveWrongPasswordException) {
            // expected
        }

        val dfeFailingStream = DecryptingGuardInputStream(object : InputStream() {
            override fun read(): Int = throw IOException("inflate error", DataFormatException("invalid stored block lengths"))
        })
        try {
            dfeFailingStream.read()
            fail("Expected ArchiveWrongPasswordException for DataFormatException")
        } catch (_: ArchiveWrongPasswordException) {
            // expected
        }
    }

    @Test
    fun `handles AES-256 encrypted zip with missing, wrong, and correct passwords`() {
        val zip = buildZip(
            "aes256.zip",
            mapOf("20260308_1000000001_MiFitness_hlth_center_fitness_data.csv" to sampleMiCsv()),
            password = "aes-strong-password",
            encryptionMethod = EncryptionMethod.AES
        )

        try {
            Zip4jArchiveSource(zip, password = null).close()
            fail("Expected ArchivePasswordRequiredException")
        } catch (_: ArchivePasswordRequiredException) {
            // expected
        }

        try {
            Zip4jArchiveSource(zip, password = "wrong-aes-password".toCharArray()).close()
            fail("Expected ArchiveWrongPasswordException")
        } catch (_: ArchiveWrongPasswordException) {
            // expected
        }

        Zip4jArchiveSource(zip, password = "aes-strong-password".toCharArray()).use { source ->
            val meta = source.listEntries().first { !it.isDirectory }
            assertEquals("AES_256", meta.encryptionMethod)
            val text = source.openEntry(meta.normalizedPath).bufferedReader().use { it.readText() }
            assertTrue(text.contains("72.4"))
        }
    }

    @Test
    fun `mixed plaintext and encrypted entries still requires password`() {
        val file = File(tempFolder.root, "mixed.zip")
        ZipFile(file, "mixedpass".toCharArray()).use { zip ->
            zip.addStream(
                ByteArrayInputStream("readme".toByteArray()),
                ZipParameters().apply {
                    fileNameInZip = "README.txt"
                    isEncryptFiles = false
                }
            )
            zip.addStream(
                ByteArrayInputStream(sampleMiCsv()),
                ZipParameters().apply {
                    fileNameInZip = "hlth_center_fitness_data.csv"
                    isEncryptFiles = true
                    encryptionMethod = EncryptionMethod.AES
                    aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                }
            )
        }

        try {
            Zip4jArchiveSource(file, password = null).close()
            fail("Expected ArchivePasswordRequiredException for mixed archive")
        } catch (_: ArchivePasswordRequiredException) {
            // expected
        }

        Zip4jArchiveSource(file, password = "mixedpass".toCharArray()).use { source ->
            assertEquals(ExportVendor.MI_FITNESS, VendorExportDetector.detect(source.listEntries()))
        }
    }

    @Test
    fun `nested zip unwraps 1-level plaintext inner zip and propagates encryption exceptions from encrypted inner zip`() {
        val tempRoot = tempFolder.newFolder("nested_tmp")

        // 1. Plaintext outer ZIP containing plaintext inner Mi Fitness ZIP
        val innerPlain = buildZip(
            "inner_plain.zip",
            mapOf("20260308_1000000001_MiFitness_hlth_center_fitness_data.csv" to sampleMiCsv())
        )
        val outerPlain = buildZip(
            "outer_plain.zip",
            mapOf("export_bundle.zip" to innerPlain.readBytes())
        )

        VendorExportArchiveOpener.openForMigration(outerPlain, tempRoot = tempRoot).use { source ->
            assertEquals(ExportVendor.MI_FITNESS, VendorExportDetector.detect(source.listEntries()))
        }
        // Temp directory cleaned up after close()
        assertTrue(tempRoot.listFiles().orEmpty().isEmpty())

        // 2. Reviewer #3: Plaintext outer ZIP containing AES-encrypted inner ZIP
        val innerEnc = buildZip(
            "inner_enc.zip",
            mapOf("20260308_1000000001_MiFitness_hlth_center_fitness_data.csv" to sampleMiCsv()),
            password = "inner-secret-password",
            encryptionMethod = EncryptionMethod.AES
        )
        val outerWithEncInner = buildZip(
            "outer_with_enc_inner.zip",
            mapOf("nested/secret_export.zip" to innerEnc.readBytes())
        )

        // Missing password MUST propagate ArchivePasswordRequiredException (never swallowed as unrecognized!)
        try {
            VendorExportArchiveOpener.openForMigration(outerWithEncInner, password = null, tempRoot = tempRoot).close()
            fail("Expected ArchivePasswordRequiredException from encrypted nested ZIP")
        } catch (_: ArchivePasswordRequiredException) {
            // expected
        }
        assertTrue(tempRoot.listFiles().orEmpty().isEmpty())

        // Wrong password MUST propagate ArchiveWrongPasswordException
        try {
            VendorExportArchiveOpener.openForMigration(
                outerWithEncInner,
                password = "wrong-inner-password".toCharArray(),
                tempRoot = tempRoot
            ).close()
            fail("Expected ArchiveWrongPasswordException from encrypted nested ZIP")
        } catch (_: ArchiveWrongPasswordException) {
            // expected
        }
        assertTrue(tempRoot.listFiles().orEmpty().isEmpty())

        // Correct password opens inner ZIP and detects vendor
        VendorExportArchiveOpener.openForMigration(
            outerWithEncInner,
            password = "inner-secret-password".toCharArray(),
            tempRoot = tempRoot
        ).use { source ->
            assertEquals(ExportVendor.MI_FITNESS, VendorExportDetector.detect(source.listEntries()))
        }
        assertTrue(tempRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `zip bomb with high compression ratio trips 100x circuit breaker past 10 MiB`() {
        val bombFile = File(tempFolder.root, "bomb.zip")
        // 11 MiB of zeros compresses to ~11 KiB (~1000x ratio >> 100x limit)
        val zeros = ByteArray(11 * 1024 * 1024)
        ZipOutputStream(FileOutputStream(bombFile)).use { zos ->
            zos.putNextEntry(ZipEntry("bomb.csv"))
            zos.write(zeros)
            zos.closeEntry()
        }

        Zip4jArchiveSource(bombFile).use { source ->
            try {
                source.openEntry("bomb.csv").use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (input.read(buf) >= 0) {
                        // streaming until circuit breaker trips
                    }
                }
                fail("Expected ArchiveLimitExceededException on 1000x zip bomb")
            } catch (e: ArchiveLimitExceededException) {
                assertTrue(e.message.orEmpty().contains("compression ratio"))
            }
        }
    }

    @Test
    fun `zip-slip blocks traversal paths while allowing legitimate filenames like data double-dot 1 json`() {
        // Malicious archive with ../evil.csv
        val evilZip = File(tempFolder.root, "evil_slip.zip")
        ZipOutputStream(FileOutputStream(evilZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../evil.csv"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }
        try {
            Zip4jArchiveSource(evilZip).close()
            fail("Expected ArchiveInvalidException for ../evil.csv")
        } catch (_: ArchiveInvalidException) {
            // expected
        }

        // Direct sanitizer checks
        for (unsafe in listOf("../evil", "a/../b", "/etc/passwd", "C:\\evil.txt", "C:/evil.txt", "a/./b", "a\u0000b")) {
            try {
                ArchivePathSanitizer.normalizeAndValidate(unsafe, isDirectory = false)
                fail("Expected rejection for path: $unsafe")
            } catch (_: ArchiveInvalidException) {
                // expected
            }
        }

        // Legitimate filename containing ".." inside a segment MUST pass
        val benignZip = buildZip(
            "benign_double_dot.zip",
            mapOf("sub/data..1.json" to "{\"ok\":true}".toByteArray())
        )
        Zip4jArchiveSource(benignZip).use { source ->
            val paths = source.listEntries().map { it.normalizedPath }
            assertEquals(listOf("sub/data..1.json"), paths)
        }
    }

    @Test
    fun `diagnostic builder degrades cleanly on encrypted zip without password and strictly sanitizes paths, headerless CSVs, and dynamic JSON keys`() {
        // 1. Encrypted archive without password -> MUST NOT throw; degrades to encryption + sanitized entries
        val encZip = buildZip(
            "private_alice_export.zip",
            mapOf("张三的导出/alice@example.com_20260308_1000000001_550e8400-e29b-41d4-a716-446655440000_ab12cd34ef_MiFitness_hlth_center_fitness_data.csv" to sampleMiCsv()),
            password = "secret",
            encryptionMethod = EncryptionMethod.AES
        )
        val encReport = VendorExportDiagnosticBuilder.build(encZip, password = null)
        assertEquals("<ARCHIVE>", encReport.archiveName)
        assertTrue(encReport.isEncrypted)
        assertEquals(listOf("AES_256"), encReport.encryptionMethods)
        assertEquals("encrypted_without_password", encReport.contentInspectionSkippedReason)
        assertTrue(encReport.csvSchemas.isEmpty())
        val encJson = encReport.toJsonString()
        assertFalse(encJson.contains("张三"))
        assertFalse(encJson.contains("alice@example.com"))
        assertFalse(encJson.contains("1000000001"))
        assertFalse(encJson.contains("550e8400-e29b-41d4-a716-446655440000"))
        assertFalse(encJson.contains("ab12cd34ef"))
        assertFalse(encJson.contains("private_alice_export"))
        assertTrue(encJson.contains("<DIR_1>"))
        assertTrue(encJson.contains("<EMAIL>"))
        assertTrue(encJson.contains("<UUID>"))
        assertTrue(encJson.contains("<HEX>"))
        assertTrue(encJson.contains("<ID>"))

        // 2. Plaintext archive with valid CSV, headerless CSV, and JSON containing dynamic numeric & email keys
        val headerlessCsv = """
            1000000001,2000000001,heart_rate,1772928240,"{""bpm"":72}",1772931331
        """.trimIndent()
        val validCsv = """
            date,steps,distance,secret_email@test.com
            2026-06-01,9999,7000,sensitive_value_do_not_leak
        """.trimIndent()
        val dynamicJson = """
            [
              {
                "timeZone": "+0800",
                "1772928240": "secret_val",
                "alice@example.com": 12345,
                "samplePoints": [
                  {"key": "DATA_POINT_DYNAMIC_HEARTRATE", "value": "99"},
                  {"key": "987654321", "value": "sensitive_key_value"}
                ]
              }
            ]
        """.trimIndent()

        val diagZip = buildZip(
            "user_real_name_2026.zip",
            mapOf(
                "BODY/headerless.csv" to headerlessCsv.toByteArray(),
                "ACTIVITY/ACTIVITY_20260601.csv" to validCsv.toByteArray(),
                "MyPersonalFolder/health detail data_1.json" to dynamicJson.toByteArray()
            )
        )

        val diagReport = VendorExportDiagnosticBuilder.build(diagZip)
        assertNull(diagReport.contentInspectionSkippedReason)
        assertEquals(2, diagReport.csvSchemas.size)
        assertEquals(1, diagReport.jsonSchemas.size)

        val headerlessSchema = diagReport.csvSchemas.first { it.sanitizedPath.endsWith("headerless.csv") }
        assertTrue(headerlessSchema.headerlessSuspected)
        assertTrue(headerlessSchema.columns.all { it == VendorExportDiagnosticBuilder.REDACTED_COL })

        val validSchema = diagReport.csvSchemas.first { it.sanitizedPath.contains("ACTIVITY_") }
        assertFalse(validSchema.headerlessSuspected)
        assertEquals(listOf("date", "steps", "distance", VendorExportDiagnosticBuilder.REDACTED_COL), validSchema.columns)

        val jsonSchema = diagReport.jsonSchemas[0]
        assertTrue(jsonSchema.topLevelKeys.contains("timeZone"))
        assertTrue(jsonSchema.topLevelKeys.contains("samplePoints"))
        assertTrue(jsonSchema.topLevelKeys.contains(VendorExportDiagnosticBuilder.DYNAMIC_KEY))
        assertEquals(listOf("DATA_POINT_DYNAMIC_HEARTRATE"), jsonSchema.samplePointKeys)
        assertEquals(3, jsonSchema.dynamicKeyCount) // "1772928240", "alice@example.com", "987654321"

        val reportJson = diagReport.toJsonString()
        assertNotNull(reportJson)
        assertFalse(reportJson.contains("MyPersonalFolder"))
        assertFalse(reportJson.contains("sensitive_value_do_not_leak"))
        assertFalse(reportJson.contains("secret_val"))
        assertFalse(reportJson.contains("1772928240"))
        assertFalse(reportJson.contains("alice@example.com"))
        assertFalse(reportJson.contains("987654321"))
        assertFalse(reportJson.contains("user_real_name"))
    }

    @Test
    fun `orphan temp cleanup removes files older than 2 hours and preserves recent files`() {
        val dir = tempFolder.newFolder("vb_migration_tmp")
        val now = 1_780_000_000_000L
        val oldFile = File(dir, "old_import.zip").apply {
            writeText("old")
            setLastModified(now - VendorExportTempStaging.ORPHAN_MAX_AGE_MS - 60_000L)
        }
        val freshFile = File(dir, "fresh_import.zip").apply {
            writeText("fresh")
            setLastModified(now - 60_000L)
        }

        val removed = VendorExportTempStaging.cleanupOrphanTempFiles(dir, nowMs = now)
        assertEquals(1, removed)
        assertFalse(oldFile.exists())
        assertTrue(freshFile.exists())
    }
}
