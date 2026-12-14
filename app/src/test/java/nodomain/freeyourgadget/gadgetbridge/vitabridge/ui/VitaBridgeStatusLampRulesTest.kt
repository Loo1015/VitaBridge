package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure-JVM coverage for every unified status-lamp resolver. Each case here corresponds to a real
 * screen decision, so a regression in the rules fails this test instead of silently turning a lamp
 * green on one tab and grey on another.
 */
class VitaBridgeStatusLampRulesTest {

    private val R = VitaBridgeStatusLampRules

    // ---- 1. Single data outlet (Devices tab Webhook / JSONL rows) -------------------------------

    @Test
    fun singleOutletCoversAllFourStates() {
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.OFF),
            R.resolveSingleOutlet(enabled = false, targetConfigured = false, needsAttention = false),
        )
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.OFF),
            R.resolveSingleOutlet(enabled = false, targetConfigured = true, needsAttention = true),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.UNCONFIGURED),
            R.resolveSingleOutlet(enabled = true, targetConfigured = false, needsAttention = false),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.ATTENTION),
            R.resolveSingleOutlet(enabled = true, targetConfigured = true, needsAttention = true),
        )
        assertEquals(
            LampDecision(LampState.OK, LampLabel.NORMAL),
            R.resolveSingleOutlet(enabled = true, targetConfigured = true, needsAttention = false),
        )
    }

    // ---- 2. Settings outlets summary -----------------------------------------------------------

    @Test
    fun outletsSummaryIsGreyWhenEverythingIsOff() {
        val decision = R.resolveOutletsSummary(
            webhookEnabled = false, webhookConfigured = false,
            safEnabled = false, safConfigured = false,
            actionNeededCount = 0,
        )
        assertEquals(LampState.OFF, decision.state)
        assertEquals(LampLabel.DISABLED, decision.label)
    }

    @Test
    fun outletsSummaryWarnsWhenEnabledButBlank() {
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.UNCONFIGURED),
            R.resolveOutletsSummary(
                webhookEnabled = true, webhookConfigured = false,
                safEnabled = false, safConfigured = false,
                actionNeededCount = 0,
            ),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.UNCONFIGURED),
            R.resolveOutletsSummary(
                webhookEnabled = false, webhookConfigured = false,
                safEnabled = true, safConfigured = false,
                actionNeededCount = 0,
            ),
        )
    }

    @Test
    fun outletsSummaryWarnsWhenActiveButFailing() {
        val decision = R.resolveOutletsSummary(
            webhookEnabled = true, webhookConfigured = true,
            safEnabled = true, safConfigured = true,
            actionNeededCount = 2,
        )
        assertEquals(LampDecision(LampState.WARN, LampLabel.WARNING, count = 2), decision)
    }

    @Test
    fun outletsSummaryIsGreenOnlyWhenAnOutletIsActiveAndHealthy() {
        assertEquals(
            LampDecision(LampState.OK, LampLabel.ENABLED),
            R.resolveOutletsSummary(
                webhookEnabled = true, webhookConfigured = true,
                safEnabled = false, safConfigured = false,
                actionNeededCount = 0,
            ),
        )
        assertEquals(
            LampDecision(LampState.OK, LampLabel.ENABLED),
            R.resolveOutletsSummary(
                webhookEnabled = false, webhookConfigured = false,
                safEnabled = true, safConfigured = true,
                actionNeededCount = 0,
            ),
        )
        // Enabled + configured but disabled counterpart must not degrade the healthy one.
        assertEquals(
            LampState.OK,
            R.resolveOutletsSummary(
                webhookEnabled = true, webhookConfigured = true,
                safEnabled = false, safConfigured = true,
                actionNeededCount = 0,
            ).state,
        )
    }

    // ---- 3. Today bottom bridge card -----------------------------------------------------------

    @Test
    fun todayBridgeNeverShowsGreenWithPairedDeviceAndBothOutletsOff() {
        val decision = R.resolveTodayBridge(
            hasDevices = true, webhookActive = false, safActive = false,
            warnCount = 0, hasUnconfiguredEnabledOutlet = false,
        )
        assertEquals(LampState.OFF, decision.state)
        assertEquals(LampLabel.OUTLETS_OFF, decision.label)
    }

    @Test
    fun todayBridgeSetupPendingOnlyWithoutDevicesAndOutlets() {
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.SETUP_PENDING),
            R.resolveTodayBridge(
                hasDevices = false, webhookActive = false, safActive = false,
                warnCount = 0, hasUnconfiguredEnabledOutlet = false,
            ),
        )
    }

    @Test
    fun todayBridgePrioritisesWarningsThenUnconfiguredThenSync() {
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.ATTENTION, count = 1),
            R.resolveTodayBridge(
                hasDevices = true, webhookActive = true, safActive = false,
                warnCount = 1, hasUnconfiguredEnabledOutlet = true,
            ),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.UNCONFIGURED),
            R.resolveTodayBridge(
                hasDevices = true, webhookActive = false, safActive = false,
                warnCount = 0, hasUnconfiguredEnabledOutlet = true,
            ),
        )
        assertEquals(
            LampDecision(LampState.OK, LampLabel.SYNC_OK),
            R.resolveTodayBridge(
                hasDevices = true, webhookActive = true, safActive = false,
                warnCount = 0, hasUnconfiguredEnabledOutlet = false,
            ),
        )
        assertEquals(
            LampState.OK,
            R.resolveTodayBridge(
                hasDevices = false, webhookActive = false, safActive = true,
                warnCount = 0, hasUnconfiguredEnabledOutlet = false,
            ).state,
        )
    }

    // ---- 4. Keep-Alive -------------------------------------------------------------------------

    @Test
    fun keepAliveManualPendingIsWarnNotOk() {
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.MANUAL_PENDING, count = 2),
            R.resolveKeepAlive(autoPendingCount = 0, manualPendingCount = 2),
        )
    }

    @Test
    fun keepAlivePrioritisesAutoPendingAndCountsIt() {
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.AUTO_PENDING, count = 1),
            R.resolveKeepAlive(autoPendingCount = 1, manualPendingCount = 2),
        )
    }

    @Test
    fun keepAliveAllReadyOnlyWhenBothAreClear() {
        assertEquals(
            LampDecision(LampState.OK, LampLabel.ALL_READY),
            R.resolveKeepAlive(autoPendingCount = 0, manualPendingCount = 0),
        )
    }

    // ---- 5. Notification forwarding ------------------------------------------------------------

    @Test
    fun notificationForwardCoversAllFourStates() {
        assertEquals(
            LampDecision(LampState.OK, LampLabel.RUNNING),
            R.resolveNotificationForward(listenerGranted = true, listenerBound = true, hasPairedWearables = true),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.RECONNECT),
            R.resolveNotificationForward(listenerGranted = true, listenerBound = false, hasPairedWearables = true),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.ENABLE),
            R.resolveNotificationForward(listenerGranted = false, listenerBound = false, hasPairedWearables = true),
        )
        // Ungranted with a stale "bound" flag must still be a problem, never RUNNING.
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.ENABLE),
            R.resolveNotificationForward(listenerGranted = false, listenerBound = true, hasPairedWearables = true),
        )
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.ENABLE),
            R.resolveNotificationForward(listenerGranted = false, listenerBound = false, hasPairedWearables = false),
        )
    }

    // ---- 6. Health Connect ---------------------------------------------------------------------

    @Test
    fun healthConnectCoversUnavailableNonePartialAndFull() {
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.UNAVAILABLE),
            R.resolveHealthConnect(grantedCount = -1, totalCount = 7),
        )
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.NOT_GRANTED),
            R.resolveHealthConnect(grantedCount = 0, totalCount = 7),
        )
        assertEquals(
            LampDecision(LampState.ACTIVE, LampLabel.PARTIAL, count = 3, total = 7),
            R.resolveHealthConnect(grantedCount = 3, totalCount = 7),
        )
        assertEquals(
            LampDecision(LampState.OK, LampLabel.ALL_GRANTED, count = 7, total = 7),
            R.resolveHealthConnect(grantedCount = 7, totalCount = 7),
        )
    }

    @Test
    fun healthConnectWithUnknownTotalDoesNotClaimFullGrant() {
        assertEquals(LampState.OFF, R.resolveHealthConnect(grantedCount = 0, totalCount = 0).state)
        assertEquals(LampState.OFF, R.resolveHealthConnect(grantedCount = 3, totalCount = 0).state)
    }

    // ---- 7. Wearable & scale ------------------------------------------------------------------

    @Test
    fun wearableStatesArePriorityOrdered() {
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.YIELDED_TO_VENDOR),
            R.resolveWearable(true, true, true, true, isYielded = true),
        )
        assertEquals(LampState.ACTIVE, R.resolveWearable(true, true, true, true).state)
        assertEquals(LampLabel.SYNCING, R.resolveWearable(true, false, false, false).label)
        assertEquals(LampState.OK, R.resolveWearable(false, true, true, false).state)
        assertEquals(LampLabel.ONLINE, R.resolveWearable(false, true, false, false).label)
        assertEquals(LampLabel.CONNECTING, R.resolveWearable(false, false, true, true).label)
        assertEquals(LampLabel.WAITING_RECONNECT, R.resolveWearable(false, false, false, true).label)
        assertEquals(LampDecision(LampState.OFF, LampLabel.OFFLINE), R.resolveWearable(false, false, false, false))
    }

    @Test
    fun scaleStatesArePriorityOrdered() {
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.YIELDED_TO_VENDOR),
            R.resolveScale(
                isBusy = true,
                isConnecting = true,
                isInitialized = true,
                temporarilyAwake = true,
                needsWake = true,
                isYielded = true,
            ),
        )
        assertEquals(
            LampDecision(LampState.ACTIVE, LampLabel.MEASURING),
            R.resolveScale(isBusy = true, isConnecting = true, isInitialized = true, temporarilyAwake = true, needsWake = true),
        )
        assertEquals(
            LampLabel.CONNECTING,
            R.resolveScale(false, true, true, true, true).label,
        )
        assertEquals(
            LampDecision(LampState.OK, LampLabel.WAITING_WEIGH_IN),
            R.resolveScale(false, false, true, true, true),
        )
        assertEquals(
            LampDecision(LampState.ACTIVE, LampLabel.LISTENING),
            R.resolveScale(false, false, false, true, true),
        )
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.SLEEPING),
            R.resolveScale(false, false, false, false, true),
        )
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.WAITING_WEIGH_IN),
            R.resolveScale(false, false, false, false, false),
        )
    }

    // ---- 8. Today metric cards -----------------------------------------------------------------

    @Test
    fun todayMetricIsGreyForZeroOrMissingData() {
        assertEquals(LampState.OFF, R.resolveTodayMetric(hasData = false, valuePositive = false, goalReached = false, hasGoal = true))
        assertEquals(LampState.OFF, R.resolveTodayMetric(hasData = true, valuePositive = false, goalReached = true, hasGoal = true))
        assertEquals(LampState.OFF, R.resolveTodayMetric(hasData = false, valuePositive = true, goalReached = true, hasGoal = false))
    }

    @Test
    fun todayMetricTracksGoalProgress() {
        assertEquals(
            LampState.ACTIVE,
            R.resolveTodayMetric(hasData = true, valuePositive = true, goalReached = false, hasGoal = true),
        )
        assertEquals(
            LampState.OK,
            R.resolveTodayMetric(hasData = true, valuePositive = true, goalReached = true, hasGoal = true),
        )
    }

    @Test
    fun todayMetricCategoryDrivesGoalLessPositiveValues() {
        assertEquals(
            LampState.ACTIVE,
            R.resolveTodayMetric(
                hasData = true, valuePositive = true, goalReached = false, hasGoal = false,
                category = MetricCategory.CUMULATIVE,
            ),
        )
        assertEquals(
            LampState.OK,
            R.resolveTodayMetric(
                hasData = true, valuePositive = true, goalReached = false, hasGoal = false,
                category = MetricCategory.MEASUREMENT,
            ),
        )
    }

    // ---- 9. Workout external HR link -----------------------------------------------------------

    @Test
    fun workoutLinkIsActiveOnlyWhenLinkedOrWithSeries() {
        assertEquals(LampState.ACTIVE, R.resolveWorkoutLink(hrLinkedByTimeWindow = true, hasExternalHrSeries = false))
        assertEquals(LampState.ACTIVE, R.resolveWorkoutLink(hrLinkedByTimeWindow = false, hasExternalHrSeries = true))
        assertEquals(LampState.OFF, R.resolveWorkoutLink(hrLinkedByTimeWindow = false, hasExternalHrSeries = false))
    }

    // ---- Collapsed label/state coverage --------------------------------------------------------

    @Test
    fun everyLabelIsReachableThroughSomeResolver() {
        val reachable = buildSet {
            add(R.resolveSingleOutlet(false, false, false).label)
            add(R.resolveSingleOutlet(true, false, false).label)
            add(R.resolveSingleOutlet(true, true, true).label)
            add(R.resolveSingleOutlet(true, true, false).label)
            add(R.resolveOutletsSummary(false, false, false, false, 0).label)
            add(R.resolveOutletsSummary(true, true, false, false, 0).label)
            add(R.resolveOutletsSummary(false, false, false, false, 1).label)
            add(R.resolveTodayBridge(true, false, false, 0, false).label)
            add(R.resolveTodayBridge(true, false, false, 1, false).label)
            add(R.resolveTodayBridge(false, false, false, 0, false).label)
            add(R.resolveTodayBridge(true, true, false, 0, false).label)
            add(R.resolveKeepAlive(1, 0).label)
            add(R.resolveKeepAlive(0, 1).label)
            add(R.resolveKeepAlive(0, 0).label)
            add(R.resolveNotificationForward(true, true, false).label)
            add(R.resolveNotificationForward(true, false, false).label)
            add(R.resolveNotificationForward(false, false, true).label)
            add(R.resolveHealthConnect(-1, 7).label)
            add(R.resolveHealthConnect(0, 7).label)
            add(R.resolveHealthConnect(3, 7).label)
            add(R.resolveHealthConnect(7, 7).label)
            add(R.resolveWearable(false, false, false, false, isYielded = true).label)
            add(R.resolveWearable(true, false, false, false).label)
            add(R.resolveWearable(false, true, false, false).label)
            add(R.resolveWearable(false, false, true, false).label)
            add(R.resolveWearable(false, false, false, true).label)
            add(R.resolveWearable(false, false, false, false).label)
            add(R.resolveScale(true, false, false, false, false).label)
            add(R.resolveScale(false, false, true, false, false).label)
            add(R.resolveScale(false, false, false, true, false).label)
            add(R.resolveScale(false, false, false, false, true).label)
            add(R.resolveScale(false, false, false, false, false).label)
        }
        // ENABLE is reused for both the warn and the grey branch, so every label is covered.
        assertEquals(LampLabel.entries.toSet(), reachable)
    }

    @Test
    fun lampStatesAreExactlyTheFourViewKinds() {
        // VitaBridgeStatusLampView.Kind mirrors these; the binding layer maps them 1:1.
        assertEquals(
            listOf("ACTIVE", "OFF", "OK", "WARN"),
            LampState.entries.map { it.name }.sorted(),
        )
    }
}
