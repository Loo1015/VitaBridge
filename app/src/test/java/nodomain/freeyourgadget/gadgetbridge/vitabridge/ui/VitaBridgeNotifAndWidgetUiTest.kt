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
import android.view.View
import android.widget.EditText
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.app_specific_notifications.AppSpecificNotificationSettingsDetailActivity
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppFilterEntriesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppReplacementActivity
import nodomain.freeyourgadget.gadgetbridge.adapter.AppSpecificNotificationSettingsAppListAdapter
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
class VitaBridgeNotifAndWidgetUiTest : TestBase() {

    private val repoRoot: File = locateRepoRoot()
    private val mainLayouts = File(repoRoot, "app/src/main/res/layout")
    private val vitaLayouts = File(repoRoot, "app/src/vitabridge/res/layout")

    @Test
    fun batch4OverridesPreserveUpstreamIdsAndEnforceDirectionAGuards() {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val scrollTags = setOf("ScrollView", "NestedScrollView", "RecyclerView", "HorizontalScrollView", "CoordinatorLayout")
        val targetLayouts = listOf(
            "activity_notification_app_filter_entries.xml",
            "item_notification_app_filter_entry.xml",
            "activity_notification_app_replacements.xml",
            "item_notification_app_replacement.xml",
            "activity_notification_app_replacement.xml",
            "activity_widget_screen_details.xml",
            "activity_notification_per_app_setting_detail.xml",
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
        assertTrue("Batch 4 XML guard violations:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun appSpecificDetailFinishesGracefullyWhenDeviceMissing() {
        val controller = Robolectric.buildActivity(AppSpecificNotificationSettingsDetailActivity::class.java, Intent()).create()
        try {
            assertTrue(controller.get().isFinishing)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun appSpecificDetailRendersDirectionAChromeWithDevice() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:81", "Honor Band 10", null, null, DeviceType.HONORBAND10)
        val intent = Intent(app, AppSpecificNotificationSettingsDetailActivity::class.java)
            .putExtra(GBDevice.EXTRA_DEVICE, device)
            .putExtra(AppSpecificNotificationSettingsAppListAdapter.STRING_EXTRA_PACKAGE_TITLE, "Chat")
            .putExtra(AppSpecificNotificationSettingsAppListAdapter.STRING_EXTRA_PACKAGE_NAME, "com.example.chat")
        val controller = Robolectric.buildActivity(AppSpecificNotificationSettingsDetailActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            assertFalse(activity.supportActionBar?.isShowing == true)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.buttonSaveSettings).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.buttonDeleteSettings).visibility)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun notificationAppFilterEntriesRendersHeaderChromeAndHidesFab() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val intent = Intent(app, NotificationAppFilterEntriesActivity::class.java)
            .putExtra(NotificationAppFilterEntriesActivity.EXTRA_PACKAGE_NAME, "com.example.chat")
            .putExtra(NotificationAppFilterEntriesActivity.EXTRA_TITLE, "Chat")
        val controller = Robolectric.buildActivity(NotificationAppFilterEntriesActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertFalse(activity.supportActionBar?.isShowing == true)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.fab).visibility)
            assertNotNull(activity.findViewById<View>(R.id.notification_app_filter_entry_list_empty))
            assertNotNull(findTextViewByText(activity.window.decorView, activity.getString(R.string.vb_v2_action_add)))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun findTextViewByText(root: View, target: String): android.widget.TextView? {
        if (root is android.widget.TextView && root.text?.toString() == target) return root
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                findTextViewByText(root.getChildAt(i), target)?.let { return it }
            }
        }
        return null
    }

    @Test
    fun notificationAppReplacementValidatesPatternAndHidesLegacyFab() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val intent = Intent(app, NotificationAppReplacementActivity::class.java)
            .putExtra(NotificationAppReplacementActivity.EXTRA_PACKAGE_NAME, "com.example.chat")
            .putExtra(NotificationAppReplacementActivity.EXTRA_TITLE, "Chat")
            .putExtra(NotificationAppReplacementActivity.EXTRA_INDEX, NotificationAppReplacementActivity.NEW)
        val controller = Robolectric.buildActivity(NotificationAppReplacementActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            assertFalse(activity.supportActionBar?.isShowing == true)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.fab_save).visibility)

            val patternInput = activity.findViewById<EditText>(R.id.notification_app_replacement_pattern)
            assertNotNull(patternInput)
            val saveLabel = findTextViewByText(activity.window.decorView, activity.getString(R.string.save))
            assertNotNull(saveLabel)
            var saveWrapper: View? = saveLabel
            while (saveWrapper != null && saveWrapper.contentDescription?.toString() != activity.getString(R.string.save)) {
                saveWrapper = saveWrapper.parent as? View
            }
            assertNotNull(saveWrapper)

            patternInput.setText("([invalid")
            assertEquals(View.GONE, activity.findViewById<View>(R.id.fab_save).visibility)
            assertFalse(saveWrapper!!.isClickable)
            patternInput.setText("hello")
            assertEquals(View.GONE, activity.findViewById<View>(R.id.fab_save).visibility)
            assertTrue(saveWrapper.isClickable)

            val replacementXml = File(vitaLayouts, "activity_notification_app_replacement.xml").readText()
            assertTrue(replacementXml.contains("@color/vb_toggle_chip_bg"))
            assertTrue(replacementXml.contains("@color/vb_toggle_chip_text"))
            assertTrue(replacementXml.contains("@color/vb_toggle_chip_stroke"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun notificationAppReplacementsCachesExtraTitleInsteadOfReadingHiddenActionBar() {
        val file = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/notifications/apps/NotificationAppReplacementsActivity.kt",
        )
        val text = file.readText()
        assertTrue(text.contains("subtitleExtra = intent.getCharSequenceExtra(EXTRA_TITLE)"))
        assertTrue(text.contains(".putExtra(NotificationAppReplacementActivity.EXTRA_TITLE, subtitleExtra)"))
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
