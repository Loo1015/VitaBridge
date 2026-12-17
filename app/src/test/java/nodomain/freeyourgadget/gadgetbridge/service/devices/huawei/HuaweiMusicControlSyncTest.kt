package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei

import android.bluetooth.BluetoothAdapter
import android.content.Context
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.MusicControl
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetMusicRequest
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

class HuaweiMusicControlSyncTest : TestBase() {

    companion object {
        private const val HONOR_MAC = "70:A7:03:CA:33:D5"
    }

    private lateinit var device: GBDevice
    private lateinit var leSupport: HuaweiLESupport
    private lateinit var recordedPackets: MutableList<ByteArray>

    private open inner class TestableHuaweiSupportProvider : HuaweiSupportProvider(leSupport) {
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

        override fun initializeDynamicServices() {
            // Intentionally skipped: no init chain in these tests.
        }

        override fun refreshMediaManager() {
            // Robolectric has no live media sessions; keep the buffered spec intact.
        }
    }

    @Before
    fun setUpFixture() {
        GBApplication.getDeviceSpecificSharedPrefs(HONOR_MAC).edit(commit = true) { clear() }
        GBApplication.getContext()
            .getSharedPreferences(HuaweiState.getCapabilitiesSharedPreferencesName(HONOR_MAC), Context.MODE_PRIVATE)
            .edit(commit = true) { clear() }
        device = GBDevice(HONOR_MAC, "HONOR Band 10-3D5", "Honor Band 10", null, DeviceType.HONORBAND10)
        device.state = GBDevice.State.INITIALIZED
        leSupport = HuaweiLESupport()
        leSupport.setContext(device, Mockito.mock(BluetoothAdapter::class.java), app)
        recordedPackets = mutableListOf()
    }

