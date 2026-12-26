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

import nodomain.freeyourgadget.gadgetbridge.vitabridge.SinkErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class VitaBridgeLocalizationParityTest {

    private val repoRoot: File = locateRepoRoot()
    private val mainEnValuesDir = File(repoRoot, "app/src/main/res/values")
    private val mainZhValuesDir = File(repoRoot, "app/src/main/res/values-zh-rCN")
    private val flavorEnStrings = File(repoRoot, "app/src/vitabridge/res/values/strings.xml")
    private val flavorZhStrings = File(repoRoot, "app/src/vitabridge/res/values-zh-rCN/strings.xml")

    private val hanRegex = Regex("""\p{IsHan}""")
    private val formatSpecRegex = Regex("""%(?:(\d+)\$)?[+#0,(]*(?:\d+)?(?:\.\d+)?([sdfboxXeEgGaAcChH])""")
    private val positionalPrefixRegex = Regex("""^%\d+\$.*""")

    @Test
    fun defaultEnglishStringsContainNoCjkCharacters() {
        val enFiles = discoverStringFiles(mainEnValuesDir)
        assertTrue("Expected vitabridge_strings*.xml files in ${mainEnValuesDir.path}", enFiles.isNotEmpty())

        val offending = mutableListOf<String>()
        for (file in enFiles) {
            val doc = parseXml(file)
            val strings = doc.getElementsByTagName("string")
            for (i in 0 until strings.length) {
                val el = strings.item(i) as Element
                val name = el.getAttribute("name")
                if (hanRegex.containsMatchIn(el.textContent)) {
                    offending += "${file.name}: $name=${el.textContent}"
                }
            }
            val items = doc.getElementsByTagName("item")
            for (i in 0 until items.length) {
                val el = items.item(i) as Element
                if (hanRegex.containsMatchIn(el.textContent)) {
                    val parent = (el.parentNode as? Element)?.getAttribute("name") ?: "?"
                    offending += "${file.name}: $parent[${el.getAttribute("quantity")}]=${el.textContent}"
                }
            }
        }
        assertTrue(
            "Default values/vitabridge_strings*.xml still contain CJK characters:\n${offending.joinToString("\n")}",
            offending.isEmpty()
        )
    }

    @Test
    fun noDuplicateStringKeysWithinOrAcrossResourceFiles() {
        val enFiles = discoverStringFiles(mainEnValuesDir)
        val zhFiles = discoverStringFiles(mainZhValuesDir)
        assertTrue("Expected vitabridge_strings*.xml files in ${mainEnValuesDir.path}", enFiles.isNotEmpty())
        assertTrue("Expected vitabridge_strings*.xml files in ${mainZhValuesDir.path}", zhFiles.isNotEmpty())

        val enDuplicates = findDuplicateStringKeys(enFiles)
        val zhDuplicates = findDuplicateStringKeys(zhFiles)

        assertTrue(
            "Duplicate <string> keys in values/vitabridge_strings*.xml:\n${enDuplicates.joinToString("\n")}",
            enDuplicates.isEmpty()
        )
        assertTrue(
            "Duplicate <string> keys in values-zh-rCN/vitabridge_strings*.xml:\n${zhDuplicates.joinToString("\n")}",
            zhDuplicates.isEmpty()
        )
    }

    @Test
    fun allResourceStringsFollowAndroidLintEscapingAndPositionalRules() {
        val enFlavorDir = File(repoRoot, "app/src/vitabridge/res/values")
        val zhFlavorDir = File(repoRoot, "app/src/vitabridge/res/values-zh-rCN")
        val allFiles = (
            discoverStringFiles(mainEnValuesDir) +
                discoverStringFiles(mainZhValuesDir) +
                listOf(flavorEnStrings, flavorZhStrings).filter { it.isFile } +
                discoverStringFiles(enFlavorDir) +
                discoverStringFiles(zhFlavorDir)
            ).distinctBy { it.canonicalPath }
        val unescapedQuotes = mutableListOf<String>()
        val nonPositionalMultiArgs = mutableListOf<String>()

        for (file in allFiles) {
            val localeTag = file.parentFile?.name ?: "?"
            val doc = parseXml(file)

            val strings = doc.getElementsByTagName("string")
            for (i in 0 until strings.length) {
                val el = strings.item(i) as Element
                val name = el.getAttribute("name")
                val text = el.textContent
                val formatted = el.getAttribute("formatted") != "false"
                if (hasUnescapedSingleQuote(text)) {
                    unescapedQuotes += "$localeTag/${file.name}: $name=$text"
                }
                if (formatted) {
                    val specs = extractRawFormatSpecs(text)
                    if (specs.size > 1 && specs.any { !positionalPrefixRegex.matches(it) }) {
                        nonPositionalMultiArgs += "$localeTag/${file.name}: $name -> $specs"
                    }
                }
            }

            val items = doc.getElementsByTagName("item")
            for (i in 0 until items.length) {
                val el = items.item(i) as Element
                val parent = el.parentNode as? Element
                val parentName = parent?.getAttribute("name") ?: "?"
                val label = "$parentName[${el.getAttribute("quantity")}]"
                val text = el.textContent
                val formatted = el.getAttribute("formatted") != "false" && parent?.getAttribute("formatted") != "false"
                if (hasUnescapedSingleQuote(text)) {
                    unescapedQuotes += "$localeTag/${file.name}: $label=$text"
                }
                if (formatted) {
                    val specs = extractRawFormatSpecs(text)
                    if (specs.size > 1 && specs.any { !positionalPrefixRegex.matches(it) }) {
                        nonPositionalMultiArgs += "$localeTag/${file.name}: $label -> $specs"
                    }
                }
            }
        }

        assertTrue(
            "Unescaped single quotes found in vitabridge_strings*.xml:\n${unescapedQuotes.joinToString("\n")}",
            unescapedQuotes.isEmpty()
        )
        assertTrue(
            "Multi-argument strings must use positional specifiers (%1\$s, etc.):\n${nonPositionalMultiArgs.joinToString("\n")}",
            nonPositionalMultiArgs.isEmpty()
        )
    }

    @Test
    fun allTranslatableKeysExistInSimplifiedChineseWithMatchingPlaceholders() {
        val enFiles = discoverStringFiles(mainEnValuesDir)
        assertTrue("Expected vitabridge_strings*.xml files in ${mainEnValuesDir.path}", enFiles.isNotEmpty())

        val missingFiles = mutableListOf<String>()
        val missingStrings = mutableListOf<String>()
        val missingPlurals = mutableListOf<String>()
        val missingArrays = mutableListOf<String>()
        val mismatchedPlaceholders = mutableListOf<String>()

        for (enFile in enFiles) {
            val zhFile = File(mainZhValuesDir, enFile.name)
            if (!zhFile.isFile) {
                missingFiles += enFile.name
                continue
            }

            val enDoc = parseXml(enFile)
            val zhDoc = parseXml(zhFile)

            val enStrings = extractStrings(enDoc)
            val zhStrings = extractStrings(zhDoc)
            for ((name, entry) in enStrings) {
                if (!entry.translatable) continue
                val zhEntry = zhStrings[name]
                if (zhEntry == null) {
                    missingStrings += "${enFile.name}:$name"
                    continue
                }
                val enSpecs = normalizeFormatSpecs(entry.text)
                val zhSpecs = normalizeFormatSpecs(zhEntry.text)
                if (enSpecs != zhSpecs) {
                    mismatchedPlaceholders += "${enFile.name}:$name: EN=$enSpecs ZH=$zhSpecs"
                }
            }

            val enPlurals = extractPlurals(enDoc)
            val zhPlurals = extractPlurals(zhDoc)
            for ((name, enItems) in enPlurals) {
                val zhItems = zhPlurals[name]
                if (zhItems == null) {
                    missingPlurals += "${enFile.name}:$name"
                    continue
                }
                val enSample = enItems["other"] ?: enItems.values.first()
                val zhSample = zhItems["other"] ?: zhItems.values.first()
                val enSpecs = normalizeFormatSpecs(enSample)
                val zhSpecs = normalizeFormatSpecs(zhSample)
                if (enSpecs != zhSpecs) {
                    mismatchedPlaceholders += "${enFile.name}:plurals/$name: EN=$enSpecs ZH=$zhSpecs"
                }
            }

            val enArrays = extractStringArrays(enDoc)
            val zhArrays = extractStringArrays(zhDoc)
            for ((name, entry) in enArrays) {
                if (entry.translatable && name !in zhArrays) {
                    missingArrays += "${enFile.name}:$name"
                }
            }
        }

        assertTrue("Missing zh-rCN files for EN vitabridge_strings*.xml: $missingFiles", missingFiles.isEmpty())
        assertTrue("Missing zh-rCN <string> keys: $missingStrings", missingStrings.isEmpty())
        assertTrue("Missing zh-rCN <plurals> keys: $missingPlurals", missingPlurals.isEmpty())
        assertTrue("Missing zh-rCN <string-array> keys: $missingArrays", missingArrays.isEmpty())
        assertTrue(
            "Placeholder mismatch between EN and zh-rCN:\n${mismatchedPlaceholders.joinToString("\n")}",
            mismatchedPlaceholders.isEmpty()
        )
    }

    @Test
    fun hookedUpstreamActivitiesContainNoHardcodedHanOutsideComments() {
        val guardedFiles = listOf(
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/AboutUserPreferencesActivity.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/SettingsActivity.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/charts/ActivityListingChartFragment.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/NotificationManagementActivity.java",
        )
        val offenders = mutableListOf<String>()
        for (relPath in guardedFiles) {
            val file = File(repoRoot, relPath)
            assertTrue("Guarded source file missing: $relPath", file.isFile)
            val stripped = stripJavaCommentsPreservingLines(file.readText())
            stripped.lines().forEachIndexed { idx, line ->
                if (hanRegex.containsMatchIn(line)) {
                    offenders += "$relPath:${idx + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue(
            "Hooked upstream activities contain hardcoded Han characters outside comments:\n${offenders.joinToString("\n")}",
            offenders.isEmpty()
        )
    }

    @Test
    fun vitabridgeFlavorStringsAreTranslatableAndDefinedInZhCn() {
        val enEntries = extractStrings(parseXml(flavorEnStrings))
        val zhEntries = extractStrings(parseXml(flavorZhStrings))

        assertFalse("app_name must stay translatable=false", enEntries.getValue("app_name").translatable)

        val requiredTranslatable = listOf(
            "about_activity_title",
            "about_description",
            "gadgetbridge_running",
            "this_is_a_test_notification_from_gadgetbridge",
            "activity_db_management_import_export_explanation",
        )
        for (key in requiredTranslatable) {
            val en = enEntries[key]
            assertTrue("Missing $key in vitabridge/res/values/strings.xml", en != null)
            assertTrue("$key must be translatable in vitabridge/res/values/strings.xml", en!!.translatable)

            val zh = zhEntries[key]
            assertTrue("Missing $key in vitabridge/res/values-zh-rCN/strings.xml", zh != null)
            assertTrue("$key in zh-rCN should be non-blank", zh!!.text.isNotBlank())
        }

        assertEquals("关于 VitaBridge", zhEntries.getValue("about_activity_title").text)
        assertEquals(
            "个人健康数据中枢——支持手环、手表与体脂秤本地同步及多通道开放输出",
            zhEntries.getValue("about_description").text
        )
        assertEquals("VitaBridge 正在后台运行", zhEntries.getValue("gadgetbridge_running").text)

        val brandCleanKeys = listOf(
            "health_connect_sleep_session_notes",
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
            "service_notification_collector_service_title",
            "prompt_restart_gadgetbridge",
            "share_log_warning",
            "wifi_ftp_explainer",
        )
        for (key in brandCleanKeys) {
            val en = enEntries[key]
            val zh = zhEntries[key]
            assertTrue("Missing $key in vitabridge/res/values/strings.xml", en != null)
            assertTrue("Missing $key in vitabridge/res/values-zh-rCN/strings.xml", zh != null)
            assertFalse("Brand leak in EN $key: ${en!!.text}", en.text.contains("gadgetbridge", ignoreCase = true))
            assertFalse("Brand leak in ZH $key: ${zh!!.text}", zh.text.contains("gadgetbridge", ignoreCase = true))
        }
    }

    @Test
    fun vitabridgeFlavorOverrideStringFilesHaveZhCnParity() {
        val enFlavorDir = File(repoRoot, "app/src/vitabridge/res/values")
        val zhFlavorDir = File(repoRoot, "app/src/vitabridge/res/values-zh-rCN")
        val enFiles = enFlavorDir.listFiles { file ->
            file.isFile && file.name.startsWith("vitabridge_strings_") && file.name.endsWith(".xml")
        }?.sortedBy { it.name }.orEmpty()
        assertTrue("Expected flavor override string files under ${enFlavorDir.path}", enFiles.isNotEmpty())

        val offenders = mutableListOf<String>()
        for (enFile in enFiles) {
            val zhFile = File(zhFlavorDir, enFile.name)
            if (!zhFile.isFile) {
                offenders += "Missing zh-rCN file: ${enFile.name}"
                continue
            }
            val enStrings = extractStrings(parseXml(enFile))
            val zhStrings = extractStrings(parseXml(zhFile))
            for ((name, entry) in enStrings) {
                if (!entry.translatable) continue
                val zhEntry = zhStrings[name]
                if (zhEntry == null) {
                    offenders += "${enFile.name}:$name missing in zh-rCN"
                    continue
                }
                val enSpecs = normalizeFormatSpecs(entry.text)
                val zhSpecs = normalizeFormatSpecs(zhEntry.text)
                if (enSpecs != zhSpecs) {
                    offenders += "${enFile.name}:$name placeholder mismatch EN=$enSpecs ZH=$zhSpecs"
                }
            }
        }
        assertTrue("Flavor override parity violations:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun upstreamMainStringsContainsNoMisplacedVbKeys() {
        val mainStrings = File(mainEnValuesDir, "strings.xml")
        val entries = extractStrings(parseXml(mainStrings))
        val misplaced = entries.keys.filter { it.startsWith("vb_") }.sorted()
        assertTrue(
            "Found VitaBridge vb_* keys misplaced in upstream main/res/values/strings.xml: $misplaced",
            misplaced.isEmpty(),
        )
    }

    @Test
    fun dayAndNightVitaBridgeColorTokensMatchOneToOne() {
        val dayFile = File(repoRoot, "app/src/main/res/values/vitabridge_colors.xml")
        val nightFile = File(repoRoot, "app/src/main/res/values-night/vitabridge_colors.xml")
        val dayColors = extractColorNames(parseXml(dayFile))
        val nightColors = extractColorNames(parseXml(nightFile))
        val missingInNight = (dayColors - nightColors).sorted()
        val missingInDay = (nightColors - dayColors).sorted()
        assertTrue(
            "Color parity mismatch between values/ and values-night/ vitabridge_colors.xml " +
                "(missingInNight=$missingInNight, missingInDay=$missingInDay)",
            missingInNight.isEmpty() && missingInDay.isEmpty(),
        )
    }

    @Test
    fun uiShellJvmFallbacksContainNoCjkCharacters() {
        val intervals = listOf(1, 15, 30, 60, 180).map { VitaBridgeUiMode.formatIntervalMinutes(it) }
        for (formatted in intervals) {
            assertFalse("Fallback interval contains CJK: $formatted", hanRegex.containsMatchIn(formatted))
        }
        val errors = (SinkErrorKind.values().toList() + listOf(null)).map {
            VitaBridgeUiMode.formatSinkErrorKind(it)
        }
        for (formatted in errors) {
            assertFalse("Fallback sink error contains CJK: $formatted", hanRegex.containsMatchIn(formatted))
        }
    }

    private data class StringEntry(val translatable: Boolean, val text: String)
    private data class ArrayEntry(val translatable: Boolean, val items: List<String>)

    private fun discoverStringFiles(dir: File): List<File> =
        dir.listFiles { file ->
            file.isFile && file.extension == "xml" && (
                file.name.startsWith("vitabridge_strings") ||
                    (file.name.startsWith("vitabridge_") && file.name.endsWith("_strings.xml")) ||
                    (file.name.startsWith("vb_") && file.name.endsWith("_strings.xml")) ||
                    file.name == "vb_diagnostics.xml"
                )
        }?.sortedBy { it.name }.orEmpty()

    private fun extractColorNames(doc: Document): Set<String> {
        val out = linkedSetOf<String>()
        val list = doc.getElementsByTagName("color")
        for (i in 0 until list.length) {
            val el = list.item(i) as Element
            out += el.getAttribute("name")
        }
        return out
    }

    private fun findDuplicateStringKeys(files: List<File>): List<String> {
        val seen = mutableMapOf<String, String>()
        val duplicates = mutableListOf<String>()
        for (file in files) {
            val doc = parseXml(file)
            val list = doc.getElementsByTagName("string")
            for (i in 0 until list.length) {
                val el = list.item(i) as Element
                val name = el.getAttribute("name")
                val firstFile = seen[name]
                if (firstFile != null) {
                    duplicates += "$name in ${file.name} (already in $firstFile)"
                } else {
                    seen[name] = file.name
                }
            }
        }
        return duplicates
    }

    private fun hasUnescapedSingleQuote(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
            return false
        }
        for (i in text.indices) {
            if (text[i] == '\'') {
                var backslashes = 0
                var j = i - 1
                while (j >= 0 && text[j] == '\\') {
                    backslashes++
                    j--
                }
                if (backslashes % 2 == 0) {
                    return true
                }
            }
        }
        return false
    }

    private fun extractRawFormatSpecs(text: String): List<String> =
        formatSpecRegex.findAll(text.replace("%%", "")).map { it.value }.toList()

    private fun normalizeFormatSpecs(text: String): Set<String> {
        val normalized = sortedSetOf<String>()
        var implicitIndex = 0
        for (match in formatSpecRegex.findAll(text.replace("%%", ""))) {
            val pos = match.groupValues[1]
            val conv = match.groupValues[2]
            val idx = if (pos.isNotEmpty()) pos.toInt() else ++implicitIndex
            normalized += "$idx:$conv"
        }
        return normalized
    }

    private fun stripJavaCommentsPreservingLines(source: String): String {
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

    private fun parseXml(file: File): Document = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(file)
        .apply { documentElement.normalize() }

    private fun extractStrings(doc: Document): Map<String, StringEntry> {
        val out = linkedMapOf<String, StringEntry>()
        val list = doc.getElementsByTagName("string")
        for (i in 0 until list.length) {
            val el = list.item(i) as Element
            val name = el.getAttribute("name")
            val translatable = el.getAttribute("translatable") != "false"
            out[name] = StringEntry(translatable, el.textContent)
        }
        return out
    }

    private fun extractPlurals(doc: Document): Map<String, Map<String, String>> {
        val out = linkedMapOf<String, Map<String, String>>()
        val list = doc.getElementsByTagName("plurals")
        for (i in 0 until list.length) {
            val el = list.item(i) as Element
            val name = el.getAttribute("name")
            val items = linkedMapOf<String, String>()
            val children = el.childNodes
            for (j in 0 until children.length) {
                val node = children.item(j)
                if (node.nodeType == Node.ELEMENT_NODE && node.nodeName == "item") {
                    val qty = (node as Element).getAttribute("quantity")
                    items[qty] = node.textContent.orEmpty()
                }
            }
            out[name] = items
        }
        return out
    }

    private fun extractStringArrays(doc: Document): Map<String, ArrayEntry> {
        val out = linkedMapOf<String, ArrayEntry>()
        val list = doc.getElementsByTagName("string-array")
        for (i in 0 until list.length) {
            val el = list.item(i) as Element
            val name = el.getAttribute("name")
            val translatable = el.getAttribute("translatable") != "false"
            val items = mutableListOf<String>()
            val children = el.childNodes
            for (j in 0 until children.length) {
                val node = children.item(j)
                if (node.nodeType == Node.ELEMENT_NODE && node.nodeName == "item") {
                    items += node.textContent.orEmpty()
                }
            }
            out[name] = ArrayEntry(translatable, items)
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
