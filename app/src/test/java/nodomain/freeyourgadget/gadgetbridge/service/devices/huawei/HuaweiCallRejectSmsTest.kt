package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventCallControl
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventNotificationControl
import nodomain.freeyourgadget.gadgetbridge.externalevents.PhoneCallReceiver
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.honorband10.HonorBand10Coordinator
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Calls
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.DeviceConfig
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Notifications
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.honor.HonorAppIconSyncManager
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendNotificationRequest
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.robolectric.Shadows
import java.util.UUID

class HuaweiCallRejectSmsTest : TestBase() {
    companion object {
        private const val MAC = "70:A7:03:CA:33:D5"
    }

    private val plainParams = object : HuaweiPacket.ParamsProvider() {
        override fun areTransactionsCrypted(): Boolean = false
        override fun getSecretKey(): ByteArray = ByteArray(16) { 0x11 }
    }

    private lateinit var device: GBDevice
    private lateinit var state: HuaweiState
    private lateinit var support: HuaweiSupportProvider
    private lateinit var txBuilder: TransactionBuilder
    private lateinit var asyncResponse: AsynchronousResponse
    private val capturedWrites = mutableListOf<ByteArray>()
    private val capturedEvents = mutableListOf<GBDeviceEvent>()

    @Before
    fun setUpDevice() {
        capturedWrites.clear()
        capturedEvents.clear()

        GBApplication.getDeviceSpecificSharedPrefs(MAC).edit(commit = true) { clear() }
        GBApplication.getContext()
            .getSharedPreferences(HuaweiState.getCapabilitiesSharedPreferencesName(MAC), 0)
            .edit(commit = true) { clear() }

        device = GBDevice(MAC, "HONOR Band 10", "Honor Band 10", null, DeviceType.HONORBAND10)
        state = HuaweiState(MAC)
        txBuilder = Mockito.mock(TransactionBuilder::class.java) { inv ->
            when (inv.method.name) {
                "write" -> {
                    val bytes = inv.rawArguments[1] as ByteArray
                    capturedWrites.add(bytes)
                    inv.mock
                }
                "sleep" -> inv.mock
                else -> Mockito.RETURNS_DEFAULTS.answer(inv)
            }
        }

        val coordinator = Mockito.mock(HuaweiCoordinator::class.java)
        Mockito.`when`(coordinator.isNewHonorProtocol()).thenReturn(true)

        support = Mockito.mock(HuaweiSupportProvider::class.java)
        support.deviceMac = MAC
        Mockito.`when`(support.getDevice()).thenReturn(device)
        Mockito.`when`(support.getDeviceMac()).thenReturn(MAC)
        Mockito.`when`(support.getDeviceState()).thenReturn(state)
        Mockito.`when`(support.getParamsProvider()).thenReturn(plainParams)
        Mockito.`when`(support.getContext()).thenReturn(app)
        Mockito.`when`(support.isBLE()).thenReturn(true)
        Mockito.`when`(support.getCoordinator()).thenReturn(coordinator)
        Mockito.`when`(support.createLeTransactionBuilder(Mockito.anyString())).thenReturn(txBuilder)
        Mockito.`when`(support.isAuthInProgress()).thenReturn(false)
        Mockito.`when`(support.getHonorAppIconSyncManager()).thenReturn(Mockito.mock(HonorAppIconSyncManager::class.java))
        Mockito.doAnswer { inv ->
            capturedEvents.add(inv.getArgument(0))
            null
        }.`when`(support).evaluateGBDeviceEvent(Mockito.any())

        asyncResponse = AsynchronousResponse(support)
    }

    private fun buildPlainPacket(serviceId: Byte, commandId: Byte, tlv: HuaweiTLV): HuaweiPacket {
        val rawPacket = object : HuaweiPacket(plainParams) {
            init {
                this.serviceId = serviceId
                this.commandId = commandId
                this.tlv = tlv
                this.complete = true
                this.isEncrypted = false
                this.isSliced = false
            }
        }
        val raw = rawPacket.serialize()[0]
        val parsed = HuaweiPacket(plainParams).parse(raw)
        parsed.parseTlv()
        return parsed
    }

