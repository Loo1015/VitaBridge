package nodomain.freeyourgadget.gadgetbridge.prefs.migrators;

import android.content.SharedPreferences;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.prefs.AbstractPreferenceMigrator;

/**
 * Preserves the legacy calendar event filter defaults for devices that already existed before
 * the update. Explicit values are never touched, and devices paired after the update keep the
 * new defaults.
 */
public class PreferenceMigrator78 extends AbstractPreferenceMigrator {
    private static final Logger LOG = LoggerFactory.getLogger(PreferenceMigrator78.class);
    private static final boolean LEGACY_CALENDAR_SYNC_EXCLUDED_EVENT_DEFAULT = true;

    @Override
    public void migrate(final int oldVersion, final SharedPreferences sharedPrefs, final SharedPreferences.Editor editor) {
        if (oldVersion <= 0) {
            return;
        }
        try (DBHandler db = GBApplication.acquireDbReadOnly()) {
            for (final Device dbDevice : DBHelper.getActiveDevices(db.getDaoSession())) {
                migrateDevice(GBApplication.getDeviceSpecificSharedPrefs(dbDevice.getIdentifier()));
            }
        } catch (final Exception e) {
            LOG.error("Failed to migrate the calendar filter defaults to version 78", e);
        }
    }

    private static void migrateDevice(final SharedPreferences devicePrefs) {
        final boolean containsCanceled = devicePrefs.contains(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED);
        final boolean containsDeclined = devicePrefs.contains(DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED);
        if (containsCanceled && containsDeclined) {
            return;
        }
        final SharedPreferences.Editor deviceEditor = devicePrefs.edit();
        if (!containsCanceled) {
            deviceEditor.putBoolean(
                    DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_CANCELED,
                    LEGACY_CALENDAR_SYNC_EXCLUDED_EVENT_DEFAULT
            );
        }
        if (!containsDeclined) {
            deviceEditor.putBoolean(
                    DeviceSettingsPreferenceConst.PREF_CALENDAR_SYNC_DECLINED,
                    LEGACY_CALENDAR_SYNC_EXCLUDED_EVENT_DEFAULT
            );
        }
        deviceEditor.apply();
    }
}
