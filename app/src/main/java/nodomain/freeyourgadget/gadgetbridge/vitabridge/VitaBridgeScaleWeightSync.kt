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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Keeps ActivityUser's profile weight automatically synchronized with the latest
 * scale weigh-in reading and provides transparent provenance summaries in Profile UI.
 */
object VitaBridgeScaleWeightSync {
    private const val KEY_LAST_SYNCED_SCALE_TS = "vitabridge_last_synced_scale_weight_ts"
    private const val KEY_LAST_SYNCED_SCALE_KG = "vitabridge_last_synced_scale_weight_kg"
    private const val KEY_LAST_MANUAL_EDIT_TS = "vitabridge_last_manual_weight_edit_ts"

    private fun normalizeEpochMs(ts: Long): Long {
        if (ts <= 0L) return 0L
        return if (ts < 10_000_000_000L) ts * 1000L else ts
    }

    /**
     * Reads latest weight from VitaBridgeHealthStore and paired devices' WeightSampleProvider,
     * normalizes timestamp units (s/ms), and updates ActivityUser.PREF_USER_WEIGHT_KG whenever
     * a newer scale reading exists than the user's last manual edit.
     *
     * Returns the latest precise scale weight (kg) if available.
     */
    @JvmStatic
    fun syncLatestScaleWeightToProfile(context: Context): Float? {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        val store = VitaBridgeHealthStore(context)
        var latestKg: Float? = null
        var latestTsMs = 0L

        store.getLatestScaleWeighIn()?.let { snap ->
            val tsMs = normalizeEpochMs(snap.timestampMs)
            if (snap.weightKg in 20f..300f && tsMs > latestTsMs) {
                latestKg = snap.weightKg
                latestTsMs = tsMs
            }
        }

        runCatching {
            GBApplication.acquireDbReadOnly().use { db ->
                for (dev in GBApplication.app().deviceManager.devices) {
                    val sample = runCatching {
                        dev.deviceCoordinator.getWeightSampleProvider(dev, db.daoSession)?.latestSample
                    }.getOrNull() ?: continue
                    val tsMs = normalizeEpochMs(sample.timestamp)
                    if (sample.weightKg in 20f..300f && tsMs > latestTsMs) {
                        latestKg = sample.weightKg
                        latestTsMs = tsMs
                    }
                }
            }
        }

        val kg = latestKg ?: return prefs.getFloat(KEY_LAST_SYNCED_SCALE_KG, 0f).takeIf { it in 20f..300f }
        val lastManualTs = prefs.getLong(KEY_LAST_MANUAL_EDIT_TS, 0L)
        val roundedStr = kg.roundToInt().coerceIn(20, 300).toString()
        val currentPref = prefs.getString(ActivityUser.PREF_USER_WEIGHT_KG, null)

        if (latestTsMs >= lastManualTs && (currentPref != roundedStr || prefs.getLong(KEY_LAST_SYNCED_SCALE_TS, 0L) < latestTsMs)) {
            prefs.edit {
                putString(ActivityUser.PREF_USER_WEIGHT_KG, roundedStr)
                putLong(KEY_LAST_SYNCED_SCALE_TS, latestTsMs)
                putFloat(KEY_LAST_SYNCED_SCALE_KG, kg)
            }
        } else if (prefs.getFloat(KEY_LAST_SYNCED_SCALE_KG, 0f) != kg) {
            prefs.edit {
                putFloat(KEY_LAST_SYNCED_SCALE_KG, kg)
            }
        }
        return kg
    }

    @JvmStatic
    fun markManualWeightEdit(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        prefs.edit {
            putLong(KEY_LAST_MANUAL_EDIT_TS, System.currentTimeMillis())
        }
    }

    @JvmStatic
    fun isWeightSyncedFromScale(context: Context): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        val syncedTs = prefs.getLong(KEY_LAST_SYNCED_SCALE_TS, 0L)
        val manualTs = prefs.getLong(KEY_LAST_MANUAL_EDIT_TS, 0L)
        return syncedTs > 0L && syncedTs >= manualTs
    }

    @JvmStatic
    fun formatWeightSummary(context: Context, currentText: String?): String {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        val preciseKg = prefs.getFloat(KEY_LAST_SYNCED_SCALE_KG, 0f)
        return if (isWeightSyncedFromScale(context) && preciseKg in 20f..300f) {
            context.getString(
                R.string.vb_r2_dev_weight_summary_synced,
                String.format(Locale.US, "%.1f", preciseKg),
            )
        } else if (!currentText.isNullOrBlank()) {
            context.getString(R.string.vb_r2_dev_weight_summary_manual, currentText)
        } else {
            context.getString(R.string.vb_r2_dev_weight_summary_unset)
        }
    }
}
