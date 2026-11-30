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
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeHealthConnectActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

/**
 * Helper to open the system Health Connect settings screen so users can review
 * app permissions and adjust data source priority ordering directly in Android.
 */
object VitaBridgeHcPriorityChecker {

    /** Opens the system Health Connect settings screen, with a flavor-safe fallback. */
    fun openHealthConnectSettings(context: Context, fallbackToAppPreferences: Boolean = true): Boolean {
        val actions = listOf(
            "android.health.connect.action.HEALTH_HOME_SETTINGS",
            "androidx.health.ACTION_HEALTH_CONNECT_SETTINGS"
        )
        for (action in actions) {
            val intent = Intent(action)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return fallbackToAppPreferences && runCatching {
            val target = if (VitaBridgeUiMode.isEnabled()) {
                VitaBridgeHealthConnectActivity::class.java
            } else {
                HealthConnectPreferencesActivity::class.java
            }
            context.startActivity(Intent(context, target))
        }.isSuccess
    }
}
