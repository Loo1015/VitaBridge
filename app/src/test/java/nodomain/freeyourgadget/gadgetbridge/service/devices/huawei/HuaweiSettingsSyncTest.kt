package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei

import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiConstants
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.DeviceConfig
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.FitnessData
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.honor.HonorAppIconSyncManager
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetDeviceSwitchStatusRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetDndLiftWristTypeRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetHeartRateSwitchStatusRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetScreenAutoLightRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetSleepSwitchStatusRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetSpo2SwitchStatusRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetStressSwitchStatusRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.Request
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendDndAddRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendDndDeleteRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendGetDefaultSwitch
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendOTASetAutoUpdate
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendSetECGOpenRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendSleepBreathRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetActivateOnLiftRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetActivityReminderRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetDateFormatRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetLanguageSettingRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetNavigateOnRotateRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetNotificationRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetTimeZoneIdRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetTruSleepRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetWearLocationRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetWearMessagePushRequest
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito

class HuaweiSettingsSyncTest : TestBase() {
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

    @Before
    fun setUpDevice() {
        GBApplication.getDeviceSpecificSharedPrefs(MAC).edit(commit = true) { clear() }
        GBApplication.getContext()
            .getSharedPreferences(HuaweiState.getCapabilitiesSharedPreferencesName(MAC), 0)
            .edit(commit = true) { clear() }

        device = GBDevice(MAC, "HONOR Band 10", "Honor Band 10", null, DeviceType.HONORBAND10)
        state = HuaweiState(MAC)
        support = Mockito.mock(HuaweiSupportProvider::class.java)
        support.deviceMac = MAC
        Mockito.`when`(support.getDevice()).thenReturn(device)
        Mockito.`when`(support.getDeviceMac()).thenReturn(MAC)
        Mockito.`when`(support.getDeviceState()).thenReturn(state)
        Mockito.`when`(support.getParamsProvider()).thenReturn(plainParams)
        Mockito.`when`(support.getContext()).thenReturn(app)
        Mockito.`when`(support.isAuthInProgress()).thenReturn(false)
        Mockito.`when`(support.getHonorAppIconSyncManager()).thenReturn(Mockito.mock(HonorAppIconSyncManager::class.java))
        Mockito.doAnswer { inv ->
            val event = inv.getArgument<GBDeviceEvent>(0)
            if (event is GBDeviceEventUpdatePreferences) {
                event.evaluate(app, device)
            }
            null
        }.`when`(support).evaluateGBDeviceEvent(Mockito.any())
    }

    private fun buildPlainPacket(serviceId: Byte, commandId: Byte, tlv: HuaweiTLV): ByteArray {
        val packet = object : HuaweiPacket(plainParams) {
            init {
                this.serviceId = serviceId
                this.commandId = commandId
                this.tlv = tlv
                this.complete = true
                this.isEncrypted = false
                this.isSliced = false
            }
        }
        return packet.serialize()[0]
    }

    private fun parseResponse(serviceId: Byte, commandId: Byte, tlv: HuaweiTLV): HuaweiPacket {
        val raw = buildPlainPacket(serviceId, commandId, tlv)
        val parsed = HuaweiPacket(plainParams).parse(raw)
        parsed.parseTlv()
        return parsed
    }