    @Test
    fun permissionCheckRequestParsesOneAndTwoBytePayloads() {
        val twoByte = buildPlainPacket(
            DeviceConfig.id,
            DeviceConfig.PermissionCheck.id,
            HuaweiTLV().put(0x01, 0x0001.toShort())
        ) as DeviceConfig.PermissionCheck.PermissionCheckRequest
        assertEquals(DeviceConfig.PermissionCheck.PERMISSION_SEND_SMS, twoByte.permission)

        val oneByte = buildPlainPacket(
            DeviceConfig.id,
            DeviceConfig.PermissionCheck.id,
            HuaweiTLV().put(0x01, 0x01.toByte())
        ) as DeviceConfig.PermissionCheck.PermissionCheckRequest
        assertEquals(DeviceConfig.PermissionCheck.PERMISSION_SEND_SMS, oneByte.permission)
    }

    @Test
    fun permissionCheckSendSmsGrantedRepliesWithStatus1() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)

        val req = buildPlainPacket(
            DeviceConfig.id,
            DeviceConfig.PermissionCheck.id,
            HuaweiTLV().put(0x01, DeviceConfig.PermissionCheck.PERMISSION_SEND_SMS)
        )
        asyncResponse.handleResponse(req)

        assertEquals(1, capturedWrites.size)
        val reply = HuaweiPacket(plainParams).parse(capturedWrites[0])
        assertEquals(DeviceConfig.id, reply.serviceId)
        assertEquals(DeviceConfig.PermissionCheck.id, reply.commandId)
        assertEquals(0x0001.toShort(), reply.tlv.getShort(0x01))
        assertEquals(0x0001.toShort(), reply.tlv.getShort(0x02))
    }

    @Test
    fun permissionCheckSendSmsDeniedRepliesWithStatus0() {
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.SEND_SMS)

        val req = buildPlainPacket(
            DeviceConfig.id,
            DeviceConfig.PermissionCheck.id,
            HuaweiTLV().put(0x01, DeviceConfig.PermissionCheck.PERMISSION_SEND_SMS)
        )
        asyncResponse.handleResponse(req)

        assertEquals(1, capturedWrites.size)
        val reply = HuaweiPacket(plainParams).parse(capturedWrites[0])
        assertEquals(0x0001.toShort(), reply.tlv.getShort(0x01))
        assertEquals(0x0000.toShort(), reply.tlv.getShort(0x02))
    }

    @Test
    fun permissionCheckNonSmsIsIgnored() {
        val req = buildPlainPacket(
            DeviceConfig.id,
            DeviceConfig.PermissionCheck.id,
            HuaweiTLV().put(0x01, 0x0002.toShort())
        )
        asyncResponse.handleResponse(req)

        assertTrue(capturedWrites.isEmpty())
    }

    @Test
    fun rejectCallWithSmsEmitsReplyEventWhenEnabled() {
        GBApplication.getDeviceSpecificSharedPrefs(MAC).edit(commit = true) {
            putBoolean(DeviceSettingsPreferenceConst.PREF_ENABLE_CALL_REJECT, true)
        }

        val packet = buildPlainPacket(
            Calls.id,
            Calls.RejectCallWithSmsResponse.id,
            HuaweiTLV()
                .put(0x01, 1)
                .put(0x02, "13800138000")
                .put(0x03, "现在不方便接听，稍后回电")
        )
        asyncResponse.handleResponse(packet)

        assertEquals(1, capturedEvents.size)
        assertTrue(capturedWrites.isEmpty())
        val event = capturedEvents[0] as GBDeviceEventNotificationControl
        assertEquals(GBDeviceEventNotificationControl.Event.REPLY, event.event)
        assertEquals("13800138000", event.phoneNumber)
        assertEquals("现在不方便接听，稍后回电", event.reply)
    }

    @Test
    fun rejectCallWithSmsIgnoredWhenDisabledOrIncomplete() {
        GBApplication.getDeviceSpecificSharedPrefs(MAC).edit(commit = true) {
            putBoolean(DeviceSettingsPreferenceConst.PREF_ENABLE_CALL_REJECT, false)
        }
        val packet = buildPlainPacket(
            Calls.id,
            Calls.RejectCallWithSmsResponse.id,
            HuaweiTLV()
                .put(0x02, "13800138000")
                .put(0x03, "现在不方便接听")
        )
        asyncResponse.handleResponse(packet)
        assertTrue(capturedEvents.isEmpty())

        GBApplication.getDeviceSpecificSharedPrefs(MAC).edit(commit = true) {
            putBoolean(DeviceSettingsPreferenceConst.PREF_ENABLE_CALL_REJECT, true)
        }
        val missingMsg = buildPlainPacket(
            Calls.id,
            Calls.RejectCallWithSmsResponse.id,
            HuaweiTLV().put(0x02, "13800138000")
        )
        asyncResponse.handleResponse(missingMsg)
        assertTrue(capturedEvents.isEmpty())

        val missingPhone = buildPlainPacket(
            Calls.id,
            Calls.RejectCallWithSmsResponse.id,
            HuaweiTLV().put(0x03, "现在不方便接听")
        )
        asyncResponse.handleResponse(missingPhone)
        assertTrue(capturedEvents.isEmpty())
    }

    @Test
    fun coordinatorSupportsSmsReplyFollowsCallAndReplyCapabilities() {
        val coordinator = HonorBand10Coordinator()
        val managedState = HuaweiDeviceStateManager.get(device)
        managedState.saveExpandCapabilities(byteArrayOf(0x00, 0x00, 0x12))
        managedState.addCommandsForService(0x04, byteArrayOf())
        assertFalse(coordinator.supportsSmsReply(device))

        managedState.addCommandsForService(0x04, byteArrayOf(0x01))
        assertTrue(coordinator.supportsSmsReply(device))

        managedState.addCommandsForService(0x04, byteArrayOf(0x02))
        assertTrue(coordinator.supportsSmsReply(device))
    }

    @Test
    fun sendSmsWithManagerUsesSingleAndMultipartCorrectly() {
        val smsManager = Mockito.mock(SmsManager::class.java)
        Mockito.`when`(smsManager.divideMessage("OK")).thenReturn(arrayListOf("OK"))
        GBDeviceEventNotificationControl.sendSmsWithManager(smsManager, "10086", "OK")
        Mockito.verify(smsManager).sendTextMessage("10086", null, "OK", null, null)

        val parts = arrayListOf("第一段短信内容", "第二段短信内容")
        Mockito.`when`(smsManager.divideMessage("长短信")).thenReturn(parts)
        GBDeviceEventNotificationControl.sendSmsWithManager(smsManager, "10086", "长短信")
        Mockito.verify(smsManager).sendMultipartTextMessage("10086", null, parts, null, null)
    }

    @Test
    fun dialableSmsPhoneNumberValidatesProperly() {
        assertTrue(HuaweiNotificationHelper.isDialableSmsPhoneNumber("13800138000"))
        assertTrue(HuaweiNotificationHelper.isDialableSmsPhoneNumber("+86 138-0013-8000"))
        assertTrue(HuaweiNotificationHelper.isDialableSmsPhoneNumber("(010) 12345678"))
        assertTrue(HuaweiNotificationHelper.isDialableSmsPhoneNumber("10086"))

        assertFalse(HuaweiNotificationHelper.isDialableSmsPhoneNumber(null))
        assertFalse(HuaweiNotificationHelper.isDialableSmsPhoneNumber(""))
        assertFalse(HuaweiNotificationHelper.isDialableSmsPhoneNumber("   "))
        assertFalse(HuaweiNotificationHelper.isDialableSmsPhoneNumber("小明"))
        assertFalse(HuaweiNotificationHelper.isDialableSmsPhoneNumber("Alice"))
        assertFalse(HuaweiNotificationHelper.isDialableSmsPhoneNumber("用户1234"))
        assertFalse(HuaweiNotificationHelper.isDialableSmsPhoneNumber("12"))
    }

    @Test
    fun rejectCallWithSmsIgnoresNonDialableVoipNickname() {
        GBApplication.getDeviceSpecificSharedPrefs(MAC).edit(commit = true) {
            putBoolean(DeviceSettingsPreferenceConst.PREF_ENABLE_CALL_REJECT, true)
        }
        val packet = buildPlainPacket(
            Calls.id,
            Calls.RejectCallWithSmsResponse.id,
            HuaweiTLV()
                .put(0x02, "小明")
                .put(0x03, "现在不方便接听")
        )
        asyncResponse.handleResponse(packet)
        assertTrue(capturedEvents.isEmpty())
    }

    private fun getRequestPacket(req: SendNotificationRequest): HuaweiPacket {
        val field = SendNotificationRequest::class.java.getDeclaredField("packet")
        field.isAccessible = true
        return field.get(req) as HuaweiPacket
    }

    private fun extractTextElements(req: SendNotificationRequest): List<HuaweiTLV> {
        val tlv = getRequestPacket(req).tlv
        val payload = tlv.getObject(0x84)
        val textList = payload.getObject(0x8C)
        return textList.getObjects(0x8D)
    }

    @Test
    fun honorNonControllableWeChatVoipUsesNativeMarkerWithCallerName() {
        state.saveExpandCapabilities(byteArrayOf(0x00, 0x00, 0x12))
        state.saveNotificationConstraints(
            java.nio.ByteBuffer.wrap(
                byteArrayOf(
                    0x00, 0x02, 0x01, 0xF8.toByte(),
                    0x00, 0x01, 0x00, 0x02, 0x00, 0x40,
                    0x00, 0x01, 0x00, 0x02, 0x00, 0x40,
                    0x00, 0x01, 0x00, 0x02, 0x00, 0x40
                )
            )
        )
        Mockito.`when`(support.getNotificationId()).thenReturn(7.toShort())

        val wechatCall = CallSpec().apply {
            command = CallSpec.CALL_INCOMING
            isVoip = true
            canControlCall = false
            sourceAppId = "com.tencent.mm"
            sourceName = "微信"
            number = "张三"
            notificationText = "张三邀请你语音通话"
        }
        val req = SendNotificationRequest(support)
        req.buildNotificationTLVFromCallSpec(wechatCall)

        assertTrue(req.isHonorVoipNotification)
        assertEquals(Notifications.NotificationType.weChat, req.sentNotificationType)
        val pkt = getRequestPacket(req)
        assertEquals(Notifications.NotificationType.weChat, pkt.tlv.getByte(0x02))
        assertEquals("com.tencent.mm", pkt.tlv.getString(0x11))

        val items = extractTextElements(req)
        val byType = items.associateBy { it.getByte(0x0E).toInt() and 0xFF }
        assertEquals("张三", byType[Notifications.TextType.title]?.getString(0x10))
        assertEquals("张三邀请你语音通话", byType[Notifications.TextType.text]?.getString(0x10))
        assertEquals("微信", byType[Notifications.TextType.appName]?.getString(0x10))
        val marker = byType[Notifications.TextType.weChatCall]
        assertTrue(marker != null)
        assertFalse(marker!!.contains(0x0F))
        assertFalse(marker.contains(0x10))
        assertFalse(byType.containsKey(Notifications.TextType.flight))
    }

    @Test
    fun honorNonControllablePrivacyWeChatVoipAvoidsDuplicateTitleAndBody() {
        state.saveExpandCapabilities(byteArrayOf(0x00, 0x00, 0x12))
        state.saveNotificationConstraints(
            java.nio.ByteBuffer.wrap(
                byteArrayOf(
                    0x00, 0x02, 0x01, 0xF8.toByte(),
                    0x00, 0x01, 0x00, 0x02, 0x00, 0x40,
                    0x00, 0x01, 0x00, 0x02, 0x00, 0x40,
                    0x00, 0x01, 0x00, 0x02, 0x00, 0x40
                )
            )
        )
        Mockito.`when`(support.getNotificationId()).thenReturn(8.toShort())

        val privacyCall = CallSpec().apply {
            command = CallSpec.CALL_INCOMING
            isVoip = true
            canControlCall = false
            sourceAppId = "com.tencent.mm"
            sourceName = "微信"
            number = "你收到一条语音通话邀请"
            notificationText = "你收到一条语音通话邀请"
        }
        val req = SendNotificationRequest(support)
        req.buildNotificationTLVFromCallSpec(privacyCall)

        assertTrue(req.isHonorVoipNotification)
        val byType = extractTextElements(req).associateBy { it.getByte(0x0E).toInt() and 0xFF }
        assertEquals("微信", byType[Notifications.TextType.title]?.getString(0x10))
        assertEquals("你收到一条语音通话邀请", byType[Notifications.TextType.text]?.getString(0x10))
    }

    @Test
    fun honorNonControllableSocialVoipUsesSocialMarker() {
        state.saveExpandCapabilities(byteArrayOf(0x00, 0x00, 0x12))
        Mockito.`when`(support.getNotificationId()).thenReturn(9.toShort())

        val qqCall = CallSpec().apply {
            command = CallSpec.CALL_INCOMING
            isVoip = true
            canControlCall = false
            sourceAppId = "com.tencent.mobileqq"
            sourceName = "QQ"
            number = "李四"
            notificationText = "李四邀请你语音通话"
        }
        val qqReq = SendNotificationRequest(support)
        qqReq.buildNotificationTLVFromCallSpec(qqCall)
        assertTrue(qqReq.isHonorVoipNotification)
        assertEquals(Notifications.NotificationType.qq, qqReq.sentNotificationType)
        val byType = extractTextElements(qqReq).associateBy { it.getByte(0x0E).toInt() and 0xFF }
        val marker = byType[Notifications.TextType.socialCall]
        assertTrue(marker != null)
        assertFalse(marker!!.contains(0x0F))
        assertFalse(marker.contains(0x10))
    }

    @Test
    fun honorControllableVoipIncomingCallUsesCallTypeAndOmitsIncomingNumberWhileCellularIncludesIt() {
        state.saveExpandCapabilities(byteArrayOf(0x00, 0x00, 0x12))
        state.saveNotificationConstraints(
            java.nio.ByteBuffer.wrap(
                byteArrayOf(
                    0x00, 0x02, 0x01, 0xF8.toByte(),
                    0x00, 0x01, 0x00, 0x02, 0x00, 0x40,
                    0x00, 0x01, 0x00, 0x02, 0x00, 0x40,
                    0x00, 0x01, 0x00, 0x02, 0x00, 0x40
                )
            )
        )
        Mockito.`when`(support.getNotificationId()).thenReturn(10.toShort())

        val voipCall = CallSpec().apply {
            command = CallSpec.CALL_INCOMING
            isVoip = true
            canControlCall = true
            sourceAppId = "org.telegram.messenger"
            sourceName = "Telegram"
            number = "Alice"
        }
        val voipReq = SendNotificationRequest(support)
        voipReq.buildNotificationTLVFromCallSpec(voipCall)
        assertFalse(voipReq.isHonorVoipNotification)
        val voipPkt = getRequestPacket(voipReq)
        assertEquals(Notifications.NotificationType.call, voipPkt.tlv.getByte(0x02))
        val voipTypes = extractTextElements(voipReq).map { it.getByte(0x0E).toInt() and 0xFF }
        assertFalse(voipTypes.contains(Notifications.TextType.flight))

        val cellularCall = CallSpec().apply {
            command = CallSpec.CALL_INCOMING
            isVoip = false
            number = "13800138000"
        }
        val cellularReq = SendNotificationRequest(support)
        cellularReq.buildNotificationTLVFromCallSpec(cellularCall)
        assertFalse(cellularReq.isHonorVoipNotification)
        val cellularPkt = getRequestPacket(cellularReq)
        assertEquals(Notifications.NotificationType.call, cellularPkt.tlv.getByte(0x02))
        val cellularTypes = extractTextElements(cellularReq).map { it.getByte(0x0E).toInt() and 0xFF }
        assertTrue(cellularTypes.contains(Notifications.TextType.flight))
    }

    @Test
    fun callControlMuteEmitsIgnoreNotAccept() {
        val packet = buildPlainPacket(
            Calls.id,
            Calls.AnswerCallResponse.id,
            HuaweiTLV().put(0x01, 0x02.toByte())
        )
        asyncResponse.handleResponse(packet)

        assertEquals(1, capturedEvents.size)
        val event = capturedEvents[0] as GBDeviceEventCallControl
        assertEquals(GBDeviceEventCallControl.Event.IGNORE, event.event)
    }

    @Test
    fun phoneCallReceiverMuteRespectsOptInPrefAndPrivilege() {
        val receiver = PhoneCallReceiver()
        val mockContext = Mockito.spy(app)
        val mockAudio = Mockito.mock(AudioManager::class.java)
        val mockTelecom = Mockito.mock(TelecomManager::class.java)
        val prefs = GBApplication.getPrefs().preferences
        Mockito.`when`(mockContext.getSystemService(Context.AUDIO_SERVICE)).thenReturn(mockAudio)
        Mockito.`when`(mockContext.getSystemService(Context.TELECOM_SERVICE)).thenReturn(mockTelecom)

        try {
            // 1. Default (opt-in OFF, no MODIFY_PHONE_STATE): neither TelecomManager nor AudioManager is touched
            prefs.edit(commit = true) {
                putBoolean(PhoneCallReceiver.PREF_MUTE_PHONE_RINGER_ON_CALL_IGNORE, false)
            }
            Shadows.shadowOf(app).denyPermissions(Manifest.permission.MODIFY_PHONE_STATE)
            Mockito.`when`(mockTelecom.defaultDialerPackage).thenReturn("com.android.dialer")
            receiver.onCallStateChanged(mockContext, TelephonyManager.CALL_STATE_RINGING, "13800138000")
            receiver.onReceive(mockContext, Intent("nodomain.freeyourgadget.gadgetbridge.MUTE_CALL"))
            Mockito.verify(mockTelecom, Mockito.never()).silenceRinger()
            Mockito.verify(mockAudio, Mockito.never()).setRingerMode(Mockito.anyInt())

            // 2. Opt-in ON (no MODIFY_PHONE_STATE): switches to silent and restores on OFFHOOK; survives SecurityException
            prefs.edit(commit = true) {
                putBoolean(PhoneCallReceiver.PREF_MUTE_PHONE_RINGER_ON_CALL_IGNORE, true)
            }
            Mockito.`when`(mockAudio.ringerMode).thenReturn(AudioManager.RINGER_MODE_VIBRATE)
            receiver.onReceive(mockContext, Intent("nodomain.freeyourgadget.gadgetbridge.MUTE_CALL"))
            Mockito.verify(mockAudio).setRingerMode(AudioManager.RINGER_MODE_SILENT)
            receiver.onCallStateChanged(mockContext, TelephonyManager.CALL_STATE_OFFHOOK, "13800138000")
            Mockito.verify(mockAudio).setRingerMode(AudioManager.RINGER_MODE_VIBRATE)

            Mockito.reset(mockAudio)
            Mockito.`when`(mockAudio.ringerMode).thenReturn(AudioManager.RINGER_MODE_NORMAL)
            Mockito.doThrow(SecurityException("No DND access")).`when`(mockAudio).setRingerMode(AudioManager.RINGER_MODE_SILENT)
            receiver.onCallStateChanged(mockContext, TelephonyManager.CALL_STATE_RINGING, "13800138000")
            receiver.onReceive(mockContext, Intent("nodomain.freeyourgadget.gadgetbridge.MUTE_CALL"))
            receiver.onCallStateChanged(mockContext, TelephonyManager.CALL_STATE_IDLE, "13800138000")
            Mockito.verify(mockAudio, Mockito.never()).setRingerMode(AudioManager.RINGER_MODE_NORMAL)

            // 3. MODIFY_PHONE_STATE granted: always uses TelecomManager.silenceRinger() and never touches AudioManager
            Mockito.reset(mockAudio, mockTelecom)
            Shadows.shadowOf(app).grantPermissions(Manifest.permission.MODIFY_PHONE_STATE)
            receiver.onCallStateChanged(mockContext, TelephonyManager.CALL_STATE_RINGING, "13800138000")
            receiver.onReceive(mockContext, Intent("nodomain.freeyourgadget.gadgetbridge.MUTE_CALL"))
            Mockito.verify(mockTelecom).silenceRinger()
            Mockito.verify(mockAudio, Mockito.never()).setRingerMode(Mockito.anyInt())
        } finally {
            prefs.edit(commit = true) {
                remove(PhoneCallReceiver.PREF_MUTE_PHONE_RINGER_ON_CALL_IGNORE)
            }
            receiver.onCallStateChanged(mockContext, TelephonyManager.CALL_STATE_IDLE, null)
        }
    }
}
