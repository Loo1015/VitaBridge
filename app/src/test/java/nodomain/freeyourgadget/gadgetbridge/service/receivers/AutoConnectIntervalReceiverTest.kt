package nodomain.freeyourgadget.gadgetbridge.service.receivers

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.robolectric.Shadows.shadowOf

class AutoConnectIntervalReceiverTest : TestBase() {

    private lateinit var service: DeviceCommunicationService
    private lateinit var receiver: AutoConnectIntervalReceiver
    private lateinit var scale: GBDevice
    private lateinit var band: GBDevice

    @Before
    fun setUpReceiver() {
        resetStaticState()
        VitaBridgeScalePowerManager.clearHardwareScanWatchState()
        service = Mockito.mock(DeviceCommunicationService::class.java)
        Mockito.`when`(service.applicationContext).thenReturn(app)
        receiver = AutoConnectIntervalReceiver(service)

        scale = GBDevice("C3:0B:76:7A:24:3C", "MIBCS", "Mi Scale", null, DeviceType.MICOMPOSITIONSCALE)
        band = GBDevice("70:A7:03:CA:33:D5", "HONOR Band 10-3D5", "Honor Band 10", null, DeviceType.HONORBAND10)
    }

    @After
    fun tearDownReceiver() {
        receiver.destroy()
        VitaBridgeScalePowerManager.clearHardwareScanWatchState()
        resetStaticState()
    }

    private fun resetStaticState() {
        AutoConnectIntervalReceiver::class.java.getDeclaredField("mDelay").apply {
            isAccessible = true
            setInt(null, Int.MAX_VALUE)
        }
        AutoConnectIntervalReceiver::class.java.getDeclaredField("mScheduled").apply {
            isAccessible = true
            setBoolean(null, false)
        }
        AutoConnectIntervalReceiver::class.java.getDeclaredField("mBackingOff").apply {
            isAccessible = true
            setBoolean(null, false)
        }
    }

    private fun isScheduled(): Boolean =
        AutoConnectIntervalReceiver::class.java.getDeclaredField("mScheduled").apply { isAccessible = true }.getBoolean(null)

    private fun isBackingOff(): Boolean =
        AutoConnectIntervalReceiver::class.java.getDeclaredField("mBackingOff").apply { isAccessible = true }.getBoolean(null)

    private fun currentDelay(): Int =
        AutoConnectIntervalReceiver::class.java.getDeclaredField("mDelay").apply { isAccessible = true }.getInt(null)

    @Test
    fun hardwareWatchedScale_doesNotSchedule64sPollingOrPinBandBackoff() {
        VitaBridgeScalePowerManager.setHardwareWatchedAddressesForTest(listOf(scale.address))
        assertTrue(VitaBridgeScalePowerManager.isManagedByHardwareScan(scale))
        assertFalse(VitaBridgeScalePowerManager.isManagedByHardwareScan(band))

        // Scale rests in WAITING_FOR_RECONNECT while band is INITIALIZED
        scale.state = GBDevice.State.WAITING_FOR_RECONNECT
        band.state = GBDevice.State.INITIALIZED
        Mockito.`when`(service.gbDevices).thenReturn(arrayOf(scale, band))

        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        receiver.onReceive(app, Intent(DeviceManager.ACTION_DEVICES_CHANGED))

        assertFalse("Hardware-watched dormant scale must not schedule GB_RECONNECT", isScheduled())
        assertFalse("Global backoff must stay reset while only dormant scale is waiting", isBackingOff())
        assertEquals(Int.MAX_VALUE, currentDelay())
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())

        // Now when the band disconnects, its FIRST retry uses its normal short delay (not 64s!)
        band.state = GBDevice.State.WAITING_FOR_RECONNECT
        receiver.onReceive(app, Intent(DeviceManager.ACTION_DEVICES_CHANGED))

        assertTrue(isScheduled())
        assertTrue(isBackingOff())
        val expectedInitialDelay = band.deviceCoordinator.reconnectionDelay
        assertEquals(expectedInitialDelay * 2, currentDelay())
        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)

        // Once the band reconnects and initializes, backoff resets and pending alarm is cancelled
        // even though the hardware-watched scale is still WAITING_FOR_RECONNECT.
        band.state = GBDevice.State.INITIALIZED
        receiver.onReceive(app, Intent(DeviceManager.ACTION_DEVICES_CHANGED))

        assertFalse(isScheduled())
        assertFalse(isBackingOff())
        assertEquals(Int.MAX_VALUE, currentDelay())
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())
    }

    @Test
    fun scaleWithoutHardwareWatch_fallsBackToTimedReconnectPolling() {
        // Simulates API < 26 or failed PendingIntent scan registration
        VitaBridgeScalePowerManager.clearHardwareScanWatchState()
        assertFalse(VitaBridgeScalePowerManager.isManagedByHardwareScan(scale))

        scale.state = GBDevice.State.WAITING_FOR_RECONNECT
        band.state = GBDevice.State.INITIALIZED
        Mockito.`when`(service.gbDevices).thenReturn(arrayOf(scale, band))

        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        receiver.onReceive(app, Intent(DeviceManager.ACTION_DEVICES_CHANGED))

        assertTrue("Non-hardware-watched scale must still fall back to GB_RECONNECT", isScheduled())
        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)
    }
}
