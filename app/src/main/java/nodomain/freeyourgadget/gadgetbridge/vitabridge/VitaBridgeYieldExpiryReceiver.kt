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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

/**
 * Manifest-registered receiver so timed Bluetooth yield alarms and post-reboot timer
 * restoration still execute even after Android/OEM kills the background service process.
 */
class VitaBridgeYieldExpiryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!VitaBridgeUiMode.isEnabled() || intent == null) return
        when (intent.action) {
            VitaBridgeBluetoothYieldManager.ACTION_YIELD_EXPIRY_ALARM,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                VitaBridgeBluetoothYieldManager.processExpiredYields(context.applicationContext ?: context)
            }
        }
    }
}
