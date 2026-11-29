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

import android.bluetooth.BluetoothDevice
import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.honorband10.HonorBand10Coordinator
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeBluetoothBondHelperTest : TestBase() {

    @Test
    fun honorBand10Coordinator_usesSystemBondStyle() {
        assertEquals(DeviceCoordinator.BONDING_STYLE_BOND, HonorBand10Coordinator().bondingStyle)
    }

    @Test
    fun shouldInitiateBond_onlyWhenBondStyleMatchesUnbondedAndNotYetAttempted() {
        val prefs = getContext().getSharedPreferences("bond_helper_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        assertTrue(
            VitaBridgeBluetoothBondHelper.shouldInitiateBond(
                bondingStyle = DeviceCoordinator.BONDING_STYLE_BOND,
                bondState = BluetoothDevice.BOND_NONE,
                devicePrefs = prefs
            )
        )
        assertFalse(
            VitaBridgeBluetoothBondHelper.shouldInitiateBond(
                bondingStyle = DeviceCoordinator.BONDING_STYLE_NONE,
                bondState = BluetoothDevice.BOND_NONE,
                devicePrefs = prefs
            )
        )
        assertFalse(
            VitaBridgeBluetoothBondHelper.shouldInitiateBond(
                bondingStyle = DeviceCoordinator.BONDING_STYLE_BOND,
                bondState = BluetoothDevice.BOND_BONDED,
                devicePrefs = prefs
            )
        )

        prefs.edit().putBoolean(VitaBridgeBluetoothBondHelper.PREF_SYSTEM_BOND_ATTEMPTED, true).commit()
        assertFalse(
            VitaBridgeBluetoothBondHelper.shouldInitiateBond(
                bondingStyle = DeviceCoordinator.BONDING_STYLE_BOND,
                bondState = BluetoothDevice.BOND_NONE,
                devicePrefs = prefs
            )
        )
    }
}
