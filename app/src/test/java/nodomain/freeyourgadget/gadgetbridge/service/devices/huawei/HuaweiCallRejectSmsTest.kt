package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei

import android.Manifest
import android.telephony.SmsManager
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventNotificationControl
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.honorband10.HonorBand10Coordinator
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Calls
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.DeviceConfig
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.honor.HonorAppIconSyncManager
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
}
