package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothProfile
import android.content.Context
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiConstants
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiCrypto
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.DeviceConfig
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Weather
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetLinkParamsRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetSupportedCommandsRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetSupportedServicesRequest
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.Request
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

class HuaweiReconnectAndWeatherLoopTest : TestBase() {

    companion object {
        private const val HONOR_MAC = "70:A7:03:CA:33:D5"
    }

    private lateinit var device: GBDevice
    private lateinit var leSupport: HuaweiLESupport
    private lateinit var mockAdapter: BluetoothAdapter
    private lateinit var recordedPackets: MutableList<ByteArray>
    private var dropConnectionCount = 0
    private var dynamicServicesCalledCount = 0

    private open inner class TestableHuaweiSupportProvider(
        support: HuaweiLESupport,
        private val interceptDynamicServices: Boolean = false
    ) : HuaweiSupportProvider(support) {

        override fun createLeTransactionBuilder(taskName: String): TransactionBuilder {
            return Mockito.mock(TransactionBuilder::class.java) { invocation ->
                if (invocation.method.name == "write" && invocation.rawArguments.size >= 2) {
                    val payload = invocation.rawArguments[1] as? ByteArray
                    if (payload != null) {
                        recordedPackets.add(payload.copyOf())
                    }
                }
                if (invocation.method.returnType == TransactionBuilder::class.java) {
                    invocation.mock
                } else {
                    null
                }
            }
        }

        override fun dropConnectionForReconnect() {
            dropConnectionCount++
            super.dropConnectionForReconnect()
        }

        override fun initializeDynamicServices() {
            dynamicServicesCalledCount++
            if (!interceptDynamicServices) {
                super.initializeDynamicServices()
            }
        }
    }

    @Before
    fun setUpFixture() {
        GBApplication.getDeviceSpecificSharedPrefs(HONOR_MAC).edit(commit = true) { clear() }
        GBApplication.getContext()
            .getSharedPreferences(HuaweiState.getCapabilitiesSharedPreferencesName(HONOR_MAC), Context.MODE_PRIVATE)
            .edit(commit = true) { clear() }
        device = GBDevice(HONOR_MAC, "HONOR Band 10-3D5", "Honor Band 10", null, DeviceType.HONORBAND10)
        device.state = GBDevice.State.CONNECTED
        mockAdapter = Mockito.mock(BluetoothAdapter::class.java)
        leSupport = HuaweiLESupport()
        leSupport.setContext(device, mockAdapter, app)
        recordedPackets = mutableListOf()
        dropConnectionCount = 0
        dynamicServicesCalledCount = 0
    }

    private fun createProvider(interceptDynamicServices: Boolean = false): TestableHuaweiSupportProvider {
        val provider = TestableHuaweiSupportProvider(leSupport, interceptDynamicServices)
        provider.setContext(device, app)
        provider.deviceMac = device.address
        provider.createRandomMacAddress()
        provider.createAndroidID()
        return provider
    }

    private fun buildPlainPacket(serviceId: Byte, commandId: Byte, tlv: HuaweiTLV): ByteArray {
        val plainParams = object : HuaweiPacket.ParamsProvider() {
            override fun areTransactionsCrypted(): Boolean = false
        }
        val packet = object : HuaweiPacket(plainParams) {
            init {
                this.serviceId = serviceId
                this.commandId = commandId
                this.tlv = tlv
                this.isEncrypted = false
                this.complete = true
            }
        }
        return packet.serialize()[0]
    }

    private fun makeWeatherPacket(tlv: HuaweiTLV): HuaweiPacket {
        val plainParams = object : HuaweiPacket.ParamsProvider() {
            override fun areTransactionsCrypted(): Boolean = false
        }
        val raw = buildPlainPacket(Weather.id, Weather.WeatherDeviceRequest.id, tlv)
        val parsed = HuaweiPacket(plainParams).parse(raw)
        parsed.parseTlv()
        return parsed
    }

