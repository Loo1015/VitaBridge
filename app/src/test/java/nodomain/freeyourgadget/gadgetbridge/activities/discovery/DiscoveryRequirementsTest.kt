package nodomain.freeyourgadget.gadgetbridge.activities.discovery

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.location.LocationManager
import android.os.Build
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryRequirements.Requirement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class DiscoveryRequirementsTest {
    @Test
    fun permissionsAndLocationRequirementSplitAtApi31() {
        assertTrue(DiscoveryRequirements.requiresLocation(Build.VERSION_CODES.R))
        assertEquals(
            listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            DiscoveryRequirements.permissions(Build.VERSION_CODES.R),
        )

        assertFalse(DiscoveryRequirements.requiresLocation(Build.VERSION_CODES.S))
        assertFalse(DiscoveryRequirements.requiresLocation(Build.VERSION_CODES.TIRAMISU))
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
            DiscoveryRequirements.permissions(Build.VERSION_CODES.S),
        )
    }

    @Test
    fun api31PlusAllowsDiscoveryWhenLocationSwitchIsOff() {
        val app = RuntimeEnvironment.getApplication()
        val btManager = app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = btManager.adapter
        shadowOf(adapter).setEnabled(true)

        val locManager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(locManager).setLocationEnabled(false)

        shadowOf(app).grantPermissions(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )

        assertNull(DiscoveryRequirements.firstUnmet(app, Build.VERSION_CODES.S))
        assertNull(DiscoveryRequirements.firstUnmet(app, Build.VERSION_CODES.TIRAMISU))
    }

    @Test
    fun api30StillRequiresLocationSwitchBeforeDiscovery() {
        val app = RuntimeEnvironment.getApplication()
        val btManager = app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = btManager.adapter
        shadowOf(adapter).setEnabled(true)

        val locManager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(locManager).setLocationEnabled(false)

        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
        )

        assertEquals(Requirement.LOCATION_ENABLED, DiscoveryRequirements.firstUnmet(app, Build.VERSION_CODES.R))
        shadowOf(locManager).setLocationEnabled(true)
        assertNull(DiscoveryRequirements.firstUnmet(app, Build.VERSION_CODES.R))
    }
}
