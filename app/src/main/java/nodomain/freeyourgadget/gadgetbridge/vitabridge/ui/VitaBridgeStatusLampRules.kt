/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

/**
 * Pure, Android-free status lamp rules.
 *
 * Every VitaBridge status lamp (Today bridge, Devices outlets, Settings summaries, Keep-Alive,
 * notification forwarding, Health Connect, wearable/scale rows, Today metric cards and workout
 * HR links) resolves through this object so the same inputs can never produce different colours
 * on different screens. Keeping the module free of `Context`/`View` lets its rules run under
 * plain JVM JUnit without Robolectric; [LampState.toViewKind] and [LampDecision.text] in
 * `VitaBridgeStatusLampBindings.kt` translate to the Android view layer.
 */
enum class LampState { OK, WARN, ACTIVE, OFF }

/** Concise, screen-agnostic label identity mapped to a localized string in the UI layer. */
enum class LampLabel {
    OFF,
    UNCONFIGURED,
    ATTENTION,
    NORMAL,
    WARNING,
    ENABLED,
    DISABLED,
    SYNC_OK,
    OUTLETS_OFF,
    SETUP_PENDING,
    AUTO_PENDING,
    MANUAL_PENDING,
    ALL_READY,
    RUNNING,
    RECONNECT,
    ENABLE,
    UNAVAILABLE,
    NOT_GRANTED,
    PARTIAL,
    ALL_GRANTED,
    SYNCING,
    ONLINE,
    CONNECTING,
    WAITING_RECONNECT,
    OFFLINE,
    MEASURING,
    WAITING_WEIGH_IN,
    LISTENING,
    SLEEPING,
    YIELDED_TO_VENDOR,
}

/**
 * A resolved lamp: colour state plus the label identity and, for count-bearing labels,
 * the pending/authorized counts.
 */
data class LampDecision(
    val state: LampState,
    val label: LampLabel,
    val count: Int = 0,
    val total: Int = 0,
)

/** How a Today metric behaves when it has no goal: cumulative values stay ACTIVE, measurements go OK. */
enum class MetricCategory { MEASUREMENT, CUMULATIVE }

internal object VitaBridgeStatusLampRules {

    // ---- 1. Single data outlet (Devices tab Webhook / JSONL rows) -------------------------------

    fun resolveSingleOutlet(
        enabled: Boolean,
        targetConfigured: Boolean,
        needsAttention: Boolean,
    ): LampDecision = when {
        !enabled -> LampDecision(LampState.OFF, LampLabel.OFF)
        !targetConfigured -> LampDecision(LampState.WARN, LampLabel.UNCONFIGURED)
        needsAttention -> LampDecision(LampState.WARN, LampLabel.ATTENTION)
        else -> LampDecision(LampState.OK, LampLabel.NORMAL)
    }

    // ---- 2. Settings outlets summary -----------------------------------------------------------

    fun resolveOutletsSummary(
        webhookEnabled: Boolean,
        webhookConfigured: Boolean,
        safEnabled: Boolean,
        safConfigured: Boolean,
        actionNeededCount: Int,
        cloudEnabled: Boolean = false,
        cloudConfigured: Boolean = false,
    ): LampDecision = when {
        actionNeededCount > 0 -> LampDecision(LampState.WARN, LampLabel.WARNING, count = actionNeededCount)
        (webhookEnabled && !webhookConfigured) ||
            (safEnabled && !safConfigured) ||
            (cloudEnabled && !cloudConfigured) ->
            LampDecision(LampState.WARN, LampLabel.UNCONFIGURED)
        (webhookEnabled && webhookConfigured) ||
            (safEnabled && safConfigured) ||
            (cloudEnabled && cloudConfigured) ->
            LampDecision(LampState.OK, LampLabel.ENABLED)
        else -> LampDecision(LampState.OFF, LampLabel.DISABLED)
    }

    // ---- 3. Today bottom bridge card -----------------------------------------------------------

    fun resolveTodayBridge(
        hasDevices: Boolean,
        webhookActive: Boolean,
        safActive: Boolean,
        warnCount: Int,
        hasUnconfiguredEnabledOutlet: Boolean,
        cloudActive: Boolean = false,
    ): LampDecision = when {
        warnCount > 0 -> LampDecision(LampState.WARN, LampLabel.ATTENTION, count = warnCount)
        hasUnconfiguredEnabledOutlet -> LampDecision(LampState.WARN, LampLabel.UNCONFIGURED)
        webhookActive || safActive || cloudActive -> LampDecision(LampState.OK, LampLabel.SYNC_OK)
        hasDevices -> LampDecision(LampState.OFF, LampLabel.OUTLETS_OFF)
        else -> LampDecision(LampState.OFF, LampLabel.SETUP_PENDING)
    }

    // ---- 4. Keep-Alive checks (activity header + Settings row share this) -----------------------

