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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.net.Uri
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.backup.AbstractZipBackupJob
import nodomain.freeyourgadget.gadgetbridge.util.backup.JsonBackupPreferences
import nodomain.freeyourgadget.gadgetbridge.util.backup.VitaBridgeZipBackupHelper
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "en")
class VitaBridgeZipBackupHelperTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private fun appContext(): Context = RuntimeEnvironment.getApplication()

    private fun localizedContext(locale: Locale): Context {
        val base = appContext()
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    private fun resetAppPrivateState(context: Context) {
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.getSharedPreferences(VitaBridgeZipBackupHelper.WATCHFACES_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences(VitaBridgeZipBackupHelper.HUB_SECRETS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences(VitaBridgeZipBackupHelper.CLOUD_SECRETS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun upstreamBackupVersionStaysUnchanged() {
        assertEquals(1, AbstractZipBackupJob.VERSION)
    }

    @Test
    fun fullRoundTripPreservesWorkoutsWatchfacesCoversAvatarPrefsAndTimestamps() {
        val ctx = appContext()
        resetAppPrivateState(ctx)

        val address = "AA:BB:CC:DD:EE:FF"
        val encodedAddress = Uri.encode(address)
        val tsIndex = 1_700_000_000_000L // even-second aligned for ZIP DOS timestamp fidelity
        val tsTrack = 1_700_000_120_000L
        val tsWatchface = 1_700_000_240_000L
        val tsCover = 1_700_000_360_000L
        val tsAvatar = 1_700_000_480_000L

        // 1. Imported workouts (index.json + tracks/*.gpx)
        val workoutsDir = File(ctx.filesDir, VitaBridgeZipBackupHelper.DIR_IMPORTED_WORKOUTS)
        val tracksDir = File(workoutsDir, "tracks").apply { mkdirs() }
        val indexFile = File(workoutsDir, "index.json").apply {
            writeText("""[{"id":"import_abc","trackFileName":"abc.gpx"}]""", StandardCharsets.UTF_8)
            setLastModified(tsIndex)
        }
        val trackBytes = "<gpx><trk><name>Morning Run</name></trk></gpx>".toByteArray(StandardCharsets.UTF_8)
        val trackFile = File(tracksDir, "abc.gpx").apply {
            writeBytes(trackBytes)
            setLastModified(tsTrack)
        }

        // 2. Watchface library
        val wfLibDir = File(ctx.filesDir, VitaBridgeZipBackupHelper.DIR_WATCHFACE_LIBRARY).apply { mkdirs() }
        val wfBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4)
        val wfFilename = "${"a".repeat(64)}.hnt"
        val wfFile = File(wfLibDir, wfFilename).apply {
            writeBytes(wfBytes)
            setLastModified(tsWatchface)
        }

        // 3. Watchface covers
        val coverDir = File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_WATCHFACE_COVERS}/$encodedAddress").apply {
            mkdirs()
        }
        val coverBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 9, 8)
        val coverFile = File(coverDir, "face_1.jpg").apply {
            writeBytes(coverBytes)
            setLastModified(tsCover)
        }

        // 4. Profile avatar
        val avatarBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x11, 0x22, 0x33)
        val avatarFile = File(ctx.filesDir, VitaBridgeZipBackupHelper.FILE_PROFILE_AVATAR).apply {
            writeBytes(avatarBytes)
            setLastModified(tsAvatar)
        }

        // 5. vitabridge_watchfaces prefs (covers/title/note/package:/StringSet)
        val wfPrefs = ctx.getSharedPreferences(VitaBridgeZipBackupHelper.WATCHFACES_PREFS_NAME, Context.MODE_PRIVATE)
        val expectedTags = linkedSetOf("sport", "amoled")
        assertTrue(
            wfPrefs.edit()
                .putString("package:$address:face_1", wfFilename)
                .putString("title:$address:face_1", "CyberNeon")
                .putString("name:$address:face_1", "Custom Name")
                .putString("note:$address:face_1", "Training face")
                .putString("libtitle:$wfFilename", "CyberNeon Lib")
                .putStringSet("tags:$address", expectedTags)
                .commit()
        )

        val backupZip = tempFolder.newFile("roundtrip.zip")
        ZipOutputStream(FileOutputStream(backupZip)).use { zipOut ->
            VitaBridgeZipBackupHelper.exportPrivateData(ctx, zipOut)
        }

        // Verify manifest structure
        ZipFile(backupZip).use { zf ->
            val manifestEntry = zf.getEntry(VitaBridgeZipBackupHelper.MANIFEST_ENTRY)
            assertTrue(manifestEntry != null)
            val manifest = JSONObject(zf.getInputStream(manifestEntry).bufferedReader().readText())
            assertEquals(1, manifest.getInt("schemaVersion"))
            assertEquals(3, manifest.getJSONArray("includedDirs").length())
            assertEquals(1, manifest.getJSONArray("includedFiles").length())
            assertEquals(1, manifest.getJSONArray("includedPrefs").length())
        }

        // Clobber local state with dirty leftovers before restoring
        resetAppPrivateState(ctx)
        File(workoutsDir, "stale.txt").apply { parentFile?.mkdirs(); writeText("stale") }
        File(wfLibDir, "stale.hwt").apply { parentFile?.mkdirs(); writeText("stale") }
        File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_WATCHFACE_COVERS}/dirty/old.jpg")
            .apply { parentFile?.mkdirs(); writeText("stale") }
        avatarFile.writeText("wrong avatar")
        wfPrefs.edit().putString("stale_key", "stale_value").commit()

        val failedFiles = mutableListOf<String>()
        ZipFile(backupZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(ctx, zf, failedFiles)
        }

        assertTrue("Unexpected failedFiles: $failedFiles", failedFiles.isEmpty())

        // Stale files must be gone
        assertFalse(File(workoutsDir, "stale.txt").exists())
        assertFalse(File(wfLibDir, "stale.hwt").exists())
        assertFalse(File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_WATCHFACE_COVERS}/dirty/old.jpg").exists())
        assertNull(wfPrefs.getString("stale_key", null))

        // Restored files and timestamps
        assertTrue(indexFile.isFile)
        assertTrue(indexFile.readText(StandardCharsets.UTF_8).contains("import_abc"))
        assertTrue(abs(indexFile.lastModified() - tsIndex) <= 2000L)

        assertTrue(trackFile.isFile)
        assertArrayEquals(trackBytes, trackFile.readBytes())
        assertTrue(abs(trackFile.lastModified() - tsTrack) <= 2000L)

        assertTrue(wfFile.isFile)
        assertArrayEquals(wfBytes, wfFile.readBytes())
        assertTrue(abs(wfFile.lastModified() - tsWatchface) <= 2000L)

        assertTrue(coverFile.isFile)
        assertArrayEquals(coverBytes, coverFile.readBytes())
        assertTrue(abs(coverFile.lastModified() - tsCover) <= 2000L)

        assertTrue(avatarFile.isFile)
        assertArrayEquals(avatarBytes, avatarFile.readBytes())
        assertTrue(abs(avatarFile.lastModified() - tsAvatar) <= 2000L)

        // Restored prefs
        assertEquals(wfFilename, wfPrefs.getString("package:$address:face_1", null))
        assertEquals("CyberNeon", wfPrefs.getString("title:$address:face_1", null))
        assertEquals("Custom Name", wfPrefs.getString("name:$address:face_1", null))
        assertEquals("Training face", wfPrefs.getString("note:$address:face_1", null))
        assertEquals("CyberNeon Lib", wfPrefs.getString("libtitle:$wfFilename", null))
        assertEquals(expectedTags, wfPrefs.getStringSet("tags:$address", null))
    }

    @Test
    fun exportHandlesNonHashSetStringSetSafely() {
        val nonHashSet: Set<String> = Collections.unmodifiableSet(linkedSetOf("alpha", "beta"))
        val fakePrefs = object : SharedPreferences {
            override fun getAll(): MutableMap<String, *> = mutableMapOf(
                "non_hash_set" to nonHashSet,
                "label" to "ok",
            )
            override fun getString(key: String?, defValue: String?) = defValue
            override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
            override fun getInt(key: String?, defValue: Int) = defValue
            override fun getLong(key: String?, defValue: Long) = defValue
            override fun getFloat(key: String?, defValue: Float) = defValue
            override fun getBoolean(key: String?, defValue: Boolean) = defValue
            override fun contains(key: String?) = false
            override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
            override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
            override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        }

        val json = VitaBridgeZipBackupHelper.exportSharedPreferencesSafely(fakePrefs).toJson()
        val parsed = JsonBackupPreferences.fromJson(ByteArrayInputStream(json.toByteArray(StandardCharsets.UTF_8)))
        val target = appContext().getSharedPreferences("test_non_hashset_restore", Context.MODE_PRIVATE)
        target.edit().clear().commit()
        assertTrue(parsed.importInto(target))
        assertEquals(setOf("alpha", "beta"), target.getStringSet("non_hash_set", null))
        assertEquals("ok", target.getString("label", null))
    }

    @Test
    fun emptyBackupWithManifestClearsDirtyLeftoversAndDeletedAvatar() {
        val ctx = appContext()
        resetAppPrivateState(ctx)

        // Export an empty backup (no workouts, no watchfaces, no covers, no avatar)
        val emptyBackupZip = tempFolder.newFile("empty-with-manifest.zip")
        ZipOutputStream(FileOutputStream(emptyBackupZip)).use { zipOut ->
            VitaBridgeZipBackupHelper.exportPrivateData(ctx, zipOut)
        }

        // Populate dirty data on target device (old workouts, watchfaces, covers, avatar, prefs)
        val dirtyTrack = File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_IMPORTED_WORKOUTS}/tracks/old.gpx")
            .apply { parentFile?.mkdirs(); writeText("old track") }
        val dirtyWf = File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_WATCHFACE_LIBRARY}/old.hnt")
            .apply { parentFile?.mkdirs(); writeText("old wf") }
        val dirtyCover = File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_WATCHFACE_COVERS}/AA/old.jpg")
            .apply { parentFile?.mkdirs(); writeText("old cover") }
        val dirtyAvatar = File(ctx.filesDir, VitaBridgeZipBackupHelper.FILE_PROFILE_AVATAR)
            .apply { writeText("old avatar") }
        val wfPrefs = ctx.getSharedPreferences(VitaBridgeZipBackupHelper.WATCHFACES_PREFS_NAME, Context.MODE_PRIVATE)
        wfPrefs.edit().putString("package:AA:1", "old.hnt").commit()

        val failedFiles = mutableListOf<String>()
        ZipFile(emptyBackupZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(ctx, zf, failedFiles)
        }

        assertTrue(failedFiles.isEmpty())
        assertFalse(dirtyTrack.exists())
        assertFalse(dirtyWf.exists())
        assertFalse(dirtyCover.exists())
        assertFalse(dirtyAvatar.exists())
        assertTrue(wfPrefs.all.isEmpty())
    }

    @Test
    fun manifestWithDeclaredPrefsButNoPrefsEntryClearsTargetPrefs() {
        val ctx = appContext()
        resetAppPrivateState(ctx)

        val wfPrefs = ctx.getSharedPreferences(VitaBridgeZipBackupHelper.WATCHFACES_PREFS_NAME, Context.MODE_PRIVATE)
        wfPrefs.edit().putString("old_key", "old_val").commit()

        val zipFile = tempFolder.newFile("manifest-no-prefs-entry.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zipOut ->
            zipOut.putNextEntry(ZipEntry(VitaBridgeZipBackupHelper.MANIFEST_ENTRY))
            zipOut.write(VitaBridgeZipBackupHelper.buildManifestJson().toString().toByteArray(StandardCharsets.UTF_8))
            zipOut.closeEntry()
        }

        val failedFiles = mutableListOf<String>()
        ZipFile(zipFile).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(ctx, zf, failedFiles)
        }

        assertTrue(failedFiles.isEmpty())
        assertTrue(wfPrefs.all.isEmpty())
    }

    @Test
    fun backupWithoutManifestReplacesOnlyPresentBuckets() {
        val ctx = appContext()
        resetAppPrivateState(ctx)

        val existingWorkout = File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_IMPORTED_WORKOUTS}/index.json")
            .apply { parentFile?.mkdirs(); writeText("keep-me") }
        val oldWf = File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_WATCHFACE_LIBRARY}/old.hnt")
            .apply { parentFile?.mkdirs(); writeText("old") }
        val existingAvatar = File(ctx.filesDir, VitaBridgeZipBackupHelper.FILE_PROFILE_AVATAR)
            .apply { writeText("keep-avatar") }

        val partialZip = tempFolder.newFile("no-manifest-partial.zip")
        ZipOutputStream(FileOutputStream(partialZip)).use { zipOut ->
            zipOut.putNextEntry(ZipEntry("${VitaBridgeZipBackupHelper.PRIVATE_FILES_PREFIX}${VitaBridgeZipBackupHelper.DIR_WATCHFACE_LIBRARY}/new.hnt"))
            zipOut.write("new-wf".toByteArray(StandardCharsets.UTF_8))
            zipOut.closeEntry()
        }

        val failedFiles = mutableListOf<String>()
        ZipFile(partialZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(ctx, zf, failedFiles)
        }

        assertTrue(failedFiles.isEmpty())
        assertFalse(oldWf.exists())
        assertTrue(File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_WATCHFACE_LIBRARY}/new.hnt").isFile)
        assertTrue(existingWorkout.isFile)
        assertEquals("keep-me", existingWorkout.readText())
        assertTrue(existingAvatar.isFile)
        assertEquals("keep-avatar", existingAvatar.readText())
    }

    @Test
    fun secretsAreHardExcludedFromBothExportAndImport() {
        val ctx = appContext()
        resetAppPrivateState(ctx)

        // Store secrets directly in vitabridge_hub_secrets and vitabridge_cloud_secrets
        val hubSecrets = ctx.getSharedPreferences(VitaBridgeZipBackupHelper.HUB_SECRETS_PREFS_NAME, Context.MODE_PRIVATE)
        val cloudSecrets = ctx.getSharedPreferences(VitaBridgeZipBackupHelper.CLOUD_SECRETS_PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(
            hubSecrets.edit()
                .putString("webhook_bearer_token", "original-bearer-secret")
                .putString("webhook_hmac_secret", "original-hmac-secret")
                .commit()
        )
        assertTrue(
            cloudSecrets.edit()
                .putString("cloud_token", "original-cloud-token")
                .commit()
        )

        // Export must never contain any secret entry or secret text
        val exportedZip = tempFolder.newFile("no-secrets.zip")
        ZipOutputStream(FileOutputStream(exportedZip)).use { zipOut ->
            VitaBridgeZipBackupHelper.exportPrivateData(ctx, zipOut)
        }
        ZipFile(exportedZip).use { zf ->
            val entries = zf.entries().toList()
            assertFalse(entries.any { it.name.contains("vitabridge_hub_secrets") })
            assertFalse(entries.any { it.name.contains("vitabridge_cloud_secrets") })
            for (entry in entries) {
                val content = zf.getInputStream(entry).readBytes().toString(StandardCharsets.UTF_8)
                assertFalse(content.contains("original-bearer-secret"))
                assertFalse(content.contains("original-hmac-secret"))
                assertFalse(content.contains("original-cloud-token"))
            }
        }

        // Malicious ZIP containing preferences/vitabridge_hub_secrets.json & vitabridge_cloud_secrets.json
        val evilZip = tempFolder.newFile("evil-secrets.zip")
        val evilJson = JsonBackupPreferences(
            mapOf(
                "webhook_bearer_token" to JsonBackupPreferences.StringPreferenceValue("tampered-bearer"),
                "webhook_hmac_secret" to JsonBackupPreferences.StringPreferenceValue("tampered-hmac"),
                "cloud_token" to JsonBackupPreferences.StringPreferenceValue("tampered-cloud"),
            )
        ).toJson()
        ZipOutputStream(FileOutputStream(evilZip)).use { zipOut ->
            zipOut.putNextEntry(ZipEntry("preferences/vitabridge_hub_secrets.json"))
            zipOut.write(evilJson.toByteArray(StandardCharsets.UTF_8))
            zipOut.closeEntry()

            zipOut.putNextEntry(ZipEntry("preferences/vitabridge_cloud_secrets.json"))
            zipOut.write(evilJson.toByteArray(StandardCharsets.UTF_8))
            zipOut.closeEntry()

            zipOut.putNextEntry(ZipEntry(VitaBridgeZipBackupHelper.MANIFEST_ENTRY))
            zipOut.write(VitaBridgeZipBackupHelper.buildManifestJson().toString().toByteArray(StandardCharsets.UTF_8))
            zipOut.closeEntry()
        }

        val failedFiles = mutableListOf<String>()
        ZipFile(evilZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(ctx, zf, failedFiles)
        }

        assertEquals("original-bearer-secret", hubSecrets.getString("webhook_bearer_token", null))
        assertEquals("original-hmac-secret", hubSecrets.getString("webhook_hmac_secret", null))
        assertEquals("original-cloud-token", cloudSecrets.getString("cloud_token", null))
    }

    @Test
    fun safShadowsThumbCacheAndTmpFilesAreExcludedFromExport() {
        val ctx = appContext()
        resetAppPrivateState(ctx)

        // Derived/temp files that must NOT be exported
        File(ctx.filesDir, "vitabridge_saf_shadow_1234.jsonl").writeText("shadow")
        File(ctx.filesDir, "vitabridge_saf_day_1234_2026-12-06.jsonl").writeText("day")
        File(ctx.filesDir, "vb_wf_thumbs/installed_123/cover.jpg").apply {
            parentFile?.mkdirs()
            writeText("thumb")
        }
        File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_IMPORTED_WORKOUTS}/index.json.tmp").apply {
            parentFile?.mkdirs()
            writeText("tmp-index")
        }
        File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_WATCHFACE_LIBRARY}/draft.hnt.tmp").apply {
            parentFile?.mkdirs()
            writeText("tmp-wf")
        }
        // Valid file to verify normal whitelist still works
        File(ctx.filesDir, "${VitaBridgeZipBackupHelper.DIR_WATCHFACE_LIBRARY}/valid.hnt").apply {
            parentFile?.mkdirs()
            writeText("valid-wf")
        }

        val zipFile = tempFolder.newFile("exclusions.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zipOut ->
            VitaBridgeZipBackupHelper.exportPrivateData(ctx, zipOut)
        }

        ZipFile(zipFile).use { zf ->
            val names = zf.entries().asSequence().map { it.name }.toSet()
            assertTrue("${VitaBridgeZipBackupHelper.PRIVATE_FILES_PREFIX}${VitaBridgeZipBackupHelper.DIR_WATCHFACE_LIBRARY}/valid.hnt" in names)
            assertFalse(names.any { it.contains("vitabridge_saf_shadow") })
            assertFalse(names.any { it.contains("vitabridge_saf_day") })
            assertFalse(names.any { it.contains("vb_wf_thumbs") })
            assertFalse(names.any { it.endsWith(".tmp") })
        }
    }

    @Test
    fun zipSlipAndNonWhitelistedPathsAreRejectedWithoutDiskWrites() {
        val ctx = appContext()
        resetAppPrivateState(ctx)

        val maliciousPaths = listOf(
            "vitabridge/files/../../evil.txt",
            "vitabridge/files/vb_imported_workouts/../escape.txt",
            "vitabridge/files/other/foo.txt",
            "vitabridge/files/vb_imported_workouts/sub\\backslash.txt",
            "/vitabridge/files/vb_imported_workouts/leading_slash.txt",
            "vitabridge/files/vb_imported_workouts/null\u0000byte.txt",
            "vitabridge/files//vb_imported_workouts/empty_segment.txt",
            "vitabridge/files/vb_wf_thumbs/thumb.jpg",
            "vitabridge/files/vb_imported_workouts/index.json.tmp",
        )

        val evilZip = tempFolder.newFile("zip-slip.zip")
        ZipOutputStream(FileOutputStream(evilZip)).use { zipOut ->
            // Harmless directory entry should be skipped cleanly without writing files
            zipOut.putNextEntry(ZipEntry("vitabridge/files/vb_imported_workouts/"))
            zipOut.closeEntry()

            for (path in maliciousPaths) {
                zipOut.putNextEntry(ZipEntry(path))
                zipOut.write("evil".toByteArray(StandardCharsets.UTF_8))
                zipOut.closeEntry()
            }

            // One legitimate file to ensure valid restore continues alongside rejected entries
            zipOut.putNextEntry(ZipEntry("vitabridge/files/watchface-library/good.hnt"))
            zipOut.write("good".toByteArray(StandardCharsets.UTF_8))
            zipOut.closeEntry()
        }

        val failedFiles = mutableListOf<String>()
        ZipFile(evilZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(ctx, zf, failedFiles)
        }

        for (malicious in maliciousPaths) {
            assertTrue("Expected $malicious in failedFiles, got $failedFiles", malicious in failedFiles)
        }
        assertFalse("Directory entry should not fail", "vitabridge/files/vb_imported_workouts/" in failedFiles)

        // Nothing escaped onto disk
        assertFalse(File(ctx.filesDir.parentFile, "evil.txt").exists())
        assertFalse(File(ctx.filesDir.parentFile?.parentFile, "evil.txt").exists())
        assertFalse(File(ctx.filesDir, "escape.txt").exists())
        assertFalse(File(ctx.filesDir, "other/foo.txt").exists())
        assertFalse(File(ctx.filesDir, "vb_wf_thumbs/thumb.jpg").exists())
        assertFalse(File(ctx.filesDir, "vb_imported_workouts/index.json.tmp").exists())

        // Legitimate file still restored
        val good = File(ctx.filesDir, "watchface-library/good.hnt")
        assertTrue(good.isFile)
        assertEquals("good", good.readText())
    }

    @Test
    fun legacyOrUpstreamZipWithoutVitabridgeEntriesSucceedsSilently() {
        val ctx = appContext()
        resetAppPrivateState(ctx)

        val existingAvatar = File(ctx.filesDir, VitaBridgeZipBackupHelper.FILE_PROFILE_AVATAR).apply {
            writeText("preserve-existing")
        }

        val legacyZip = tempFolder.newFile("upstream-legacy.zip")
        ZipOutputStream(FileOutputStream(legacyZip)).use { zipOut ->
            zipOut.putNextEntry(ZipEntry("gadgetbridge.json"))
            zipOut.write("{}".toByteArray(StandardCharsets.UTF_8))
            zipOut.closeEntry()
            zipOut.putNextEntry(ZipEntry("preferences/global.json"))
            zipOut.write("""{"preferences":{}}""".toByteArray(StandardCharsets.UTF_8))
            zipOut.closeEntry()
        }

        val failedFiles = mutableListOf<String>()
        ZipFile(legacyZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(ctx, zf, failedFiles)
        }

        assertTrue(failedFiles.isEmpty())
        assertTrue(existingAvatar.isFile)
        assertEquals("preserve-existing", existingAvatar.readText())
    }

    @Test
    fun postImportDialogMessageFormatsBilingualNoticeWithAndWithoutWarnings() {
        val enCtx = localizedContext(Locale.ENGLISH)
        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)

        val enNoWarn = VitaBridgeZipBackupHelper.buildPostImportDialogMessage(enCtx, null)
        assertTrue(enNoWarn.startsWith(enCtx.getString(R.string.backup_restore_restart_summary, enCtx.getString(R.string.app_name))))
        assertTrue(enNoWarn.contains("Health Connect"))
        assertTrue(enNoWarn.contains("SAF"))
        assertTrue(enNoWarn.contains("Webhook"))

        val enWithWarn = VitaBridgeZipBackupHelper.buildPostImportDialogMessage(enCtx, "2 files failed")
        assertTrue(enWithWarn.startsWith(enNoWarn))
        assertTrue(enWithWarn.endsWith("\n\n2 files failed"))

        val zhNoWarn = VitaBridgeZipBackupHelper.buildPostImportDialogMessage(zhCtx, null)
        assertTrue(zhNoWarn.startsWith(zhCtx.getString(R.string.backup_restore_restart_summary, zhCtx.getString(R.string.app_name))))
        assertTrue(zhNoWarn.contains("Health Connect"))
        assertTrue(zhNoWarn.contains("SAF"))
        assertTrue(zhNoWarn.contains("Webhook"))
        assertTrue(zhNoWarn.contains("令牌"))

        val zhWithWarn = VitaBridgeZipBackupHelper.buildPostImportDialogMessage(zhCtx, "1 个文件失败")
        assertTrue(zhWithWarn.startsWith(zhNoWarn))
        assertTrue(zhWithWarn.endsWith("\n\n1 个文件失败"))
    }
}
