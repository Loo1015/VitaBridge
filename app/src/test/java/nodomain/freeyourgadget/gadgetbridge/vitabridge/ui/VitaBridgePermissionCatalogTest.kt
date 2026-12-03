package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgePermissionCatalogTest {
    private val catalog = VitaBridgePermissionCatalog
    private val coreOrder = listOf(BLUETOOTH, GADGETBRIDGE_NOTIFICATIONS, BATTERY_OPTIMIZATION, NOTIFICATION_ACCESS)

    @Test
    fun assignsEveryPermissionToItsGroup() {
        val expected = mapOf(
            PermissionGroup.CORE_CONNECTION to setOf(BLUETOOTH),
            PermissionGroup.NOTIFICATION_ALERTS to setOf(NOTIFICATION_ACCESS, CALLS, CONTACTS, CALL_CONTROL),
            PermissionGroup.BACKGROUND_KEEP_ALIVE to setOf(GADGETBRIDGE_NOTIFICATIONS, BATTERY_OPTIMIZATION, AUTOSTART),
            PermissionGroup.OPTIONAL_OTHER to setOf(
                LOCATION, BACKGROUND_LOCATION, CALENDAR, SMS_REPLY, DND_ACCESS, DISPLAY_OVER, INTERNET_HELPER,
            ),
        )
        assertEquals(expected, GBPermission.entries.groupBy(catalog::groupOf).mapValues { it.value.toSet() })
    }

    @Test
    fun lampCountsOnlyTheFourRequiredGbPermissions() {
        assertEquals(coreOrder.toSet(), GBPermission.entries.filter(catalog::countsTowardKeepAliveLamp).toSet())
    }

    @Test
    fun lampCountsAListenerThatHasAccessButIsDisconnected() {
        val status = VitaBridgeKeepAliveHelper.CheckStatus(
            bluetoothOk = true,
            notificationListenerOk = true,
            postNotificationsOk = true,
            batteryOptimizationIgnored = true,
            hcBackgroundReadOk = true,
            notificationListenerBound = false,
        )
        assertEquals(1, status.pendingCount)
        assertEquals(0, status.copy(notificationListenerBound = true).pendingCount)
        assertEquals(2, status.copy(hcBackgroundReadOk = false).pendingCount)
    }

    @Test
    fun coreRequestUsesCatalogOrderAndFiltersUnavailablePermissions() {
        assertEquals(coreOrder, catalog.oneTapCorePermissions(GBPermission.entries.reversed()))
        assertEquals(
            listOf(GADGETBRIDGE_NOTIFICATIONS, NOTIFICATION_ACCESS),
            catalog.oneTapCorePermissions(listOf(NOTIFICATION_ACCESS, GADGETBRIDGE_NOTIFICATIONS, CONTACTS)),
        )
        assertTrue(catalog.oneTapCorePermissions(listOf(CALENDAR, CALLS)).isEmpty())
    }

    @Test
    fun fallbackRequiresEveryMissingPermissionToHaveBeenRequestedAndHaveNoRationale() {
        val missing = listOf("bluetooth_scan", "bluetooth_connect")
        val previouslyRequested = missing.toSet()

        assertFalse(catalog.shouldOpenAppSettingsFallback(emptyList(), previouslyRequested) { false })
        assertFalse(catalog.shouldOpenAppSettingsFallback(missing, emptySet()) { false })
        assertFalse(catalog.shouldOpenAppSettingsFallback(missing, setOf("bluetooth_scan")) { false })
        assertFalse(catalog.shouldOpenAppSettingsFallback(missing, previouslyRequested) { it == "bluetooth_connect" })
        assertTrue(catalog.shouldOpenAppSettingsFallback(missing, previouslyRequested) { false })
    }
}