    @Test
    fun phase1_defaultPreservesDeviceSettingsAndOptInRestoresLegacyWrites() {
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(MAC)
        // Simulate opening settings pages which can persist XML defaults (false)
        prefs.edit(commit = true) {
            putBoolean(DeviceSettingsPreferenceConst.PREF_LIFTWRIST_NOSHED, false)
            putBoolean(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, false)
            putBoolean(DeviceSettingsPreferenceConst.PREF_INACTIVITY_ENABLE, false)
        }

        assertFalse(HuaweiSettingsSyncHelper.shouldOverwriteSettingsOnConnection(device))

        val defaultDndQueue = mutableListOf<Request>()
        HuaweiSettingsSyncHelper.addInitDndRequests(support, defaultDndQueue)
        assertEquals(listOf(GetDndLiftWristTypeRequest::class.java), defaultDndQueue.map { it.javaClass })

        val defaultReadbackQueue = mutableListOf<Request>()
        HuaweiSettingsSyncHelper.addInitReadbackRequests(support, defaultReadbackQueue)
        assertEquals(
            listOf(
                SendGetDefaultSwitch::class.java,
                GetScreenAutoLightRequest::class.java,
                GetDeviceSwitchStatusRequest::class.java,
                GetHeartRateSwitchStatusRequest::class.java,
                GetSpo2SwitchStatusRequest::class.java,
                GetSleepSwitchStatusRequest::class.java,
                GetStressSwitchStatusRequest::class.java,
            ),
            defaultReadbackQueue.map { it.javaClass },
        )

        val defaultWriteQueue = mutableListOf<Request>()
        HuaweiSettingsSyncHelper.addInitDevicePreferenceWriteRequests(support, defaultWriteQueue)
        assertEquals(
            listOf(
                SetNotificationRequest::class.java,
                SetTimeZoneIdRequest::class.java,
                SetLanguageSettingRequest::class.java,
            ),
            defaultWriteQueue.map { it.javaClass },
        )

        // Opt-in overwrite_settings_on_connection = true restores legacy writes
        prefs.edit(commit = true) {
            putBoolean(HuaweiSettingsSyncHelper.PREF_OVERWRITE_SETTINGS_ON_CONNECTION, true)
        }
        assertTrue(HuaweiSettingsSyncHelper.shouldOverwriteSettingsOnConnection(device))

        val optInDndQueue = mutableListOf<Request>()
        HuaweiSettingsSyncHelper.addInitDndRequests(support, optInDndQueue)
        assertEquals(
            listOf(
                GetDndLiftWristTypeRequest::class.java,
                SendDndDeleteRequest::class.java,
                SendDndAddRequest::class.java,
            ),
            optInDndQueue.map { it.javaClass },
        )

        val optInWriteQueue = mutableListOf<Request>()
        HuaweiSettingsSyncHelper.addInitDevicePreferenceWriteRequests(support, optInWriteQueue)
        assertEquals(
            listOf(
                SetNotificationRequest::class.java,
                SetTimeZoneIdRequest::class.java,
                SetLanguageSettingRequest::class.java,
                SetActivateOnLiftRequest::class.java,
                SetWearLocationRequest::class.java,
                SetNavigateOnRotateRequest::class.java,
                SetWearMessagePushRequest::class.java,
                SetDateFormatRequest::class.java,
                SetActivityReminderRequest::class.java,
                SetTruSleepRequest::class.java,
                SendSleepBreathRequest::class.java,
                SendOTASetAutoUpdate::class.java,
                SendSetECGOpenRequest::class.java,
            ),
            optInWriteQueue.map { it.javaClass },
        )
    }

    @Test
    fun supportedCommands_containsNewReadbackQueriesAndParsesIntoHuaweiState() {
        val cmds01 = DeviceConfig.SupportedCommands.commandsPerService[0x01]!!
        assertTrue(cmds01.contains(0x43.toByte()))
        assertTrue(cmds01.contains(0x9A.toByte()))

        val cmds07 = DeviceConfig.SupportedCommands.commandsPerService[0x07]!!
        assertTrue(cmds07.contains(0x2F.toByte()))
        assertTrue(cmds07.contains(0x30.toByte()))
        assertTrue(cmds07.contains(0x31.toByte()))
        assertTrue(cmds07.contains(0x32.toByte()))

        val mask01 = ByteArray(cmds01.size) { idx ->
            val cmd = cmds01[idx]
            if (cmd == 0x43.toByte() || cmd == 0x9A.toByte()) 1 else 0
        }
        val mask07 = ByteArray(cmds07.size) { idx ->
            val cmd = cmds07[idx]
            if (cmd in byteArrayOf(0x2F, 0x30, 0x31, 0x32)) 1 else 0
        }
        // Also verify defensive min(mask.length, knownCommands.length) doesn't crash on extra bytes
        val paddedMask07 = mask07 + byteArrayOf(1, 1)

        val container = HuaweiTLV()
            .put(0x02, 0x01.toByte()).put(0x04, mask01)
            .put(0x02, 0x07.toByte()).put(0x04, paddedMask07)
        val resp = parseResponse(
            DeviceConfig.id,
            DeviceConfig.SupportedCommands.id,
            HuaweiTLV().put(0x81, container),
        ) as DeviceConfig.SupportedCommands.Response

        resp.commandsLists.forEach { list ->
            state.addCommandsForService(list.service, list.commands)
        }

        assertTrue(state.supportsScreenAutoLightQuery())
        assertTrue(state.supportsDeviceSwitchStatusQuery())
        assertTrue(state.supportsHeartRateSwitchStatusQuery())
        assertTrue(state.supportsSpo2SwitchStatusQuery())
        assertTrue(state.supportsSleepSwitchStatusQuery())
        assertTrue(state.supportsStressSwitchStatusQuery())
    }

