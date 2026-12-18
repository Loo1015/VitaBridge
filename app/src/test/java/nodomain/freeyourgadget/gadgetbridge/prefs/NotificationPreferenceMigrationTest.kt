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

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import nodomain.freeyourgadget.gadgetbridge.prefs.migrators.PreferenceMigrator77
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class NotificationPreferenceMigrationTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun freshInstallDoesNotPersistLegacyDefaults() {
        val prefs = prefs("notification-migration-fresh")

        migrate(prefs, oldVersion = 0)

        assertFalse(prefs.contains(GBPrefs.PREF_NOTIFICATION_FILTER))
        assertFalse(prefs.contains(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT))
        val gbPrefs = GBPrefs(prefs)
        assertTrue(gbPrefs.isNotificationFilterEnabled())
        assertEquals(5, gbPrefs.getNotificationsTimeoutSeconds())
    }

    @Test
    fun upgradePinsLegacyDefaultsOnlyWhenKeysWereNeverWritten() {
        val prefs = prefs("notification-migration-upgrade")

        migrate(prefs, oldVersion = 76)

        assertTrue(prefs.contains(GBPrefs.PREF_NOTIFICATION_FILTER))
        assertFalse(prefs.getBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, true))
        assertEquals("0", prefs.getString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, null))
        val gbPrefs = GBPrefs(prefs)
        assertFalse(gbPrefs.isNotificationFilterEnabled())
        assertEquals(0, gbPrefs.getNotificationsTimeoutSeconds())
    }

    @Test
    fun upgradePreservesExplicitChoicesInBothDirections() {
        val enabled = prefs("notification-migration-explicit-enabled").also {
            it.edit()
                .putBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, true)
                .putString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, "30")
                .commit()
        }
        migrate(enabled, oldVersion = 76)
        assertTrue(enabled.getBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, false))
        assertEquals("30", enabled.getString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, null))

        val disabled = prefs("notification-migration-explicit-disabled").also {
            it.edit()
                .putBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, false)
                .putString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, "0")
                .commit()
        }
        migrate(disabled, oldVersion = 76)
        assertFalse(disabled.getBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, true))
        assertEquals("0", disabled.getString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, null))
    }

    @Test
    fun upgradePreservesAnyPresentKeyAndOnlyBackfillsMissingOnes() {
        val prefs = prefs("notification-migration-partial").also {
            it.edit().putBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, true).commit()
        }

        migrate(prefs, oldVersion = 76)

        assertTrue(prefs.getBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, false))
        assertEquals("0", prefs.getString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, null))
    }

    @Test
    fun migratorVersionGuardRunsOnceAndDoesNotResetLaterExplicitChoices() {
        val prefs = prefs("notification-migration-version").also {
            it.edit().putString(GBPrefsMigrator.PREFS_VERSION, "76").commit()
        }

        GBPrefsMigrator.migratePrefsIfNeeded(prefs)

        assertEquals("77", prefs.getString(GBPrefsMigrator.PREFS_VERSION, null))
        assertFalse(prefs.getBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, true))
        assertEquals("0", prefs.getString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, null))

        prefs.edit()
            .putBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, true)
            .putString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, "15")
            .commit()
        GBPrefsMigrator.migratePrefsIfNeeded(prefs)

        assertTrue(prefs.getBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, false))
        assertEquals("15", prefs.getString(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT, null))
    }

    private fun prefs(name: String): SharedPreferences =
        context.getSharedPreferences(name, Context.MODE_PRIVATE).also { it.edit().clear().commit() }

    private fun migrate(prefs: SharedPreferences, oldVersion: Int) {
        val editor = prefs.edit()
        PreferenceMigrator77().migrate(oldVersion, prefs, editor)
        editor.apply()
    }
}
