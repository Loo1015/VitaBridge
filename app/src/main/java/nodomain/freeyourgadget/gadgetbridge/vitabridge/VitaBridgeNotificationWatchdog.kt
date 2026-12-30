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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import nodomain.freeyourgadget.gadgetbridge.externalevents.NotificationListener
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.CompiledNotificationAppConfig
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import org.slf4j.LoggerFactory
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Encapsulates VitaBridge's cross-ROM NotificationListener self-healing watchdog and
 * notification filtering/parsing improvements with minimal intrusion into upstream
 * [NotificationListener].
 */
object VitaBridgeNotificationWatchdog {

    private val LOG = LoggerFactory.getLogger(VitaBridgeNotificationWatchdog::class.java)

    private const val REBIND_COOLDOWN_MS = 15_000L
    private const val DISCONNECT_REBIND_DELAY_MS = 3_000L
    private const val AUTO_REVIVE_COOLDOWN_MS = 60_000L
    const val STUCK_CONNECTING_RECOVERY_MS = 90_000L
    private const val MAX_INBOX_LINES = 5
    private const val GROUP_KEY_SILENT = "silent"

    private val listenerConnected = MutableStateFlow(false)
    internal val listenerBinding = listenerConnected.asStateFlow()
    private val lastConnectedAtMs = AtomicLong(0L)
    private val lastDisconnectedAtMs = AtomicLong(0L)
    private val lastRebindRequestAtMs = AtomicLong(0L)
    private val lastKnownInterruptionFilter = AtomicInteger(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
    private val blockedByQuietHours = AtomicBoolean(false)
    private val lastAutoReviveAtMs = ConcurrentHashMap<String, Long>()

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var pendingDisconnectRebind: Runnable? = null
    @VisibleForTesting
    internal var rebindInvoker: (ComponentName) -> Unit = { component ->
        NotificationListenerService.requestRebind(component)
    }

    /**
     * Domestic OEM phone dialer / in-call UI packages that should be excluded from VoIP call
     * classification so cellular calls are not forwarded twice alongside PhoneCallReceiver.
     */
    private val DOMESTIC_PHONE_CALL_APPS = setOf(
        "com.hihonor.contacts",
        "com.hihonor.incallui",
        "com.huawei.contacts",
        "com.huawei.incallui",
        "com.oplus.dialer",
        "com.coloros.dialer",
        "com.vivo.dialer",
        "com.miui.voip",
        "com.samsung.android.dialer",
    )

    /**
     * Domestic IM/VoIP apps that put the caller's name in EXTRA_TITLE and a generic prompt
     * (e.g. "邀请你语音通话") in EXTRA_TEXT.
     */
    private val DOMESTIC_VOIP_USE_TITLE_APPS = setOf(
        "com.tencent.mm",
        "com.tencent.mobileqq",
        "com.tencent.tim",
        "com.tencent.wework",
        "com.alibaba.android.rimet",
        "com.ss.android.lark",
    )

    /**
     * Domestic OEM SMS packages that should be recognized as SMS apps alongside AOSP/Google SMS.
     */
    @JvmField
    val DOMESTIC_SMS_APPS: Set<String> = setOf(
        "com.hihonor.mms",
        "com.huawei.mms",
        "com.oplus.mms",
        "com.coloros.mms",
        "com.oneplus.mms",
        "com.vivo.mms",
        "com.samsung.android.messaging",
    )

    @JvmStatic
    fun onListenerConnected() {
        onListenerConnected(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
    }

    @JvmStatic
    fun onListenerConnected(interruptionFilter: Int) {
        listenerConnected.value = true
        lastConnectedAtMs.set(System.currentTimeMillis())
        cancelPendingDisconnectRebind()
        if (filterRestrictivenessRank(interruptionFilter) >= 0) {
            lastKnownInterruptionFilter.set(interruptionFilter)
        }
        LOG.info("NotificationListener connected (live binding active, interruptionFilter={})", interruptionFilter)
    }

    @JvmStatic
    fun onInterruptionFilterChanged(interruptionFilter: Int) {
        lastKnownInterruptionFilter.set(interruptionFilter)
        LOG.info("NotificationListener interruption filter changed: {}", interruptionFilter)
    }

    @JvmStatic
    fun onListenerDisconnected(context: Context?) {
        listenerConnected.value = false
        lastDisconnectedAtMs.set(System.currentTimeMillis())
        lastKnownInterruptionFilter.set(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
        LOG.warn("NotificationListener disconnected from system NotificationManagerService")
        val appContext = context?.applicationContext ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && hasNotificationListenerPermission(appContext)) {
            cancelPendingDisconnectRebind()
            val runnable = Runnable {
                if (!isListenerConnected()) {
                    requestRebindIfNeeded(appContext, "listener_disconnected_delay", force = false)
                }
            }
            pendingDisconnectRebind = runnable
            mainHandler.postDelayed(runnable, DISCONNECT_REBIND_DELAY_MS)
        }
    }

    @JvmStatic
    fun onListenerDestroyed() {
        listenerConnected.value = false
        lastKnownInterruptionFilter.set(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
        cancelPendingDisconnectRebind()
    }

    @JvmStatic
    fun zenModeToInterruptionFilter(zenMode: Int): Int = when (zenMode) {
        0 -> NotificationManager.INTERRUPTION_FILTER_ALL
        1 -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
        2 -> NotificationManager.INTERRUPTION_FILTER_NONE
        3 -> NotificationManager.INTERRUPTION_FILTER_ALARMS
        else -> NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    @JvmStatic
    fun isDndActiveFilter(filter: Int): Boolean =
        filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY ||
            filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
            filter == NotificationManager.INTERRUPTION_FILTER_ALARMS

    private fun filterRestrictivenessRank(filter: Int): Int = when (filter) {
        NotificationManager.INTERRUPTION_FILTER_NONE -> 3
        NotificationManager.INTERRUPTION_FILTER_ALARMS -> 2
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> 1
        NotificationManager.INTERRUPTION_FILTER_ALL -> 0
        else -> -1
    }

    @JvmStatic
    @JvmOverloads
    fun resolveEffectiveInterruptionFilter(
        liveListenerFilter: Int,
        managerFilter: Int,
        zenMode: Int,
        cachedListenerFilter: Int = NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
    ): Int {
        var bestLive = NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        var bestRank = -1
        val zenFilter = zenModeToInterruptionFilter(zenMode)
        for (candidate in intArrayOf(liveListenerFilter, managerFilter, zenFilter)) {
            val rank = filterRestrictivenessRank(candidate)
            if (rank > bestRank) {
                bestRank = rank
                bestLive = candidate
            }
        }
        if (bestRank >= 0) {
            return bestLive
        }
        return if (filterRestrictivenessRank(cachedListenerFilter) >= 0) {
            cachedListenerFilter
        } else {
            NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }
    }

    @JvmStatic
    fun isNotificationDndSuppressed(
        rankingMatchesFilter: Boolean?,
        effectiveFilter: Int,
    ): Boolean = rankingMatchesFilter == false || isDndActiveFilter(effectiveFilter)

    @JvmStatic
    @JvmOverloads
    fun resolveCurrentInterruptionFilter(
        context: Context,
        liveListenerFilter: Int = NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
        notificationManager: NotificationManager? = null,
    ): Int {
        val nm = notificationManager
            ?: runCatching { context.getSystemService(NotificationManager::class.java) }.getOrNull()
        val managerFilter = runCatching {
            nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
        val zenMode = runCatching {
            Settings.Global.getInt(context.contentResolver, "zen_mode", -1)
        }.getOrDefault(-1)
        return resolveEffectiveInterruptionFilter(
            liveListenerFilter = liveListenerFilter,
            managerFilter = managerFilter,
            zenMode = zenMode,
            cachedListenerFilter = lastKnownInterruptionFilter.get(),
        )
    }

    @JvmStatic
    fun onBlockedByQuietHours() {
        blockedByQuietHours.set(true)
    }

    @JvmStatic
    fun consumeQuietHoursEnded(context: Context): Boolean {
        if (blockedByQuietHours.compareAndSet(true, false)) {
            LOG.info("Quiet hours ended; triggering NotificationListener recovery check")
            requestRebindIfNeeded(context, "quiet_hours_ended")
            return true
        }
        return false
    }

    @JvmStatic
    fun isEligibleForAutoRevive(
        isConnectable: Boolean,
        isScale: Boolean,
        isYielded: Boolean,
        autoReconnect: Boolean,
        reconnectOnlyToConnected: Boolean,
        inLastDeviceAddresses: Boolean,
        state: GBDevice.State,
    ): Boolean {
        return isConnectable &&
            !isScale &&
            !isYielded &&
            autoReconnect &&
            (!reconnectOnlyToConnected || inLastDeviceAddresses) &&
            (state == GBDevice.State.NOT_CONNECTED || state == GBDevice.State.WAITING_FOR_RECONNECT)
    }

    @JvmStatic
    fun isInProgressConnectingState(state: GBDevice.State): Boolean =
        state == GBDevice.State.CONNECTING ||
            state == GBDevice.State.CONNECTED ||
            state == GBDevice.State.AUTHENTICATING ||
            state == GBDevice.State.INITIALIZING

    @JvmStatic
    fun isEligibleForStuckConnectingRecovery(
        isConnectable: Boolean,
        isScale: Boolean,
        isYielded: Boolean,
        autoReconnect: Boolean,
        reconnectOnlyToConnected: Boolean,
        inLastDeviceAddresses: Boolean,
        state: GBDevice.State,
        connectingDurationMs: Long,
    ): Boolean {
        return isConnectable &&
            !isScale &&
            !isYielded &&
            autoReconnect &&
            (!reconnectOnlyToConnected || inLastDeviceAddresses) &&
            isInProgressConnectingState(state) &&
            connectingDurationMs >= STUCK_CONNECTING_RECOVERY_MS
    }

    @JvmStatic
    @JvmOverloads
    fun shouldAttemptAutoRevive(
        address: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val normalized = address?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (normalized.isEmpty()) {
            return false
        }
        var allowed = false
        lastAutoReviveAtMs.compute(normalized) { _, prev ->
            if (prev == null || nowMs < prev || nowMs - prev >= AUTO_REVIVE_COOLDOWN_MS) {
                allowed = true
                nowMs
            } else {
                prev
            }
        }
        return allowed
    }

    private fun cancelPendingDisconnectRebind() {
        pendingDisconnectRebind?.let {
            runCatching { mainHandler.removeCallbacks(it) }
        }
        pendingDisconnectRebind = null
    }

    @JvmStatic
    fun isListenerConnected(): Boolean = listenerConnected.value

    @JvmStatic
    fun hasNotificationListenerPermission(context: Context): Boolean =
        runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }.getOrDefault(false)

    /**
     * Requests Android to rebind [NotificationListener] when permission is granted but the service
     * is currently unbound (e.g., after an OEM background kill/force-stop).
     *
     * @return true if [NotificationListenerService.requestRebind] was invoked.
     */
    @JvmStatic
    @JvmOverloads
    fun requestRebindIfNeeded(
        context: Context,
        reason: String,
        force: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false
        }
        val appContext = context.applicationContext
        if (!hasNotificationListenerPermission(appContext)) {
            return false
        }
        if (!force && isListenerConnected()) {
            return false
        }
        val lastAttempt = lastRebindRequestAtMs.get()
        if (!force && lastAttempt > 0L && nowMs >= lastAttempt && nowMs - lastAttempt < REBIND_COOLDOWN_MS) {
            LOG.debug("Skipping NotificationListener rebind ({}): within cooldown", reason)
            return false
        }
        if (!lastRebindRequestAtMs.compareAndSet(lastAttempt, nowMs) && !force) {
            return false
        }
        if (force) {
            lastRebindRequestAtMs.set(nowMs)
        }
        return try {
            val component = ComponentName(appContext, NotificationListener::class.java)
            rebindInvoker(component)
            LOG.info("Requested NotificationListener rebind (reason={}, force={})", reason, force)
            true
        } catch (e: Exception) {
            LOG.warn("NotificationListener requestRebind failed (reason={}): {}", reason, e.message)
            false
        }
    }

    /**
     * Determines whether a notification with FLAG_LOCAL_ONLY should be ignored.
     * In VitaBridge UI mode, domestic OEM push proxies (e.g. HMS/Honor PushAgent) tag real
     * notifications such as QQ Mail as LOCAL_ONLY; once the user enables an app in VitaBridge,
     * its notifications are forwarded without requiring an extra per-app LOCAL_ONLY switch.
     */
    @JvmStatic
    fun shouldIgnoreLocalOnly(
        notification: Notification,
        appConfig: CompiledNotificationAppConfig?,
        type: NotificationType?,
    ): Boolean {
        return shouldIgnoreLocalOnly(
            isLocalOnly = NotificationCompat.getLocalOnly(notification),
            forwardLocalOnly = appConfig?.config?.forwardLocalOnly == true,
            type = type,
            vitaBridgeUiEnabled = VitaBridgeUiMode.isEnabled(),
        )
    }

    @JvmStatic
    fun shouldIgnoreLocalOnly(
        isLocalOnly: Boolean,
        forwardLocalOnly: Boolean,
        type: NotificationType?,
        vitaBridgeUiEnabled: Boolean,
    ): Boolean {
        if (!isLocalOnly) {
            return false
        }
        if (vitaBridgeUiEnabled) {
            return false
        }
        if (forwardLocalOnly) {
            return false
        }
        return type != NotificationType.WECHAT &&
            type != NotificationType.TELEGRAM &&
            type != NotificationType.OUTLOOK &&
            type != NotificationType.COL_REMINDER &&
            type != NotificationType.SKYPE
    }

    /**
     * Returns true when the notification carries ongoing, foreground-service, or non-clearable flags.
     */
    @JvmStatic
    fun isNonClearableOrOngoingNotification(flags: Int): Boolean =
        (flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_NO_CLEAR)) != 0

    /**
     * Returns true when the notification was explicitly silenced via AndroidX
     * `NotificationCompat.Builder.setSilent(true)` (group key `"silent"` with matching
     * group alert behavior).
     */
    @JvmStatic
    fun isExplicitlySilentNotification(notification: Notification): Boolean =
        isExplicitlySilentNotification(
            group = NotificationCompat.getGroup(notification),
            isGroupSummary = NotificationCompat.isGroupSummary(notification),
            groupAlertBehavior = NotificationCompat.getGroupAlertBehavior(notification),
        )

    @JvmStatic
    fun isExplicitlySilentNotification(
        group: String?,
        isGroupSummary: Boolean,
        groupAlertBehavior: Int,
    ): Boolean {
        if (group != GROUP_KEY_SILENT) {
            return false
        }
        return if (isGroupSummary) {
            groupAlertBehavior == NotificationCompat.GROUP_ALERT_CHILDREN
        } else {
            groupAlertBehavior == NotificationCompat.GROUP_ALERT_SUMMARY
        }
    }

    /**
     * Returns true when the notification carries any displayable text, inbox lines, picture key,
     * or messaging payload. Avoids unparceling bitmaps by checking `containsKey` for `EXTRA_PICTURE`.
     */
    @JvmStatic
    fun hasDisplayableNotificationPayload(notification: Notification?): Boolean {
        if (notification == null) {
            return false
        }
        val extras = NotificationCompat.getExtras(notification) ?: return false
        if (extras.containsKey(NotificationCompat.EXTRA_PICTURE)) {
            return true
        }
        for (key in arrayOf(
            Notification.EXTRA_TITLE,
            Notification.EXTRA_TEXT,
            NotificationCompat.EXTRA_BIG_TEXT,
            NotificationCompat.EXTRA_SUB_TEXT,
            NotificationCompat.EXTRA_CONVERSATION_TITLE,
        )) {
            if (!extras.getCharSequence(key).isNullOrBlank()) {
                return true
            }
        }
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (textLines != null && textLines.any { !it.isNullOrBlank() }) {
            return true
        }
        if (extras.containsKey(Notification.EXTRA_MESSAGES)) {
            val messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            if (messagingStyle != null) {
                if (!messagingStyle.conversationTitle.isNullOrBlank()) {
                    return true
                }
                if (messagingStyle.messages.any { !it.text.isNullOrBlank() || it.dataUri != null }) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Determines whether an update to an already-active notification should be suppressed as silent
     * (e.g. `FLAG_ONLY_ALERT_ONCE` or explicitly silent updates such as battery percentage ticks).
     */
    @JvmStatic
    fun shouldSuppressSilentUpdate(
        wasAlreadyActive: Boolean,
        notification: Notification,
        hasNewPicture: Boolean,
        ignoreRepeatPrevention: Boolean,
    ): Boolean = shouldSuppressSilentUpdate(
        wasAlreadyActive = wasAlreadyActive,
        flags = notification.flags,
        explicitlySilent = isExplicitlySilentNotification(notification),
        hasNewPicture = hasNewPicture,
        ignoreRepeatPrevention = ignoreRepeatPrevention,
    )

    @JvmStatic
    fun shouldSuppressSilentUpdate(
        wasAlreadyActive: Boolean,
        flags: Int,
        explicitlySilent: Boolean,
        hasNewPicture: Boolean,
        ignoreRepeatPrevention: Boolean,
    ): Boolean {
        if (!wasAlreadyActive || ignoreRepeatPrevention || hasNewPicture) {
            return false
        }
        return (flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0 || explicitlySilent
    }

    /**
     * Bounded LRU tracker of active notification keys currently present in the shade.
     */
    class ActiveNotificationTracker(
        private val maxActiveKeys: Int = 512,
    ) {
        private val activeKeys = LinkedHashSet<String>()

        @Synchronized
        fun isActive(key: String?): Boolean =
            !key.isNullOrEmpty() && activeKeys.contains(key)

        @Synchronized
        fun markActive(key: String?) {
            if (key.isNullOrEmpty()) {
                return
            }
            activeKeys.remove(key)
            activeKeys.add(key)
            evictIfNeeded()
        }

        @Synchronized
        fun markRemoved(key: String?) {
            if (key.isNullOrEmpty()) {
                return
            }
            activeKeys.remove(key)
        }

        @Synchronized
        fun syncActiveKeys(keys: Iterable<String>) {
            activeKeys.clear()
            for (key in keys) {
                if (key.isNotEmpty()) {
                    activeKeys.remove(key)
                    activeKeys.add(key)
                }
            }
            evictIfNeeded()
        }

        @Synchronized
        fun clear() {
            activeKeys.clear()
        }

        private fun evictIfNeeded() {
            while (activeKeys.size > maxActiveKeys) {
                val it = activeKeys.iterator()
                if (!it.hasNext()) {
                    break
                }
                it.next()
                it.remove()
            }
        }
    }

    @JvmStatic
    fun isDomesticPhoneCallApp(packageName: String?): Boolean =
        packageName != null && packageName in DOMESTIC_PHONE_CALL_APPS

    @JvmStatic
    fun shouldUseTitleForVoipCall(packageName: String?): Boolean =
        packageName != null && packageName in DOMESTIC_VOIP_USE_TITLE_APPS

    /**
     * Resolves whether a notification meets default importance (>= IMPORTANCE_DEFAULT), preferring
     * the system-provided [NotificationListenerService.RankingMap] so cloned apps / secondary user
     * profiles (e.g. Honor App Twin user 128) are evaluated accurately without querying user 0.
     */
    @JvmStatic
    fun isImportantNotification(
        sbn: StatusBarNotification,
        rankingMap: NotificationListenerService.RankingMap?,
        channelsLookup: (packageName: String, user: UserHandle) -> List<NotificationChannel>?,
    ): Boolean {
        val notification = sbn.notification
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && rankingMap != null) {
            val ranking = NotificationListenerService.Ranking()
            if (rankingMap.getRanking(sbn.key, ranking)) {
                val importance = ranking.importance
                if (importance != NotificationManager.IMPORTANCE_UNSPECIFIED) {
                    return importance >= NotificationManager.IMPORTANCE_DEFAULT
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && notification.channelId != null) {
            val channelId = notification.channelId
            try {
                val channels = channelsLookup(sbn.packageName, sbn.user)
                if (channels != null) {
                    for (channel in channels) {
                        if (channelId == channel.id) {
                            return channel.importance >= NotificationManager.IMPORTANCE_DEFAULT
                        }
                    }
                }
            } catch (ignored: SecurityException) {
                LOG.warn("Can't call getNotificationChannels for {} user={}", sbn.packageName, sbn.user)
            }
        }

        @Suppress("DEPRECATION")
        return notification.priority >= Notification.PRIORITY_DEFAULT
    }

    /**
     * Only ignore FLAG_GROUP_SUMMARY when there is at least one active non-summary child
     * notification in the same app/user/group; if an app only posts a standalone summary
     * notification with no active children, forward it instead of dropping it silently.
     */
    @JvmStatic
    fun shouldIgnoreGroupSummary(
        sbn: StatusBarNotification,
        wearableActionsEmpty: Boolean,
        groupSummaryWhitelist: Set<String>,
        activeNotifications: Array<StatusBarNotification>?,
    ): Boolean {
        val notification = sbn.notification
        if (!wearableActionsEmpty || !NotificationCompat.isGroupSummary(notification)) {
            return false
        }
        val source = sbn.packageName
        if (groupSummaryWhitelist.contains(source)) {
            return false
        }
        if (activeNotifications == null) {
            return true
        }
        val groupKey = sbn.groupKey
        val user = sbn.user
        for (other in activeNotifications) {
            if (other == null) continue
            if (other.key == sbn.key) continue
            if (other.packageName != source) continue
            if (user != null && other.user != null && user != other.user) continue
            if (NotificationCompat.isGroupSummary(other.notification)) continue
            if (groupKey == null || groupKey == other.groupKey) {
                return true
            }
        }
        LOG.info("Allowing standalone FLAG_GROUP_SUMMARY notification for {} (no active child notifications)", source)
        return false
    }

    /**
     * Pure helper for testing standalone vs child-backed group summary decisions.
     */
    data class GroupNotificationSnapshot(
        val key: String,
        val packageName: String,
        val groupKey: String?,
        val userId: Int,
        val isSummary: Boolean,
    )

    @JvmStatic
    fun shouldIgnoreGroupSummaryPure(
        target: GroupNotificationSnapshot,
        wearableActionsEmpty: Boolean,
        groupSummaryWhitelist: Set<String>,
        active: List<GroupNotificationSnapshot>?,
    ): Boolean {
        if (!wearableActionsEmpty || !target.isSummary || target.packageName in groupSummaryWhitelist) {
            return false
        }
        if (active == null) {
            return true
        }
        return active.any { other ->
            other.key != target.key &&
                other.packageName == target.packageName &&
                other.userId == target.userId &&
                !other.isSummary &&
                (target.groupKey == null || target.groupKey == other.groupKey)
        }
    }

    /**
     * Fills missing or summary-only notification text from InboxStyle (EXTRA_TEXT_LINES) and
     * MessagingStyle (conversationTitle/Sender/Body) so stacked notifications show real content.
     */
    @JvmStatic
    fun applyInboxAndMessagingFallback(
        notification: Notification,
        spec: NotificationSpec,
        preferBigText: Boolean,
        sanitizer: (String) -> String,
    ) {
        val extras = NotificationCompat.getExtras(notification)
        val rawLines = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        val bigText = extras?.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT)

        val resolvedBody = resolveInboxBody(
            currentBody = spec.body,
            bigText = bigText?.toString(),
            textLines = rawLines?.mapNotNull { it?.toString() },
            preferBigText = preferBigText,
        )
        if (resolvedBody != null && resolvedBody != spec.body) {
            spec.body = sanitizer(resolvedBody)
        }

        if (spec.body.isNullOrBlank() && !spec.conversationBody.isNullOrBlank()) {
            spec.body = spec.conversationBody
        }
        if (spec.title.isNullOrBlank()) {
            when {
                !spec.conversationTitle.isNullOrBlank() -> spec.title = spec.conversationTitle
                !spec.conversationSender.isNullOrBlank() -> spec.title = spec.conversationSender
            }
        }
    }

    @JvmStatic
    fun resolveInboxBody(
        currentBody: String?,
        bigText: String?,
        textLines: List<String>?,
        preferBigText: Boolean,
    ): String? {
        if (textLines.isNullOrEmpty()) {
            return currentBody
        }
        val cleanLines = textLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanLines.isEmpty()) {
            return currentBody
        }
        val tail = if (cleanLines.size > MAX_INBOX_LINES) {
            cleanLines.subList(cleanLines.size - MAX_INBOX_LINES, cleanLines.size)
        } else {
            cleanLines
        }
        val joined = tail.joinToString("\n")
        if (currentBody.isNullOrBlank()) {
            return joined
        }
        if (preferBigText && bigText.isNullOrBlank()) {
            val lastLine = cleanLines.last()
            if (!currentBody.contains(lastLine)) {
                return joined
            }
        }
        return currentBody
    }

    /**
     * Content-aware duplicate detector replacing the coarse `when <= lastWhen` per-package check.
     * Prevents same-second messages or out-of-order emails with distinct content from being dropped,
     * while still suppressing unchanged notification re-posts from Android's notification shade.
     */
    class NotificationDeduplicator(
        private val maxRecentPerSource: Int = 16,
        private val maxKeyEntries: Int = 128,
    ) {
        private data class SourceHistory(
            var lastWhen: Long = Long.MIN_VALUE,
            val recentFingerprints: ArrayDeque<String> = ArrayDeque(),
        )

        private data class KeyHistory(
            val whenMs: Long,
            val fingerprint: String,
        )

        private val bySource = HashMap<String, SourceHistory>()
        private val byKey = LinkedHashMap<String, KeyHistory>(64, 0.75f, true)

        @Synchronized
        fun isDuplicate(
            source: String,
            key: String?,
            whenMs: Long,
            title: String?,
            body: String?,
            hasPicture: Boolean,
            lastPictureTime: Long,
        ): Boolean {
            if (hasPicture && whenMs > lastPictureTime) {
                return false
            }
            val fp = fingerprint(title, body)
            if (!key.isNullOrEmpty()) {
                val prevKey = byKey[key]
                if (prevKey != null && prevKey.fingerprint == fp && (whenMs == 0L || whenMs <= prevKey.whenMs)) {
                    return true
                }
            }
            val history = bySource[source] ?: return false
            if (history.lastWhen != Long.MIN_VALUE && whenMs <= history.lastWhen) {
                return history.recentFingerprints.contains(fp)
            }
            return false
        }

        @Synchronized
        fun recordSent(
            source: String,
            key: String?,
            whenMs: Long,
            title: String?,
            body: String?,
            nowMs: Long = System.currentTimeMillis(),
        ) {
            val fp = fingerprint(title, body)
            val history = bySource.getOrPut(source) { SourceHistory() }
            if (whenMs != 0L && (whenMs - nowMs) <= 30_000L && whenMs > history.lastWhen) {
                history.lastWhen = whenMs
            }
            history.recentFingerprints.remove(fp)
            history.recentFingerprints.addLast(fp)
            while (history.recentFingerprints.size > maxRecentPerSource) {
                history.recentFingerprints.removeFirst()
            }
            if (!key.isNullOrEmpty()) {
                byKey[key] = KeyHistory(whenMs, fp)
                while (byKey.size > maxKeyEntries) {
                    val oldestKey = byKey.entries.iterator().next().key
                    byKey.remove(oldestKey)
                }
            }
        }

        @Synchronized
        fun clear() {
            bySource.clear()
            byKey.clear()
        }

        private fun fingerprint(title: String?, body: String?): String =
            "${title?.trim().orEmpty()}\u0000${body?.trim().orEmpty()}"
    }

    /** Test-only helper to reset state between unit tests. */
    @JvmStatic
    internal fun resetForTesting() {
        listenerConnected.value = false
        lastConnectedAtMs.set(0L)
        lastDisconnectedAtMs.set(0L)
        lastRebindRequestAtMs.set(0L)
        lastKnownInterruptionFilter.set(NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
        blockedByQuietHours.set(false)
        lastAutoReviveAtMs.clear()
        pendingDisconnectRebind = null
        rebindInvoker = { component -> NotificationListenerService.requestRebind(component) }
    }
}