    fun resolveKeepAlive(
        autoPendingCount: Int,
        manualPendingCount: Int,
    ): LampDecision = when {
        autoPendingCount > 0 -> LampDecision(LampState.WARN, LampLabel.AUTO_PENDING, count = autoPendingCount)
        manualPendingCount > 0 -> LampDecision(LampState.WARN, LampLabel.MANUAL_PENDING, count = manualPendingCount)
        else -> LampDecision(LampState.OK, LampLabel.ALL_READY)
    }

    // ---- 5. Settings notification forwarding ---------------------------------------------------

    fun resolveNotificationForward(
        listenerGranted: Boolean,
        listenerBound: Boolean,
        hasPairedWearables: Boolean,
    ): LampDecision = when {
        // "Bound" is meaningless without the permission; never let that pair read as RUNNING.
        listenerGranted && listenerBound -> LampDecision(LampState.OK, LampLabel.RUNNING)
        listenerGranted -> LampDecision(LampState.WARN, LampLabel.RECONNECT)
        hasPairedWearables -> LampDecision(LampState.WARN, LampLabel.ENABLE)
        else -> LampDecision(LampState.OFF, LampLabel.ENABLE)
    }

    // ---- 6. Settings Health Connect row --------------------------------------------------------

    fun resolveHealthConnect(grantedCount: Int, totalCount: Int): LampDecision = when {
        grantedCount < 0 -> LampDecision(LampState.OFF, LampLabel.UNAVAILABLE)
        grantedCount == 0 -> LampDecision(LampState.OFF, LampLabel.NOT_GRANTED)
        totalCount > 0 && grantedCount >= totalCount ->
            LampDecision(LampState.OK, LampLabel.ALL_GRANTED, totalCount, totalCount)
        totalCount > 0 && grantedCount in 1 until totalCount ->
            LampDecision(LampState.ACTIVE, LampLabel.PARTIAL, grantedCount, totalCount)
        else -> LampDecision(LampState.OFF, LampLabel.NOT_GRANTED)
    }

    // ---- 7. Wearable & scale rows (Devices tab + Watchface Center) ------------------------------

    fun resolveWearable(
        isBusy: Boolean,
        isInitialized: Boolean,
        isConnecting: Boolean,
        isWaitingReconnect: Boolean,
        isYielded: Boolean = false,
    ): LampDecision = when {
        isYielded -> LampDecision(LampState.WARN, LampLabel.YIELDED_TO_VENDOR)
        isBusy -> LampDecision(LampState.ACTIVE, LampLabel.SYNCING)
        isInitialized -> LampDecision(LampState.OK, LampLabel.ONLINE)
        isConnecting -> LampDecision(LampState.ACTIVE, LampLabel.CONNECTING)
        isWaitingReconnect -> LampDecision(LampState.ACTIVE, LampLabel.WAITING_RECONNECT)
        else -> LampDecision(LampState.OFF, LampLabel.OFFLINE)
    }

    fun resolveScale(
        isBusy: Boolean,
        isConnecting: Boolean,
        isInitialized: Boolean,
        temporarilyAwake: Boolean,
        needsWake: Boolean,
        isYielded: Boolean = false,
    ): LampDecision = when {
        isYielded -> LampDecision(LampState.WARN, LampLabel.YIELDED_TO_VENDOR)
        isBusy -> LampDecision(LampState.ACTIVE, LampLabel.MEASURING)
        isConnecting -> LampDecision(LampState.ACTIVE, LampLabel.CONNECTING)
        isInitialized -> LampDecision(LampState.OK, LampLabel.WAITING_WEIGH_IN)
        temporarilyAwake -> LampDecision(LampState.ACTIVE, LampLabel.LISTENING)
        needsWake -> LampDecision(LampState.OFF, LampLabel.SLEEPING)
        else -> LampDecision(LampState.OFF, LampLabel.WAITING_WEIGH_IN)
    }

    // ---- 8. Today metric cards -----------------------------------------------------------------

    fun resolveTodayMetric(
        hasData: Boolean,
        valuePositive: Boolean,
        goalReached: Boolean,
        hasGoal: Boolean,
        category: MetricCategory = MetricCategory.MEASUREMENT,
    ): LampState = when {
        !hasData || !valuePositive -> LampState.OFF
        hasGoal && goalReached -> LampState.OK
        hasGoal -> LampState.ACTIVE
        category == MetricCategory.CUMULATIVE -> LampState.ACTIVE
        else -> LampState.OK
    }

    // ---- 9. Workout external HR link -----------------------------------------------------------

    fun resolveWorkoutLink(
        hrLinkedByTimeWindow: Boolean,
        hasExternalHrSeries: Boolean,
    ): LampState = if (hrLinkedByTimeWindow || hasExternalHrSeries) LampState.ACTIVE else LampState.OFF
}