    @Test
    fun weatherAsync_ignoresNoPermissionErrorAndDoesNotLoop() {
        val provider = createProvider()
        device.state = GBDevice.State.INITIALIZED

        // Real error packet captured from Honor Band 10: 0F/04 {7F: 0x000186A4 NO_PERMISSION}
        val errorPacket = makeWeatherPacket(HuaweiTLV().put(0x7f, 0x000186A4))
        provider.huaweiWeatherManager.handleAsyncMessage(errorPacket)

        assertTrue("Error 0x000186A4 must NOT trigger SendWeatherDeviceRequest", recordedPackets.isEmpty())
    }

    @Test
    fun weatherAsync_ignoresNonReadyStatusCodesAndMissingTag01() {
        val provider = createProvider()
        device.state = GBDevice.State.INITIALIZED

        provider.huaweiWeatherManager.handleAsyncMessage(makeWeatherPacket(HuaweiTLV().put(0x7f, 0x000186A0)))
        provider.huaweiWeatherManager.handleAsyncMessage(makeWeatherPacket(HuaweiTLV().put(0x7f, 0x000186A3)))
        provider.huaweiWeatherManager.handleAsyncMessage(makeWeatherPacket(HuaweiTLV()))

        assertTrue("Non-0x01 and non-ready 0x7f packets must NOT emit SendWeatherDeviceRequest", recordedPackets.isEmpty())
    }

    @Test
    fun weatherAsync_ignoresRequestsWhileNotInitialized() {
        val provider = createProvider()
        device.state = GBDevice.State.AUTHENTICATING

        provider.huaweiWeatherManager.handleAsyncMessage(makeWeatherPacket(HuaweiTLV().put(0x01, 0x02.toByte())))
        provider.huaweiWeatherManager.handleAsyncMessage(makeWeatherPacket(HuaweiTLV().put(0x7f, 0x000186AA)))

        assertTrue("Weather async messages must be ignored before INITIALIZED", recordedPackets.isEmpty())
    }

    @Test
    fun weatherAsync_repliesOnceToTag01WhenInitialized() {
        val provider = createProvider()
        device.state = GBDevice.State.INITIALIZED

        provider.huaweiWeatherManager.handleAsyncMessage(makeWeatherPacket(HuaweiTLV().put(0x01, 0x02.toByte())))

        assertEquals(1, recordedPackets.size)
        val plainParams = object : HuaweiPacket.ParamsProvider() {
            override fun areTransactionsCrypted(): Boolean = false
        }
        val reply = HuaweiPacket(plainParams).parse(recordedPackets[0])
        assertEquals(Weather.id, reply.serviceId)
        assertEquals(Weather.WeatherDeviceRequest.id, reply.commandId)
        assertEquals(HuaweiConstants.RESULT_SUCCESS_INT, reply.tlv.getInteger(0x01, -1))
    }

