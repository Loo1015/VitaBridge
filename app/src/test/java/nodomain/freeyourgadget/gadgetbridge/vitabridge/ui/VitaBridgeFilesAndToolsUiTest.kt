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

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.Button
import android.widget.TextView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.FindPhoneActivity
import nodomain.freeyourgadget.gadgetbridge.activities.files.FileManagerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.files.FileManagerAdapter
import nodomain.freeyourgadget.gadgetbridge.activities.files.TextFileViewerActivity
import nodomain.freeyourgadget.gadgetbridge.devices.generic_scale.GenericWeightScaleMeasurementActivity
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.weightScale.WeightScaleMeasurement
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.weightScale.WeightScaleProfile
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
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeFilesAndToolsUiTest : TestBase() {

    private val repoRoot: File = locateRepoRoot()
    private val mainLayouts = File(repoRoot, "app/src/main/res/layout")
    private val vitaLayouts = File(repoRoot, "app/src/vitabridge/res/layout")

    @Test
    fun batch3OverridesPreserveUpstreamIdsAndEnforceDirectionAGuards() {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val scrollTags = setOf("ScrollView", "NestedScrollView", "RecyclerView", "HorizontalScrollView", "CoordinatorLayout")
        val targetLayouts = listOf(
            "activity_file_manager.xml",
            "activity_text_file_viewer.xml",
            "activity_fit_viewer.xml",
            "activity_find_phone.xml",
            "activity_weight_scale_measurement.xml",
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
        assertTrue("Batch 3 XML guard violations:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun fileManagerShowsEmptyCardAndHandlesUnreadableDirectoryWithoutNpe() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val missingDir = File(app.cacheDir, "vb_nonexistent_dir_test_${System.nanoTime()}")
        val safeAdapter = FileManagerAdapter(app, missingDir, emptyMap())
        assertEquals(0, safeAdapter.itemCount)

        val emptyDir = File(app.cacheDir, "vb_empty_dir_test_${System.nanoTime()}").apply { mkdirs() }
        val intent = Intent(app, FileManagerActivity::class.java)
            .putExtra(FileManagerActivity.EXTRA_PATH, emptyDir.absolutePath)
        val controller = Robolectric.buildActivity(FileManagerActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val emptyCard = activity.findViewById<View>(R.id.vb_file_manager_empty_card)
            assertNotNull(emptyCard)
            assertEquals(View.VISIBLE, emptyCard.visibility)
        } finally {
            controller.pause().stop().destroy()
            emptyDir.deleteRecursively()
        }
    }

    @Test
    fun textFileViewerRendersContentAndCopiesToClipboard() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val sampleText = "Hello VitaBridge logs"
        val intent = Intent(app, TextFileViewerActivity::class.java)
            .putExtra(TextFileViewerActivity.EXTRA_TITLE, "sample.txt")
            .putExtra(TextFileViewerActivity.EXTRA_TEXT, sampleText)
        val controller = Robolectric.buildActivity(TextFileViewerActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            assertEquals(sampleText, activity.findViewById<TextView>(R.id.textFileContent).text.toString())
            activity.findViewById<View>(R.id.vb_text_viewer_copy_btn).performClick()
            val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(sampleText, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(sdk = [34])
    fun findPhoneRendersDirectionAButtonAndFinishesCleanlyWithoutVibratorNpe() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val intent = Intent(app, FindPhoneActivity::class.java)
            .putExtra(FindPhoneActivity.EXTRA_RING, false)
        val controller = Robolectric.buildActivity(FindPhoneActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val foundBtn = activity.findViewById<Button>(R.id.foundbutton)
            assertNotNull(foundBtn)
            assertEquals(View.VISIBLE, foundBtn.visibility)
            foundBtn.performClick()
            assertTrue(activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(sdk = [34])
    fun genericWeightScaleUpdatesReadoutAndEnablesSaveOnBroadcast() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:71", "Generic Scale", null, null, DeviceType.GENERIC_WEIGHT_SCALE).apply {
            setState(GBDevice.State.INITIALIZED)
        }
        val intent = Intent(app, GenericWeightScaleMeasurementActivity::class.java)
            .putExtra(GBDevice.EXTRA_DEVICE, device)
        val controller = Robolectric.buildActivity(GenericWeightScaleMeasurementActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val saveBtn = activity.findViewById<Button>(R.id.weight_scale_measurement_save)
            val readout = activity.findViewById<TextView>(R.id.weight_scale_measurement_actual)
            assertFalse(saveBtn.isEnabled)

            val measurement = WeightScaleMeasurement(71.5, Instant.now(), 0, null, null)
            app.sendBroadcast(
                Intent(WeightScaleProfile.ACTION_WEIGHT_MEASUREMENT)
                    .setPackage(app.packageName)
                    .putExtra(WeightScaleProfile.EXTRA_ADDRESS, device.address)
                    .putExtra(WeightScaleProfile.EXTRA_WEIGHT_MEASUREMENT, measurement),
            )
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            assertTrue(saveBtn.isEnabled)
            assertTrue("Expected formatted 71.5 readout, got ${readout.text}", readout.text.toString().contains("71.5"))
        } finally {
            controller.pause().stop().destroy()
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