    private fun createProvider(): TestableHuaweiSupportProvider {
        val provider = TestableHuaweiSupportProvider()
        provider.setContext(device, app)
        provider.deviceMac = device.address
        provider.createRandomMacAddress()
        provider.createAndroidID()
        // keep recorded outgoing frames plain so they can be parsed back directly
        provider.paramsProvider.setTransactionsCrypted(false)
        // required by AsynchronousResponse before it handles async packets
        provider.paramsProvider.secretKey = ByteArray(16) { 0x11 }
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

    private fun parseRecorded(provider: TestableHuaweiSupportProvider, raw: ByteArray): HuaweiPacket {
        return HuaweiPacket(provider.paramsProvider).parseOutgoing(raw)
    }

    private fun feedAsync(provider: TestableHuaweiSupportProvider, serviceId: Byte, commandId: Byte, tlv: HuaweiTLV) {
        provider.responseManager.handleData(buildPlainPacket(serviceId, commandId, tlv))
    }

    private fun bufferValidMusic(provider: TestableHuaweiSupportProvider, track: String = "Song", artist: String? = "Artist") {
        val spec = MusicSpec()
        spec.track = track
        if (artist != null) spec.artist = artist
        val state = MusicStateSpec()
        state.state = MusicStateSpec.STATE_PLAYING.toByte()
        provider.onSetMusicInfo(spec)
        provider.onSetMusicState(state)
        ShadowLooper.idleMainLooper(60L, TimeUnit.MILLISECONDS)
        recordedPackets.clear()
    }

    @Test
    fun convertMusicStateNeverReturnsStateNone() {
        assertEquals(3.toByte(), SetMusicRequest.convertMusicState(MusicStateSpec.STATE_PLAYING))
        assertEquals(2.toByte(), SetMusicRequest.convertMusicState(MusicStateSpec.STATE_PAUSED))
        assertEquals(1.toByte(), SetMusicRequest.convertMusicState(MusicStateSpec.STATE_STOPPED))
        assertEquals(1.toByte(), SetMusicRequest.convertMusicState(MusicStateSpec.STATE_UNKNOWN))
    }

    @Test
    fun setMusicRequestSerializesEmptyArtistAndTrackTitle() {
        val provider = createProvider()
        val spec = MusicSpec()
        spec.track = "Only Title"
        // artist left null
        val state = MusicStateSpec()
        state.state = MusicStateSpec.STATE_PLAYING.toByte()
        val request = SetMusicRequest(provider, state, spec)
        val createRequest = SetMusicRequest::class.java.getDeclaredMethod("createRequest")
        createRequest.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val raw = (createRequest.invoke(request) as List<ByteArray>)[0]
        val packet = parseRecorded(provider, raw)
        assertEquals("", packet.tlv.getString(0x01))
        assertEquals("Only Title", packet.tlv.getString(0x02))
        assertEquals(3.toByte(), packet.tlv.getBytes(0x03)[0])
    }

    @Test
    fun musicStatusRequestWithNoMusicSendsOnlyNoMusicValue() {
        val provider = createProvider()
        feedAsync(provider, MusicControl.id, MusicControl.MusicStatusResponse.id, HuaweiTLV())
        assertEquals(1, recordedPackets.size)
        val packet = parseRecorded(provider, recordedPackets[0])
        assertEquals(MusicControl.id, packet.serviceId)
        assertEquals(MusicControl.MusicStatusResponse.id, packet.commandId)
        assertEquals(MusicControl.noMusicValue, packet.tlv.getInteger(0x7F))
    }

    @Test
    fun musicStatusRequestWithValidMusicSendsAvailabilityThenInfo() {
        val provider = createProvider()
        bufferValidMusic(provider, track = "Song", artist = "Artist")
        feedAsync(provider, MusicControl.id, MusicControl.MusicStatusResponse.id, HuaweiTLV())
        assertEquals(2, recordedPackets.size)
        val availability = parseRecorded(provider, recordedPackets[0])
        assertEquals(MusicControl.MusicStatusResponse.id, availability.commandId)
        assertEquals(MusicControl.successValue, availability.tlv.getInteger(0x7F))
        val info = parseRecorded(provider, recordedPackets[1])
        assertEquals(MusicControl.MusicInfo.id, info.commandId)
        assertEquals("Artist", info.tlv.getString(0x01))
        assertEquals("Song", info.tlv.getString(0x02))
        assertEquals(3.toByte(), info.tlv.getBytes(0x03)[0])
    }

    @Test
    fun unsolicitedInfoAndStateCoalesceIntoOnePair() {
        val provider = createProvider()
        val spec = MusicSpec()
        spec.track = "Song"
        spec.artist = "Artist"
        val state = MusicStateSpec()
        state.state = MusicStateSpec.STATE_PLAYING.toByte()
        provider.onSetMusicInfo(spec)
        provider.onSetMusicState(state)
        assertTrue("Nothing should be sent before the 50ms coalesce window", recordedPackets.isEmpty())
        ShadowLooper.idleMainLooper(60L, TimeUnit.MILLISECONDS)
        assertEquals(2, recordedPackets.size)
        assertEquals(MusicControl.successValue,
            parseRecorded(provider, recordedPackets[0]).tlv.getInteger(0x7F))
        assertEquals(MusicControl.MusicInfo.id, parseRecorded(provider, recordedPackets[1]).commandId)
    }

    @Test
    fun phoneVolumeWithNoMusicSendsNothing() {
        val provider = createProvider()
        provider.onSetPhoneVolume()
        assertTrue(recordedPackets.isEmpty())
    }

    @Test
    fun phoneVolumeWithMusicSendsPairAndIsSuppressedAfterWatchVolumeSet() {
        val provider = createProvider()
        bufferValidMusic(provider)
        provider.onSetPhoneVolume()
        assertEquals(2, recordedPackets.size)
        recordedPackets.clear()

        provider.noteWatchVolumeSet()
        provider.onSetPhoneVolume()
        assertTrue("Volume echo must be suppressed within 250ms", recordedPackets.isEmpty())
    }

    @Test
    fun playButtonAcksAndOptimisticallySendsPlayingThenResetCancelsDelayedRefresh() {
        val provider = createProvider()
        bufferValidMusic(provider)
        feedAsync(
            provider,
            MusicControl.id,
            MusicControl.Control.id,
            HuaweiTLV().put(0x01, 0x01)
        )
        // ack + optimistic availability (0x7F=success) + optimistic info
        assertEquals(3, recordedPackets.size)
        assertEquals(MusicControl.Control.id, parseRecorded(provider, recordedPackets[0]).commandId)
        assertEquals(MusicControl.successValue,
            parseRecorded(provider, recordedPackets[0]).tlv.getInteger(0x7F))
        assertEquals(MusicControl.successValue,
            parseRecorded(provider, recordedPackets[1]).tlv.getInteger(0x7F))
        val optimistic = parseRecorded(provider, recordedPackets[2])
        assertEquals(MusicControl.MusicInfo.id, optimistic.commandId)
        assertEquals(3.toByte(), optimistic.tlv.getBytes(0x03)[0])

        recordedPackets.clear()
        provider.resetSessionState()
        ShadowLooper.idleMainLooper(2_000L, TimeUnit.MILLISECONDS)
        assertTrue("Reset must cancel pending delayed refresh runnables", recordedPackets.isEmpty())
    }

    @Test
    fun pauseButtonAcksAndOptimisticallySendsPaused() {
        val provider = createProvider()
        bufferValidMusic(provider)
        feedAsync(
            provider,
            MusicControl.id,
            MusicControl.Control.id,
            HuaweiTLV().put(0x01, 0x02)
        )
        assertEquals(3, recordedPackets.size)
        val optimistic = parseRecorded(provider, recordedPackets[2])
        assertEquals(MusicControl.MusicInfo.id, optimistic.commandId)
        // PAUSED maps to PlaybackState.STATE_PAUSED (2)
        assertEquals(2.toByte(), optimistic.tlv.getBytes(0x03)[0])
        assertFalse("No no-music packet expected", recordedPackets.any {
            parseRecorded(provider, it).tlv.getInteger(0x7F, -1) == MusicControl.noMusicValue
        })
        provider.resetSessionState()
    }
}