    @Test
    fun resetSessionState_clearsStaleGetAuthAndPreventsHijackOnReconnect() {
        val provider = createProvider()
        provider.paramsProvider.isAW = false
        provider.paramsProvider.setTransactionsCrypted(true)

        // Session #1: Start Normal-mode auth with serverNonce #1 (16 bytes)
        val linkParams1 = GetLinkParamsRequest(provider, provider.createLeTransactionBuilder("init1"))
        linkParams1.serverNonce = ByteArray(16) { 0x11.toByte() }
        provider.initializeDeviceNormalMode(linkParams1)
        assertNotNull(provider.paramsProvider.secretKey)

        // Leave a truncated partial packet fragment in ResponseManager
        provider.responseManager.handleData(byteArrayOf(0x5A, 0x00, 0x10, 0x00, 0x01))

        // Simulate disconnect before Session #1 receives 01/13 reply
        provider.onTransportDisconnected()

        // Session fields are reset, while static device settings are preserved
        assertNull(provider.paramsProvider.secretKey)
        assertFalse(provider.isAuthInProgress)
        assertTrue(provider.paramsProvider.areTransactionsCrypted())
        assertFalse(provider.paramsProvider.isAW)
        recordedPackets.clear()

        // Session #2: Start Normal-mode auth with a DIFFERENT serverNonce #2 (16 bytes)
        val linkParams2 = GetLinkParamsRequest(provider, provider.createLeTransactionBuilder("init2"))
        linkParams2.serverNonce = ByteArray(16) { 0x22.toByte() }
        provider.initializeDeviceNormalMode(linkParams2)

        // Extract clientNonce sent by Session #2's GetAuthRequest (01/13, tag 0x02)
        assertEquals(1, recordedPackets.size)
        val sentAuthPacket = HuaweiPacket(provider.paramsProvider).parse(recordedPackets[0])
        assertEquals(DeviceConfig.id, sentAuthPacket.serviceId)
        assertEquals(DeviceConfig.Auth.id, sentAuthPacket.commandId)
        val clientNonce2 = sentAuthPacket.tlv.getBytes(0x02)

        // Compute valid challenge answer matching Session #2's doubleNonce using HuaweiCrypto
        val doubleNonce2 = linkParams2.serverNonce + clientNonce2.copyOfRange(2, 18)
        val crypto = HuaweiCrypto(
            provider.paramsProvider.authVersion.toInt(),
            provider.paramsProvider.authAlgo,
            provider.paramsProvider.deviceSupportType.toInt(),
            provider.paramsProvider.authMode
        )
        val validDigest2 = crypto.digestResponse(provider.paramsProvider.secretKey, doubleNonce2).copyOfRange(0, 32)
        val validAuthReply = buildPlainPacket(
            DeviceConfig.id,
            DeviceConfig.Auth.id,
            HuaweiTLV().put(0x01, validDigest2)
        )

        recordedPackets.clear()
        provider.responseManager.handleData(validAuthReply)

        // Stale GetAuthRequest #1 was purged, so #2 accepts the reply and advances to GetBondParamsRequest (01/0F)
        assertEquals(0, dropConnectionCount)
        assertEquals(1, recordedPackets.size)
        val nextReqPacket = HuaweiPacket(provider.paramsProvider).parse(recordedPackets[0])
        assertEquals(DeviceConfig.id, nextReqPacket.serviceId)
        assertEquals(DeviceConfig.BondParams.id, nextReqPacket.commandId)
    }

    @Test
    fun asynchronousResponse_blocksUnsolicitedWeatherDuringAuthEvenAfterSecretKeyCreated() {
        val provider = createProvider()
        device.state = GBDevice.State.INITIALIZED // Even if state were stale, authInProgress must block async packets
        val linkParams = GetLinkParamsRequest(provider, provider.createLeTransactionBuilder("init"))
        provider.initializeDevice(linkParams)
        assertTrue(provider.isAuthInProgress)

        // Simulate Normal/HiChainLite creating secretKey before GetAuthRequest finishes
        provider.createSecretKey()
        assertNotNull(provider.paramsProvider.secretKey)
        recordedPackets.clear()

        // Feed unsolicited 0F/04 {0x01: 0x02}
        val weatherReqBytes = buildPlainPacket(
            Weather.id,
            Weather.WeatherDeviceRequest.id,
            HuaweiTLV().put(0x01, 0x02.toByte())
        )
        provider.responseManager.handleData(weatherReqBytes)

        assertTrue("Unsolicited packets must be dropped while authInProgress is true", recordedPackets.isEmpty())
    }

