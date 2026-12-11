package nodomain.freeyourgadget.gadgetbridge.activities.discovery

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.location.LocationManagerCompat

object DiscoveryRequirements {
    enum class Requirement {
        BLUETOOTH_ADAPTER_EXISTS,
        PERMISSIONS_GRANTED,
        LOCATION_ENABLED,
        BLUETOOTH_ENABLED,
    }

    @JvmStatic
    @JvmOverloads
    fun requiresLocation(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt < Build.VERSION_CODES.S

    @JvmStatic
    @JvmOverloads
    fun permissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> = buildList {
        if (sdkInt >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun missingPermissions(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        permissions(sdkInt).filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }

    /**
     * Returns the first requirement that is not met, or null if discovery can start.
     */
    @JvmStatic
    @JvmOverloads
    fun firstUnmet(context: Context, sdkInt: Int = Build.VERSION.SDK_INT): Requirement? {
        val adapter = context.getSystemService<BluetoothManager>()?.adapter
            ?: return Requirement.BLUETOOTH_ADAPTER_EXISTS
        if (missingPermissions(context, sdkInt).isNotEmpty()) {
            return Requirement.PERMISSIONS_GRANTED
        }
        if (requiresLocation(sdkInt)) {
            val locationManager = context.getSystemService<LocationManager>()
            if (locationManager == null || !LocationManagerCompat.isLocationEnabled(locationManager)) {
                return Requirement.LOCATION_ENABLED
            }
        }
        if (!adapter.isEnabled) {
            return Requirement.BLUETOOTH_ENABLED
        }
        return null
    }
}
