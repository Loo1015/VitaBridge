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
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeRepositoryImpl
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeSettingsDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = VitaBridgeDevicesContrastI18nTest.TestThemeApp::class, qualifiers = "mdpi")
class VitaBridgeDevicesContrastI18nTest {

    private val repoRoot: File = locateRepoRoot()
    private val hanRegex = Regex("""\p{IsHan}""")
    private val formatSpecRegex = Regex("""%(?:\d+\$)?[+#0,(]*(?:\d+)?(?:\.\d+)?[sdfboxXeEgGaAcChH]""")

    @Test
    fun applyContrastingCardStrokesTogglesVbSheetCardsOnly() {
        val app = RuntimeEnvironment.getApplication() as TestThemeApp
        val ctx = ContextThemeWrapper(app, R.style.GadgetbridgeTheme)
        val root = LinearLayout(ctx)
        val topCard = MaterialCardView(ctx).apply {
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            strokeWidth = 0
        }
        val nestedContainer = LinearLayout(ctx)
        val nestedCard = MaterialCardView(ctx).apply {
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            strokeWidth = 0
        }
        val sunkCard = MaterialCardView(ctx).apply {
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sunk))
            strokeWidth = 3
            strokeColor = Color.RED
        }
        nestedContainer.addView(nestedCard)
        root.addView(topCard)
        root.addView(nestedContainer)
        root.addView(sunkCard)

        app.setContrastingSurfaces(true)
        applyContrastingCardStrokes(root)

        val expectedWidth = VitaBridgeUiMode.dp(ctx, 1)
        val expectedHair = ContextCompat.getColor(ctx, R.color.vb_hair)
        assertEquals(expectedWidth, topCard.strokeWidth)
        assertEquals(expectedHair, topCard.strokeColorStateList?.defaultColor)
        assertEquals(expectedWidth, nestedCard.strokeWidth)
        assertEquals(expectedHair, nestedCard.strokeColorStateList?.defaultColor)
        assertEquals(3, sunkCard.strokeWidth)
        assertEquals(Color.RED, sunkCard.strokeColorStateList?.defaultColor)

        app.setContrastingSurfaces(false)
        applyContrastingCardStrokes(root)

        assertEquals(0, topCard.strokeWidth)
        assertEquals(Color.TRANSPARENT, topCard.strokeColorStateList?.defaultColor)
        assertEquals(0, nestedCard.strokeWidth)
        assertEquals(Color.TRANSPARENT, nestedCard.strokeColorStateList?.defaultColor)
        assertEquals(3, sunkCard.strokeWidth)
        assertEquals(Color.RED, sunkCard.strokeColorStateList?.defaultColor)
    }

    @Test
    fun flavorLayoutsContainZeroCjkCharacters() {
        val layoutDir = File(repoRoot, "app/src/main/res/layout")
        val xmlFiles = layoutDir.listFiles { f -> f.isFile && f.name in VitaBridgeMigratedLayouts.names }.orEmpty()
        assertTrue("Expected vitabridge layout XMLs", xmlFiles.isNotEmpty())
        val offenders = mutableListOf<String>()
        for (file in xmlFiles) {
            file.readLines().forEachIndexed { idx, line ->
                if (hanRegex.containsMatchIn(line)) {
                    offenders += "${file.name}:${idx + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue("CJK characters remain in vitabridge layouts:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun devicesStringsEnHasZeroCjkAndExactParityWithZhCn() {
        val enFile = File(repoRoot, "app/src/main/res/values/vitabridge_strings_r2_devices.xml")
        val zhFile = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_strings_r2_devices.xml")
        assertTrue("Missing $enFile", enFile.isFile)
        assertTrue("Missing $zhFile", zhFile.isFile)

        val enDoc = parseXml(enFile)
        val zhDoc = parseXml(zhFile)

        val enStrings = extractStrings(enDoc)
        val zhStrings = extractStrings(zhDoc)
        val enPlurals = extractPlurals(enDoc)
        val zhPlurals = extractPlurals(zhDoc)

        val cjkOffenders = mutableListOf<String>()
        enStrings.forEach { (k, v) ->
            if (hanRegex.containsMatchIn(v)) cjkOffenders += "string/$k=$v"
        }
        enPlurals.forEach { (k, items) ->
            items.forEach { item ->
                if (hanRegex.containsMatchIn(item)) cjkOffenders += "plurals/$k=$item"
            }
        }
        assertTrue("EN devices strings contain CJK:\n${cjkOffenders.joinToString("\n")}", cjkOffenders.isEmpty())

        assertEquals("String key set mismatch between EN and zh-rCN", enStrings.keys, zhStrings.keys)
        assertEquals("Plurals key set mismatch between EN and zh-rCN", enPlurals.keys, zhPlurals.keys)

        val placeholderMismatches = mutableListOf<String>()
        for ((key, enVal) in enStrings) {
            val zhVal = zhStrings.getValue(key)
            val enSpecs = extractFormatSpecs(enVal).sorted()
            val zhSpecs = extractFormatSpecs(zhVal).sorted()
            if (enSpecs != zhSpecs) {
                placeholderMismatches += "string/$key: EN=$enSpecs ZH=$zhSpecs"
            }
        }
        for ((key, enItems) in enPlurals) {
            val zhItems = zhPlurals.getValue(key)
            val enSpecs = extractFormatSpecs(enItems.first()).sorted()
            val zhSpecs = extractFormatSpecs(zhItems.first()).sorted()
            if (enSpecs != zhSpecs) {
                placeholderMismatches += "plurals/$key: EN=$enSpecs ZH=$zhSpecs"
            }
        }
        assertTrue("Placeholder mismatch:\n${placeholderMismatches.joinToString("\n")}", placeholderMismatches.isEmpty())
    }

    @Test
    fun watchfaceActivityContainsZeroHardcodedCjkStringLiterals() {
        val file = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeWatchfaceActivity.kt",
        )
        assertTrue("Missing $file", file.isFile)
        val stringLiteralRegex = Regex(""""([^"\\]|\\.)*"""")
        val offenders = mutableListOf<String>()
        file.readLines().forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) return@forEachIndexed
            stringLiteralRegex.findAll(line).forEach { match ->
                if (hanRegex.containsMatchIn(match.value)) {
                    offenders += "${file.name}:${idx + 1}: ${match.value}"
                }
            }
        }
        assertTrue("Hardcoded CJK string literals remain in VitaBridgeWatchfaceActivity:\n${offenders.joinToString("\n")}", offenders.isEmpty())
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
            out[el.getAttribute("name")] = el.textContent.orEmpty()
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

    class TestThemeApp : Application(), GeneratedComponentManager<ThemeEntryPoint> {
        private val prefs by lazy { getSharedPreferences("test_devices_contrast", MODE_PRIVATE) }
        private val repository by lazy {
            ThemeRepositoryImpl(ThemeSettingsDataSource(prefs), null, CoroutineScope(Dispatchers.Unconfined))
        }

        fun setContrastingSurfaces(enabled: Boolean) {
            prefs.edit()
                .putString(ThemeSettingsDataSource.PREF_THEME, AppTheme.LIGHT.value)
                .putBoolean(ThemeSettingsDataSource.PREF_CONTRASTING_SURFACES, enabled)
                .apply()
            repository.setContrastingSurfacesEnabled(enabled)
        }

        override fun generatedComponent(): ThemeEntryPoint = object : ThemeEntryPoint, GeneratedComponent {
            override fun themeRepository() = repository
        }
    }

    private companion object {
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
