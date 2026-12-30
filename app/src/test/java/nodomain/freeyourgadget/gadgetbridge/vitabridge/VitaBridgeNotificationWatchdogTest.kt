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

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock

class VitaBridgeNotificationWatchdogTest {

    @Before
    fun setUp() {
        VitaBridgeNotificationWatchdog.resetForTesting()
    }

    @After
    fun tearDown() {
        VitaBridgeNotificationWatchdog.resetForTesting()
    }

    @Test
    fun localOnly_forwardedInVitaBridgeUiModeForDomesticApps() {
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldIgnoreLocalOnly(
                isLocalOnly = true,
                forwardLocalOnly = false,
                type = NotificationType.GENERIC_EMAIL,
                vitaBridgeUiEnabled = true,
            )
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldIgnoreLocalOnly(
                isLocalOnly = true,
                forwardLocalOnly = false,
                type = NotificationType.UNKNOWN,
                vitaBridgeUiEnabled = true,
            )
        )
    }

    @Test
    fun localOnly_upstreamModePreservesWhitelistAndPerAppFlag() {
        assertTrue(
            VitaBridgeNotificationWatchdog.shouldIgnoreLocalOnly(
                isLocalOnly = true,
                forwardLocalOnly = false,
                type = NotificationType.GENERIC_EMAIL,
                vitaBridgeUiEnabled = false,
            )
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldIgnoreLocalOnly(
                isLocalOnly = true,
                forwardLocalOnly = true,
                type = NotificationType.GENERIC_EMAIL,
                vitaBridgeUiEnabled = false,
            )
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldIgnoreLocalOnly(
                isLocalOnly = true,
                forwardLocalOnly = false,
                type = NotificationType.WECHAT,
                vitaBridgeUiEnabled = false,
            )
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldIgnoreLocalOnly(
                isLocalOnly = false,
                forwardLocalOnly = false,
                type = NotificationType.UNKNOWN,
                vitaBridgeUiEnabled = false,
            )
        )
    }

    @Test
    fun deduplicator_allowsSameSecondDistinctMessagesAndOutOfOrderEmails() {
        val dedup = VitaBridgeNotificationWatchdog.NotificationDeduplicator()
        val t0 = 1_700_000_000_000L

        assertFalse(dedup.isDuplicate("com.tencent.mm", "k1", t0, "张三", "在吗", false, 0L))
        dedup.recordSent("com.tencent.mm", "k1", t0, "张三", "在吗", t0)

        // Same timestamp, different body -> MUST NOT be dropped
        assertFalse(dedup.isDuplicate("com.tencent.mm", "k1", t0, "张三", "晚上吃什么", false, 0L))
        dedup.recordSent("com.tencent.mm", "k1", t0, "张三", "晚上吃什么", t0)

        // Exact re-post with same key + same content -> suppressed
        assertTrue(dedup.isDuplicate("com.tencent.mm", "k1", t0, "张三", "晚上吃什么", false, 0L))

        // Out-of-order email with older timestamp but new content -> MUST NOT be dropped
        assertFalse(
            dedup.isDuplicate("com.tencent.androidqqmail", "m2", t0 - 5000L, "银行账单", "消费 100 元", false, 0L)
        )
        dedup.recordSent("com.tencent.androidqqmail", "m2", t0 - 5000L, "银行账单", "消费 100 元", t0)

        // Exact re-post of older email -> suppressed
        assertTrue(
            dedup.isDuplicate("com.tencent.androidqqmail", "m2", t0 - 5000L, "银行账单", "消费 100 元", false, 0L)
        )
    }

    @Test
    fun deduplicator_allowsPictureUpdateAndFutureWhenDoesNotPoisonHistory() {
        val dedup = VitaBridgeNotificationWatchdog.NotificationDeduplicator()
        val now = 1_700_000_000_000L

        // Future reminder (#4327)
        dedup.recordSent("com.microsoft.office.outlook", "rem1", now + 3_600_000L, "会议", "10分钟后开始", now)
        // Normal newer email at `now` with distinct text is allowed
        assertFalse(
            dedup.isDuplicate("com.microsoft.office.outlook", "mail1", now, "周报", "请查收", false, 0L)
        )

        // Picture update for same text with newer when > lastPictureTime is allowed
        dedup.recordSent("com.tencent.mm", "img1", now, "群聊", "[图片]", now)
        assertFalse(
            dedup.isDuplicate("com.tencent.mm", "img1", now, "群聊", "[图片]", true, now - 1000L)
        )
        // Same picture timestamp is suppressed
        assertTrue(
            dedup.isDuplicate("com.tencent.mm", "img1", now, "群聊", "[图片]", true, now)
        )
    }

    @Test
    fun groupSummary_forwardsStandaloneAndIgnoresChildBackedSummary() {
        val summary = VitaBridgeNotificationWatchdog.GroupNotificationSnapshot(
            key = "0|com.tencent.androidqqmail|100||1000",
            packageName = "com.tencent.androidqqmail",
            groupKey = "mail_group",
            userId = 0,
            isSummary = true,
        )
        val childSameGroup = VitaBridgeNotificationWatchdog.GroupNotificationSnapshot(
            key = "0|com.tencent.androidqqmail|101||1000",
            packageName = "com.tencent.androidqqmail",
            groupKey = "mail_group",
            userId = 0,
            isSummary = false,
        )
        val childDifferentUser = VitaBridgeNotificationWatchdog.GroupNotificationSnapshot(
            key = "128|com.tencent.androidqqmail|101||1000",
            packageName = "com.tencent.androidqqmail",
            groupKey = "mail_group",
            userId = 128,
            isSummary = false,
        )

        // Standalone summary (only itself active) -> NOT ignored
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldIgnoreGroupSummaryPure(
                target = summary,
                wearableActionsEmpty = true,
                groupSummaryWhitelist = emptySet(),
                active = listOf(summary),
            )
        )
        // Child in different user profile (App Twin 128) does not suppress user 0 summary
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldIgnoreGroupSummaryPure(
                target = summary,
                wearableActionsEmpty = true,
                groupSummaryWhitelist = emptySet(),
                active = listOf(summary, childDifferentUser),
            )
        )
        // Active non-summary child in same app/user/group -> ignored
        assertTrue(
            VitaBridgeNotificationWatchdog.shouldIgnoreGroupSummaryPure(
                target = summary,
                wearableActionsEmpty = true,
                groupSummaryWhitelist = emptySet(),
                active = listOf(summary, childSameGroup),
            )
        )
    }

    @Test
    fun inboxBody_replacesSummaryCountWithLinesAndPreservesBigText() {
        // Summary text "3 封新邮件" doesn't contain last line -> replaced with joined inbox lines
        val resolved = VitaBridgeNotificationWatchdog.resolveInboxBody(
            currentBody = "3 封新邮件",
            bigText = null,
            textLines = listOf("Alice: 合同", "Bob: 发票", "Carol: 会议纪要"),
            preferBigText = true,
        )
        assertEquals("Alice: 合同\nBob: 发票\nCarol: 会议纪要", resolved)

        // When bigText is already present, preserve currentBody
        val preservedBig = VitaBridgeNotificationWatchdog.resolveInboxBody(
            currentBody = "完整正文内容",
            bigText = "完整正文内容",
            textLines = listOf("摘要1", "摘要2"),
            preferBigText = true,
        )
        assertEquals("完整正文内容", preservedBig)

        // When currentBody is blank, always fill from textLines
        val filledBlank = VitaBridgeNotificationWatchdog.resolveInboxBody(
            currentBody = "   ",
            bigText = null,
            textLines = listOf("Line 1", "Line 2"),
            preferBigText = false,
        )
        assertEquals("Line 1\nLine 2", filledBlank)
    }

    @Test
    fun domesticPackageSets_coverHonorAndMainstreamOems() {
        assertTrue(VitaBridgeNotificationWatchdog.isDomesticPhoneCallApp("com.hihonor.contacts"))
        assertTrue(VitaBridgeNotificationWatchdog.isDomesticPhoneCallApp("com.huawei.contacts"))
        assertFalse(VitaBridgeNotificationWatchdog.isDomesticPhoneCallApp("com.tencent.mm"))

        assertTrue(VitaBridgeNotificationWatchdog.shouldUseTitleForVoipCall("com.tencent.mm"))
        assertTrue(VitaBridgeNotificationWatchdog.shouldUseTitleForVoipCall("com.tencent.mobileqq"))
        assertTrue(VitaBridgeNotificationWatchdog.shouldUseTitleForVoipCall("com.alibaba.android.rimet"))

        assertTrue(VitaBridgeNotificationWatchdog.DOMESTIC_SMS_APPS.contains("com.hihonor.mms"))
        assertTrue(VitaBridgeNotificationWatchdog.DOMESTIC_SMS_APPS.contains("com.huawei.mms"))
    }

    @Test
    fun resolveEffectiveInterruptionFilter_handlesManualScheduledOrderingAndStaleCache() {
        // Manual DND: listener and zen_mode both report PRIORITY while manager lags at ALL
        assertEquals(
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            VitaBridgeNotificationWatchdog.resolveEffectiveInterruptionFilter(
                liveListenerFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                managerFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
                zenMode = 1,
            ),
        )

        // Scheduled DND: zen_mode=1 activates PRIORITY even when listener is UNKNOWN and manager is ALL
        assertEquals(
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            VitaBridgeNotificationWatchdog.resolveEffectiveInterruptionFilter(
                liveListenerFilter = NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
                managerFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
                zenMode = 1,
            ),
        )

        // Explicit restrictiveness order: NONE (3) > ALARMS (4) > PRIORITY (2) > ALL (1)
        assertEquals(
            NotificationManager.INTERRUPTION_FILTER_NONE,
            VitaBridgeNotificationWatchdog.resolveEffectiveInterruptionFilter(
                liveListenerFilter = NotificationManager.INTERRUPTION_FILTER_ALARMS,
                managerFilter = NotificationManager.INTERRUPTION_FILTER_NONE,
                zenMode = 1,
            ),
        )
        assertEquals(
            NotificationManager.INTERRUPTION_FILTER_ALARMS,
            VitaBridgeNotificationWatchdog.resolveEffectiveInterruptionFilter(
                liveListenerFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                managerFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
                zenMode = 3,
            ),
        )

        // Live ALL overrides stale cached PRIORITY so scheduled DND turning off does not stick ON
        assertEquals(
            NotificationManager.INTERRUPTION_FILTER_ALL,
            VitaBridgeNotificationWatchdog.resolveEffectiveInterruptionFilter(
                liveListenerFilter = NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
                managerFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
                zenMode = 0,
                cachedListenerFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            ),
        )

        // Falls back to cachedListenerFilter only when all live signals are UNKNOWN
        assertEquals(
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            VitaBridgeNotificationWatchdog.resolveEffectiveInterruptionFilter(
                liveListenerFilter = NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
                managerFilter = NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
                zenMode = -1,
                cachedListenerFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            ),
        )

        // All unknown returns UNKNOWN
        assertEquals(
            NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
            VitaBridgeNotificationWatchdog.resolveEffectiveInterruptionFilter(
                liveListenerFilter = NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
                managerFilter = NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
                zenMode = -1,
                cachedListenerFilter = NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
            ),
        )
    }

    @Test
    fun isNotificationDndSuppressed_coversRankingAndFilterMatrix() {
        val activeFilters = listOf(
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            NotificationManager.INTERRUPTION_FILTER_NONE,
            NotificationManager.INTERRUPTION_FILTER_ALARMS,
        )
        val inactiveFilters = listOf(
            NotificationManager.INTERRUPTION_FILTER_ALL,
            NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
        )

        for (filter in activeFilters) {
            assertTrue(VitaBridgeNotificationWatchdog.isNotificationDndSuppressed(true, filter))
            assertTrue(VitaBridgeNotificationWatchdog.isNotificationDndSuppressed(false, filter))
            assertTrue(VitaBridgeNotificationWatchdog.isNotificationDndSuppressed(null, filter))
        }
        for (filter in inactiveFilters) {
            assertFalse(VitaBridgeNotificationWatchdog.isNotificationDndSuppressed(true, filter))
            assertFalse(VitaBridgeNotificationWatchdog.isNotificationDndSuppressed(null, filter))
            assertTrue(VitaBridgeNotificationWatchdog.isNotificationDndSuppressed(false, filter))
        }
    }

    @Test
    fun quietHoursTransition_isOneShotAfterBlocked() {
        val ctx = mock(Context::class.java)
        assertFalse(VitaBridgeNotificationWatchdog.consumeQuietHoursEnded(ctx))

        VitaBridgeNotificationWatchdog.onBlockedByQuietHours()
        assertTrue(VitaBridgeNotificationWatchdog.consumeQuietHoursEnded(ctx))
        assertFalse(VitaBridgeNotificationWatchdog.consumeQuietHoursEnded(ctx))

        VitaBridgeNotificationWatchdog.onBlockedByQuietHours()
        assertTrue(VitaBridgeNotificationWatchdog.consumeQuietHoursEnded(ctx))
    }

    @Test
    fun isEligibleForAutoRevive_enforcesAllGuardsAndStates() {
        assertTrue(
            VitaBridgeNotificationWatchdog.isEligibleForAutoRevive(
                isConnectable = true,
                isScale = false,
                isYielded = false,
                autoReconnect = true,
                reconnectOnlyToConnected = true,
                inLastDeviceAddresses = true,
                state = GBDevice.State.NOT_CONNECTED,
            ),
        )
        assertTrue(
            VitaBridgeNotificationWatchdog.isEligibleForAutoRevive(
                isConnectable = true,
                isScale = false,
                isYielded = false,
                autoReconnect = true,
                reconnectOnlyToConnected = true,
                inLastDeviceAddresses = true,
                state = GBDevice.State.WAITING_FOR_RECONNECT,
            ),
        )
        // Non-connectable, scale, yielded, autoReconnect off, manually disconnected
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForAutoRevive(
                isConnectable = false,
                isScale = false,
                isYielded = false,
                autoReconnect = true,
                reconnectOnlyToConnected = false,
                inLastDeviceAddresses = true,
                state = GBDevice.State.NOT_CONNECTED,
            ),
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForAutoRevive(
                isConnectable = true,
                isScale = true,
                isYielded = false,
                autoReconnect = true,
                reconnectOnlyToConnected = false,
                inLastDeviceAddresses = true,
                state = GBDevice.State.NOT_CONNECTED,
            ),
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForAutoRevive(
                isConnectable = true,
                isScale = false,
                isYielded = true,
                autoReconnect = true,
                reconnectOnlyToConnected = false,
                inLastDeviceAddresses = true,
                state = GBDevice.State.NOT_CONNECTED,
            ),
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForAutoRevive(
                isConnectable = true,
                isScale = false,
                isYielded = false,
                autoReconnect = false,
                reconnectOnlyToConnected = false,
                inLastDeviceAddresses = true,
                state = GBDevice.State.NOT_CONNECTED,
            ),
        )
        // Respects manual disconnect when reconnectOnlyToConnected=true
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForAutoRevive(
                isConnectable = true,
                isScale = false,
                isYielded = false,
                autoReconnect = true,
                reconnectOnlyToConnected = true,
                inLastDeviceAddresses = false,
                state = GBDevice.State.NOT_CONNECTED,
            ),
        )
        // Allowed when reconnectOnlyToConnected=false even if not in lastDeviceAddresses
        assertTrue(
            VitaBridgeNotificationWatchdog.isEligibleForAutoRevive(
                isConnectable = true,
                isScale = false,
                isYielded = false,
                autoReconnect = true,
                reconnectOnlyToConnected = false,
                inLastDeviceAddresses = false,
                state = GBDevice.State.NOT_CONNECTED,
            ),
        )
        // Active/in-progress states are skipped
        val excludedStates = listOf(
            GBDevice.State.CONNECTING,
            GBDevice.State.CONNECTED,
            GBDevice.State.INITIALIZING,
            GBDevice.State.INITIALIZED,
            GBDevice.State.AUTHENTICATING,
            GBDevice.State.WAITING_FOR_SCAN,
        )
        for (state in excludedStates) {
            assertFalse(
                "state=$state should not be eligible",
                VitaBridgeNotificationWatchdog.isEligibleForAutoRevive(
                    isConnectable = true,
                    isScale = false,
                    isYielded = false,
                    autoReconnect = true,
                    reconnectOnlyToConnected = false,
                    inLastDeviceAddresses = true,
                    state = state,
                ),
            )
        }
    }

    @Test
    fun shouldAttemptAutoRevive_enforcesCooldownIsolationCaseAndClockRollback() {
        assertFalse(VitaBridgeNotificationWatchdog.shouldAttemptAutoRevive(null, 100_000L))
        assertFalse(VitaBridgeNotificationWatchdog.shouldAttemptAutoRevive("   ", 100_000L))

        val macA = "70:A7:03:CA:33:D5"
        val macB = "11:22:33:44:55:66"

        assertTrue(VitaBridgeNotificationWatchdog.shouldAttemptAutoRevive(macA, 100_000L))
        // Within 60s cooldown (case-insensitive + trimmed)
        assertFalse(VitaBridgeNotificationWatchdog.shouldAttemptAutoRevive(" 70:a7:03:ca:33:d5 ", 159_999L))
        // Different device is isolated
        assertTrue(VitaBridgeNotificationWatchdog.shouldAttemptAutoRevive(macB, 100_500L))
        // At/after 60s cooldown -> allowed again
        assertTrue(VitaBridgeNotificationWatchdog.shouldAttemptAutoRevive(macA, 160_000L))
        // Clock rollback -> allowed instead of wedging
        assertTrue(VitaBridgeNotificationWatchdog.shouldAttemptAutoRevive(macA, 50_000L))
    }

    @Test
    fun isNonClearableOrOngoingNotification_matchesOngoingForegroundAndNoClear() {
        assertTrue(VitaBridgeNotificationWatchdog.isNonClearableOrOngoingNotification(Notification.FLAG_NO_CLEAR))
        assertTrue(VitaBridgeNotificationWatchdog.isNonClearableOrOngoingNotification(Notification.FLAG_ONGOING_EVENT))
        assertTrue(VitaBridgeNotificationWatchdog.isNonClearableOrOngoingNotification(Notification.FLAG_FOREGROUND_SERVICE))
        assertTrue(
            VitaBridgeNotificationWatchdog.isNonClearableOrOngoingNotification(
                Notification.FLAG_NO_CLEAR or Notification.FLAG_ONLY_ALERT_ONCE
            )
        )
        assertFalse(VitaBridgeNotificationWatchdog.isNonClearableOrOngoingNotification(0))
        assertFalse(VitaBridgeNotificationWatchdog.isNonClearableOrOngoingNotification(Notification.FLAG_AUTO_CANCEL))
        assertFalse(VitaBridgeNotificationWatchdog.isNonClearableOrOngoingNotification(Notification.FLAG_ONLY_ALERT_ONCE))
    }

    @Test
    fun activeTrackerAndSilentUpdate_suppressesAlertOnceTicksUntilRemoved() {
        val tracker = VitaBridgeNotificationWatchdog.ActiveNotificationTracker(maxActiveKeys = 2)
        val batteryKey = "0|com.hihonor.systemmanager|1001|null|1000"

        // First post (20%) is allowed even with FLAG_ONLY_ALERT_ONCE
        val wasActiveFirst = tracker.isActive(batteryKey)
        assertFalse(wasActiveFirst)
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = wasActiveFirst,
                flags = Notification.FLAG_ONLY_ALERT_ONCE,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = false,
            )
        )
        tracker.markActive(batteryKey)

        // Subsequent 19% / 18% in-place updates on the same key are suppressed
        assertTrue(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(batteryKey),
                flags = Notification.FLAG_ONLY_ALERT_ONCE,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = false,
            )
        )
        // Normal chat update (flags=0, not silent) on active key is NOT suppressed
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(batteryKey),
                flags = 0,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = false,
            )
        )
        // New picture or fitness app overrides silent suppression
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(batteryKey),
                flags = Notification.FLAG_ONLY_ALERT_ONCE,
                explicitlySilent = false,
                hasNewPicture = true,
                ignoreRepeatPrevention = false,
            )
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(batteryKey),
                flags = Notification.FLAG_ONLY_ALERT_ONCE,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = true,
            )
        )

        // Initial post with flags=0 followed by update with FLAG_ONLY_ALERT_ONCE is suppressed
        val transitionKey = "0|com.example.power|2|null|1000"
        assertFalse(tracker.isActive(transitionKey))
        tracker.markActive(transitionKey)
        assertTrue(
            VitaBridgeNotificationWatchdog.shouldSuppressSilentUpdate(
                wasAlreadyActive = tracker.isActive(transitionKey),
                flags = Notification.FLAG_ONLY_ALERT_ONCE,
                explicitlySilent = false,
                hasNewPicture = false,
                ignoreRepeatPrevention = false,
            )
        )

        // LRU eviction keeps recently refreshed key pinned
        tracker.markActive(batteryKey) // refresh batteryKey so transitionKey is oldest
        val thirdKey = "0|com.example.other|3|null|1000"
        tracker.markActive(thirdKey)
        assertTrue(tracker.isActive(batteryKey))
        assertTrue(tracker.isActive(thirdKey))
        assertFalse(tracker.isActive(transitionKey))

        // Removal re-arms key for next cycle
        tracker.markRemoved(batteryKey)
        assertFalse(tracker.isActive(batteryKey))

        // syncActiveKeys seeds current shade and drops stale entries
        tracker.syncActiveKeys(listOf("k_reconnected"))
        assertTrue(tracker.isActive("k_reconnected"))
        assertFalse(tracker.isActive(thirdKey))
    }

    @Test
    fun isExplicitlySilentNotification_matchesOnlyAndroidXSilentPattern() {
        assertTrue(
            VitaBridgeNotificationWatchdog.isExplicitlySilentNotification(
                group = "silent",
                isGroupSummary = false,
                groupAlertBehavior = NotificationCompat.GROUP_ALERT_SUMMARY,
            )
        )
        assertTrue(
            VitaBridgeNotificationWatchdog.isExplicitlySilentNotification(
                group = "silent",
                isGroupSummary = true,
                groupAlertBehavior = NotificationCompat.GROUP_ALERT_CHILDREN,
            )
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.isExplicitlySilentNotification(
                group = "chat_group",
                isGroupSummary = false,
                groupAlertBehavior = NotificationCompat.GROUP_ALERT_SUMMARY,
            )
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.isExplicitlySilentNotification(
                group = "silent",
                isGroupSummary = false,
                groupAlertBehavior = NotificationCompat.GROUP_ALERT_ALL,
            )
        )
    }

    @Test
    fun isEligibleForStuckConnectingRecovery_enforcesDurationStateAndWearableGuards() {
        val inProgressStates = listOf(
            GBDevice.State.CONNECTING,
            GBDevice.State.CONNECTED,
            GBDevice.State.AUTHENTICATING,
            GBDevice.State.INITIALIZING,
        )
        for (state in inProgressStates) {
            assertFalse(
                "state=$state below threshold must not trigger recovery",
                VitaBridgeNotificationWatchdog.isEligibleForStuckConnectingRecovery(
                    isConnectable = true,
                    isScale = false,
                    isYielded = false,
                    autoReconnect = true,
                    reconnectOnlyToConnected = true,
                    inLastDeviceAddresses = true,
                    state = state,
                    connectingDurationMs = VitaBridgeNotificationWatchdog.STUCK_CONNECTING_RECOVERY_MS - 1L,
                ),
            )
            assertTrue(
                "state=$state at threshold must trigger recovery",
                VitaBridgeNotificationWatchdog.isEligibleForStuckConnectingRecovery(
                    isConnectable = true,
                    isScale = false,
                    isYielded = false,
                    autoReconnect = true,
                    reconnectOnlyToConnected = true,
                    inLastDeviceAddresses = true,
                    state = state,
                    connectingDurationMs = VitaBridgeNotificationWatchdog.STUCK_CONNECTING_RECOVERY_MS,
                ),
            )
        }

        val excludedStates = listOf(
            GBDevice.State.NOT_CONNECTED,
            GBDevice.State.WAITING_FOR_RECONNECT,
            GBDevice.State.WAITING_FOR_SCAN,
            GBDevice.State.INITIALIZED,
            GBDevice.State.AUTHENTICATION_REQUIRED,
        )
        for (state in excludedStates) {
            assertFalse(
                "state=$state must not trigger stuck-connecting recovery",
                VitaBridgeNotificationWatchdog.isEligibleForStuckConnectingRecovery(
                    isConnectable = true,
                    isScale = false,
                    isYielded = false,
                    autoReconnect = true,
                    reconnectOnlyToConnected = false,
                    inLastDeviceAddresses = true,
                    state = state,
                    connectingDurationMs = VitaBridgeNotificationWatchdog.STUCK_CONNECTING_RECOVERY_MS * 2L,
                ),
            )
        }

        // Wearable/yield/autoReconnect/lastDeviceAddresses guards
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForStuckConnectingRecovery(
                isConnectable = false,
                isScale = false,
                isYielded = false,
                autoReconnect = true,
                reconnectOnlyToConnected = false,
                inLastDeviceAddresses = true,
                state = GBDevice.State.CONNECTING,
                connectingDurationMs = VitaBridgeNotificationWatchdog.STUCK_CONNECTING_RECOVERY_MS,
            ),
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForStuckConnectingRecovery(
                isConnectable = true,
                isScale = true,
                isYielded = false,
                autoReconnect = true,
                reconnectOnlyToConnected = false,
                inLastDeviceAddresses = true,
                state = GBDevice.State.CONNECTING,
                connectingDurationMs = VitaBridgeNotificationWatchdog.STUCK_CONNECTING_RECOVERY_MS,
            ),
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForStuckConnectingRecovery(
                isConnectable = true,
                isScale = false,
                isYielded = true,
                autoReconnect = true,
                reconnectOnlyToConnected = false,
                inLastDeviceAddresses = true,
                state = GBDevice.State.CONNECTING,
                connectingDurationMs = VitaBridgeNotificationWatchdog.STUCK_CONNECTING_RECOVERY_MS,
            ),
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForStuckConnectingRecovery(
                isConnectable = true,
                isScale = false,
                isYielded = false,
                autoReconnect = false,
                reconnectOnlyToConnected = false,
                inLastDeviceAddresses = true,
                state = GBDevice.State.CONNECTING,
                connectingDurationMs = VitaBridgeNotificationWatchdog.STUCK_CONNECTING_RECOVERY_MS,
            ),
        )
        assertFalse(
            VitaBridgeNotificationWatchdog.isEligibleForStuckConnectingRecovery(
                isConnectable = true,
                isScale = false,
                isYielded = false,
                autoReconnect = true,
                reconnectOnlyToConnected = true,
                inLastDeviceAddresses = false,
                state = GBDevice.State.CONNECTING,
                connectingDurationMs = VitaBridgeNotificationWatchdog.STUCK_CONNECTING_RECOVERY_MS,
            ),
        )
    }
}
