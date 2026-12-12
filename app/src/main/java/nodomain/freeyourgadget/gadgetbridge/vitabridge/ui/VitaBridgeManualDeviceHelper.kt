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

import android.content.Context
import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import org.slf4j.LoggerFactory
import java.util.Locale

/**
 * Brand-neutral helper for adding Bluetooth devices manually by MAC address from
 * [nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2].
 *
 * Encapsulates strict MAC normalization (avoiding the permissive `INTERNET_ACCESS` branch in
 * `DeviceTypePickerActivity` that would crash `BluetoothAdapter.getRemoteDevice`), post-pick
 * routing decisions, and safe database persistence without bogus `"N/A"` firmware attributes.
 */
object VitaBridgeManualDeviceHelper {
    private val LOG = LoggerFactory.getLogger(VitaBridgeManualDeviceHelper::class.java)

    private val SEPARATED_MAC_REGEX = Regex(
        "^([0-9a-fA-F]{2})(?:\\s*[:\\-]\\s*|\\s+)([0-9a-fA-F]{2})(?:\\s*[:\\-]\\s*|\\s+)" +
            "([0-9a-fA-F]{2})(?:\\s*[:\\-]\\s*|\\s+)([0-9a-fA-F]{2})(?:\\s*[:\\-]\\s*|\\s+)" +
            "([0-9a-fA-F]{2})(?:\\s*[:\\-]\\s*|\\s+)([0-9a-fA-F]{2})$"
    )
    private val COMPACT_MAC_REGEX = Regex("^[0-9a-fA-F]{12}$")

    enum class PostPickAction {
        ALREADY_EXISTS,
        PROMPT_AUTH_KEY,
        PERSIST_AND_PAIR,
    }

    /**
     * Normalizes user-pasted Bluetooth MAC addresses into the strict uppercase
     * `AA:BB:CC:DD:EE:FF` format required by `BluetoothAdapter.checkBluetoothAddress` /
     * `getRemoteDevice`.
     *
     * Accepts colon (`:`), hyphen (`-`), whitespace-separated octets, bare 12-hex strings,
     * surrounding whitespace, and surrounding quotes (`"`, `'`, `` ` ``). Returns `null` for
     * anything that is not a valid 6-byte Bluetooth MAC address.
     */
    @JvmStatic
    fun normalizeBluetoothMac(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim().trim('"', '\'', '`').trim()
        if (trimmed.isEmpty()) return null

        val separated = SEPARATED_MAC_REGEX.matchEntire(trimmed)
        if (separated != null) {
            return (1..6).joinToString(":") { index ->
                separated.groupValues[index].uppercase(Locale.ROOT)
            }
        }

        if (COMPACT_MAC_REGEX.matches(trimmed)) {
            val upper = trimmed.uppercase(Locale.ROOT)
            return upper.chunked(2).joinToString(":")
        }

        return null
    }

    @JvmStatic
    fun isValidBluetoothMac(raw: String?): Boolean = normalizeBluetoothMac(raw) != null

    @JvmStatic
    fun decidePostPickAction(alreadyAdded: Boolean, requiresAuthKey: Boolean): PostPickAction = when {
        alreadyAdded -> PostPickAction.ALREADY_EXISTS
        requiresAuthKey -> PostPickAction.PROMPT_AUTH_KEY
        else -> PostPickAction.PERSIST_AND_PAIR
    }

    @JvmStatic
    fun resolveDisplayName(context: Context, deviceType: DeviceType): String {
        val nameRes = deviceType.deviceCoordinator.deviceNameResource
        return if (nameRes != 0) context.getString(nameRes) else deviceType.name
    }

    @JvmStatic
    fun resolveEffectiveName(context: Context, deviceType: DeviceType, preferredName: String?): String {
        val cleaned = preferredName?.trim()
        if (!cleaned.isNullOrEmpty() && cleaned != "(unknown)") {
            return cleaned
        }
        return resolveDisplayName(context, deviceType)
    }

    /**
     * Persists a manually added device to the database in `NOT_CONNECTED` state (avoiding fake
     * `"N/A"` firmware attributes) and synchronously refreshes [DeviceManager] outside the DB
     * lock so immediate pairing or navigation back to Devices sees the saved entry at once.
     */
    @JvmStatic
    fun persistManualDevice(
        context: Context,
        rawMacAddress: String,
        deviceType: DeviceType,
        preferredName: String? = null,
    ): GBDevice? {
        val normalizedMac = normalizeBluetoothMac(rawMacAddress) ?: return null
        val displayName = resolveEffectiveName(context, deviceType, preferredName)
        val gbDevice = GBDevice(normalizedMac, displayName, "", null, deviceType)

        try {
            GBApplication.acquireDB().use { db ->
                DBHelper.getDevice(gbDevice, db.daoSession)
            }
            // Refresh DeviceManager outside the DB lock so observers and DevicePairingViewModel
            // immediately resolve the persisted device with its proper display name.
            LocalBroadcastManager.getInstance(context)
                .sendBroadcastSync(Intent(DeviceManager.ACTION_REFRESH_DEVICELIST))
            LOG.info("Persisted manually added device {} ({})", normalizedMac, deviceType)
            return gbDevice
        } catch (e: Exception) {
            LOG.error("Failed to persist manually added device {} ({})", normalizedMac, deviceType, e)
            return null
        }
    }
}
