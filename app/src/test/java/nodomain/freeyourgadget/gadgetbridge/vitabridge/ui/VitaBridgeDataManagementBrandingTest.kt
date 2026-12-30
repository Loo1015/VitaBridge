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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.DataManagementActivity
import nodomain.freeyourgadget.gadgetbridge.util.FileUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "en")
class VitaBridgeDataManagementBrandingTest {

    private val repoRoot: File = locateRepoRoot()
    private val enStringsFile = File(repoRoot, "app/src/main/res/values/strings.xml")
    private val zhStringsFile = File(repoRoot, "app/src/main/res/values-zh-rCN/strings.xml")

    private fun localizedContext(locale: Locale): Context {
        val base = RuntimeEnvironment.getApplication()
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    @Test
    fun defaultBackupZipFilenameRespectsVitaBridgeAndUpstreamModes() {
        val fixedNow = Date(1796554431901L)
        val expectedStamp = SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT).format(fixedNow)

        assertTrue(VitaBridgeUiMode.isEnabled())
        assertEquals(
            "vitabridge_${expectedStamp}.zip",
            DataManagementActivity.buildDefaultBackupZipFilename(VitaBridgeUiMode.isEnabled(), fixedNow),
        )
        assertEquals(
            "vitabridge_${expectedStamp}.zip",
            DataManagementActivity.buildDefaultBackupZipFilename(true, fixedNow),
        )
        assertEquals(
            "gadgetbridge_${expectedStamp}.zip",
            DataManagementActivity.buildDefaultBackupZipFilename(false, fixedNow),
        )
    }

    @Test
    fun vitabridgeBackupAndDataManagementStringsFormatWithoutBrandingLeaks() {
        val enCtx = localizedContext(Locale.ENGLISH)
        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)

        val enNoArgs = listOf(
            R.string.activity_db_management_backup_restore_explanation,
            R.string.vendor_data_import_no_devices,
        )
        val zhNoArgs = listOf(
            R.string.activity_db_management_backup_restore_explanation,
            R.string.dbmanagementactivity_overwrite_database_confirmation,
            R.string.backup_restore_abort_import_confirmation,
            R.string.vendor_data_import_no_devices,
        )

        for (resId in enNoArgs) {
            val text = enCtx.getString(resId)
            assertTrue("EN string $resId should be non-blank", text.isNotBlank())
            assertFalse("EN string $resId leaked Gadgetbridge: $text", text.contains("Gadgetbridge", ignoreCase = true))
        }
        for (resId in zhNoArgs) {
            val text = zhCtx.getString(resId)
            assertTrue("ZH string $resId should be non-blank", text.isNotBlank())
            assertFalse("ZH string $resId leaked Gadgetbridge: $text", text.contains("Gadgetbridge", ignoreCase = true))
        }

        val enUnknownApp = enCtx.getString(R.string.backup_restore_unknown_app_id, "nodomain.freeyourgadget.gadgetbridge")
        assertTrue(enUnknownApp.contains("nodomain.freeyourgadget.gadgetbridge"))
        val zhUnknownApp = zhCtx.getString(R.string.backup_restore_unknown_app_id, "nodomain.freeyourgadget.gadgetbridge")
        assertTrue(zhUnknownApp.contains("nodomain.freeyourgadget.gadgetbridge"))

