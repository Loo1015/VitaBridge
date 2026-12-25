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

import android.content.DialogInterface
import android.content.Intent
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AlertDialog
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.PermissionsRationaleActivity
import nodomain.freeyourgadget.gadgetbridge.activities.quicksettings.QuickSettingsTilesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.vendorimport.VendorDataImportActivity
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeVendorAndQsUiTest : TestBase() {

    private val repoRoot: File = locateRepoRoot()
    private val mainLayouts = File(repoRoot, "app/src/main/res/layout")
    private val vitaLayouts = File(repoRoot, "app/src/vitabridge/res/layout")

    @Test
    fun batch10OverridesPreserveUpstreamIdsAndEnforceAmoledGuards() {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val scrollTags = setOf("ScrollView", "NestedScrollView", "RecyclerView", "HorizontalScrollView", "CoordinatorLayout")
        val targetLayouts = listOf(
            "activity_vendor_data_import_device.xml",
            "item_vendor_import_target_device.xml",
            "activity_vendor_data_import.xml",
            "item_vendor_import_device.xml",
            "item_vendor_import_category.xml",
            "permissions_rationale.xml",
            "item_device_candidate_details_section.xml",
            "item_device_candidate_details_row.xml",
        )
        val offenders = mutableListOf<String>()
        for (name in targetLayouts) {
            val overrideFile = File(vitaLayouts, name)
            val originalFile = File(mainLayouts, name)
            assertTrue("Missing override layout: $name", overrideFile.isFile)
            assertTrue("Missing original layout: $name", originalFile.isFile)
            val text = overrideFile.readText()
            if (Regex("""@color/vb_teal\b""").containsMatchIn(text)) {
                offenders += "$name: contains forbidden @color/vb_teal"
            }
            if (Regex("""@color/vb_paper\b""").containsMatchIn(text)) {
                offenders += "$name: use ?android:attr/windowBackground instead of @color/vb_paper"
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
        assertTrue("Batch 10 XML guard violations:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun permissionsRationaleRendersDirectionAChrome() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val controller = Robolectric.buildActivity(PermissionsRationaleActivity::class.java, Intent()).setup()
        try {
            val activity = controller.get()
            assertFalse(activity.supportActionBar?.isShowing == true)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun vendorImportFinishesWithoutDeviceAndLayoutsInflateCleanly() {
        val controller = Robolectric.buildActivity(VendorDataImportActivity::class.java, Intent()).create()
        try {
            assertTrue(controller.get().isFinishing)
        } finally {
            controller.destroy()
        }

        val inflater = LayoutInflater.from(ContextThemeWrapper(app, R.style.GadgetbridgeTheme))
        val layouts = listOf(
            R.layout.activity_vendor_data_import_device,
            R.layout.item_vendor_import_target_device,
            R.layout.activity_vendor_data_import,
            R.layout.item_vendor_import_device,
            R.layout.item_vendor_import_category,
            R.layout.item_device_candidate_details_section,
            R.layout.item_device_candidate_details_row,
        )
        for (resId in layouts) {
            assertNotNull(inflater.inflate(resId, null) as View)
        }
    }

    @Test
    fun quickSettingsTilesShowsDirectionADialogAndFinishesOnCancel() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val controller = Robolectric.buildActivity(QuickSettingsTilesActivity::class.java, Intent()).setup()
        try {
            val activity = controller.get()
            assertFalse("Translucent QS Activity must not show ActionBar", activity.supportActionBar?.isShowing == true)
            val tv = android.util.TypedValue()
            assertTrue(
                "Translucent QS Activity theme must preserve windowIsTranslucent",
                activity.theme.resolveAttribute(android.R.attr.windowIsTranslucent, tv, true) && tv.data != 0,
            )
            val bg = activity.window?.decorView?.background
            if (bg is android.graphics.drawable.ColorDrawable) {
                assertEquals(android.graphics.Color.TRANSPARENT, bg.color)
            }
            val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
            assertNotNull("Expected Direction A AlertDialog for QS tile list", dialog)
            assertTrue(dialog!!.isShowing)
            val cancelBtn = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
            assertNotNull(cancelBtn)
            cancelBtn!!.performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue("Cancelling QS tile list must finish the translucent Activity", activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun manifestOverridesQsThemeAndCandidateDetailsUsesVitaBridgeLabel() {
        val vitaManifest = File(repoRoot, "app/src/vitabridge/AndroidManifest.xml").readText()
        assertTrue(vitaManifest.contains("QuickSettingsTilesActivity"))
        assertTrue(vitaManifest.contains("@style/Theme.App.Translucent"))
        assertTrue(vitaManifest.contains("tools:replace=\"android:theme\""))

        val candidateDetails = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/discovery/DeviceCandidateDetailsActivity.kt",
        ).readText()
        assertTrue(candidateDetails.contains("if (VitaBridgeUiMode.isEnabled()) \"VitaBridge device type\" else \"Gadgetbridge device type\""))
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
