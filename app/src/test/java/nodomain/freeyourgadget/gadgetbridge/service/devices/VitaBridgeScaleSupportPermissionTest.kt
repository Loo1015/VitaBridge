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
package nodomain.freeyourgadget.gadgetbridge.service.devices

import android.Manifest
import android.app.Application
import nodomain.freeyourgadget.gadgetbridge.service.devices.miscale.XiaomiScaleS800Support
import nodomain.freeyourgadget.gadgetbridge.service.devices.okok.OkOkScaleSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.picooc.PicoocScaleSupport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VitaBridgeScaleSupportPermissionTest {

    @Test
    @Config(sdk = [30])
    fun passiveScalesRequireFineLocationOnApi30() {
        val app = RuntimeEnvironment.getApplication()
        val shadowApp = Shadows.shadowOf(app)

        shadowApp.denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertFalse(XiaomiScaleS800Support.hasScanPermission(app))
        assertFalse(OkOkScaleSupport.hasScanPermission(app))
        assertFalse(PicoocScaleSupport.hasScanPermission(app))

        shadowApp.grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertTrue(XiaomiScaleS800Support.hasScanPermission(app))
        assertTrue(OkOkScaleSupport.hasScanPermission(app))
        assertTrue(PicoocScaleSupport.hasScanPermission(app))
    }

    @Test
    @Config(sdk = [31])
    fun passiveScalesRequireBluetoothScanOnApi31Plus() {
        val app = RuntimeEnvironment.getApplication()
        val shadowApp = Shadows.shadowOf(app)

        shadowApp.denyPermissions(Manifest.permission.BLUETOOTH_SCAN)
        shadowApp.grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertFalse(XiaomiScaleS800Support.hasScanPermission(app))
        assertFalse(OkOkScaleSupport.hasScanPermission(app))
        assertFalse(PicoocScaleSupport.hasScanPermission(app))

        shadowApp.grantPermissions(Manifest.permission.BLUETOOTH_SCAN)
        assertTrue(XiaomiScaleS800Support.hasScanPermission(app))
        assertTrue(OkOkScaleSupport.hasScanPermission(app))
        assertTrue(PicoocScaleSupport.hasScanPermission(app))
    }
}
