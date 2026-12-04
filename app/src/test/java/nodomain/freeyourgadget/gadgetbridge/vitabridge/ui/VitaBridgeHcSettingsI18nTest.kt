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
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AccentColor
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "en")
class VitaBridgeHcSettingsI18nTest {

    private val repoRoot: File = locateRepoRoot()
    private val enStringsFile = File(repoRoot, "app/src/main/res/values/vitabridge_strings_r2_hc.xml")
    private val zhStringsFile = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_strings_r2_hc.xml")

    private val hanRegex = Regex("""\p{IsHan}""")
    private val formatSpecRegex = Regex("""%(?:\d+\$)?[+#0,(]*(?:\d+)?(?:\.\d+)?[sdfboxXeEgGaAcChH]""")

    private fun localizedContext(locale: Locale): Context {
        val base = RuntimeEnvironment.getApplication()
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    @Test
    fun hcStatusFormatterProducesNaturalEnglishAndChinese() {
        val progress = "Syncing HONOR Band 10 SLEEP 2026-11-30T00:00:00Z to 2026-11-30T08:00:00Z"
        val enProgress = VitaBridgeHcStatusFormatter.format(null, progress, Locale.ENGLISH)
        assertEquals("Syncing: HONOR Band 10 · Sleep", enProgress)
        assertFalse(hanRegex.containsMatchIn(enProgress))

        val zhProgress = VitaBridgeHcStatusFormatter.format(null, progress, Locale.SIMPLIFIED_CHINESE)
        assertEquals("正在同步：HONOR Band 10 · 睡眠", zhProgress)

        val statsRaw = "08:15 完成了同步 (StepsRecord: 120, HeartRateRecord: 0, SleepSessionRecord: 2)"
        val enStats = VitaBridgeHcStatusFormatter.format(statsRaw, locale = Locale.ENGLISH)
        assertEquals("08:15 Synced · Steps 120, Sleep 2", enStats)
        assertFalse(hanRegex.containsMatchIn(enStats))

        val zhStats = VitaBridgeHcStatusFormatter.format(statsRaw, locale = Locale.SIMPLIFIED_CHINESE)
        assertEquals("08:15 已同步 · 步数 120、睡眠 2", zhStats)

        assertEquals(
            "09:30 Synced · No new records",
            VitaBridgeHcStatusFormatter.format("09:30 Finished (StepsRecord: 0)", locale = Locale.ENGLISH),
        )
        assertEquals(
            "09:30 Sync issue; check permissions and retry",
            VitaBridgeHcStatusFormatter.format("09:30 Sync failed: SecurityException", locale = Locale.ENGLISH),
        )
        assertEquals("Ready", VitaBridgeHcStatusFormatter.format("  ", locale = Locale.ENGLISH))
        assertEquals("已就绪", VitaBridgeHcStatusFormatter.format("  ", locale = Locale.SIMPLIFIED_CHINESE))

        // Context overload forwards the configured locale
        val enCtx = localizedContext(Locale.ENGLISH)
        assertEquals("Ready", VitaBridgeHcStatusFormatter.format(enCtx, ""))
        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)
        assertEquals("已就绪", VitaBridgeHcStatusFormatter.format(zhCtx, ""))
    }