    @Test
    fun readback_defaultSwitchOnlyFillsUnsetKeysAndExactQueriesOverwriteLiveState() {
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(MAC)

        // Pre-set TruSleep to true; 0x01/0x21 should NOT overwrite it, only fill unset HR keys
        prefs.edit(commit = true) {
            putBoolean(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, true)
        }

        // bit 0 (0x01)=sciSleep(false), bit 1 (0x02)=continuousHR(true), bit 3 (0x08)=autoHR(false)
        val defaultResp = parseResponse(
            DeviceConfig.id,
            DeviceConfig.GetDefaultSwitch.id.toByte(),
            HuaweiTLV().put(0x01, 0x02.toByte()),
        ) as DeviceConfig.GetDefaultSwitch.Response
        assertFalse(defaultResp.sciSleepEnabled)
        assertTrue(defaultResp.continuousHeartRateEnabled)
        assertFalse(defaultResp.autoHeartRateEnabled)

        HuaweiSettingsSyncHelper.applyDefaultSwitchResponse(support, defaultResp)
        assertTrue(prefs.getBoolean(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, false))
        assertTrue(prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_HEARTRATE_AUTOMATIC_ENABLE, false))
        assertTrue(prefs.getBoolean(HuaweiConstants.PREF_HUAWEI_HEART_RATE_REALTIME_MODE, false))