        assertEquals(
            "Exporting files… 3 of 10",
            enCtx.getString(R.string.backup_restore_exporting_files_i_of_n, 3, 10),
        )
        assertEquals(
            "正在导出文件… 3 / 10",
            zhCtx.getString(R.string.backup_restore_exporting_files_i_of_n, 3, 10),
        )
        assertEquals(
            "Importing files… 4 of 12",
            enCtx.getString(R.string.backup_restore_importing_files_i_of_n, 4, 12),
        )
        assertEquals(
            "正在导入文件… 4 / 12",
            zhCtx.getString(R.string.backup_restore_importing_files_i_of_n, 4, 12),
        )
        assertEquals(
            "Steps, manual entries from the app (5)",
            enCtx.getString(R.string.vendor_data_import_app_category_count, "Steps", 5),
        )
        assertEquals(
            "步数，来自该应用的手动记录（5）",
            zhCtx.getString(R.string.vendor_data_import_app_category_count, "步数", 5),
        )
        val enAppName = enCtx.getString(R.string.app_name)
        val zhAppName = zhCtx.getString(R.string.app_name)
        assertTrue(enAppName.startsWith("VitaBridge"))
        assertTrue(zhAppName.startsWith("VitaBridge"))
        assertEquals("VitaBridge", extractStrings(enStringsFile)["app_name"])
        assertEquals(
            "$enAppName will now restart.",
            enCtx.getString(R.string.backup_restore_restart_summary, enAppName),
        )
        assertEquals(
            "$zhAppName 将会重启。",
            zhCtx.getString(R.string.backup_restore_restart_summary, zhAppName),
        )
    }

    @Test
    fun legacyImportExportExplanationDocumentsRealDatabaseFilenamesHonestly() {
        val enCtx = localizedContext(Locale.ENGLISH)
        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)

        val enText = enCtx.getString(R.string.activity_db_management_import_export_explanation)
        val zhText = zhCtx.getString(R.string.activity_db_management_import_export_explanation)

        assertTrue(enText.contains("uninstall VitaBridge"))
        assertTrue(enText.contains("Gadgetbridge - device and activity database (upstream-compatible filename)"))
        assertTrue(enText.contains("Gadgetbridge_date - database exported on a date (upstream-compatible filename)"))
        assertFalse(enText.contains("uninstall Gadgetbridge"))

        assertTrue(zhText.contains("卸载 VitaBridge"))
        assertTrue(zhText.contains("Gadgetbridge - 设备与活动数据库（沿用上游兼容文件名）"))
        assertTrue(zhText.contains("Gadgetbridge_date - 按日期备份的数据库（沿用上游兼容文件名）"))
        assertFalse(zhText.contains("卸载Gadgetbridge"))
        assertFalse(zhText.contains("卸载 Gadgetbridge"))
    }

    @Test
    fun vitabridgeOverlayFilesHaveNoUnexpectedGadgetbridgeMentions() {
        val brandCleanKeys = setOf(
            "about_activity_title",
            "gadgetbridge_running",
            "activity_db_management_backup_restore_explanation",
            "dbmanagementactivity_overwrite_database_confirmation",
            "backup_restore_abort_import_confirmation",
            "vendor_data_import_no_devices",
            "health_connect_sleep_session_notes",
            "service_notification_collector_service_title",
            "prompt_restart_gadgetbridge",
            "share_log_warning",
            "wifi_ftp_explainer",
            "qs_tile_label_1",
            "qs_tile_label_2",
            "qs_tile_label_3",
            "qs_tile_label_4",
            "qs_tile_label_5",
            "qs_tile_label_6",
            "qs_tile_label_7",
            "qs_tile_label_8",
            "qs_tile_label_9",
            "qs_tile_label_10",
        )

        for (file in listOf(enStringsFile, zhStringsFile)) {
            val entries = extractStrings(file)
            val unexpected = entries.filter { (key, value) ->
                key in brandCleanKeys && value.contains("Gadgetbridge", ignoreCase = true)
            }
            assertTrue(
                "Unexpected Gadgetbridge mention in ${file.path}: $unexpected",
                unexpected.isEmpty(),
            )
        }
    }

    @Test
    fun knownPackagesIncludeVitaBridgeAndUpstreamVariants() {
        val packages = FileUtils.KNOWN_PACKAGES
        val vbNoPebble = "nodomain.freeyourgadget.vitabridge.nightly_nopebble"
        val vbNightly = "nodomain.freeyourgadget.vitabridge.nightly"
        val vbDebug = "nodomain.freeyourgadget.vitabridge.debug"
        val vbBase = "nodomain.freeyourgadget.vitabridge"

        assertTrue(packages.contains(vbNoPebble))
        assertTrue(packages.contains(vbNightly))
        assertTrue(packages.contains(vbDebug))
        assertTrue(packages.contains(vbBase))
        assertTrue(packages.contains("nodomain.freeyourgadget.gadgetbridge"))

        // Longer VitaBridge suffixes must precede the base package so tryFixPath() does not truncate them.
        assertTrue(packages.indexOf(vbNoPebble) < packages.indexOf(vbBase))
        assertTrue(packages.indexOf(vbNightly) < packages.indexOf(vbBase))
        assertTrue(packages.indexOf(vbDebug) < packages.indexOf(vbBase))
    }

    private fun extractStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(file)
            .apply { documentElement.normalize() }
        val out = linkedMapOf<String, String>()
        val list = doc.getElementsByTagName("string")
        for (i in 0 until list.length) {
            val el = list.item(i) as Element
            out[el.getAttribute("name")] = el.textContent.orEmpty()
        }
        return out
    }

    private companion object {
        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            throw IllegalStateException("Could not locate the VitaBridge repo root from ${System.getProperty("user.dir")}")
        }
    }
}
