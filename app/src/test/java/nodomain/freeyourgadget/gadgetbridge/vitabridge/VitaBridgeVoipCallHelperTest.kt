package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.telecom.TelecomManager
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventCallControl
import nodomain.freeyourgadget.gadgetbridge.externalevents.NotificationListener
import nodomain.freeyourgadget.gadgetbridge.service.receivers.GBCallControlReceiver
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@Config(sdk = [28])
class VitaBridgeVoipCallHelperTest : TestBase() {

    @After
    fun tearDownCall() {
        VitaBridgeVoipCallHelper.clearActiveCall()
    }

    private fun makePendingIntent(action: String): PendingIntent {
        return PendingIntent.getBroadcast(
            app,
            action.hashCode(),
            Intent(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    @Test
    fun resolveCallerDisplayHandlesWeChatAndGenericFormats() {
        assertEquals(
            "张三",
            VitaBridgeVoipCallHelper.resolveCallerDisplay(
                packageName = "com.tencent.mm",
                appName = "微信",
                peopleName = null,
                notiTitle = "微信",
                notiText = "张三邀请你语音通话",
                preferTitle = true,
            ),
        )

        assertEquals(
            "李四",
            VitaBridgeVoipCallHelper.resolveCallerDisplay(
                packageName = "com.tencent.mm",
                appName = "微信",
                peopleName = null,
                notiTitle = "微信",
                notiText = "李四 邀请你进行视频通话",
                preferTitle = true,
            ),
        )

        assertEquals(
            "张三",
            VitaBridgeVoipCallHelper.resolveCallerDisplay(
                packageName = "com.tencent.mm",
                appName = "微信",
                peopleName = null,
                notiTitle = "张三",
                notiText = "邀请你语音通话",
                preferTitle = true,
            ),
        )

        assertEquals(
            "你收到一条语音通话邀请",
            VitaBridgeVoipCallHelper.resolveCallerDisplay(
                packageName = "com.tencent.mm",
                appName = "微信",
                peopleName = null,
                notiTitle = "微信",
                notiText = "你收到一条语音通话邀请",
                preferTitle = true,
            ),
        )

        assertEquals(
            "Alice",
            VitaBridgeVoipCallHelper.resolveCallerDisplay(
                packageName = "org.telegram.messenger",
                appName = "Telegram",
                peopleName = null,
                notiTitle = "Alice",
                notiText = "Incoming voice call",
                preferTitle = false,
            ),
        )

        assertEquals(
            "Bob",
            VitaBridgeVoipCallHelper.resolveCallerDisplay(
                packageName = "com.whatsapp",
                appName = "WhatsApp",
                peopleName = "Bob",
                notiTitle = "WhatsApp",
                notiText = "Voice call",
                preferTitle = true,
            ),
        )

        assertEquals(
            "王五",
            VitaBridgeVoipCallHelper.resolveCallerDisplay(
                packageName = "com.tencent.mm",
                appName = "微信",
                peopleName = "微信",
                notiTitle = "微信",
                notiText = "王五邀请你语音通话",
                preferTitle = true,
            ),
        )
    }

    @Test
    fun extractCallActionsReadsCallStyleExtras() {
        val decline = makePendingIntent("test.action.decline")
        val hangUp = makePendingIntent("test.action.hangup")
        val answer = makePendingIntent("test.action.answer")

        val notification = Notification.Builder(app, "call_channel")
            .setContentTitle("Alice")
            .build()
        notification.extras.putParcelable(VitaBridgeVoipCallHelper.EXTRA_DECLINE_INTENT, decline)
        notification.extras.putParcelable(VitaBridgeVoipCallHelper.EXTRA_HANG_UP_INTENT, hangUp)
        notification.extras.putParcelable(VitaBridgeVoipCallHelper.EXTRA_ANSWER_INTENT, answer)

        val actions = VitaBridgeVoipCallHelper.extractCallActions(notification, isOngoingCall = false)
        assertSame(decline, actions.declineIntent)
        assertSame(hangUp, actions.hangUpIntent)
        assertSame(answer, actions.answerIntent)
    }

    @Test
    fun extractCallActionsMatchesChineseAndEnglishAndSkipsRemoteInputAndFalseEnd() {
        val rejectPi = makePendingIntent("test.zh.reject")
        val acceptPi = makePendingIntent("test.zh.accept")
        val zhNoti = Notification.Builder(app, "call_channel")
            .addAction(Notification.Action.Builder(null, "拒绝", rejectPi).build())
            .addAction(Notification.Action.Builder(null, "接听", acceptPi).build())
            .build()

        val zhActions = VitaBridgeVoipCallHelper.extractCallActions(zhNoti, isOngoingCall = false)
        assertSame(rejectPi, zhActions.declineIntent)
        assertSame(acceptPi, zhActions.answerIntent)
        assertNull(zhActions.hangUpIntent)

        val sendPi = makePendingIntent("test.reply.send")
        val replyPi = makePendingIntent("test.reply.input")
        val remoteInput = RemoteInput.Builder("reply_key").build()
        val falseEndNoti = Notification.Builder(app, "call_channel")
            .addAction(Notification.Action.Builder(null, "Send", sendPi).build())
            .addAction(Notification.Action.Builder(null, "Reply", replyPi).addRemoteInput(remoteInput).build())
            .build()

        val falseEndActions = VitaBridgeVoipCallHelper.extractCallActions(falseEndNoti, isOngoingCall = false)
        assertNull(falseEndActions.declineIntent)
        assertNull(falseEndActions.hangUpIntent)
        assertNull(falseEndActions.answerIntent)

        val declineEnPi = makePendingIntent("test.en.decline")
        val answerEnPi = makePendingIntent("test.en.answer")
        val enNoti = Notification.Builder(app, "call_channel")
            .addAction(Notification.Action.Builder(null, "Decline", declineEnPi).build())
            .addAction(Notification.Action.Builder(null, "Answer", answerEnPi).build())
            .build()
        val enActions = VitaBridgeVoipCallHelper.extractCallActions(enNoti, isOngoingCall = false)
        assertSame(declineEnPi, enActions.declineIntent)
        assertSame(answerEnPi, enActions.answerIntent)

        val hangUpPi = makePendingIntent("test.en.hangup")
        val ongoingSingle = Notification.Builder(app, "call_channel")
            .addAction(Notification.Action.Builder(null, "Mute", hangUpPi).build())
            .build()
        val ongoingActions = VitaBridgeVoipCallHelper.extractCallActions(ongoingSingle, isOngoingCall = true)
        assertSame(hangUpPi, ongoingActions.hangUpIntent)

        val knownAccept = makePendingIntent("test.pair.accept")
        val unknownOther = makePendingIntent("test.pair.other")
        val pairNoti = Notification.Builder(app, "call_channel")
            .addAction(Notification.Action.Builder(null, "Answer", knownAccept).build())
            .addAction(Notification.Action.Builder(null, "Later", unknownOther).build())
            .build()
        val pairActions = VitaBridgeVoipCallHelper.extractCallActions(pairNoti, isOngoingCall = false)
        assertSame(knownAccept, pairActions.answerIntent)
        assertSame(unknownOther, pairActions.declineIntent)
    }

    @Test
    fun activeCallLifecycleAndResolveActionIntent() {
        val decline = makePendingIntent("test.life.decline")
        val hangUp = makePendingIntent("test.life.hangup")
        val answer = makePendingIntent("test.life.answer")

        assertFalse(VitaBridgeVoipCallHelper.hasActiveCall())
        VitaBridgeVoipCallHelper.registerActiveCall(
            key = "0|com.tencent.mm|101|null|10000",
            postTime = 12345L,
            packageName = "com.tencent.mm",
            isOngoing = false,
            actions = VitaBridgeVoipCallHelper.VoipCallActions(decline, hangUp, answer),
        )
        assertTrue(VitaBridgeVoipCallHelper.hasActiveCall())
        val ringingCall = VitaBridgeVoipCallHelper.getActiveCall()
        assertNotNull(ringingCall)
        assertSame(decline, VitaBridgeVoipCallHelper.resolveActionIntent(ringingCall, isRejectOrEnd = true))
        assertSame(answer, VitaBridgeVoipCallHelper.resolveActionIntent(ringingCall, isRejectOrEnd = false))

        assertFalse(VitaBridgeVoipCallHelper.clearActiveCallIfMatches("other-key", 99999L))
        assertTrue(VitaBridgeVoipCallHelper.hasActiveCall())
        assertTrue(VitaBridgeVoipCallHelper.clearActiveCallIfMatches("0|com.tencent.mm|101|null|10000", 0L))
        assertFalse(VitaBridgeVoipCallHelper.hasActiveCall())
    }

    @Test
    @Config(sdk = [28])
    fun callControlReceiverDispatchesVoipOnlyWhenTelecomEndCallReturnsFalse() {
        val lbm = LocalBroadcastManager.getInstance(app)
        val receivedEvents = mutableListOf<Int>()
        val probeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                receivedEvents.add(intent.getIntExtra("event", -1))
            }
        }
        lbm.registerReceiver(probeReceiver, IntentFilter(NotificationListener.ACTION_CALL_CONTROL))
        try {
            VitaBridgeVoipCallHelper.registerActiveCall(
                key = "0|com.tencent.mm|202|null|10000",
                postTime = 5555L,
                packageName = "com.tencent.mm",
                isOngoing = false,
                actions = VitaBridgeVoipCallHelper.VoipCallActions(
                    declineIntent = makePendingIntent("test.rx.decline"),
                    hangUpIntent = null,
                    answerIntent = null,
                ),
            )

            val receiver = GBCallControlReceiver()
            val mockContext = Mockito.spy(app)
            val mockTelecom = Mockito.mock(TelecomManager::class.java)
            Mockito.`when`(mockContext.getSystemService(Context.TELECOM_SERVICE)).thenReturn(mockTelecom)

            Mockito.`when`(mockTelecom.endCall()).thenReturn(true)
            receiver.onReceive(
                mockContext,
                Intent(GBCallControlReceiver.ACTION_CALLCONTROL)
                    .putExtra("event", GBDeviceEventCallControl.Event.REJECT.ordinal),
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue(receivedEvents.isEmpty())

            Mockito.`when`(mockTelecom.endCall()).thenReturn(false)
            receiver.onReceive(
                mockContext,
                Intent(GBCallControlReceiver.ACTION_CALLCONTROL)
                    .putExtra("event", GBDeviceEventCallControl.Event.REJECT.ordinal),
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(GBDeviceEventCallControl.Event.REJECT.ordinal), receivedEvents)
        } finally {
            lbm.unregisterReceiver(probeReceiver)
        }
    }
}
