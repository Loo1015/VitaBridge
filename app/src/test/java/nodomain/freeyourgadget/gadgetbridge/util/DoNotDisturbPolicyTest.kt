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
package nodomain.freeyourgadget.gadgetbridge.util

import android.app.NotificationManager
import android.provider.Settings
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeNotificationWatchdog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Shadows.shadowOf

class DoNotDisturbPolicyTest : TestBase() {

    @Before
    override fun setUp() {
        super.setUp()
        VitaBridgeNotificationWatchdog.resetForTesting()
    }

    @After
    fun tearDownDndPolicy() {
        VitaBridgeNotificationWatchdog.resetForTesting()
    }

    @Test
    fun withoutPolicyAccess_zenModeActiveReturnsPriorityAndIsPriorityNumberSafelyReturnsFalse() {
        val nm = app.getSystemService(NotificationManager::class.java)
        shadowOf(nm).setNotificationPolicyAccessGranted(false)
        Settings.Global.putInt(app.contentResolver, "zen_mode", 1)

        val policy = DoNotDisturbPolicy(app, nm)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, policy.getGrantedInterruptionFilter())
        assertFalse(policy.isPriorityNumber(NotificationManager.Policy.PRIORITY_CATEGORY_CALLS, "+15551234567"))
        assertFalse(policy.isPriorityNumber(NotificationManager.Policy.PRIORITY_CATEGORY_MESSAGES, "+15551234567"))
    }

    @Test
    fun withoutPolicyAccess_zenModeOffReturnsAll() {
        val nm = app.getSystemService(NotificationManager::class.java)
        shadowOf(nm).setNotificationPolicyAccessGranted(false)
        Settings.Global.putInt(app.contentResolver, "zen_mode", 0)

        val policy = DoNotDisturbPolicy(app, nm)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, policy.getGrantedInterruptionFilter())
    }

    @Test
    fun withPolicyAccess_delegatesFilterAndHandlesNullAndExplicitPolicies() {
        val nm = app.getSystemService(NotificationManager::class.java)
        shadowOf(nm).setNotificationPolicyAccessGranted(true)
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)

        val policy = DoNotDisturbPolicy(app, nm)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, policy.getGrantedInterruptionFilter())

        // Robolectric defaults notificationPolicy to null -> must safely return false without NPE
        assertFalse(policy.isPriorityNumber(NotificationManager.Policy.PRIORITY_CATEGORY_CALLS, "+15551234567"))

        // Explicit policy allowing calls from any sender -> matches CALLS only
        nm.notificationPolicy = NotificationManager.Policy(
            NotificationManager.Policy.PRIORITY_CATEGORY_CALLS,
            NotificationManager.Policy.PRIORITY_SENDERS_ANY,
            NotificationManager.Policy.PRIORITY_SENDERS_ANY,
        )
        assertTrue(policy.isPriorityNumber(NotificationManager.Policy.PRIORITY_CATEGORY_CALLS, "+15551234567"))
        assertFalse(policy.isPriorityNumber(NotificationManager.Policy.PRIORITY_CATEGORY_MESSAGES, "+15551234567"))
    }

    @Test
    fun isPriorityNumber_catchesSecurityExceptionFromNotificationPolicy() {
        val mockNm = mock(NotificationManager::class.java)
        `when`(mockNm.isNotificationPolicyAccessGranted).thenReturn(true)
        `when`(mockNm.notificationPolicy).thenThrow(SecurityException("no policy access"))

        val policy = DoNotDisturbPolicy(app, mockNm)
        assertFalse(policy.isPriorityNumber(NotificationManager.Policy.PRIORITY_CATEGORY_CALLS, "+15551234567"))
    }
}
