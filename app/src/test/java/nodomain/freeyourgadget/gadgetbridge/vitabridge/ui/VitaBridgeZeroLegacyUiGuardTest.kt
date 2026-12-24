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

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Static guard ensuring VitaBridge hardware sub-pages stay on Direction A layout overrides
 * and no VitaBridge code launches retired legacy Activities.
 */
class VitaBridgeZeroLegacyUiGuardTest {
    private val repoRoot: File = locateRepoRoot()
    private val mainJavaRoot = File(repoRoot, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge")
    private val vitaJavaRoot = File(mainJavaRoot, "vitabridge")
    private val mainLayouts = File(repoRoot, "app/src/main/res/layout")
    private val vitaLayouts = File(repoRoot, "app/src/vitabridge/res/layout")

    @Test
    fun batch2bLayoutOverridesExistPreserveIdsAndUseDirectionATokens() {
        val offenders = mutableListOf<String>()
        for (name in BATCH_2B_LAYOUT_OVERRIDES) {
            val overrideFile = File(vitaLayouts, name)
            val originalFile = File(mainLayouts, name)
            if (!overrideFile.isFile) {
                offenders += "$name: missing override under app/src/vitabridge/res/layout/"
                continue
            }
            if (!originalFile.isFile) {
                offenders += "$name: missing original under app/src/main/res/layout/"
                continue
            }
            val overrideText = overrideFile.readText()
            val overrideDoc = parseXml(overrideFile)
            val originalDoc = parseXml(originalFile)
            if (overrideDoc == null) {
                offenders += "$name: override XML is unparseable"
                continue
            }
            if (originalDoc == null) {
                offenders += "$name: original XML is unparseable"
                continue
            }

            // Red line: scrollable / clipping containers must never set clipChildren="false".
            checkScrollClipping(name, overrideDoc.documentElement, offenders)

            // Direction A surface / canvas token presence.
            if (DIRECTION_A_TOKENS.none { overrideText.contains(it) }) {
                offenders += "$name: must reference at least one Direction A token ($DIRECTION_A_TOKENS)"
            }

            // Disallow cyan/legacy primary tokens in Batch 2B overrides.
            for (forbidden in FORBIDDEN_COLOR_TOKENS) {
                if (overrideText.contains(forbidden)) {
                    offenders += "$name: contains forbidden token $forbidden"
                }
            }

            // Preserve every android:id from the upstream original layout.
            val originalIds = collectIds(originalDoc.documentElement)
            val overrideIds = collectIds(overrideDoc.documentElement)
            val missingIds = originalIds - overrideIds
            if (missingIds.isNotEmpty()) {
                offenders += "$name: missing original android:id(s): ${missingIds.sorted()}"
            }
        }

        assertTrue(
            "Batch 2B Direction A layout override violations:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun vitabridgePackageNeverDirectlyLaunchesLegacyActivities() {
        val offenders = mutableListOf<String>()
        val files = vitaJavaRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .toList()
        assertTrue("Expected VitaBridge source files under ${vitaJavaRoot.path}", files.isNotEmpty())

        for (file in files) {
            val stripped = stripCommentsPreservingLines(file.readText())
            for (activity in FORBIDDEN_LEGACY_ACTIVITIES) {
                val launchPatterns = listOf(
                    Regex("""\b$activity::class\.java\b"""),
                    Regex("""\b$activity\.class\b"""),
                    Regex("""ComponentName\([^)]*\b$activity\b"""),
                    Regex("""setClassName\([^)]*\b$activity\b"""),
                )
                for (pattern in launchPatterns) {
                    pattern.findAll(stripped).forEach { match ->
                        val line = stripped.take(match.range.first).count { it == '\n' } + 1
                        val lineText = stripped.lineSequence().elementAt(line - 1).trim()
                        offenders += "${file.relativeTo(repoRoot)}:$line ($activity): $lineText"
                    }
                }
            }
        }

        assertTrue(
            "VitaBridge code must not directly launch legacy Activities:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun allReachableUpstreamActivitiesHaveDirectionAOverrideOrSettingsBase() {
        val offenders = mutableListOf<String>()
        for (activityName in REACHABLE_UPSTREAM_ACTIVITIES) {
            val sourceFile = findActivitySource(activityName)
            if (sourceFile == null) {
                offenders += "$activityName: source file not found"
                continue
            }
            val text = sourceFile.readText()
            if (Regex("""\bAbstractSettingsActivityV2\b""").containsMatchIn(text)) {
                continue
            }

            val layouts = extractActivityLayouts(text)
            if (activityName == "HeartRateSettingsActivity") {
                layouts += setOf(
                    "fragment_heart_rate_settings.xml",
                    "fragment_heart_rate_settings_limit.xml",
                    "fragment_heart_rate_settings_zones.xml",
                )
            }
            if (layouts.isEmpty()) {
                offenders += "$activityName: does not extend AbstractSettingsActivityV2 and no layout detected"
                continue
            }
            for (layout in layouts.sorted()) {
                if (!File(vitaLayouts, layout).isFile) {
                    offenders += "$activityName: missing Direction A override app/src/vitabridge/res/layout/$layout"
                }
            }
        }

        // Track concurrent Batch 2A overrides explicitly so they can be flipped into enforcement after merge.
        assertTrue(
            "PENDING_BATCH_2A_OVERRIDES should document all 4 concurrent Batch 2A layouts",
            PENDING_BATCH_2A_OVERRIDES.size == 4,
        )
        for (pending in PENDING_BATCH_2A_OVERRIDES) {
            if (!File(mainLayouts, pending).isFile) {
                offenders += "PENDING_BATCH_2A_OVERRIDES: original layout missing: $pending"
            }
        }

        assertTrue(
            "Reachable upstream Activities missing Direction A overrides:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    private fun findActivitySource(activityName: String): File? {
        if (activityName == "CalibrationActivity") {
            return File(mainJavaRoot, "devices/qhybrid/CalibrationActivity.java").takeIf { it.isFile }
        }
        return mainJavaRoot.walkTopDown()
            .firstOrNull { it.isFile && (it.name == "$activityName.java" || it.name == "$activityName.kt") }
    }

    private fun extractActivityLayouts(source: String): MutableSet<String> {
        val layouts = linkedSetOf<String>()
        Regex("""setContentView\s*\(\s*R\.layout\.([a-z0-9_]+)\s*\)""").findAll(source).forEach {
            layouts += "${it.groupValues[1]}.xml"
        }
        Regex("""\b(Activity[A-Za-z0-9]+Binding)\s*\.\s*inflate\b""").findAll(source).forEach {
            layouts += "${bindingNameToLayout(it.groupValues[1])}.xml"
        }
        return layouts
    }

    private fun bindingNameToLayout(bindingClass: String): String {
        val stem = bindingClass.removeSuffix("Binding")
        return stem.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase()
    }

    private fun checkScrollClipping(fileName: String, element: Element, offenders: MutableList<String>) {
        val simpleTag = element.tagName.substringAfterLast('.')
        if (simpleTag in CLIPPING_BOUNDARIES && element.getAttributeNS(ANDROID_NS, "clipChildren") == "false") {
            val id = element.getAttributeNS(ANDROID_NS, "id").substringAfterLast('/').ifEmpty { "(no id)" }
            offenders += "$fileName [$id]: $simpleTag must not set clipChildren=\"false\""
        }
        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) checkScrollClipping(fileName, child, offenders)
        }
    }

    private fun collectIds(element: Element, out: MutableSet<String> = linkedSetOf()): Set<String> {
        val raw = element.getAttributeNS(ANDROID_NS, "id")
        if (raw.startsWith("@+id/") || raw.startsWith("@id/")) {
            out += raw.substringAfter('/')
        }
        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) collectIds(child, out)
        }
        return out
    }