        // 0x01/0x43 query request & response
        val screenLightReq = DeviceConfig.ScreenAutoLightSwitch.Request(plainParams)
        assertEquals(DeviceConfig.id, screenLightReq.serviceId)
        assertEquals(DeviceConfig.ScreenAutoLightSwitch.id, screenLightReq.commandId)
        val screenLightResp = parseResponse(
            DeviceConfig.id,
            DeviceConfig.ScreenAutoLightSwitch.id,
            HuaweiTLV().put(0x01, 0.toByte()).put(0x02, 1.toByte()),
        ) as DeviceConfig.ScreenAutoLightSwitch.Response
        assertEquals(true, screenLightResp.enabled)
        HuaweiSettingsSyncHelper.applyScreenAutoLightResponse(support, screenLightResp)
        assertTrue(prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_LIFTWRIST_NOSHED, false))

        // 0x01/0x43 async notification from band turns lift-wrist OFF via AsynchronousResponse
        val asyncPacket = parseResponse(
            DeviceConfig.id,
            DeviceConfig.ScreenAutoLightSwitch.id,
            HuaweiTLV().put(0x01, 1.toByte()).put(0x02, 0.toByte()),
        )
        AsynchronousResponse(support).handleResponse(asyncPacket)
        assertFalse(prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_LIFTWRIST_NOSHED, true))

        // 0x01/0x9A DeviceSwitchStatus: capacity=BT_DISC|DND, result=DND on / BT_DISC off
        val switchRespOn = parseResponse(
            DeviceConfig.id,
            DeviceConfig.DeviceSwitchStatus.id,
            HuaweiTLV()
                .put(0x01, (DeviceConfig.DeviceSwitchStatus.SWITCH_BT_DISCONNECTION_REMINDER or DeviceConfig.DeviceSwitchStatus.SWITCH_DO_NOT_DISTURB).toByte())
                .put(0x02, (DeviceConfig.DeviceSwitchStatus.SWITCH_BT_DISCONNECTION_REMINDER or DeviceConfig.DeviceSwitchStatus.SWITCH_DO_NOT_DISTURB).toByte())
                .put(0x03, DeviceConfig.DeviceSwitchStatus.SWITCH_DO_NOT_DISTURB.toByte()),
        ) as DeviceConfig.DeviceSwitchStatus.Response
        assertEquals(false, switchRespOn.getSwitchState(DeviceConfig.DeviceSwitchStatus.SWITCH_BT_DISCONNECTION_REMINDER))
        assertEquals(true, switchRespOn.getSwitchState(DeviceConfig.DeviceSwitchStatus.SWITCH_DO_NOT_DISTURB))
        assertNull(switchRespOn.getSwitchState(DeviceConfig.DeviceSwitchStatus.SWITCH_NFC))

        // When DND was "off", turning it ON writes "automatic"
        prefs.edit(commit = true) { putString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, "off") }
        HuaweiSettingsSyncHelper.applyDeviceSwitchStatusResponse(support, switchRespOn)
        assertFalse(prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_DISCONNECTNOTIF_NOSHED, true))
        assertEquals("automatic", prefs.getString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, "off"))

        // When DND is already "scheduled", band reporting DND ON must preserve "scheduled"
        prefs.edit(commit = true) { putString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, "scheduled") }
        HuaweiSettingsSyncHelper.applyDeviceSwitchStatusResponse(support, switchRespOn)
        assertEquals("scheduled", prefs.getString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, "off"))

        // When band reports DND OFF, write "off"
        val switchRespOff = parseResponse(
            DeviceConfig.id,
            DeviceConfig.DeviceSwitchStatus.id,
            HuaweiTLV()
                .put(0x01, DeviceConfig.DeviceSwitchStatus.SWITCH_DO_NOT_DISTURB.toByte())
                .put(0x03, 0.toByte()),
        ) as DeviceConfig.DeviceSwitchStatus.Response
        HuaweiSettingsSyncHelper.applyDeviceSwitchStatusResponse(support, switchRespOff)
        assertEquals("off", prefs.getString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, "scheduled"))

        // 0x07/0x2F HeartRateSwitchStatus (wrapped in 0x81) with threshold snapping
        val hrInner = HuaweiTLV()
            .put(0x02, 1.toByte()) // raiseRemindEnabled
            .put(0x03, 124.toByte()) // snaps to 120
            .put(0x04, 1.toByte()) // downRemindEnabled
            .put(0x05, 44.toByte()) // snaps to 45
            .put(0x06, 0.toByte()) // continueMeasureEnabled
            .put(0x07, 1.toByte()) // autoMeasureEnabled
        val hrResp = parseResponse(
            FitnessData.id,
            FitnessData.HeartRateSwitchStatus.id,
            HuaweiTLV().put(0x81, hrInner),
        ) as FitnessData.HeartRateSwitchStatus.Response
        HuaweiSettingsSyncHelper.applyHeartRateSwitchStatusResponse(support, hrResp)
        assertTrue(prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_HEARTRATE_AUTOMATIC_ENABLE, false))
        assertFalse(prefs.getBoolean(HuaweiConstants.PREF_HUAWEI_HEART_RATE_REALTIME_MODE, true))
        assertEquals("120", prefs.getString(HuaweiConstants.PREF_HUAWEI_HEART_RATE_HIGH_ALERT, "0"))
        assertEquals("45", prefs.getString(HuaweiConstants.PREF_HUAWEI_HEART_RATE_LOW_ALERT, "0"))

        // 0x07/0x30 Spo2SwitchStatus (flat TLV without 0x81)
        val spo2Resp = parseResponse(
            FitnessData.id,
            FitnessData.Spo2SwitchStatus.id,
            HuaweiTLV()
                .put(0x02, 1.toByte())
                .put(0x03, 1.toByte())
                .put(0x04, 86.toByte()), // snaps to 85
        ) as FitnessData.Spo2SwitchStatus.Response
        HuaweiSettingsSyncHelper.applySpo2SwitchStatusResponse(support, spo2Resp)
        assertTrue(prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_SPO_AUTOMATIC_ENABLE, false))
        assertEquals("85", prefs.getString(HuaweiConstants.PREF_HUAWEI_SPO_LOW_ALERT, "0"))

        // 0x07/0x31 SleepSwitchStatus overwrites TruSleep with live hardware value
        val sleepResp = parseResponse(
            FitnessData.id,
            FitnessData.SleepSwitchStatus.id,
            HuaweiTLV().put(0x81, HuaweiTLV().put(0x02, 0.toByte())),
        ) as FitnessData.SleepSwitchStatus.Response
        HuaweiSettingsSyncHelper.applySleepSwitchStatusResponse(support, sleepResp)
        assertFalse(prefs.getBoolean(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, true))

        // 0x07/0x32 StressSwitchStatus
        val stressResp = parseResponse(
            FitnessData.id,
            FitnessData.StressSwitchStatus.id,
            HuaweiTLV().put(0x81, HuaweiTLV().put(0x02, 1.toByte())),
        ) as FitnessData.StressSwitchStatus.Response
        HuaweiSettingsSyncHelper.applyStressSwitchStatusResponse(support, stressResp)
        assertTrue(prefs.getBoolean(HuaweiConstants.PREF_HUAWEI_STRESS_SWITCH, false))
    }

    @Test
    fun errorCodeResponses_neverCorruptSharedPreferences() {
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(MAC)
        prefs.edit(commit = true) {
            putBoolean(DeviceSettingsPreferenceConst.PREF_LIFTWRIST_NOSHED, true)
            putBoolean(DeviceSettingsPreferenceConst.PREF_HEARTRATE_AUTOMATIC_ENABLE, true)
            putBoolean(DeviceSettingsPreferenceConst.PREF_SPO_AUTOMATIC_ENABLE, true)
            putBoolean(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, true)
            putBoolean(HuaweiConstants.PREF_HUAWEI_STRESS_SWITCH, true)
            putString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, "scheduled")
        }

        val errTlv = HuaweiTLV().put(0x7F, 100004)

        val defaultErr = parseResponse(DeviceConfig.id, DeviceConfig.GetDefaultSwitch.id.toByte(), errTlv) as DeviceConfig.GetDefaultSwitch.Response
        assertNotNull(defaultErr.errorCode)
        HuaweiSettingsSyncHelper.applyDefaultSwitchResponse(support, defaultErr)

        val lightErr = parseResponse(DeviceConfig.id, DeviceConfig.ScreenAutoLightSwitch.id, errTlv) as DeviceConfig.ScreenAutoLightSwitch.Response
        assertNotNull(lightErr.errorCode)
        HuaweiSettingsSyncHelper.applyScreenAutoLightResponse(support, lightErr)

        val switchErr = parseResponse(DeviceConfig.id, DeviceConfig.DeviceSwitchStatus.id, errTlv) as DeviceConfig.DeviceSwitchStatus.Response
        assertNotNull(switchErr.errorCode)
        HuaweiSettingsSyncHelper.applyDeviceSwitchStatusResponse(support, switchErr)

        val hrErr = parseResponse(FitnessData.id, FitnessData.HeartRateSwitchStatus.id, errTlv) as FitnessData.HeartRateSwitchStatus.Response
        assertNotNull(hrErr.errorCode)
        HuaweiSettingsSyncHelper.applyHeartRateSwitchStatusResponse(support, hrErr)

        val spo2Err = parseResponse(FitnessData.id, FitnessData.Spo2SwitchStatus.id, errTlv) as FitnessData.Spo2SwitchStatus.Response
        assertNotNull(spo2Err.errorCode)
        HuaweiSettingsSyncHelper.applySpo2SwitchStatusResponse(support, spo2Err)

        val sleepErr = parseResponse(FitnessData.id, FitnessData.SleepSwitchStatus.id, errTlv) as FitnessData.SleepSwitchStatus.Response
        assertNotNull(sleepErr.errorCode)
        HuaweiSettingsSyncHelper.applySleepSwitchStatusResponse(support, sleepErr)

        val stressErr = parseResponse(FitnessData.id, FitnessData.StressSwitchStatus.id, errTlv) as FitnessData.StressSwitchStatus.Response
        assertNotNull(stressErr.errorCode)
        HuaweiSettingsSyncHelper.applyStressSwitchStatusResponse(support, stressErr)

        assertTrue(prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_LIFTWRIST_NOSHED, false))
        assertTrue(prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_HEARTRATE_AUTOMATIC_ENABLE, false))
        assertTrue(prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_SPO_AUTOMATIC_ENABLE, false))
        assertTrue(prefs.getBoolean(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, false))
        assertTrue(prefs.getBoolean(HuaweiConstants.PREF_HUAWEI_STRESS_SWITCH, false))
        assertEquals("scheduled", prefs.getString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, "off"))
    }
}
