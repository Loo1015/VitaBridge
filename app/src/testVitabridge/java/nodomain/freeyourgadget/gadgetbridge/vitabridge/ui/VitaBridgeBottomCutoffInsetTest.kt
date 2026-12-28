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

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnostics
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnosticsActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@Config(sdk = [28], application = GBTestApplication::class, qualifiers = "mdpi")
class VitaBridgeBottomCutoffInsetTest : TestBase() {

    @After
    fun tearDownDiagnostics() {
        VitaBridgeDiagnostics.resetForTesting(app)
    }

    private fun lightContext(): Context {
        val cfg = Configuration(app.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
        }
        return ContextThemeWrapper(app.createConfigurationContext(cfg), R.style.GadgetbridgeTheme)
    }

    @Test
    @Config(sdk = [30])
    fun pageScaffoldBuildRootKeepsCoordinatorPaddingZeroUnderTallBarsAndIme() {
        val ctx = lightContext()
        val scaffold = VitaBridgePageScaffold.buildRoot(ctx, "Title", avoidKeyboard = true)
        val baseAppBarTop = scaffold.appBar.paddingTop
        val baseContentBottom = scaffold.content.paddingBottom

        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 36, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 300))
            .build()
        ViewCompat.dispatchApplyWindowInsets(scaffold.root, insets)

        assertEquals(0, scaffold.root.paddingTop)
        assertEquals(0, scaffold.root.paddingBottom)
        assertEquals(baseAppBarTop + 36, scaffold.appBar.paddingTop)
        assertEquals(baseContentBottom + 300, scaffold.content.paddingBottom)
        val statusBarMask = scaffold.root.findViewWithTag<android.view.View>(
            VitaBridgePageScaffold.STATUS_BAR_MASK_TAG,
        )
        assertEquals(36, statusBarMask.layoutParams.height)
    }

    @Test
    fun pageScaffoldAttachMountsCoordinatorDirectlyAndRoutesInsets() {
        val controller = Robolectric.buildActivity(PlainTestActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.setTheme(R.style.GadgetbridgeTheme)
            val scaffold = VitaBridgePageScaffold.attach(activity, "Settings", avoidKeyboard = true)
            val contentFrame = activity.findViewById<FrameLayout>(android.R.id.content)
            assertSame(
                "CoordinatorLayout must stay mounted directly on android.R.id.content",
                scaffold.root,
                contentFrame.getChildAt(0),
            )

            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 40, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 56))
                .build()
            ViewCompat.dispatchApplyWindowInsets(contentFrame, insets)

            assertEquals(40, contentFrame.paddingTop)
            assertEquals(56, contentFrame.paddingBottom)
            assertEquals(0, scaffold.root.paddingTop)
            assertEquals(0, scaffold.root.paddingBottom)
            assertEquals(0, scaffold.appBar.paddingTop)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun pageScaffoldAttachClearsAbstractGbActivityContentInsets() {
        val controller = Robolectric.buildActivity(VitaBridgeDiagnosticsActivity::class.java).setup()
        try {
            val activity = controller.get()
            val contentFrame = activity.findViewById<FrameLayout>(android.R.id.content)
            val coordinator = contentFrame.getChildAt(0)
            assertTrue(
                "VitaBridgeDiagnosticsActivity must mount CoordinatorLayout directly on android.R.id.content",
                coordinator is androidx.coordinatorlayout.widget.CoordinatorLayout,
            )

            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 32, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
                .build()
            ViewCompat.dispatchApplyWindowInsets(contentFrame, insets)
            assertEquals(32, contentFrame.paddingTop)
            assertEquals(48, contentFrame.paddingBottom)
            assertEquals(0, coordinator.paddingTop)
            assertEquals(0, coordinator.paddingBottom)
            val appBar = (coordinator as androidx.coordinatorlayout.widget.CoordinatorLayout).getChildAt(0)
            assertEquals(0, appBar.paddingTop)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun xmlCoordinatorHostsWrapCoordinatorInsideFrameLayout() {
        val repoRoot = locateRepoRoot()
        val layouts = listOf(
            "app/src/vitabridge/res/layout/activity_settings.xml",
            "app/src/vitabridge/res/layout/activity_battery_info.xml",
            "app/src/vitabridge/res/layout/activity_data_management.xml",
        )
        for (relPath in layouts) {
            val doc = parseXml(File(repoRoot, relPath))
            val root = doc.documentElement
            assertEquals("$relPath root must be FrameLayout", "FrameLayout", root.tagName)
            var foundCoordinator = false
            val children = root.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i)
                if (node is Element && node.tagName == "androidx.coordinatorlayout.widget.CoordinatorLayout") {
                    foundCoordinator = true
                    break
                }
            }
            assertTrue("$relPath must host CoordinatorLayout as a direct child of FrameLayout", foundCoordinator)
        }
    }

    private fun parseXml(file: File) = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(file)
        .apply { documentElement.normalize() }

    class PlainTestActivity : AppCompatActivity()

    private companion object {
        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            throw IllegalStateException("Could not locate repo root from ${System.getProperty("user.dir")}")
        }
    }
}
