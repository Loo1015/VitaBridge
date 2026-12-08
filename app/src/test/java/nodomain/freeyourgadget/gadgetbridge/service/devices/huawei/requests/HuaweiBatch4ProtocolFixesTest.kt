package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsHandler
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiConstants
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiSettingsCustomizer
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiStressParser
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.honorband10.HonorBand10Coordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.robolectric.Shadows.shadowOf

class HuaweiBatch4ProtocolFixesTest : TestBase() {
    companion object {
        private const val HONOR_MAC = "70:A7:03:CA:33:D5"
        private const val HUAWEI_MAC = "70:A7:03:CA:33:D6"
    }

    private val plainParams = object : HuaweiPacket.ParamsProvider() {
        override fun areTransactionsCrypted(): Boolean = false
    }

    @Before
    fun clearDevicePrefs() {
        GBApplication.getDeviceSpecificSharedPrefs(HONOR_MAC).edit(commit = true) { clear() }
        GBApplication.getDeviceSpecificSharedPrefs(HUAWEI_MAC).edit(commit = true) { clear() }
    }

    private fun mockDevice(mac: String, type: DeviceType): GBDevice =
        GBDevice(mac, "Test Device", "Test Alias", null, type)

    private fun mockSupport(device: GBDevice, state: HuaweiState): HuaweiSupportProvider {
        val support = Mockito.mock(HuaweiSupportProvider::class.java)
        support.deviceMac = device.address
        Mockito.`when`(support.getDevice()).thenReturn(device)
        Mockito.`when`(support.getDeviceMac()).thenReturn(device.address)
        Mockito.`when`(support.getDeviceState()).thenReturn(state)
        Mockito.`when`(support.getParamsProvider()).thenReturn(plainParams)
        return support
    }

    private fun parseUnencryptedRequestPacket(serialized: List<ByteArray>): HuaweiPacket {
        assertEquals(1, serialized.size)
        return HuaweiPacket(plainParams).parse(serialized[0])
    }

    @Test
    fun setTruSleepRequest_initOnlyIfConfiguredSkipsUnsetAndSendsExplicit() {
        val device = mockDevice(HONOR_MAC, DeviceType.HONORBAND10)
        val state = HuaweiState(HONOR_MAC).apply {
            addCommandsForService(0x07, byteArrayOf(0x16))
        }
        val support = mockSupport(device, state)

        // Unconfigured: init request is skipped, explicit toggle is still allowed
        assertFalse(SetTruSleepRequest(support, true).requestSupported())
        assertTrue(SetTruSleepRequest(support).requestSupported())

        // Explicitly configured false: init request is allowed
        GBApplication.getDeviceSpecificSharedPrefs(HONOR_MAC).edit(commit = true) {
            putBoolean(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, false)
        }
        assertTrue(SetTruSleepRequest(support, true).requestSupported())

        // Explicitly configured true: init request is allowed and encodes true
        GBApplication.getDeviceSpecificSharedPrefs(HONOR_MAC).edit(commit = true) {
            putBoolean(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, true)
        }
        val req = SetTruSleepRequest(support, true)
        assertTrue(req.requestSupported())
        val pkt = parseUnencryptedRequestPacket(req.createRequest())
        assertTrue(pkt.tlv.getBoolean(0x01))
    }

