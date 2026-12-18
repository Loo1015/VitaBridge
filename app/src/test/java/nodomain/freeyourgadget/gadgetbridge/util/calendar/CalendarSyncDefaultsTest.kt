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
package nodomain.freeyourgadget.gadgetbridge.util.calendar

import android.app.Application
import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.SwitchSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.deviceSettings
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.screens.syncCalendar
import nodomain.freeyourgadget.gadgetbridge.util.Prefs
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
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class CalendarSyncDefaultsTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun calendarSyncXmlDefaultsKeepMasterOffAndDefaultCanceledDeclinedToExcluded() {
        val repoRoot = locateRepoRoot()
        val xml = parseXml(File(repoRoot, "app/src/main/res/xml/devicesettings_sync_calendar.xml"))
        val defaults = xml.preferencesByKey()

        assertEquals("false", defaults.getValue("sync_calendar"))
        assertEquals("false", defaults.getValue("calendar_sync_canceled"))
        assertEquals("false", defaults.getValue("calendar_sync_declined"))
        assertEquals("true", defaults.getValue("calendar_sync_all_day"))
        assertEquals("true", defaults.getValue("calendar_sync_focus_time"))
        assertEquals("true", defaults.getValue("calendar_sync_working_location"))
        assertEquals("7", defaults.getValue("calendar_lookahead_days"))
        assertEquals("false", defaults.getValue("sync_birthdays"))
    }

    @Test
    fun genericDriverDslMatchesTheXmlDefaults() {
        val spec = deviceSettings { syncCalendar() }
        val defaults = spec.items
            .filterIsInstance<SwitchSetting>()
            .associate { it.key to it.defaultValue }

        assertEquals(false, defaults.getValue("sync_calendar"))
        assertEquals(false, defaults.getValue("calendar_sync_canceled"))
        assertEquals(false, defaults.getValue("calendar_sync_declined"))
        assertEquals(true, defaults.getValue("calendar_sync_all_day"))
        assertEquals(true, defaults.getValue("calendar_sync_focus_time"))
        assertEquals(true, defaults.getValue("calendar_sync_working_location"))
    }

    @Test
    fun calendarManagerUsesNewDefaultsAndRespectsExplicitOverrides() {
        val raw = context.getSharedPreferences("calendar-defaults", Context.MODE_PRIVATE)
        raw.edit().clear().commit()
        val defaults = CalendarManager.resolveEventFilterSettings(Prefs(raw))

        assertFalse(CalendarManager.isCalendarSyncEnabled(Prefs(raw)))
        assertTrue("Canceled events are excluded by default", defaults.filterCanceled())
        assertTrue("Declined events are excluded by default", defaults.filterDeclined())
        assertFalse("All-day events remain included by default", defaults.filterAllDay())
        assertFalse("Focus time events remain included by default", defaults.filterFocusTime())
        assertFalse("Working location events remain included by default", defaults.filterWorkingLocations())

        raw.edit()
            .putBoolean("sync_calendar", true)
            .putBoolean("calendar_sync_canceled", true)
            .putBoolean("calendar_sync_declined", true)
            .putBoolean("calendar_sync_all_day", false)
            .putBoolean("calendar_sync_focus_time", false)
            .putBoolean("calendar_sync_working_location", false)
            .commit()
        val overrides = CalendarManager.resolveEventFilterSettings(Prefs(raw))

        assertTrue(CalendarManager.isCalendarSyncEnabled(Prefs(raw)))
        assertFalse("Explicitly including canceled events is preserved", overrides.filterCanceled())
        assertFalse("Explicitly including declined events is preserved", overrides.filterDeclined())
        assertTrue("Explicitly excluding all-day events is preserved", overrides.filterAllDay())
        assertTrue("Explicitly excluding focus time events is preserved", overrides.filterFocusTime())
        assertTrue("Explicitly excluding working locations is preserved", overrides.filterWorkingLocations())
    }

    private fun parseXml(file: File) = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(file)
        .apply { documentElement.normalize() }

    private fun org.w3c.dom.Document.preferencesByKey(): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val nodes = getElementsByTagName("*")
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as? Element ?: continue
            val key = element.androidAttr("key")
            if (key.isNotEmpty()) {
                out[key] = element.androidAttr("defaultValue")
            }
        }
        return out
    }

    private fun Element.androidAttr(name: String): String {
        for (index in 0 until attributes.length) {
            val attribute = attributes.item(index)
            val localName = attribute.localName ?: attribute.nodeName.substringAfterLast(':')
            if (localName == name) {
                return attribute.nodeValue.orEmpty()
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
