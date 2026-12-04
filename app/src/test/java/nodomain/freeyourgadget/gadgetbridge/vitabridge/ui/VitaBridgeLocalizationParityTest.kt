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
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class VitaBridgeLocalizationParityTest {

    private val repoRoot: File = locateRepoRoot()
    private val mainEnStrings = File(repoRoot, "app/src/main/res/values/vitabridge_strings.xml")
    private val mainZhStrings = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_strings.xml")
    private val flavorEnStrings = File(repoRoot, "app/src/vitabridge/res/values/strings.xml")
    private val flavorZhStrings = File(repoRoot, "app/src/vitabridge/res/values-zh-rCN/strings.xml")

    private val hanRegex = Regex("""\p{IsHan}""")
    private val formatSpecRegex = Regex("""%(?:\d+\$)?[+#0,(]*(?:\d+)?(?:\.\d+)?[sdfboxXeEgGaAcChH]""")

    @Test
    fun defaultEnglishStringsContainNoCjkCharacters() {
        val doc = parseXml(mainEnStrings)
        val strings = doc.getElementsByTagName("string")
        val offending = mutableListOf<String>()
        for (i in 0 until strings.length) {
            val el = strings.item(i) as Element
            val name = el.getAttribute("name")
            if (hanRegex.containsMatchIn(el.textContent)) {
                offending += "$name=${el.textContent}"
            }
        }
        val items = doc.getElementsByTagName("item")
        for (i in 0 until items.length) {
            val el = items.item(i) as Element
            if (hanRegex.containsMatchIn(el.textContent)) {
                val parent = (el.parentNode as? Element)?.getAttribute("name") ?: "?"
                offending += "$parent[${el.getAttribute("quantity")}]=${el.textContent}"
            }
        }
        assertTrue(
            "Default values/vitabridge_strings.xml still contains CJK characters:\n${offending.joinToString("\n")}",
            offending.isEmpty()
        )
    }

    @Test
    fun allTranslatableKeysExistInSimplifiedChineseWithMatchingPlaceholders() {
        val enDoc = parseXml(mainEnStrings)
        val zhDoc = parseXml(mainZhStrings)

        val zhStrings = extractStrings(zhDoc)
        val enStrings = extractStrings(enDoc)
        val missingStrings = mutableListOf<String>()
        val mismatchedPlaceholders = mutableListOf<String>()

        for ((name, entry) in enStrings) {
            if (!entry.translatable) continue
            val zhEntry = zhStrings[name]
            if (zhEntry == null) {
                missingStrings += name
                continue
            }
            val enSpecs = extractFormatSpecs(entry.text).sorted()
            val zhSpecs = extractFormatSpecs(zhEntry.text).sorted()
            if (enSpecs != zhSpecs) {
                mismatchedPlaceholders += "$name: EN=$enSpecs ZH=$zhSpecs"
            }
        }

        val enPlurals = extractPlurals(enDoc)
        val zhPlurals = extractPlurals(zhDoc)
        val missingPlurals = enPlurals.keys.filter { it !in zhPlurals }
        for ((name, enItems) in enPlurals) {
            val zhItems = zhPlurals[name] ?: continue
            val enSpecs = extractFormatSpecs(enItems.first()).sorted()
            val zhSpecs = extractFormatSpecs(zhItems.first()).sorted()
            if (enSpecs != zhSpecs) {
                mismatchedPlaceholders += "plurals/$name: EN=$enSpecs ZH=$zhSpecs"
            }
        }

        val enArrays = extractStringArrays(enDoc)
        val zhArrays = extractStringArrays(zhDoc)
        val missingArrays = enArrays.filter { it.value.translatable && it.key !in zhArrays }.keys.toList()

        assertTrue("Missing zh-rCN <string> keys: $missingStrings", missingStrings.isEmpty())
        assertTrue("Missing zh-rCN <plurals> keys: $missingPlurals", missingPlurals.isEmpty())
        assertTrue("Missing zh-rCN <string-array> keys: $missingArrays", missingArrays.isEmpty())
        assertTrue(
            "Placeholder mismatch between EN and zh-rCN:\n${mismatchedPlaceholders.joinToString("\n")}",
            mismatchedPlaceholders.isEmpty()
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

    private fun parseXml(file: File) = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(file)
        .apply { documentElement.normalize() }

    private fun extractStrings(doc: org.w3c.dom.Document): Map<String, StringEntry> {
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

    private fun extractPlurals(doc: org.w3c.dom.Document): Map<String, List<String>> {
        val out = linkedMapOf<String, List<String>>()
        val list = doc.getElementsByTagName("plurals")
        for (i in 0 until list.length) {
            val el = list.item(i) as Element
            val name = el.getAttribute("name")
            val items = mutableListOf<String>()
            val children = el.childNodes
            for (j in 0 until children.length) {
                val node = children.item(j)
                if (node.nodeType == Node.ELEMENT_NODE && node.nodeName == "item") {
                    items += node.textContent.orEmpty()
                }
            }
            out[name] = items
        }
        return out
    }

    private fun extractStringArrays(doc: org.w3c.dom.Document): Map<String, ArrayEntry> {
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

    private fun extractFormatSpecs(text: String): List<String> =
        formatSpecRegex.findAll(text).map { it.value }.toList()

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
