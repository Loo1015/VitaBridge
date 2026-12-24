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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-JVM XML guard ensuring bilingual parity, zero CJK in English resources,
 * matching format specifiers, zero Gadgetbridge brand leaks, and zero duplicate
 * keys across VitaBridge settings string resources (runs on both flavors).
 */
class VitaBridgeSettingsCopyGuardTest {

    private val repoRoot: File = locateRepoRoot()
    private val hanRegex = Regex("""\p{IsHan}""")
    private val formatSpecRegex = Regex("""%(?:\d+\$)?[+#0,(]*(?:\d+)?(?:\.\d+)?[sdfboxXeEgGaAcChH]""")

    @Test
    fun appSettingsStringsHaveExactParityZeroEnCjkAndNoBrandLeaks() {
        val enFile = File(repoRoot, "app/src/main/res/values/vitabridge_settings_strings.xml")
        val zhFile = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_settings_strings.xml")
        assertBilingualXmlClean(enFile, zhFile)
    }

    @Test
    fun settingsOverrideStringsHaveExactParityZeroEnCjkNoBrandLeaksAndNoDuplicates() {
        val enOverride = File(repoRoot, "app/src/vitabridge/res/values/vitabridge_strings_settings_override.xml")
        val zhOverride = File(repoRoot, "app/src/vitabridge/res/values-zh-rCN/vitabridge_strings_settings_override.xml")
        assertBilingualXmlClean(enOverride, zhOverride)

        val enKeys = extractStrings(enOverride).keys
        val zhKeys = extractStrings(zhOverride).keys

        val otherEnKeys = listOf(
            File(repoRoot, "app/src/vitabridge/res/values/strings.xml"),
            File(repoRoot, "app/src/vitabridge/res/values/vitabridge_strings_permissions_override.xml"),
        ).flatMap { extractStrings(it).keys }.toSet()

        val otherZhKeys = listOf(
            File(repoRoot, "app/src/vitabridge/res/values-zh-rCN/strings.xml"),
            File(repoRoot, "app/src/vitabridge/res/values-zh-rCN/vitabridge_strings_permissions_override.xml"),
        ).flatMap { extractStrings(it).keys }.toSet()

        val enDupes = enKeys.intersect(otherEnKeys)
        val zhDupes = zhKeys.intersect(otherZhKeys)
        assertTrue("Duplicate EN override keys: $enDupes", enDupes.isEmpty())
        assertTrue("Duplicate ZH override keys: $zhDupes", zhDupes.isEmpty())
    }

    @Test
    fun noVitaBridgeStringLeaksInternalDesignCodenames() {
        val internalCodenameRegex = Regex("""\bDirection\s+[AB]\b""", RegexOption.IGNORE_CASE)
        val dirs = listOf(
            File(repoRoot, "app/src/main/res/values"),
            File(repoRoot, "app/src/main/res/values-zh-rCN"),
            File(repoRoot, "app/src/vitabridge/res/values"),
            File(repoRoot, "app/src/vitabridge/res/values-zh-rCN"),
        )
        val offenders = mutableListOf<String>()
        for (dir in dirs) {
            if (!dir.isDirectory) continue
            dir.listFiles().orEmpty()
                .filter { it.isFile && it.extension == "xml" && it.name.contains("vitabridge") }
                .forEach { file ->
                    extractStrings(file).forEach { (key, value) ->
                        if (internalCodenameRegex.containsMatchIn(value)) {
                            offenders += "${file.relativeTo(repoRoot)}:$key=$value"
                        }
                    }
                }
        }
        assertTrue(
            "Internal design codenames must not appear in user-facing strings:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    private fun assertBilingualXmlClean(enFile: File, zhFile: File) {
        assertTrue("Missing $enFile", enFile.isFile)
        assertTrue("Missing $zhFile", zhFile.isFile)

        val enStrings = extractStrings(enFile)
        val zhStrings = extractStrings(zhFile)

        assertEquals("EN/ZH key mismatch in ${enFile.name}", enStrings.keys, zhStrings.keys)

        val enCjk = enStrings.filterValues { hanRegex.containsMatchIn(it) }
        assertTrue("CJK leaked into ${enFile.path}: $enCjk", enCjk.isEmpty())

        val enBrand = enStrings.filterValues { it.contains("Gadgetbridge", ignoreCase = true) }
        val zhBrand = zhStrings.filterValues { it.contains("Gadgetbridge", ignoreCase = true) }
        assertTrue("Gadgetbridge leak in ${enFile.path}: $enBrand", enBrand.isEmpty())
        assertTrue("Gadgetbridge leak in ${zhFile.path}: $zhBrand", zhBrand.isEmpty())

        val placeholderMismatches = mutableListOf<String>()
        for ((key, enVal) in enStrings) {
            val zhVal = zhStrings.getValue(key)
            val enSpecs = extractFormatSpecs(enVal).sorted()
            val zhSpecs = extractFormatSpecs(zhVal).sorted()
            if (enSpecs != zhSpecs) {
                placeholderMismatches += "$key: EN=$enSpecs ZH=$zhSpecs"
            }
        }
        assertTrue(
            "Placeholder mismatch in ${enFile.name}:\n${placeholderMismatches.joinToString("\n")}",
            placeholderMismatches.isEmpty(),
        )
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
            val name = el.getAttribute("name")
            assertTrue("Duplicate key '$name' in ${file.path}", !out.containsKey(name))
            out[name] = el.textContent.orEmpty()
        }
        return out
    }

    private fun extractFormatSpecs(text: String): List<String> =
        formatSpecRegex.findAll(text).map { it.value }.toList()

    private companion object {
        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            error("Could not locate VitaBridge repo root from ${System.getProperty("user.dir")}")
        }
    }
}
