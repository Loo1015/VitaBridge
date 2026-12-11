package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.os.Build
import androidx.annotation.StringRes
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission.*

enum class PermissionGroup(@StringRes val title: Int) {
    CORE_CONNECTION(R.string.vb_permissions_group_connection),
    NOTIFICATION_ALERTS(R.string.vb_permissions_group_alerts),
    BACKGROUND_KEEP_ALIVE(R.string.vb_permissions_group_background),
    OPTIONAL_OTHER(R.string.vb_permissions_group_optional),
}

object VitaBridgePermissionCatalog {
    private val coreRequestOrder = listOf(
        BLUETOOTH, GADGETBRIDGE_NOTIFICATIONS, BATTERY_OPTIMIZATION, NOTIFICATION_ACCESS,
    )

    fun groupOf(permission: GBPermission): PermissionGroup = when (permission) {
        BLUETOOTH -> PermissionGroup.CORE_CONNECTION
        NOTIFICATION_ACCESS, CALLS, CONTACTS, CALL_CONTROL -> PermissionGroup.NOTIFICATION_ALERTS
        GADGETBRIDGE_NOTIFICATIONS, BATTERY_OPTIMIZATION, AUTOSTART -> PermissionGroup.BACKGROUND_KEEP_ALIVE
        LOCATION, BACKGROUND_LOCATION, CALENDAR, SMS_REPLY, DND_ACCESS, DISPLAY_OVER, INTERNET_HELPER ->
            PermissionGroup.OPTIONAL_OTHER
    }

    fun countsTowardKeepAliveLamp(permission: GBPermission): Boolean = permission in coreRequestOrder

    fun oneTapCorePermissions(available: List<GBPermission>): List<GBPermission> =
        coreRequestOrder.filter { it in available }

    /**
     * Minimal permissions strictly required before scanning and pairing a device:
     * - Android 12+ (API 31+): [BLUETOOTH] (`BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT`, with `neverForLocation`)
     * - Android 8–11 (API < 31): [LOCATION] (required by Android BLE/BT scan APIs)
     */
    @JvmStatic
    @JvmOverloads
    fun essentialPairingPermissions(
        available: Collection<GBPermission>,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): List<GBPermission> {
        val essential = if (sdkInt >= Build.VERSION_CODES.S) BLUETOOTH else LOCATION
        return if (essential in available) listOf(essential) else emptyList()
    }

    /**
     * All permissions on Welcome that can be granted via native one-tap system popups.
     * Excludes [NOTIFICATION_ACCESS], which jumps into deep System Settings and can hit
     * Android 13+ sideload "Restricted setting" toggles.
     */
    @JvmStatic
    @JvmOverloads
    fun welcomeOneTapPopupPermissions(
        available: Collection<GBPermission>,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): List<GBPermission> {
        val primary = if (sdkInt >= Build.VERSION_CODES.S) BLUETOOTH else LOCATION
        return listOf(primary, GADGETBRIDGE_NOTIFICATIONS, BATTERY_OPTIMIZATION).filter { it in available }
    }

    fun shouldOpenAppSettingsFallback(
        missing: List<String>,
        previouslyRequested: Set<String>,
        rationaleShown: (String) -> Boolean,
    ): Boolean = missing.isNotEmpty() && missing.all { it in previouslyRequested && !rationaleShown(it) }

    @StringRes
    fun titleFor(permission: GBPermission): Int = when (permission) {
        GADGETBRIDGE_NOTIFICATIONS -> R.string.vb_ui_s_530ebc15
        NOTIFICATION_ACCESS -> R.string.vb_ui_s_1ae29aef
        else -> permission.title
    }

    @StringRes
    fun rationaleFor(permission: GBPermission): Int = when (permission) {
        BLUETOOTH -> R.string.vb_ui_s_5c643b12
        GADGETBRIDGE_NOTIFICATIONS -> R.string.vb_ui_s_c5431ab8
        NOTIFICATION_ACCESS -> R.string.vb_permissions_why_listener
        CALLS -> R.string.vb_permissions_why_calls
        CONTACTS -> R.string.vb_permissions_why_contacts
        CALL_CONTROL -> R.string.vb_permissions_why_call_control
        LOCATION -> R.string.vb_permissions_why_location
        BACKGROUND_LOCATION -> R.string.vb_permissions_why_background_location
        DND_ACCESS -> R.string.vb_permissions_why_dnd
        DISPLAY_OVER -> R.string.vb_permissions_why_overlay
        else -> permission.rationale
    }
}