    @Test
    fun getAuthRequest_challengeMismatchDropsConnectionInsteadOfStickingSilently() {
        val provider = createProvider()
        device.state = GBDevice.State.AUTHENTICATING
        val linkParams = GetLinkParamsRequest(provider, provider.createLeTransactionBuilder("init"))
        linkParams.serverNonce = ByteArray(16) { 0x33.toByte() }

        provider.initializeDeviceNormalMode(linkParams)
        recordedPackets.clear()

        // Send mismatched digest (01/13 tag 0x01)
        val wrongReply = buildPlainPacket(
            DeviceConfig.id,
            DeviceConfig.Auth.id,
            HuaweiTLV().put(0x01, ByteArray(32) { 0x7F })
        )
        provider.responseManager.handleData(wrongReply)

        assertEquals(1, dropConnectionCount)
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, device.state)
        assertNull(provider.paramsProvider.secretKey)
    }

    @Test
    fun getLinkParamsRequest_timeoutDropsConnectionForReconnect() {
        val provider = createProvider()
        device.state = GBDevice.State.AUTHENTICATING
        val linkParams = GetLinkParamsRequest(provider, provider.createLeTransactionBuilder("init"))

        provider.initializeDevice(linkParams)
        assertEquals(0, dropConnectionCount)

        ShadowLooper.idleMainLooper(HuaweiSupportProvider.AUTH_STEP_TIMEOUT_MS.toLong() + 100L, TimeUnit.MILLISECONDS)

        assertEquals(1, dropConnectionCount)
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, device.state)
    }

    @Test
    fun getAuthRequest_timeoutDropsConnectionForReconnect() {
        val provider = createProvider()
        device.state = GBDevice.State.AUTHENTICATING
        val linkParams = GetLinkParamsRequest(provider, provider.createLeTransactionBuilder("init"))
        linkParams.serverNonce = ByteArray(16) { 0x44.toByte() }

        provider.initializeDeviceNormalMode(linkParams)
        assertEquals(0, dropConnectionCount)

        ShadowLooper.idleMainLooper(HuaweiSupportProvider.AUTH_STEP_TIMEOUT_MS.toLong() + 100L, TimeUnit.MILLISECONDS)

        assertEquals(1, dropConnectionCount)
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, device.state)
    }

    @Test
    fun getSupportedCommands_timeoutDropsConnectionAndExpandCapabilityTimeoutFallsThrough() {
        // Part A: GetSupportedCommandsRequest timeout -> dropConnectionForReconnect
        val providerA = createProvider(interceptDynamicServices = true)
        providerA.createSecretKey()
        device.state = GBDevice.State.INITIALIZING
        val svcReq = GetSupportedServicesRequest(providerA)
        svcReq.setupTimeoutUntilNext(HuaweiSupportProvider.CAPABILITY_STEP_TIMEOUT_MS)
        svcReq.setFinalizeReq(providerA.createInitStepFailCallback("GetSupportedServices"))
        svcReq.doPerform()

        // Reply to GetSupportedServices with service 0x01 supported (triggers GetSupportedCommandsRequest)
        val svcResp = buildPlainPacket(
            DeviceConfig.id,
            DeviceConfig.SupportedServices.id,
            HuaweiTLV().put(0x02, byteArrayOf(0x01))
        )
        providerA.responseManager.handleData(svcResp)
        assertEquals(0, dropConnectionCount)

        // Let GetSupportedCommandsRequest time out
        ShadowLooper.idleMainLooper(HuaweiSupportProvider.CAPABILITY_STEP_TIMEOUT_MS.toLong() + 100L, TimeUnit.MILLISECONDS)
        assertEquals(1, dropConnectionCount)
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, device.state)

        // Part B: GetExpandCapabilityRequest timeout -> falls through to initializeDynamicServices()
        dropConnectionCount = 0
        dynamicServicesCalledCount = 0
        device.state = GBDevice.State.INITIALIZING
        val providerB = createProvider(interceptDynamicServices = true)
        providerB.createSecretKey()
        val cmdReq = GetSupportedCommandsRequest(providerB, mutableListOf(0x01.toByte()))
        cmdReq.setupTimeoutUntilNext(HuaweiSupportProvider.CAPABILITY_STEP_TIMEOUT_MS)
        cmdReq.setFinalizeReq(providerB.createInitStepFailCallback("GetSupportedCommands"))
        cmdReq.doPerform()

        // SupportedCommands response: tag 0x81 container -> tag 0x02 (service=0x01), tag 0x04 (mask with 0x37=ExpandCapability)
        val knownCmds01 = DeviceConfig.SupportedCommands.commandsPerService[1]!!
        val supportBytes = ByteArray(knownCmds01.size) { idx ->
            if (knownCmds01[idx] == 0x37.toByte()) 1.toByte() else 0.toByte()
        }
        val containerTlv = HuaweiTLV().put(0x02, 0x01.toByte()).put(0x04, supportBytes)
        val cmdResp = buildPlainPacket(
            DeviceConfig.id,
            DeviceConfig.SupportedCommands.id,
            HuaweiTLV().put(0x81, containerTlv)
        )
        providerB.responseManager.handleData(cmdResp)
        assertEquals(0, dynamicServicesCalledCount)

        // Let GetExpandCapabilityRequest time out -> must still proceed to initializeDynamicServices()
        ShadowLooper.idleMainLooper(HuaweiSupportProvider.CAPABILITY_STEP_TIMEOUT_MS.toLong() + 100L, TimeUnit.MILLISECONDS)
        assertEquals(0, dropConnectionCount)
        assertEquals(1, dynamicServicesCalledCount)
    }

    @Test
    fun initWatchdog_dropsStalledHandshakeButNotInitializedDevice() {
        val provider = createProvider()
        device.state = GBDevice.State.AUTHENTICATING
        provider.startInitWatchdog(HuaweiSupportProvider.INIT_WATCHDOG_TIMEOUT_MS)

        ShadowLooper.idleMainLooper(HuaweiSupportProvider.INIT_WATCHDOG_TIMEOUT_MS + 100L, TimeUnit.MILLISECONDS)
        assertEquals(1, dropConnectionCount)
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, device.state)

        // Reaching INITIALIZED must not drop connection
        dropConnectionCount = 0
        device.state = GBDevice.State.INITIALIZED
        provider.startInitWatchdog(HuaweiSupportProvider.INIT_WATCHDOG_TIMEOUT_MS)
        ShadowLooper.idleMainLooper(HuaweiSupportProvider.INIT_WATCHDOG_TIMEOUT_MS + 100L, TimeUnit.MILLISECONDS)
        assertEquals(0, dropConnectionCount)
        assertEquals(GBDevice.State.INITIALIZED, device.state)
    }

    @Test
    fun batteryRunner_skipsWhileDeviceNotInitialized() {
        val provider = createProvider()
        device.state = GBDevice.State.WAITING_FOR_RECONNECT
        provider.startBatteryRunnerDelayed()
        recordedPackets.clear()

        // Default battery polling interval is 15 minutes
        ShadowLooper.idleMainLooper(20, TimeUnit.MINUTES)

        assertTrue("Scheduled battery runner must not queue requests while disconnected", recordedPackets.isEmpty())
    }

    @Test
    fun huaweiLESupport_onConnectionStateChangeDisconnectedResetsProviderSession() {
        // Verify the real HuaweiLESupport wiring resets its internal supportProvider on STATE_DISCONNECTED
        val support = HuaweiLESupport()
        support.setContext(device, mockAdapter, app)
        val providerField = HuaweiLESupport::class.java.getDeclaredField("supportProvider")
        providerField.isAccessible = true
        val internalProvider = providerField.get(support) as HuaweiSupportProvider

        internalProvider.paramsProvider.secretKey = ByteArray(16) { 0x55 }
        val dummyReq = Mockito.mock(Request::class.java)
        internalProvider.addInProgressRequest(dummyReq)

        val mockGatt = Mockito.mock(BluetoothGatt::class.java)
        support.onConnectionStateChange(mockGatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_DISCONNECTED)

        assertNull(internalProvider.paramsProvider.secretKey)
        Mockito.verify(dummyReq).cancelTimeout()
    }
}