    @Test
    fun accentColorSheetLocalizesWithContextAndPreservesNoContextFallback() {
        // No-context pure-JVM fallback remains Simplified Chinese for existing tests
        assertEquals("松石青，已选中", VitaBridgeAccentColorSheet.optionLabel(AccentColor.TEAL, selected = true))
        assertEquals("松石青，点击选择", VitaBridgeAccentColorSheet.optionLabel(AccentColor.TEAL, selected = false))
        assertEquals("当前强调色：医疗青（默认）", VitaBridgeAccentColorSheet.previewLabel(AccentColor.BLUE))

        // English Context resolves English string resources with 0 CJK
        val enCtx = localizedContext(Locale.ENGLISH)
        val enSelected = VitaBridgeAccentColorSheet.optionLabel(AccentColor.TEAL, selected = true, context = enCtx)
        val enUnselected = VitaBridgeAccentColorSheet.optionLabel(AccentColor.TEAL, selected = false, context = enCtx)
        val enPreview = VitaBridgeAccentColorSheet.previewLabel(AccentColor.BLUE, context = enCtx)
        assertEquals("Turquoise, selected", enSelected)
        assertEquals("Turquoise, tap to select", enUnselected)
        assertEquals("Current accent color: Medical Teal (Default)", enPreview)
        assertFalse(hanRegex.containsMatchIn(enSelected))
        assertFalse(hanRegex.containsMatchIn(enUnselected))
        assertFalse(hanRegex.containsMatchIn(enPreview))

        // Simplified Chinese Context resolves zh-rCN string resources
        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)
        assertEquals(
            "松石青，已选中",
            VitaBridgeAccentColorSheet.optionLabel(AccentColor.TEAL, selected = true, context = zhCtx),
        )
        assertEquals(
            "当前强调色：医疗青（默认）",
            VitaBridgeAccentColorSheet.previewLabel(AccentColor.BLUE, context = zhCtx),
        )
    }

    @Test
    fun weatherFetcherLabelRespectsLocaleAndContext() {
        val enCtx = localizedContext(Locale.ENGLISH)
        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)
        assertEquals("Clear", VitaBridgeWeatherFetcher.wmoToLabel(0, enCtx))
        assertEquals("晴", VitaBridgeWeatherFetcher.wmoToLabel(0, zhCtx))
        assertEquals("Thunderstorm", VitaBridgeWeatherFetcher.wmoToLabel(95, Locale.ENGLISH))
        assertEquals("雷阵雨", VitaBridgeWeatherFetcher.wmoToLabel(95, Locale.SIMPLIFIED_CHINESE))
    }

    @Test
    fun englishR2HcStringsContainZeroCjkAndMatchZhCnParity() {
        val enDoc = parseXml(enStringsFile)
        val zhDoc = parseXml(zhStringsFile)

        val enStrings = extractStrings(enDoc)
        val zhStrings = extractStrings(zhDoc)
        val enPlurals = extractPlurals(enDoc)
        val zhPlurals = extractPlurals(zhDoc)

        val cjkOffenders = mutableListOf<String>()
        for ((name, text) in enStrings) {
            assertTrue("Key must start with vb_r2_hc_: $name", name.startsWith("vb_r2_hc_"))
            if (hanRegex.containsMatchIn(text)) cjkOffenders += "$name=$text"
        }
        for ((name, items) in enPlurals) {
            assertTrue("Plural key must start with vb_r2_hc_: $name", name.startsWith("vb_r2_hc_"))
            items.forEachIndexed { idx, item ->
                if (hanRegex.containsMatchIn(item)) cjkOffenders += "$name[$idx]=$item"
            }
        }
        assertTrue("English resource file contains CJK:\n${cjkOffenders.joinToString("\n")}", cjkOffenders.isEmpty())

        assertEquals("EN and zh-rCN <string> keys must match 100%", enStrings.keys, zhStrings.keys)
        assertEquals("EN and zh-rCN <plurals> keys must match 100%", enPlurals.keys, zhPlurals.keys)

        val placeholderMismatches = mutableListOf<String>()
        for ((name, enText) in enStrings) {
            val zhText = zhStrings.getValue(name)
            val enSpecs = extractFormatSpecs(enText).sorted()
            val zhSpecs = extractFormatSpecs(zhText).sorted()
            if (enSpecs != zhSpecs) {
                placeholderMismatches += "$name: EN=$enSpecs ZH=$zhSpecs"
            }
        }
        for ((name, enItems) in enPlurals) {
            val zhItems = zhPlurals.getValue(name)
            val enSpecs = extractFormatSpecs(enItems.first()).sorted()
            val zhSpecs = extractFormatSpecs(zhItems.first()).sorted()
            if (enSpecs != zhSpecs) {
                placeholderMismatches += "plurals/$name: EN=$enSpecs ZH=$zhSpecs"
            }
        }
        assertTrue(
            "Placeholder mismatches between EN and zh-rCN:\n${placeholderMismatches.joinToString("\n")}",
            placeholderMismatches.isEmpty(),
        )
    }

    private fun parseXml(file: File) = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(file)
        .apply { documentElement.normalize() }

    private fun extractStrings(doc: org.w3c.dom.Document): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val list = doc.getElementsByTagName("string")
        for (i in 0 until list.length) {
            val el = list.item(i) as Element
            out[el.getAttribute("name")] = el.textContent
        }
        return out
    }

    private fun extractPlurals(doc: org.w3c.dom.Document): Map<String, List<String>> {
        val out = linkedMapOf<String, List<String>>()
        val list = doc.getElementsByTagName("plurals")
        for (i in 0 until list.length) {
            val el = list.item(i) as Element
            val items = mutableListOf<String>()
            val children = el.childNodes
            for (j in 0 until children.length) {
                val node = children.item(j)
                if (node.nodeType == Node.ELEMENT_NODE && node.nodeName == "item") {
                    items += node.textContent.orEmpty()
                }
            }
            out[el.getAttribute("name")] = items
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
