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
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.TextView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeHardwareDialogsBatchTest : TestBase() {

    private val repoRoot: File = locateRepoRoot()
    private val mainLayouts = File(repoRoot, "app/src/main/res/layout")
    private val vitaLayouts = File(repoRoot, "app/src/vitabridge/res/layout")

    @Test
    fun calendarOverridesPreserveUpstreamIdsAndHaveNoVbTeal() {
        val targetLayouts = listOf(
            "item_calendar_selection.xml",
            "activity_calendar_color_selection.xml",
            "item_calendar_color_selection.xml",
        )
        val offenders = mutableListOf<String>()
        for (name in targetLayouts) {
            val overrideFile = File(vitaLayouts, name)
            val originalFile = File(mainLayouts, name)
            assertTrue("Missing override: $name", overrideFile.isFile)
            assertTrue("Missing original: $name", originalFile.isFile)
            val text = overrideFile.readText()
            if (Regex("""@color/vb_teal\b""").containsMatchIn(text)) {
                offenders += "$name: contains forbidden @color/vb_teal"
            }
            val missing = collectIds(parseXml(originalFile).documentElement) -
                collectIds(parseXml(overrideFile).documentElement)
            if (missing.isNotEmpty()) {
                offenders += "$name: missing upstream ID(s): ${missing.sorted()}"
            }
        }
        assertTrue("Calendar override violations:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun showNoticeDisplaysSinglePositiveButtonAndInvokesOnDismiss() {
        val ctx = ContextThemeWrapper(app, R.style.GadgetbridgeTheme)
        var dismissed = false
        val dialog = VitaBridgeDialogs.showNotice(
            context = ctx,
            title = "No free slots",
            message = "All slots are full.",
            onDismiss = Runnable { dismissed = true },
        )
        assertNotNull(dialog.getButton(DialogInterface.BUTTON_POSITIVE))
        assertNull(dialog.getButton(DialogInterface.BUTTON_NEGATIVE))
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)!!.performClick()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(dismissed)
    }

    @Test
    fun showCustomViewDialogMountsViewAndRoutesPositiveAndCancel() {
        val ctx = ContextThemeWrapper(app, R.style.GadgetbridgeTheme)
        val bodyPos = TextView(ctx).apply { text = "Custom body" }
        var confirmed = false
        val dialogPos = VitaBridgeDialogs.showCustomViewDialog(
            context = ctx,
            title = "Confirm",
            bodyView = bodyPos,
            positiveLabel = "OK",
            negativeLabel = "Cancel",
            onPositive = Runnable { confirmed = true },
        )
        assertNotNull(bodyPos.parent)
        dialogPos.getButton(DialogInterface.BUTTON_POSITIVE)!!.performClick()
        assertTrue(confirmed)

        val bodyCancel = TextView(ctx).apply { text = "Cancel body" }
        var cancelled = false
        val dialogCancel = VitaBridgeDialogs.showCustomViewDialog(
            context = ctx,
            title = "Cancel test",
            bodyView = bodyCancel,
            positiveLabel = "OK",
            negativeLabel = "Cancel",
            onCancel = Runnable { cancelled = true },
        )
        dialogCancel.getButton(DialogInterface.BUTTON_NEGATIVE)!!.performClick()
        assertTrue(cancelled)
    }

    @Test
    fun createCustomViewDialogNonScrollableReturnsUnshownAndAvoidsScrollView() {
        val ctx = ContextThemeWrapper(app, R.style.GadgetbridgeTheme)
        val body = TextView(ctx).apply { text = "Direct body" }
        val dialog = VitaBridgeDialogs.createCustomViewDialog(
            context = ctx,
            title = "Timezone",
            bodyView = body,
            positiveLabel = null,
            negativeLabel = "Cancel",
            hasInput = true,
            scrollableBody = false,
        )
        assertTrue("createCustomViewDialog must return unshown AlertDialog", !dialog.isShowing)
        var ancestor: android.view.ViewParent? = body.parent
        while (ancestor != null) {
            assertTrue(
                "scrollableBody = false must not wrap bodyView inside ScrollView",
                ancestor !is android.widget.ScrollView,
            )
            ancestor = ancestor.parent
        }
        dialog.show()
        assertTrue(dialog.isShowing)
        dialog.dismiss()
    }

    @Test
    fun worldClockAndCalendarUseNonScrollableCustomDialogsAndFlatRows() {
        val worldClockSrc = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/WorldClockDetails.java",
        ).readText()
        assertTrue(worldClockSrc.contains("VitaBridgeDialogs.createCustomViewDialog("))
        assertTrue(!worldClockSrc.contains("VitaBridgeDialogs.showCustomViewDialog("))

        val calSrc = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/CalendarSelectionActivity.java",
        ).readText()
        assertTrue(calSrc.contains("nameView.setAlpha(textAlpha)"))
        assertTrue(calSrc.contains("accountView.setAlpha(textAlpha)"))
        assertTrue(calSrc.contains("VitaBridgeDialogs.showCustomViewDialog("))
        assertTrue(calSrc.contains(Regex("""VitaBridgeDialogs\.showCustomViewDialog\([\s\S]*?,\s*false\s*\)""")))

        val calRowDoc = parseXml(File(repoRoot, "app/src/vitabridge/res/layout/item_calendar_selection.xml"))
        assertEquals("RelativeLayout", calRowDoc.documentElement.tagName)
    }

    @Test
    fun allMigratedBatch9FilesGuardWithVitaBridgeUiModeAndUseVitaBridgeDialogs() {
        val migratedFiles = listOf(
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/wifi/WifiSessionScreen.kt",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/discovery/DiscoveryActivityV2.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/ConfigureReminders.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/adapter/GBReminderListAdapter.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/ReminderDetails.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/ConfigureContacts.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/adapter/GBContactListAdapter.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/ConfigureWorldClocks.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/adapter/GBWorldClockListAdapter.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/WorldClockDetails.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/widgets/WidgetScreensListActivity.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/widgets/WidgetScreenListAdapter.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/NotificationsAppIconUploadActivity.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/CalendarSelectionActivity.java",
        )
        assertEquals(14, migratedFiles.size)
        val offenders = mutableListOf<String>()
        for (rel in migratedFiles) {
            val file = File(repoRoot, rel)
            val text = file.readText()
            if (!text.contains("VitaBridgeUiMode.isEnabled()")) offenders += "$rel: missing VitaBridgeUiMode.isEnabled()"
            if (!text.contains("VitaBridgeDialogs.")) offenders += "$rel: missing VitaBridgeDialogs.*"
        }
        assertTrue("Batch 9 dialog migration guard violations:\n${offenders.joinToString("\n")}", offenders.isEmpty())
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
