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

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.slf4j.LoggerFactory

/**
 * Ensures BLE devices configured with [DeviceCoordinator.BONDING_STYLE_BOND] create an
 * Android system Bluetooth LE bond so they appear under Android Settings -> Bluetooth -> Paired
 * devices, using TRANSPORT_LE explicitly when available to avoid silent BR/EDR fallback failures.
 */
object VitaBridgeBluetoothBondHelper {
    private val LOG = LoggerFactory.getLogger(VitaBridgeBluetoothBondHelper::class.java)
    internal const val PREF_SYSTEM_BOND_ATTEMPTED = "vitabridge_system_bond_le_v2"

    enum class BondTriggerResult {
        ALREADY_BONDED,
        STARTED,
        MISSING_PERMISSION,
        NOT_APPLICABLE,
        FAILED
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun ensureSystemBondIfNeeded(context: Context?, device: GBDevice?): Boolean {
        if (context == null || device == null) return false

        val bondingStyle = runCatching { device.deviceCoordinator.bondingStyle }
            .getOrDefault(DeviceCoordinator.BONDING_STYLE_NONE)
        if (bondingStyle != DeviceCoordinator.BONDING_STYLE_BOND) {
            return false
        }

        val address = device.address ?: return false
        if (!BluetoothAdapter.checkBluetoothAddress(address)) {
            return false
        }

        if (!hasConnectPermission(context)) {
            LOG.debug("Skipping system Bluetooth bond for {}: missing BLUETOOTH_CONNECT", address)
            return false
        }

        val remoteDevice = resolveRemoteDevice(context, address) ?: return false
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(address)
        val currentBondState = remoteDevice.bondState
        if (!shouldInitiateBond(bondingStyle, currentBondState, prefs)) {
            return false
        }

        // Mark before invoking createBond() so rejected SMP requests never cause a reconnect loop.
        prefs.edit { putBoolean(PREF_SYSTEM_BOND_ATTEMPTED, true) }
        return invokeCreateBondLe(remoteDevice, device.name, address)
    }

    /**
     * Explicit user-triggered system Bluetooth pairing (bypasses one-shot throttle).
     */
    @JvmStatic
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun requestSystemBondManually(context: Context?, device: GBDevice?): BondTriggerResult {
        if (context == null || device == null) return BondTriggerResult.NOT_APPLICABLE
        val address = device.address ?: return BondTriggerResult.NOT_APPLICABLE
        if (!BluetoothAdapter.checkBluetoothAddress(address)) return BondTriggerResult.NOT_APPLICABLE
        if (!hasConnectPermission(context)) return BondTriggerResult.MISSING_PERMISSION

        val remoteDevice = resolveRemoteDevice(context, address) ?: return BondTriggerResult.FAILED
        if (remoteDevice.bondState == BluetoothDevice.BOND_BONDED) {
            return BondTriggerResult.ALREADY_BONDED
        }
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(address)
        prefs.edit { putBoolean(PREF_SYSTEM_BOND_ATTEMPTED, true) }
        return if (invokeCreateBondLe(remoteDevice, device.name, address)) {
            BondTriggerResult.STARTED
        } else {
            BondTriggerResult.FAILED
        }
    }

    @JvmStatic
    @SuppressLint("MissingPermission")
    fun isSystemBonded(context: Context?, address: String?): Boolean {
        if (context == null || address.isNullOrBlank()) return false
        if (!BluetoothAdapter.checkBluetoothAddress(address) || !hasConnectPermission(context)) return false
        val remote = resolveRemoteDevice(context, address) ?: return false
        return remote.bondState == BluetoothDevice.BOND_BONDED
    }

    private fun hasConnectPermission(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun resolveRemoteDevice(context: Context, address: String): BluetoothDevice? {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return null
        val btAdapter = btManager.adapter ?: return null
        return runCatching { btAdapter.getRemoteDevice(address) }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun invokeCreateBondLe(remoteDevice: BluetoothDevice, name: String?, address: String): Boolean {
        // Prefer hidden createBond(int transport) with TRANSPORT_LE so dual-mode / cached devices
        // bond cleanly over BLE instead of failing silently on BR/EDR.
        try {
            val method = BluetoothDevice::class.java.getMethod("createBond", Int::class.javaPrimitiveType)
            val started = (method.invoke(remoteDevice, BluetoothDevice.TRANSPORT_LE) as? Boolean) ?: false
            LOG.info("Initiated LE system Bluetooth bond for {} ({}): started={}", name, address, started)
            if (started) return true
        } catch (e: Exception) {
            LOG.debug("createBond(TRANSPORT_LE) unavailable for {}, falling back to createBond(): {}", address, e.message)
        }

        return try {
            val started = remoteDevice.createBond()
            LOG.info("Initiated default system Bluetooth bond for {} ({}): started={}", name, address, started)
            started
        } catch (e: SecurityException) {
            LOG.warn("SecurityException initiating system bond for {}", address, e)
            false
        } catch (e: Exception) {
            LOG.warn("Unable to initiate system bond for {}", address, e)
            false
        }
    }

    internal fun shouldInitiateBond(
        bondingStyle: Int,
        bondState: Int,
        devicePrefs: SharedPreferences
    ): Boolean {
        if (bondingStyle != DeviceCoordinator.BONDING_STYLE_BOND) return false
        if (bondState != BluetoothDevice.BOND_NONE) return false
        return !devicePrefs.getBoolean(PREF_SYSTEM_BOND_ATTEMPTED, false)
    }
}
