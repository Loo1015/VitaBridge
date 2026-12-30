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
 * Dynamically guards ALL XML layouts under `app/src/vitabridge/res/layout/` against:
 * - unparseable XML
 * - disabling `android:clipChildren` on scrollable / clipping containers
 * - legacy upstream accent/primary color tokens
 */
class VitaBridgeLayoutInvariantsGuardTest {
    private val repoRoot: File = locateRepoRoot()
    private val vitaLayouts = File(repoRoot, "app/src/main/res/layout")

    @Test
    fun allVitabridgeFlavorLayoutsParseAndObeyClippingAndTokenInvariants() {
        val layouts = vitaLayouts.listFiles().orEmpty()
            .filter { it.isFile && it.name in VitaBridgeMigratedLayouts.names }
            .sortedBy { it.name }
        assertTrue("Expected XML layouts under ${vitaLayouts.path}", layouts.isNotEmpty())

        val offenders = mutableListOf<String>()
        for (file in layouts) {
            val text = file.readText()
            val doc = parseXml(file)
            if (doc == null) {
                offenders += "${file.name}: unparseable XML"
                continue
            }
            checkScrollClipping(file.name, doc.documentElement, offenders)
            for (forbidden in FORBIDDEN_LEGACY_TOKENS) {
                if (text.contains(forbidden)) {
                    offenders += "${file.name}: contains forbidden legacy token $forbidden"
                }
            }
        }
        assertTrue(
            "VitaBridge layout invariant violations (${layouts.size} files scanned):\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    private fun checkScrollClipping(fileName: String, element: Element, offenders: MutableList<String>) {
        val simpleTag = element.tagName.substringAfterLast('.')
        if (simpleTag in CLIPPING_BOUNDARIES && element.getAttributeNS(ANDROID_NS, "clipChildren") == "false") {
            val id = element.getAttributeNS(ANDROID_NS, "id").substringAfterLast('/').ifEmpty { "(no id)" }
            offenders += "$fileName [$id]: $simpleTag must not set android:clipChildren=\"false\""
        }
        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) checkScrollClipping(fileName, child, offenders)
        }
    }

    private fun parseXml(file: File) = try {
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)
            .apply { documentElement.normalize() }
    } catch (_: Throwable) {
        null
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

        val FORBIDDEN_LEGACY_TOKENS = listOf(
            "?attr/accent_color",
            "@color/primary_dark",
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
