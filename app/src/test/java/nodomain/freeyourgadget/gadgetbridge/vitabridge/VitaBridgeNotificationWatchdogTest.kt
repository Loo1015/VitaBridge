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

import nodomain.freeyourgadget.gadgetbridge.model.NotificationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeNotificationWatchdogTest {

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
}
