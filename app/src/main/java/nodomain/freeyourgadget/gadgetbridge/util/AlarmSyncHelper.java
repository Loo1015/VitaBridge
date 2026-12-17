/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.util;

import android.content.Intent;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.entities.AlarmDao;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.entities.User;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;

/**
 * Shared reconciliation for drivers that can read alarms back from the device.
 *
 * <p>The bug this fixes is device-agnostic: a driver that only iterates {@link DBHelper#getAlarms}
 * has nothing to update on a freshly paired device, so alarms already present on the device are
 * silently dropped. This helper instead ensures a row exists for every slot before applying the
 * device values.
 *
 * <p>Only the protocol-level fields (unused, enabled, smart wakeup, hour, minute, repetition) are
 * copied. Brand-specific fields already in the DB (title, description, sound, backlight, snooze,
 * smart-wakeup interval) are left alone, as are the parsing and write paths of each driver.
 * Placeholders are deliberately unused/disabled/06:30 rather than
 * {@link AlarmUtils#createDefaultAlarm}, which marks rows as used and resurfaces as ghost alarms.
 */
public final class AlarmSyncHelper {
    private static final Logger LOG = LoggerFactory.getLogger(AlarmSyncHelper.class);

    private AlarmSyncHelper() {
    }

    /**
     * Reconciles the alarm database with the alarms reported by the device.
     *
     * @param device       the paired device
     * @param slotCount    number of alarm slots the device supports
     * @param deviceAlarms map of slot index to the alarm reported by the device; the reported
     *                     {@link Alarm#getUnused()} value is applied as-is
     * @param fullList     true when the device response is the complete list, so slots missing
     *                     from {@code deviceAlarms} are marked unused; false for a partial reply,
     *                     where only reported slots are updated
     * @return the number of inserted/updated rows
     */
    public static int syncAlarmsFromDevice(final GBDevice device, final int slotCount,
                                           final Map<Integer, ? extends Alarm> deviceAlarms,
                                           final boolean fullList) {
        int changed = 0;

        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession daoSession = db.getDaoSession();
            final Device dbDevice = DBHelper.getDevice(device, daoSession);
            final User user = DBHelper.getUser(daoSession);

            // Query the DAO directly: DBHelper.getAlarms() limits by the coordinator's cached slot
            // count, which may still be stale while importing a new, larger list from the device.
            final Map<Integer, nodomain.freeyourgadget.gadgetbridge.entities.Alarm> dbBySlot = new HashMap<>();
            for (final nodomain.freeyourgadget.gadgetbridge.entities.Alarm alarm
                    : daoSession.getAlarmDao().queryBuilder()
                            .where(
                                    AlarmDao.Properties.DeviceId.eq(dbDevice.getId()),
                                    AlarmDao.Properties.UserId.eq(user.getId()))
                            .build().list()) {
                dbBySlot.put(alarm.getPosition(), alarm);
            }

            for (int slot = 0; slot < slotCount; slot++) {
                final Alarm fromDevice = deviceAlarms.get(slot);
                nodomain.freeyourgadget.gadgetbridge.entities.Alarm dbAlarm = dbBySlot.get(slot);

                if (dbAlarm == null) {
                    dbAlarm = new nodomain.freeyourgadget.gadgetbridge.entities.Alarm(
                            dbDevice.getId(), user.getId(), slot, false, false, null, false,
                            Alarm.ALARM_ONCE, 6, 30, true, null, null, 0, false);
                    changed++;
                    LOG.info("Adding missing alarm slot {}", slot);
                    if (fromDevice == null) {
                        // The placeholder is already unused; there are no device values to apply.
                        daoSession.insertOrReplace(dbAlarm);
                        continue;
                    }
                } else if (fromDevice == null) {
                    if (!fullList || dbAlarm.getUnused()) {
                        continue;
                    }
                    changed++;
                    LOG.info("Marking alarm slot {} unused (not reported by device)", slot);
                    dbAlarm.setUnused(true);
                    daoSession.insertOrReplace(dbAlarm);
                    continue;
                } else if (equalProtocolFields(dbAlarm, fromDevice)) {
                    continue;
                } else {
                    changed++;
                    LOG.info("Updating alarm slot {} from device, unused={}", slot, fromDevice.getUnused());
                }

                dbAlarm.setUnused(fromDevice.getUnused());
                dbAlarm.setEnabled(fromDevice.getEnabled());
                dbAlarm.setSmartWakeup(fromDevice.getSmartWakeup());
                dbAlarm.setHour(fromDevice.getHour());
                dbAlarm.setMinute(fromDevice.getMinute());
                dbAlarm.setRepetition(fromDevice.getRepetition());
                daoSession.insertOrReplace(dbAlarm);
            }
        } catch (final Exception e) {
            LOG.error("Error accessing database while syncing alarms", e);
            return changed;
        }

        for (final Integer slot : deviceAlarms.keySet()) {
            if (slot < 0 || slot >= slotCount) {
                LOG.warn("Ignoring device alarm slot {} outside 0..{}", slot, slotCount - 1);
            }
        }

        if (changed > 0) {
            final Intent intent = new Intent(DeviceService.ACTION_SAVE_ALARMS);
            LocalBroadcastManager.getInstance(GBApplication.getContext()).sendBroadcast(intent);
        }
        return changed;
    }

    private static boolean equalProtocolFields(final Alarm dbAlarm, final Alarm fromDevice) {
        return dbAlarm.getUnused() == fromDevice.getUnused() &&
                dbAlarm.getEnabled() == fromDevice.getEnabled() &&
                dbAlarm.getSmartWakeup() == fromDevice.getSmartWakeup() &&
                dbAlarm.getHour() == fromDevice.getHour() &&
                dbAlarm.getMinute() == fromDevice.getMinute() &&
                dbAlarm.getRepetition() == fromDevice.getRepetition();
    }
}
