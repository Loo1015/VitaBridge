package nodomain.freeyourgadget.gadgetbridge.prefs.migrators;

import android.content.SharedPreferences;

import nodomain.freeyourgadget.gadgetbridge.prefs.AbstractPreferenceMigrator;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;

/**
 * Preserves the legacy notification defaults for existing installations only.
 * Fresh installs keep the new defaults from the preference XML and runtime fallbacks.
 */
public class PreferenceMigrator77 extends AbstractPreferenceMigrator {
    @Override
    public void migrate(final int oldVersion, final SharedPreferences sharedPrefs, final SharedPreferences.Editor editor) {
        if (oldVersion <= 0) {
            return;
        }
        if (!sharedPrefs.contains(GBPrefs.PREF_NOTIFICATION_FILTER)) {
            editor.putBoolean(GBPrefs.PREF_NOTIFICATION_FILTER, GBPrefs.PREF_NOTIFICATION_FILTER_LEGACY_DEFAULT);
        }
        if (!sharedPrefs.contains(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT)) {
            editor.putString(
                    GBPrefs.PREF_NOTIFICATIONS_TIMEOUT,
                    String.valueOf(GBPrefs.PREF_NOTIFICATIONS_TIMEOUT_LEGACY_DEFAULT)
            );
        }
    }
}