    private fun parseXml(file: File) = try {
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)
            .apply { documentElement.normalize() }
    } catch (_: Throwable) {
        null
    }

    private fun stripCommentsPreservingLines(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        var inString = false
        var inChar = false
        var inLineComment = false
        var inBlockComment = false
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                inLineComment -> {
                    if (c == '\n') {
                        inLineComment = false
                        out.append(c)
                    }
                    i++
                }
                inBlockComment -> {
                    if (c == '*' && next == '/') {
                        inBlockComment = false
                        i += 2
                    } else {
                        if (c == '\n') out.append(c)
                        i++
                    }
                }
                inString -> {
                    out.append(c)
                    if (c == '\\' && i + 1 < n) {
                        out.append(next)
                        i += 2
                    } else {
                        if (c == '"') inString = false
                        i++
                    }
                }
                inChar -> {
                    out.append(c)
                    if (c == '\\' && i + 1 < n) {
                        out.append(next)
                        i += 2
                    } else {
                        if (c == '\'') inChar = false
                        i++
                    }
                }
                c == '/' && next == '/' -> {
                    inLineComment = true
                    i += 2
                }
                c == '/' && next == '*' -> {
                    inBlockComment = true
                    i += 2
                }
                c == '"' -> {
                    inString = true
                    out.append(c)
                    i++
                }
                c == '\'' -> {
                    inChar = true
                    out.append(c)
                    i++
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

        val CLIPPING_BOUNDARIES = setOf(
            "ScrollView",
            "NestedScrollView",
            "RecyclerView",
            "HorizontalScrollView",
            "CoordinatorLayout",
            "SwipeRefreshLayout",
        )

        val DIRECTION_A_TOKENS = listOf(
            "@color/vb_paper",
            "?android:attr/windowBackground",
            "@color/vb_sheet",
            "@drawable/vb_bg_sheet_card_20",
        )

        val FORBIDDEN_COLOR_TOKENS = listOf(
            "@color/vb_teal",
            "?attr/accent_color",
            "@color/primary_dark",
        )

        val BATCH_2B_LAYOUT_OVERRIDES = listOf(
            "fragment_heart_rate_settings_limit.xml",
            "fragment_heart_rate_settings_zones.xml",
            "activity_workout_template_list.xml",
            "item_workout_template.xml",
            "activity_musicmanager.xml",
            "item_musicmanager_song.xml",
            "activity_internet_firewall.xml",
            "firewall_rule_item.xml",
            "activity_multipoint_pairing.xml",
            "item_multipoint_device.xml",
            "activity_audio_recordings.xml",
            "item_audio_recording.xml",
            "activity_ftp_file_browser.xml",
            "activity_watch9_calibration.xml",
            "activity_watchxplus_calibration.xml",
            "activity_qhybrid_calibration.xml",
            "activity_withings_calibration.xml",
        )

        /**
         * Layout overrides being authored concurrently in Batch 2A.
         * Move these into the enforced override set once Batch 2A merges into master.
         */
        val PENDING_BATCH_2A_OVERRIDES = setOf(
            "heart_rate_dialog.xml",
            "activity_maps_track.xml",
            "activity_appinstaller.xml",
            "activity_fragmentappmanager.xml",
        )

        val FORBIDDEN_LEGACY_ACTIVITIES = listOf(
            "ActivityChartsActivity",
            "ChartsPreferencesActivity",
            "AboutActivity",
            "HealthConnectPreferencesActivity",
        )

        val REACHABLE_UPSTREAM_ACTIVITIES = listOf(
            "BatteryInfoActivity",
            "ConfigureAlarms",
            "ConfigureReminders",
            "ConfigureContacts",
            "ConfigureWorldClocks",
            "CalendarSelectionActivity",
            "DataManagementActivity",
            "DiscoveryActivityV2",
            "DeviceTypePickerActivity",
            "DeviceDeleteActivity",
            "DevicePermissionsActivity",
            "AuthKeyActivity",
            "NotificationAppListActivity",
            "AppSpecificNotificationSettingsActivity",
            "NotificationsAppIconUploadActivity",
            "WidgetScreensListActivity",
            "XiaomiVibrationPatternsActivity",
            "LicensesActivity",
            "HeartRateSettingsActivity",
            "WorkoutTemplateListActivity",
            "MusicManagerActivity",
            "InternetFirewallActivity",
            "MultipointPairingActivity",
            "AudioRecordingsActivity",
            "FtpFileBrowserActivity",
            "Watch9CalibrationActivity",
            "LenovoWatchCalibrationActivity",
            "CalibrationActivity",
            "WithingsCalibrationActivity",
        )

        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            throw IllegalStateException("Could not locate VitaBridge repo root from ${System.getProperty("user.dir")}")
        }
    }
}