    @Test
    fun setActivityReminderRequest_initSkipsUnsetAndDefaultsWeekdaysToAllSevenDays() {
        val device = mockDevice(HONOR_MAC, DeviceType.HONORBAND10)
        val state = HuaweiState(HONOR_MAC).apply {
            addCommandsForService(0x07, byteArrayOf(0x07))
        }
        val support = mockSupport(device, state)

        // Unconfigured: init skips, explicit sends
        assertFalse(SetActivityReminderRequest(support, true).requestSupported())
        assertTrue(SetActivityReminderRequest(support).requestSupported())

        // Enable switch without touching individual weekday checkboxes -> cycle must be 0x7F (Mon-Sun)
        GBApplication.getDeviceSpecificSharedPrefs(HONOR_MAC).edit(commit = true) {
            putBoolean(DeviceSettingsPreferenceConst.PREF_INACTIVITY_ENABLE, true)
        }
        val initReq = SetActivityReminderRequest(support, true)
        assertTrue(initReq.requestSupported())
        val pktAllDays = parseUnencryptedRequestPacket(initReq.createRequest())
        val innerAllDays: HuaweiTLV = pktAllDays.tlv.getObject(0x81)
        assertTrue(innerAllDays.getBoolean(0x02))
        assertEquals(0x7F.toByte(), innerAllDays.getByte(0x06))

        // Explicitly unchecking Saturday & Sunday must be respected -> Mon-Fri = 0x1F
        GBApplication.getDeviceSpecificSharedPrefs(HONOR_MAC).edit(commit = true) {
            putBoolean(DeviceSettingsPreferenceConst.PREF_INACTIVITY_SA, false)
            putBoolean(DeviceSettingsPreferenceConst.PREF_INACTIVITY_SU, false)
        }
        val pktWeekdays = parseUnencryptedRequestPacket(SetActivityReminderRequest(support).createRequest())
        val innerWeekdays: HuaweiTLV = pktWeekdays.tlv.getObject(0x81)
        assertEquals(0x1F.toByte(), innerWeekdays.getByte(0x06))
    }

    @Test
    fun setStressRequest_honorBand10AllowsCalibrationFreeEnablementWhileLegacyRequiresCalibration() {
        val honorDevice = mockDevice(HONOR_MAC, DeviceType.HONORBAND10)
        val honorState = HuaweiState(HONOR_MAC).apply {
            addCommandsForService(0x20, byteArrayOf(0x01, 0x02, 0x09))
        }
        assertTrue(honorState.supportsCalibrationFreeAutoStress(honorDevice))

        val honorSupport = mockSupport(honorDevice, honorState)
        Mockito.`when`(honorSupport.lastStressData).thenReturn(null)
        val pktStatusOnly = parseUnencryptedRequestPacket(SetStressRequest(honorSupport, true).createRequest())
        assertEquals(1.toByte(), pktStatusOnly.tlv.getByte(0x01))
        assertFalse(pktStatusOnly.tlv.contains(0x02))
        assertFalse(pktStatusOnly.tlv.contains(0x03))
        assertFalse(pktStatusOnly.tlv.contains(0x04))

        // When valid calibration data exists, Honor Band 10 still includes full tags
        val calData = HuaweiStressParser.StressData().apply {
            score = 42
            endTime = 1_796_000_000_000L
            features = ArrayList(List(12) { 0.5f })
        }
        Mockito.`when`(honorSupport.lastStressData).thenReturn(calData)
        val pktWithCal = parseUnencryptedRequestPacket(SetStressRequest(honorSupport, true).createRequest())
        assertEquals(1.toByte(), pktWithCal.tlv.getByte(0x01))
        assertEquals(42.toByte(), pktWithCal.tlv.getByte(0x02))
        assertTrue(pktWithCal.tlv.contains(0x03))
        assertTrue(pktWithCal.tlv.contains(0x04))

        // Legacy Huawei Band 8 without calibration data must still throw
        val legacyDevice = mockDevice(HUAWEI_MAC, DeviceType.HUAWEIBAND8)
        val legacyState = HuaweiState(HUAWEI_MAC).apply {
            addCommandsForService(0x20, byteArrayOf(0x01, 0x02, 0x09))
        }
        assertFalse(legacyState.supportsCalibrationFreeAutoStress(legacyDevice))
        val legacySupport = mockSupport(legacyDevice, legacyState)
        Mockito.`when`(legacySupport.lastStressData).thenReturn(null)
        assertThrows(Request.RequestCreationException::class.java) {
            SetStressRequest(legacySupport, true).createRequest()
        }
    }

