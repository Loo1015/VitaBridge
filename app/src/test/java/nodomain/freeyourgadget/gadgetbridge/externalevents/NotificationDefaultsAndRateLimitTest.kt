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
package nodomain.freeyourgadget.gadgetbridge.externalevents

import android.app.Application
import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class NotificationDefaultsAndRateLimitTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun notificationsXmlMatchesNewRuntimeDefaultsAndKeepsZeroTimeoutOption() {
        val repoRoot = locateRepoRoot()
        val preferences = parseXml(File(repoRoot, "app/src/main/res/xml/notifications_preferences.xml"))
        val values = parseXml(File(repoRoot, "app/src/main/res/values/arrays.xml"))

        val dnd = preferences.preferenceByKey("notification_filter")
        assertEquals("SwitchPreferenceCompat", dnd.tagName)
        assertEquals("true", dnd.androidAttr("defaultValue"))
        assertEquals(GBPrefs.PREF_NOTIFICATION_FILTER_DEFAULT.toString(), dnd.androidAttr("defaultValue"))

        val timeout = preferences.preferenceByKey("notifications_timeout")
        assertEquals("ListPreference", timeout.tagName)
        assertEquals("5", timeout.androidAttr("defaultValue"))
        assertEquals(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT_DEFAULT.toString(), timeout.androidAttr("defaultValue"))

        val timeoutValues = values.getElementsByTagName("string-array")
            .let { arrays ->
                (0 until arrays.length)
                    .map { arrays.item(it) as Element }
                    .first { it.getAttribute("name") == "notifications_timeout_values" }
            }
            .getElementsByTagName("item")
            .let { items -> (0 until items.length).map { items.item(it).textContent.trim() } }
        assertTrue("Zero-second option must remain selectable", "0" in timeoutValues)
        assertTrue("Five-second default must be selectable", "5" in timeoutValues)

        val lowPriority = preferences.preferenceByKey("notifications_ignore_low_priority")
        assertEquals("true", lowPriority.androidAttr("defaultValue"))
    }

    @Test
    fun newInstallDefaultsAreEnabledDndFilteringAndFiveSecondTimeout() {
        val prefs = GBPrefs(clearPrefs("notification-defaults-new-install"))

        assertTrue(prefs.isNotificationFilterEnabled())
        assertEquals(5, prefs.getNotificationsTimeoutSeconds())
    }

    @Test
    fun explicitZeroTimeoutAndDisabledDndFilterAreHonoured() {
        val raw = clearPrefs("notification-defaults-explicit")
        raw.edit()
            .putString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, "0")
            .putBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, false)
            .commit()
        val prefs = GBPrefs(raw)

        assertFalse(prefs.isNotificationFilterEnabled())
        assertEquals(0, prefs.getNotificationsTimeoutSeconds())
    }

    @Test
    fun rateLimitOnlySuppressesTheSameSourceAndHonoursZeroTimeout() {
        val now = TimeUnit.SECONDS.toNanos(100)
        val burstPrevention = hashMapOf(
            "com.example.chat" to now - TimeUnit.SECONDS.toNanos(4),
        )

        assertTrue(
            NotificationListener.isNotificationWithinTimeout(
                burstPrevention,
                "com.example.chat",
                now,
                5,
            )
        )
        assertFalse(
            "Another app must not be suppressed by a different app's timestamp",
            NotificationListener.isNotificationWithinTimeout(
                burstPrevention,
                "com.example.mail",
                now,
                5,
            )
        )
        assertFalse(
            NotificationListener.isNotificationWithinTimeout(
                burstPrevention,
                "com.example.chat",
                now + TimeUnit.SECONDS.toNanos(1),
                5,
            )
        )
        assertFalse(
            "Zero seconds disables rate limiting",
            NotificationListener.isNotificationWithinTimeout(
                burstPrevention,
                "com.example.chat",
                now,
                0,
            )
        )
    }

    private fun clearPrefs(name: String) =
        context.getSharedPreferences(name, Context.MODE_PRIVATE).also { it.edit().clear().commit() }

    private fun parseXml(file: File) = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(file)
        .apply { documentElement.normalize() }

    private fun org.w3c.dom.Document.preferenceByKey(key: String): Element {
        val nodes = getElementsByTagName("*")
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as? Element ?: continue
            if (element.androidAttr("key") == key) {
                return element
            }
        }
        error("Preference key not found: $key")
    }

    private fun Element.androidAttr(name: String): String {
        for (index in 0 until attributes.length) {
            val attribute = attributes.item(index)
            val localName = attribute.localName ?: attribute.nodeName.substringAfterLast(':')
            if (localName == name) {
                return attribute.nodeValue
            }
        }
        return ""
    }

    private fun locateRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repo root from ${System.getProperty("user.dir")}")
    }
}
