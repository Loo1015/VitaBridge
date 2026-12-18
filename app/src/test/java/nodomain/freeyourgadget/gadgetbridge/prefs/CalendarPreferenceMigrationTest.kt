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
package nodomain.freeyourgadget.gadgetbridge.prefs

import android.content.Context
import android.content.SharedPreferences
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.prefs.migrators.PreferenceMigrator78
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarPreferenceMigrationTest : TestBase() {
    @Test
    fun freshInstallLeavesDeviceCalendarDefaultsUntouched() {
        val device = createDummyGDevice("AA:11:00:00:00:01")
        DBHelper.getDevice(device, daoSession)
        val devicePrefs = clearDevicePrefs(device.address)

        val globalPrefs = testPrefs("calendar-migration-fresh")
        val editor = globalPrefs.edit()
        PreferenceMigrator78().migrate(0, globalPrefs, editor)
        editor.apply()

        assertFalse(devicePrefs.contains(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED))
        assertFalse(devicePrefs.contains(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED))
    }

    @Test
    fun upgradePinsLegacyDefaultsOnlyOnExistingDevicesAndPreservesExplicitValues() {
        val untouched = createDummyGDevice("AA:11:00:00:00:02")
        DBHelper.getDevice(untouched, daoSession)
        val untouchedPrefs = clearDevicePrefs(untouched.address)

        val explicit = createDummyGDevice("AA:11:00:00:00:03")
        DBHelper.getDevice(explicit, daoSession)
        val explicitPrefs = clearDevicePrefs(explicit.address)
        explicitPrefs.edit()
            .putBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED, false)
            .putBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED, true)
            .putBoolean(DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR, true)
            .commit()

        val partial = createDummyGDevice("AA:11:00:00:00:04")
        DBHelper.getDevice(partial, daoSession)
        val partialPrefs = clearDevicePrefs(partial.address)
        partialPrefs.edit()
            .putBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED, false)
            .putBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_ALL_DAY, false)
            .commit()

        migrateUpgrade("calendar-migration-upgrade")

        assertTrue(untouchedPrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED, false))
        assertTrue(untouchedPrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED, false))
        assertFalse(untouchedPrefs.contains(DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR))

        assertFalse(explicitPrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED, true))
        assertTrue(explicitPrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED, false))
        assertTrue(explicitPrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR, false))

        assertTrue(partialPrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED, false))
        assertFalse(partialPrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED, true))
        assertFalse(partialPrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_ALL_DAY, true))
    }

    @Test
    fun devicePairedAfterUpgradeGetsNewExclusionDefaults() {
        migrateUpgrade("calendar-migration-new-device")

        val newDevice = createDummyGDevice("AA:11:00:00:00:05")
        DBHelper.getDevice(newDevice, daoSession)
        val newPrefs = clearDevicePrefs(newDevice.address)

        assertFalse(newPrefs.contains(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED))
        assertFalse(newPrefs.contains(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED))
        assertFalse(newPrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_SYNC_CALENDAR, false))
    }

    @Test
    fun migratorVersionGuardRunsOnceAndDoesNotResetLaterExplicitChoices() {
        val device = createDummyGDevice("AA:11:00:00:00:06")
        DBHelper.getDevice(device, daoSession)
        val devicePrefs = clearDevicePrefs(device.address)
        val globalPrefs = testPrefs("calendar-migration-version").also {
            it.edit().putString(GBPrefsMigrator.PREFS_VERSION, "77").commit()
        }

        GBPrefsMigrator.migratePrefsIfNeeded(globalPrefs)

        assertEquals("78", globalPrefs.getString(GBPrefsMigrator.PREFS_VERSION, null))
        assertTrue(devicePrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED, false))
        assertTrue(devicePrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED, false))

        devicePrefs.edit()
            .putBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED, false)
            .putBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED, false)
            .commit()
        GBPrefsMigrator.migratePrefsIfNeeded(globalPrefs)

        assertFalse(devicePrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED, true))
        assertFalse(devicePrefs.getBoolean(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED, true))
    }

    private fun migrateUpgrade(globalName: String) {
        val globalPrefs = testPrefs(globalName)
        val editor = globalPrefs.edit()
        PreferenceMigrator78().migrate(77, globalPrefs, editor)
        editor.apply()
    }

    private fun testPrefs(name: String): SharedPreferences =
        app.getSharedPreferences(name, Context.MODE_PRIVATE).also { it.edit().clear().commit() }

    private fun clearDevicePrefs(address: String): SharedPreferences =
        GBApplication.getDeviceSpecificSharedPrefs(address).also { it.edit().clear().commit() }
}
