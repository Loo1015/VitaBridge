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
package nodomain.freeyourgadget.gadgetbridge.externalevents

import android.app.Notification
import androidx.core.app.NotificationCompat
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendNotificationRequest
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeNotificationWatchdog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class PhantomNotificationFilterTest : TestBase() {

    @Test
    fun blankNotificationContentAndHuaweiEmptyPacketAreBlocked() {
        val blankSpec = NotificationSpec(
            title = "   ",
            body = "",
            subject = null,
            sender = " ",
            conversationTitle = "",
            conversationBody = "  ",
            picturePath = null,
            sourceName = "Some App",
            sourceAppId = "com.example.empty",
        )
        assertTrue(NotificationListener.isBlankNotificationContent(blankSpec))
        assertTrue(NotificationListener.isBlankNotificationContent(null))

        val nonBlankSpec = NotificationSpec(title = "Hello", body = "")
        assertFalse(NotificationListener.isBlankNotificationContent(nonBlankSpec))

        val support = Mockito.mock(HuaweiSupportProvider::class.java)
        val params = object : HuaweiPacket.ParamsProvider() {
            override fun areTransactionsCrypted(): Boolean = false
        }
        val state = Mockito.mock(HuaweiState::class.java)
        Mockito.`when`(support.paramsProvider).thenReturn(params)
        Mockito.`when`(support.deviceState).thenReturn(state)
        Mockito.`when`(support.isBLE()).thenReturn(true)

        val request = SendNotificationRequest(support)
        request.buildNotificationTLVFromNotificationSpec(blankSpec)
        assertFalse(request.hasPacket())
        assertEquals(-1, request.sentMsgId.toInt())
    }

    @Test
    fun flagOnlyAlertOnceSuppressesActiveKeyUntilRemoved() {
        val tracker = VitaBridgeNotificationWatchdog.ActiveNotificationTracker()
        val key = "0|com.example.app|42|null|1000"
        val alertOnceFlags = Notification.FLAG_ONLY_ALERT_ONCE

        assertFalse(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(key),
                flags = alertOnceFlags,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = false,
            )
        )
        tracker.markActive(key)

        assertTrue(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(key),
                flags = alertOnceFlags,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = false,
            )
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(key),
                flags = 0,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = false,
            )
        )

        // Removal clears the key so a subsequent post can alert again.
        tracker.markRemoved(key)
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(key),
                flags = alertOnceFlags,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = false,
            )
        )

        // Initial post without FLAG_ONLY_ALERT_ONCE followed by alert-once update is also suppressed.
        tracker.markActive(key)
        assertTrue(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(key),
                flags = alertOnceFlags,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = false,
            )
        )
    }

    @Test
    fun silentNoiseCategoriesAreFilteredGlobally() {
        val noiseCategories = listOf(
            NotificationCompat.CATEGORY_PROGRESS,
            NotificationCompat.CATEGORY_SERVICE,
            NotificationCompat.CATEGORY_RECOMMENDATION,
            NotificationCompat.CATEGORY_PROMO,
        )
        for (category in noiseCategories) {
            assertTrue("Expected noise category $category to be filtered", NotificationListener.isSilentNoiseCategory(category))
        }
        assertFalse(NotificationListener.isSilentNoiseCategory(NotificationCompat.CATEGORY_STATUS))
        assertFalse(NotificationListener.isSilentNoiseCategory(NotificationCompat.CATEGORY_SYSTEM))
        assertFalse(NotificationListener.isSilentNoiseCategory(NotificationCompat.CATEGORY_MESSAGE))
        assertFalse(NotificationListener.isSilentNoiseCategory(NotificationCompat.CATEGORY_EMAIL))
        assertFalse(NotificationListener.isSilentNoiseCategory(null))
    }

    @Test
    fun standaloneGroupSummaryRequiresBodyContent() {
        val titleOnlySummary = NotificationSpec(title = "My App", body = "   ")
        assertTrue(NotificationListener.isBlankGroupSummary(true, titleOnlySummary))
        assertFalse(NotificationListener.isBlankGroupSummary(false, titleOnlySummary))

        val bodySummary = NotificationSpec(title = "My App", body = "2 new messages")
        assertFalse(NotificationListener.isBlankGroupSummary(true, bodySummary))

        val conversationSummary = NotificationSpec(title = "Group", conversationBody = "Alice: hi")
        assertFalse(NotificationListener.isBlankGroupSummary(true, conversationSummary))
    }
}
