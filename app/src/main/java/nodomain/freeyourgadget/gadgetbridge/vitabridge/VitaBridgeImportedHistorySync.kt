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
import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ExportVendor
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeCalendarSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayFragment
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader

/**
 * Shared helpers for keeping all UI caches and vendor display labels synchronized whenever
 * imported history changes (import commit, batch undo, single weight hide, or full ZIP restore).
 */
internal object VitaBridgeImportedHistorySync {

    fun invalidateAllCaches(context: Context? = null) {
        VitaBridgeTodaySnapshotLoader.invalidateCache()
        VitaBridgeMetricDetailRepository.invalidateCache()
        VitaBridgeCalendarSheet.invalidateCache()
        VitaBridgeTodayFragment.invalidateWeekGoalCache()
        val appCtx = context?.applicationContext ?: context
        if (appCtx != null) {
            runCatching {
                LocalBroadcastManager.getInstance(appCtx)
                    .sendBroadcast(Intent(GBApplication.ACTION_NEW_DATA))
            }
        }
    }

    fun vendorDisplayName(context: Context, vendor: ExportVendor): String = when (vendor) {
        ExportVendor.ZEPP_LIFE -> context.getString(R.string.vb_migration_vendor_zepp_life)
        ExportVendor.MI_FITNESS -> context.getString(R.string.vb_migration_vendor_mi_fitness)
        ExportVendor.HUAWEI_HEALTH -> context.getString(R.string.vb_migration_vendor_huawei_health)
    }

    fun importedSourceLabel(context: Context?, vendor: ExportVendor): String = if (context != null) {
        vendorDisplayName(context, vendor)
    } else {
        when (vendor) {
            ExportVendor.ZEPP_LIFE -> "Zepp Life"
            ExportVendor.MI_FITNESS -> "Mi Fitness"
            ExportVendor.HUAWEI_HEALTH -> "Huawei Health"
        }
    }
}
