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

import android.content.Intent
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.install.FileInstallerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.install.GpxRouteInstallerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.install.InstallSessionActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeInstallersUiTest : TestBase() {

    private val repoRoot: File = locateRepoRoot()
    private val mainLayouts = File(repoRoot, "app/src/main/res/layout")
    private val vitaLayouts = File(repoRoot, "app/src/vitabridge/res/layout")

    @Test
    fun batch5OverridesPreserveUpstreamIdsAndEnforceDirectionAGuards() {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val scrollTags = setOf("ScrollView", "NestedScrollView", "RecyclerView", "HorizontalScrollView", "CoordinatorLayout")
        val targetLayouts = listOf(
            "activity_file_installer.xml",
            "list_item_device_install.xml",
            "activity_install_session.xml",
            "item_install_session.xml",
            "activity_installer_gpx.xml",
        )
        val offenders = mutableListOf<String>()

        for (name in targetLayouts) {
            val overrideFile = File(vitaLayouts, name)
            val originalFile = File(mainLayouts, name)
            assertTrue("Missing override layout: ${overrideFile.path}", overrideFile.isFile)
            assertTrue("Missing original layout: ${originalFile.path}", originalFile.isFile)
            val text = overrideFile.readText()
            if (Regex("""@color/vb_teal\b""").containsMatchIn(text)) {
                offenders += "$name: contains forbidden @color/vb_teal"
            }
            if (Regex("""@color/vb_paper\b""").containsMatchIn(text)) {
                offenders += "$name: use ?android:attr/windowBackground instead of @color/vb_paper for AMOLED parity"
            }

            val overrideDoc = parseXml(overrideFile)
            val originalDoc = parseXml(originalFile)
            val missingIds = collectIds(originalDoc.documentElement) - collectIds(overrideDoc.documentElement)
            if (missingIds.isNotEmpty()) {
                offenders += "$name: missing upstream android:id(s): ${missingIds.sorted()}"
            }

            val nodes = overrideDoc.getElementsByTagName("*")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                val shortTag = el.tagName.substringAfterLast('.')
                if (shortTag in scrollTags && el.getAttributeNS(androidNs, "clipChildren") == "false") {
                    offenders += "$name: $shortTag must not set android:clipChildren=\"false\""
                }
            }
        }
        assertTrue("Batch 5 XML guard violations:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun fileInstallerRendersDirectionAChromeAndLocalizedEmptyUriCard() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val controller = Robolectric.buildActivity(FileInstallerActivity::class.java, Intent()).setup()
        try {
            val activity = controller.get()
            assertFalse(activity.supportActionBar?.isShowing == true)
            val status = activity.findViewById<TextView>(R.id.textInstallerStatus)
            assertEquals(View.VISIBLE, status.visibility)
            assertEquals(activity.getString(R.string.vb_installer_no_file_uri), status.text.toString())
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.vb_file_installer_status_card).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.recyclerViewDevices).visibility)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun installSessionFinishesGracefullyWhenDeviceOrSessionMissing() {
        val emptyController = Robolectric.buildActivity(InstallSessionActivity::class.java, Intent()).create()
        try {
            assertTrue(emptyController.get().isFinishing)
        } finally {
            emptyController.destroy()
        }

        val device = GBDevice("AA:BB:CC:DD:EE:82", "Honor Band 10", null, null, DeviceType.HONORBAND10)
        val noSessionIntent = Intent(app, InstallSessionActivity::class.java)
            .putExtra(GBDevice.EXTRA_DEVICE, device)
        val noSessionController = Robolectric.buildActivity(InstallSessionActivity::class.java, noSessionIntent).create()
        try {
            assertTrue(noSessionController.get().isFinishing)
        } finally {
            noSessionController.destroy()
        }
    }

    @Test
    fun installSessionLayoutsInflateCleanlyInDirectionA() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val inflater = LayoutInflater.from(ContextThemeWrapper(app, R.style.GadgetbridgeTheme))

        val sessionView = inflater.inflate(R.layout.activity_install_session, null)
        assertNotNull(sessionView.findViewById<View>(R.id.installItems))
        assertNotNull(sessionView.findViewById<View>(R.id.installButton))
        assertNotNull(sessionView.findViewById<View>(R.id.installClose))
        assertNotNull(sessionView.findViewById<View>(R.id.installProgress))

        val itemView = inflater.inflate(R.layout.item_install_session, null)
        assertNotNull(itemView.findViewById<View>(R.id.installItemProgress))

        val deviceItemView = inflater.inflate(R.layout.list_item_device_install, null)
        assertNotNull(deviceItemView.findViewById<View>(R.id.imageViewDeviceIcon))
        assertNotNull(deviceItemView.findViewById<View>(R.id.textViewDeviceName))
    }

    @Test
    fun gpxRouteInstallerFinishesGracefullyWhenDeviceOrUriMissing() {
        val emptyController = Robolectric.buildActivity(GpxRouteInstallerActivity::class.java, Intent()).create()
        try {
            assertTrue(emptyController.get().isFinishing)
        } finally {
            emptyController.destroy()
        }

        val device = GBDevice("AA:BB:CC:DD:EE:83", "Honor Band 10", null, null, DeviceType.HONORBAND10)
        val noUriIntent = Intent(app, GpxRouteInstallerActivity::class.java)
            .putExtra(GBDevice.EXTRA_DEVICE, device)
        val noUriController = Robolectric.buildActivity(GpxRouteInstallerActivity::class.java, noUriIntent).create()
        try {
            assertTrue(noUriController.get().isFinishing)
        } finally {
            noUriController.destroy()
        }
    }

    private fun parseXml(file: File) = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(file)
        .apply { documentElement.normalize() }

    private fun collectIds(element: Element, out: MutableSet<String> = linkedSetOf()): Set<String> {
        val raw = element.getAttributeNS("http://schemas.android.com/apk/res/android", "id")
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
