package nodomain.freeyourgadget.gadgetbridge.vitabridge

import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId

/**
 * Brand-neutral selection of the device used by the upstream activity charts.
 *
 * Selection is based purely on the capabilities exposed by [DeviceCoordinator] and on generic
 * device state (connection, [DeviceCoordinator.DeviceKind]); no brand or coordinator subtype is
 * hard-coded. The coordinator is supplied via [coordinatorProvider] so this class is pure and
 * unit-testable without `GBApplication`.
 */
object VitaBridgeDeviceCapabilityRouter {

    /**
     * Returns the best paired device for [cardId]'s upstream charts, or null when no paired
     * device supports them. Ties are broken in the original [devices] order.
     */
    @JvmStatic
    fun selectChartDevice(
        devices: List<GBDevice>,
        cardId: TodayCardId,
        coordinatorProvider: (GBDevice) -> DeviceCoordinator?,
    ): GBDevice? {
        data class Candidate(val index: Int, val device: GBDevice, val wearable: Boolean)

        val candidates = devices.mapIndexedNotNull { index, device ->
            val coordinator = coordinatorProvider(device) ?: return@mapIndexedNotNull null
            if (!supportsCard(coordinator, device, cardId)) return@mapIndexedNotNull null
            Candidate(index, device, wearableRank(coordinator, device))
        }
        return candidates
            .minWithOrNull(
                compareByDescending<Candidate> { it.device.isConnected }
                    .thenByDescending { it.wearable }
                    .thenBy { it.index },
            )
            ?.device
    }

    private fun wearableRank(coordinator: DeviceCoordinator, device: GBDevice): Boolean =
        when (coordinator.getDeviceKind(device)) {
            DeviceCoordinator.DeviceKind.WATCH,
            DeviceCoordinator.DeviceKind.FITNESS_BAND,
            DeviceCoordinator.DeviceKind.SMART_CLOCK,
            DeviceCoordinator.DeviceKind.RING,
            -> true

            else -> false
        }

    private fun supportsCard(coordinator: DeviceCoordinator, device: GBDevice, cardId: TodayCardId): Boolean {
        // "supportsActivityDataFetching()" does not exist on DeviceCoordinator; the generic
        // equivalents are data fetching (constant tracking) and activity tracking (charts).
        val activity = coordinator.supportsDataFetching(device) || coordinator.supportsActivityTracking(device)
        return when (cardId) {
            TodayCardId.HR -> activity || coordinator.supportsHeartRateMeasurement(device)
            TodayCardId.HRV -> activity || coordinator.supportsHrvMeasurement(device)
            TodayCardId.SPO2 -> activity || coordinator.supportsSpo2(device)
            TodayCardId.SLEEP -> activity || coordinator.supportsSleepMeasurement(device)
            TodayCardId.STRESS -> activity || coordinator.supportsStressMeasurement(device)
            else -> activity
        }
    }
}
