package nodomain.freeyourgadget.gadgetbridge.vitabridge

import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * Pure unit tests for chart-device selection: all devices and coordinators are Mockito fakes,
 * so no GBApplication or paired-device state is needed.
 */
class VitaBridgeDeviceCapabilityRouterTest : TestBase() {

    private fun fake(
        name: String,
        kind: DeviceCoordinator.DeviceKind,
        activity: Boolean = false,
        heartRate: Boolean = false,
        connected: Boolean = false,
    ): Pair<GBDevice, DeviceCoordinator> {
        val device = mock(GBDevice::class.java)
        `when`(device.name).thenReturn(name)
        `when`(device.isConnected).thenReturn(connected)
        val coordinator = mock(DeviceCoordinator::class.java)
        `when`(coordinator.supportsDataFetching(device)).thenReturn(activity)
        `when`(coordinator.supportsActivityTracking(device)).thenReturn(activity)
        `when`(coordinator.supportsHeartRateMeasurement(device)).thenReturn(heartRate)
        `when`(coordinator.supportsHrvMeasurement(device)).thenReturn(activity)
        `when`(coordinator.supportsSpo2(device)).thenReturn(activity)
        `when`(coordinator.supportsSleepMeasurement(device)).thenReturn(activity)
        `when`(coordinator.supportsStressMeasurement(device)).thenReturn(activity)
        `when`(coordinator.getDeviceKind(device)).thenReturn(kind)
        return device to coordinator
    }

    private fun router(fakes: List<Pair<GBDevice, DeviceCoordinator>>, cardId: TodayCardId): GBDevice? {
        val providers = fakes.toMap()
        return VitaBridgeDeviceCapabilityRouter.selectChartDevice(
            fakes.map { it.first }, cardId,
        ) { providers[it] }
    }

    @Test
    fun scaleFirstAndBandSecondPicksBand() {
        val scale = fake("scale", DeviceCoordinator.DeviceKind.SCALE, connected = true)
        val band = fake("band", DeviceCoordinator.DeviceKind.FITNESS_BAND, activity = true, connected = true)
        assertSame(band.first, router(listOf(scale, band), TodayCardId.STEPS))
    }

    @Test
    fun disconnectedBandAndConnectedWatchPicksConnectedWatch() {
        val band = fake("band", DeviceCoordinator.DeviceKind.FITNESS_BAND, activity = true)
        val watch = fake("watch", DeviceCoordinator.DeviceKind.WATCH, activity = true, connected = true)
        assertSame(watch.first, router(listOf(band, watch), TodayCardId.SLEEP))
    }

    @Test
    fun onlyScalePairedReturnsNull() {
        val scale = fake("scale", DeviceCoordinator.DeviceKind.SCALE, connected = true)
        assertNull(router(listOf(scale), TodayCardId.STEPS))
    }

    @Test
    fun emptyDeviceListReturnsNull() {
        assertNull(router(emptyList(), TodayCardId.HR))
    }

    @Test
    fun hrOnlyDeviceIsEligibleForHrCard() {
        val scale = fake("scale", DeviceCoordinator.DeviceKind.SCALE, connected = true)
        val hrStrap = fake(
            "hr strap", DeviceCoordinator.DeviceKind.CHEST_STRAP,
            activity = false, heartRate = true, connected = true,
        )
        assertSame(hrStrap.first, router(listOf(scale, hrStrap), TodayCardId.HR))
    }

    @Test
    fun connectedWinsEvenWhenDisconnectedDeviceHasWearableKind() {
        val band = fake("band", DeviceCoordinator.DeviceKind.FITNESS_BAND, activity = true, connected = false)
        val clock = fake("clock", DeviceCoordinator.DeviceKind.SMART_DISPLAY, activity = true, connected = true)
        assertEquals(clock.first, router(listOf(band, clock), TodayCardId.STEPS))
    }

    @Test
    fun sameRankingPreservesOriginalListOrder() {
        val first = fake("first", DeviceCoordinator.DeviceKind.WATCH, activity = true, connected = true)
        val second = fake("second", DeviceCoordinator.DeviceKind.WATCH, activity = true, connected = true)
        assertSame(first.first, router(listOf(first, second), TodayCardId.STEPS))
        assertSame(second.first, router(listOf(second, first), TodayCardId.STEPS))
    }
}
