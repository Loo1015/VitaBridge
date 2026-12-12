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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeManualDeviceHelper.PostPickAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeManualDeviceHelperTest {

    @Test
    fun normalizeBluetoothMacAcceptsCommonCopyPasteFormats() {
        assertEquals("AA:BB:CC:DD:EE:FF", VitaBridgeManualDeviceHelper.normalizeBluetoothMac("AA:BB:CC:DD:EE:FF"))
        assertEquals("AA:BB:CC:DD:EE:FF", VitaBridgeManualDeviceHelper.normalizeBluetoothMac("aa:bb:cc:dd:ee:ff"))
        assertEquals("AA:BB:CC:DD:EE:FF", VitaBridgeManualDeviceHelper.normalizeBluetoothMac("aa-bb-cc-dd-ee-ff"))
        assertEquals("AA:BB:CC:DD:EE:FF", VitaBridgeManualDeviceHelper.normalizeBluetoothMac("AA BB CC DD EE FF"))
        assertEquals("AA:BB:CC:DD:EE:FF", VitaBridgeManualDeviceHelper.normalizeBluetoothMac("aabbccddeeff"))
        assertEquals("01:23:45:67:89:AB", VitaBridgeManualDeviceHelper.normalizeBluetoothMac("  \"01-23-45-67-89-ab\" \n"))
        assertEquals("DE:AD:BE:EF:00:42", VitaBridgeManualDeviceHelper.normalizeBluetoothMac("de : ad : be : ef : 00 : 42"))
        assertTrue(VitaBridgeManualDeviceHelper.isValidBluetoothMac("f0-1d-2c-3b-4a-59"))
    }

    @Test
    fun normalizeBluetoothMacRejectsMalformedOrNonBluetoothAddresses() {
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac(null))
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac(""))
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac("   "))
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac("AA:BB:CC:DD:EE"))
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac("AA:BB:CC:DD:EE:FF:00"))
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac("A:BB:CC:DD:EE:FF"))
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac("GG:BB:CC:DD:EE:FF"))
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac("usb:123456"))
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac("192.168.1.5:1234"))
        assertNull(VitaBridgeManualDeviceHelper.normalizeBluetoothMac("mac AA:BB:CC:DD:EE:FF"))
        assertFalse(VitaBridgeManualDeviceHelper.isValidBluetoothMac("not-a-mac"))
    }

    @Test
    fun decidePostPickActionRoutesDuplicatesAuthKeyAndDirectDevices() {
        assertEquals(
            PostPickAction.ALREADY_EXISTS,
            VitaBridgeManualDeviceHelper.decidePostPickAction(alreadyAdded = true, requiresAuthKey = true),
        )
        assertEquals(
            PostPickAction.ALREADY_EXISTS,
            VitaBridgeManualDeviceHelper.decidePostPickAction(alreadyAdded = true, requiresAuthKey = false),
        )
        assertEquals(
            PostPickAction.PROMPT_AUTH_KEY,
            VitaBridgeManualDeviceHelper.decidePostPickAction(alreadyAdded = false, requiresAuthKey = true),
        )
        assertEquals(
            PostPickAction.PERSIST_AND_PAIR,
            VitaBridgeManualDeviceHelper.decidePostPickAction(alreadyAdded = false, requiresAuthKey = false),
        )
    }
}