    @Test
    fun settingsCustomizer_hidesCalibrateAndLegacyWarningOnHonorBand10ButKeepsForLegacy() {
        val ctx: Context = app
        val honorDevice = mockDevice(HONOR_MAC, DeviceType.HONORBAND10)
        val honorState = HuaweiDeviceStateManager.get(honorDevice).apply {
            addCommandsForService(0x07, byteArrayOf(0x16, 0x2B, 0x2C))
            addCommandsForService(0x20, byteArrayOf(0x01, 0x02, 0x09))
        }
        val honorSwitch = SwitchPreferenceCompat(ctx).apply { key = HuaweiConstants.PREF_HUAWEI_STRESS_SWITCH }
        val honorCalibrate = Preference(ctx).apply { key = "pref_huawei_stress_perform_calibrate" }
        val honorWarning = Preference(ctx).apply { key = "screen_trusleep_warning" }
        val notifiedKeys = mutableListOf<String>()

        val honorHandler = fakeSettingsHandler(ctx, honorDevice, mapOf(
            honorSwitch.key to honorSwitch,
            honorCalibrate.key to honorCalibrate,
            honorWarning.key to honorWarning,
        ), notifiedKeys)

        HuaweiSettingsCustomizer(honorDevice).customizeSettings(
            honorHandler,
            Prefs(GBApplication.getDeviceSpecificSharedPrefs(HONOR_MAC)),
            null,
        )
        assertFalse(honorCalibrate.isVisible)
        assertFalse(honorWarning.isVisible)
        assertTrue(honorSwitch.onPreferenceChangeListener!!.onPreferenceChange(honorSwitch, true))
        assertTrue(notifiedKeys.contains(HuaweiConstants.PREF_HUAWEI_STRESS_SWITCH))

        // Legacy file-only Huawei Band 8 keeps warning and intercepts stress switch to calibration
        val legacyDevice = mockDevice(HUAWEI_MAC, DeviceType.HUAWEIBAND8)
        val legacyState = HuaweiDeviceStateManager.get(legacyDevice).apply {
            addCommandsForService(0x07, byteArrayOf(0x16))
            addCommandsForService(0x20, byteArrayOf(0x01, 0x02, 0x09))
        }
        val legacySwitch = SwitchPreferenceCompat(ctx).apply { key = HuaweiConstants.PREF_HUAWEI_STRESS_SWITCH }
        val legacyCalibrate = Preference(ctx).apply { key = "pref_huawei_stress_perform_calibrate" }
        val legacyWarning = Preference(ctx).apply { key = "screen_trusleep_warning" }
        val legacyNotified = mutableListOf<String>()

        val legacyHandler = fakeSettingsHandler(ctx, legacyDevice, mapOf(
            legacySwitch.key to legacySwitch,
            legacyCalibrate.key to legacyCalibrate,
            legacyWarning.key to legacyWarning,
        ), legacyNotified)

        HuaweiSettingsCustomizer(legacyDevice).customizeSettings(
            legacyHandler,
            Prefs(GBApplication.getDeviceSpecificSharedPrefs(HUAWEI_MAC)),
            null,
        )
        assertTrue(legacyCalibrate.isVisible)
        assertTrue(legacyWarning.isVisible)
        assertFalse(legacySwitch.onPreferenceChangeListener!!.onPreferenceChange(legacySwitch, true))
        assertTrue(legacyNotified.isEmpty())
        val started: Intent? = shadowOf(app).nextStartedActivity
        assertTrue(started != null && started.component?.className?.endsWith("HuaweiStressCalibrationActivity") == true)
    }

    @Test
    fun coordinatorShowsInactivityScreenWhenActivityReminderSupportedWithoutGetCommand() {
        val device = mockDevice(HONOR_MAC, DeviceType.HONORBAND10)
        val state = HuaweiDeviceStateManager.get(device)
        state.addCommandsForService(0x07, byteArrayOf(0x07))

        val settings = HonorBand10Coordinator().getDeviceSpecificSettings(device)
        assertTrue(settings!!.getAllScreens().contains(R.xml.devicesettings_inactivity_sheduled))
    }

    private fun fakeSettingsHandler(
        ctx: Context,
        device: GBDevice,
        prefsMap: Map<String, Preference>,
        notified: MutableList<String>,
    ): DeviceSpecificSettingsHandler {
        val handler = Mockito.mock(DeviceSpecificSettingsHandler::class.java)
        Mockito.`when`(handler.context).thenReturn(ctx)
        Mockito.`when`(handler.device).thenReturn(device)
        for ((k, pref) in prefsMap) {
            Mockito.`when`(handler.findPreference<Preference>(k)).thenReturn(pref)
        }
        Mockito.doAnswer { inv ->
            notified += inv.getArgument<String>(0)
            null
        }.`when`(handler).notifyPreferenceChanged(Mockito.anyString())
        return handler
    }
}
