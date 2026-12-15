package nodomain.freeyourgadget.gadgetbridge.devices

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Answers
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class DeviceCoordinatorRealtimeHrModeTest {
    private val device = GBDevice("00:00:00:00:00:00", "Test", "Test", null, DeviceType.TEST)

    private fun coordinator(supportsRealtimeData: Boolean, supportsHeartRate: Boolean): DeviceCoordinator =
        mock(DeviceCoordinator::class.java, Answers.CALLS_REAL_METHODS).apply {
            `when`(supportsRealtimeData(device)).thenReturn(supportsRealtimeData)
            `when`(supportsHeartRateMeasurement(device)).thenReturn(supportsHeartRate)
        }

    @Test
    fun realtimeAndHeartRateSupported_returnsContinuousStream() {
        val coordinator = coordinator(supportsRealtimeData = true, supportsHeartRate = true)

        assertEquals(RealtimeHeartRateMode.CONTINUOUS_STREAM, coordinator.getRealtimeHeartRateMode(device))
    }

    @Test
    fun heartRateOnlyWithoutRealtimeData_returnsUnsupported() {
        val coordinator = coordinator(supportsRealtimeData = false, supportsHeartRate = true)

        assertEquals(RealtimeHeartRateMode.UNSUPPORTED, coordinator.getRealtimeHeartRateMode(device))
    }

    @Test
    fun customCoordinatorCanOverrideOneShot() {
        val coordinator = object : DeviceCoordinator by coordinator(supportsRealtimeData = false, supportsHeartRate = true) {
            override fun getRealtimeHeartRateMode(device: GBDevice): RealtimeHeartRateMode =
                RealtimeHeartRateMode.ONE_SHOT
        }

        assertEquals(RealtimeHeartRateMode.ONE_SHOT, coordinator.getRealtimeHeartRateMode(device))
    }

    @Test
    fun realtimeOnly_returnsUnsupported() {
        val coordinator = coordinator(supportsRealtimeData = true, supportsHeartRate = false)

        assertEquals(RealtimeHeartRateMode.UNSUPPORTED, coordinator.getRealtimeHeartRateMode(device))
    }

    @Test
    fun neitherSupported_returnsUnsupported() {
        val coordinator = coordinator(supportsRealtimeData = false, supportsHeartRate = false)

        assertEquals(RealtimeHeartRateMode.UNSUPPORTED, coordinator.getRealtimeHeartRateMode(device))
    }

    @Test
    fun customCoordinatorCanOverrideDeviceManaged() {
        val coordinator = object : DeviceCoordinator by coordinator(supportsRealtimeData = true, supportsHeartRate = true) {
            override fun getRealtimeHeartRateMode(device: GBDevice): RealtimeHeartRateMode =
                RealtimeHeartRateMode.DEVICE_MANAGED
        }

        assertEquals(RealtimeHeartRateMode.DEVICE_MANAGED, coordinator.getRealtimeHeartRateMode(device))
    }
}
