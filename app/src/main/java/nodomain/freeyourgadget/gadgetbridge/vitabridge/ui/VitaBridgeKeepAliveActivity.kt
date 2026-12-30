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

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.BondingUtil
import nodomain.freeyourgadget.gadgetbridge.util.CompanionDeviceUtil
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission
import nodomain.freeyourgadget.gadgetbridge.util.permissions.PermissionRequestQueue
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDeviceArchiveManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeNotificationWatchdog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.actionPill
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.addPrimaryButton
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.card
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.column
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.grantedPill
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.heading
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.label
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.permissionRow
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.primaryButton

object VitaBridgeKeepAliveHelper {
    /** Shared preference keys for the two keep-alive items the system cannot detect automatically. */
    const val PREF_AUTOSTART_CONFIRMED = "vitabridge_keepalive_autostart_confirmed"
    const val PREF_RECENTS_LOCK_CONFIRMED = "vitabridge_keepalive_recents_lock_confirmed"

    /**
     * Bonded or actively connected BLE devices typically do not emit connectable advertisements;
     * align with upstream #7279 and use [android.companion.BluetoothDeviceFilter] (`useLe = false`)
     * so CompanionDeviceManager matches them from bonded/known devices instead of timing out in scan.
     */
    internal fun shouldUseLeCompanionFilter(
        usesBluetoothLe: Boolean,
        isBonded: Boolean,
        isConnected: Boolean,
    ): Boolean = usesBluetoothLe && !isBonded && !isConnected

    data class KeepAliveSummary(
        val autoPendingCount: Int,
        val manualPendingCount: Int,
    ) {
        val decision: LampDecision
            get() = VitaBridgeStatusLampRules.resolveKeepAlive(autoPendingCount, manualPendingCount)
    }

    data class CheckStatus(
        val bluetoothOk: Boolean,
        val notificationListenerOk: Boolean,
        val postNotificationsOk: Boolean,
        val batteryOptimizationIgnored: Boolean,
        val hcBackgroundReadOk: Boolean,
        val notificationListenerBound: Boolean = true
    ) {
        val pendingCount: Int
            get() = GBPermission.entries.count {
                VitaBridgePermissionCatalog.countsTowardKeepAliveLamp(it) && !isCoreConditionMet(it)
            } + if (hcBackgroundReadOk) 0 else 1

        private fun isCoreConditionMet(permission: GBPermission): Boolean = when (permission) {
            GBPermission.BLUETOOTH -> bluetoothOk
            GBPermission.NOTIFICATION_ACCESS -> notificationListenerOk && notificationListenerBound
            GBPermission.GADGETBRIDGE_NOTIFICATIONS -> postNotificationsOk
            GBPermission.BATTERY_OPTIMIZATION -> batteryOptimizationIgnored
            else -> error("Missing keep-alive evaluation for $permission")
        }
    }

    /** Counts the manual keep-alive items (autostart + recents lock) the user has not confirmed yet. */
    fun evaluateManualPendingCount(context: Context): Int {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        return listOf(
            prefs.getBoolean(PREF_AUTOSTART_CONFIRMED, false),
            prefs.getBoolean(PREF_RECENTS_LOCK_CONFIRMED, false),
        ).count { !it }
    }

    /** Single source of truth for the Keep-Alive lamp used by both the activity header and Settings. */
    suspend fun evaluateSummary(context: Context): KeepAliveSummary = KeepAliveSummary(
        autoPendingCount = evaluateFull(context).pendingCount,
        manualPendingCount = evaluateManualPendingCount(context),
    )

    fun evaluateSyncPart(context: Context): CheckStatus {
        val btOk = GBPermission.BLUETOOTH.isGranted(context)
        val listenerOk = VitaBridgeNotificationWatchdog.hasNotificationListenerPermission(context)
        val listenerBound = listenerOk && VitaBridgeNotificationWatchdog.isListenerConnected()

        val postNotifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        val batteryOk = GBPermission.BATTERY_OPTIMIZATION.isGranted(context)

        return CheckStatus(
            bluetoothOk = btOk,
            notificationListenerOk = listenerOk,
            postNotificationsOk = postNotifOk,
            batteryOptimizationIgnored = batteryOk,
            hcBackgroundReadOk = true,
            notificationListenerBound = listenerBound
        )
    }

    suspend fun evaluateFull(context: Context): CheckStatus {
        val base = evaluateSyncPart(context)
        val hcBgOk = withContext(Dispatchers.IO) {
            try {
                val client = HealthConnectClientProvider.healthConnectInit(context) ?: return@withContext false
                val bgSupported = runCatching {
                    client.features.getFeatureStatus(
                        HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
                    ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
                }.getOrDefault(false)
                if (!bgSupported) return@withContext true
                val granted = client.permissionController.getGrantedPermissions()
                HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted
            } catch (_: Exception) {
                false
            }
        }
        return base.copy(hcBackgroundReadOk = hcBgOk)
    }
}

/** Permission and background protection status for connected wearables. */
class VitaBridgeKeepAliveActivity : AppCompatActivity() {

    private lateinit var rootContainer: LinearLayout
    private lateinit var summarySubtitle: TextView
    private lateinit var cardsBox: LinearLayout
    private var lastCheckStatus: VitaBridgeKeepAliveHelper.CheckStatus? = null
    private var checkJob: Job? = null
    private var companionAssociationInFlight: Boolean = false
    private var companionTimeoutJob: Job? = null

    private val requestQueue = PermissionRequestQueue(ordered = true)
    private val corePermissions by lazy {
        VitaBridgePermissionCatalog.oneTapCorePermissions(GBPermission.entries.filter { it.isAvailable(this) })
    }
    private lateinit var requestCoreButton: View

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        // Page skeleton (collapsing 20sp header + live summary subtitle + clipped scroll) from the scaffold.
        val scaffold = VitaBridgePageScaffold.attach(
            this,
            getString(R.string.vb_ui_s_4697a5bd),
            subtitle = getString(R.string.vb_ui_s_a2ff7793),
        )
        scaffold.scrollView.id = R.id.permissions_list
        rootContainer = scaffold.content
        summarySubtitle = scaffold.subtitleView

        cardsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val coreButton = primaryButton(getText(R.string.vb_permissions_request_core)) {
            requestQueue.start(this, corePermissions)
        }
        requestCoreButton = coreButton
        rootContainer.addPrimaryButton(coreButton)
        rootContainer.addView(VitaBridgePrivacyTransparencyCard.create(this))
        rootContainer.addView(cardsBox)
        VitaBridgeUiMode.syncSystemBars(this)
        updateCoreButton()

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            insets
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                VitaBridgeNotificationWatchdog.listenerBinding.collect { refreshChecks() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (VitaBridgeNotificationWatchdog.hasNotificationListenerPermission(this)
            && !VitaBridgeNotificationWatchdog.isListenerConnected()
        ) {
            VitaBridgeNotificationWatchdog.requestRebindIfNeeded(this, "keep_alive_resume", false)
        }
        refreshChecks()
        requestQueue.resume(this)
    }

    override fun onDestroy() {
        companionTimeoutJob?.cancel()
        companionTimeoutJob = null
        companionAssociationInFlight = false
        super.onDestroy()
    }

    private fun updateCoreButton() {
        requestCoreButton.visibility = if (corePermissions.any { !it.isGranted(this) }) View.VISIBLE else View.GONE
    }

    private fun requestPermission(permission: GBPermission) {
        requestQueue.cancel()
        permission.request(this)
    }

    private fun refreshChecks(renderCached: Boolean = false) {
        updateCoreButton()
        val cached = lastCheckStatus.takeIf { renderCached }
        cached?.let(::render)
        checkJob?.cancel()
        checkJob = lifecycleScope.launch {
            val status = VitaBridgeKeepAliveHelper.evaluateFull(this@VitaBridgeKeepAliveActivity)
            lastCheckStatus = status
            if (status != cached) render(status)
        }
    }

    private fun render(status: VitaBridgeKeepAliveHelper.CheckStatus) {
        val summary = VitaBridgeKeepAliveHelper.KeepAliveSummary(
            autoPendingCount = status.pendingCount,
            manualPendingCount = VitaBridgeKeepAliveHelper.evaluateManualPendingCount(this),
        )
        val decision = summary.decision
        summarySubtitle.text = when (decision.label) {
            LampLabel.AUTO_PENDING -> getString(R.string.vb_permissions_auto_pending, decision.count)
            LampLabel.MANUAL_PENDING -> getString(R.string.vb_keepalive_summary_manual_pending, decision.count)
            else -> getString(R.string.vb_ui_s_6b5b71aa)
        }
        summarySubtitle.setTextColor(
            ContextCompat.getColor(this, if (decision.state == LampState.OK) R.color.vb_leaf_ink else R.color.vb_amber_ink)
        )

        cardsBox.removeAllViews()
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        val bluetooth = CheckItem(
            title = getString(R.string.vb_ui_s_f159b442),
            subtitle = getString(R.string.vb_ui_s_5c643b12),
            ok = status.bluetoothOk,
            actionLabel = getString(R.string.vb_ui_s_762ec4b3),
            extraTip = null,
            onAction = { requestPermission(GBPermission.BLUETOOTH) },
        )
        val listener = if (status.notificationListenerOk && !status.notificationListenerBound) {
            CheckItem(
                title = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_1ae29aef),
                subtitle = getString(R.string.vb_permissions_listener_disconnected),
                ok = false,
                actionLabel = getString(R.string.vb_permissions_listener_reconnect),
                extraTip = getString(R.string.vb_permissions_listener_reconnect_tip),
                secondaryActionLabel = getString(R.string.vb_permissions_listener_switch),
                onSecondaryAction = {
                    runCatching {
                        startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                    }.onFailure { openAppDetails() }
                },
                onAction = {
                    VitaBridgeNotificationWatchdog.requestRebindIfNeeded(
                        this@VitaBridgeKeepAliveActivity,
                        "keep_alive_manual_rebind",
                        true
                    )
                    GB.toast(this, getString(R.string.vb_permissions_listener_reconnect_started), Toast.LENGTH_SHORT, GB.INFO)
                }
            )
        } else {
            CheckItem(
                title = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_1ae29aef),
                subtitle = if (status.notificationListenerOk) {
                    getString(R.string.vb_permissions_listener_connected)
                } else {
                    this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_87c0df87)
                },
                ok = status.notificationListenerOk && status.notificationListenerBound,
                actionLabel = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_13ec1708),
                extraTip = if (status.notificationListenerOk) null else this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_730aad45),
                secondaryActionLabel = if (status.notificationListenerOk) null else this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_3705e939),
                onSecondaryAction = if (status.notificationListenerOk) null else ({ openAppDetails() }),
                onAction = {
                    runCatching {
                        startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                    }.onFailure { openAppDetails() }
                }
            )
        }
        val notifications = CheckItem(
            title = getString(R.string.vb_ui_s_530ebc15),
            subtitle = getString(R.string.vb_ui_s_c5431ab8),
            ok = status.postNotificationsOk,
            actionLabel = getString(R.string.vb_ui_s_13ec1708),
            extraTip = null,
            onAction = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    requestPermission(GBPermission.GADGETBRIDGE_NOTIFICATIONS)
                } else {
                    VitaBridgePermissionHelper.openNotificationSettings(this)
                }
            },
        )
        val battery = CheckItem(
            title = getString(R.string.vb_ui_s_f8818810),
            subtitle = getString(R.string.vb_ui_s_4c3fdb83),
            ok = status.batteryOptimizationIgnored,
            actionLabel = getString(R.string.vb_ui_s_1f2998c9),
            extraTip = null,
            onAction = { requestPermission(GBPermission.BATTERY_OPTIMIZATION) },
        )
        val healthConnect = CheckItem(
            title = getString(R.string.vb_ui_s_2217d123),
            subtitle = getString(R.string.vb_ui_s_c9eb9d48),
            ok = status.hcBackgroundReadOk,
            actionLabel = getString(R.string.vb_ui_s_762ec4b3),
            extraTip = null,
            onAction = { startActivity(Intent(this, VitaBridgeHealthConnectActivity::class.java)) },
        )

        val checks = mapOf(
            GBPermission.BLUETOOTH to bluetooth,
            GBPermission.NOTIFICATION_ACCESS to listener,
            GBPermission.GADGETBRIDGE_NOTIFICATIONS to notifications,
            GBPermission.BATTERY_OPTIMIZATION to battery,
        )
        for (group in PermissionGroup.entries) {
            cardsBox.addView(heading(getText(group.title)).apply {
                setPadding(dp(4), dp(8), dp(4), dp(8))
            })
            checks.filterKeys { VitaBridgePermissionCatalog.groupOf(it) == group }
                .values.forEach { renderCheckCard(it, dp) }
            when (group) {
                PermissionGroup.CORE_CONNECTION -> renderCheckCard(healthConnect, dp)
                PermissionGroup.NOTIFICATION_ALERTS, PermissionGroup.OPTIONAL_OTHER -> renderPermissionRows(group, dp)
                PermissionGroup.BACKGROUND_KEEP_ALIVE -> {
                    renderCompanionAssociation(dp)
                    renderManualKeepAliveCards(dp)
                }
            }
        }
        VitaBridgeUiMode.disableClippingRecursively(cardsBox)
    }

    private fun renderPermissionRows(group: PermissionGroup, dp: (Int) -> Int) {
        val permissions = GBPermission.entries.filter {
            it.isAvailable(this) && VitaBridgePermissionCatalog.groupOf(it) == group &&
                !VitaBridgePermissionCatalog.countsTowardKeepAliveLamp(it)
        }
        val content = column().apply {
            setPadding(dp(16), dp(4), dp(16), dp(4))
            for (permission in permissions) {
                addView(permissionRow(permission) { requestPermission(permission) })
            }
        }
        cardsBox.addView(card(content))
    }

    private fun renderCheckCard(item: CheckItem, dp: (Int) -> Int) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(column().apply {
                addView(label(item.title, 15f, R.color.vb_ink, bold = true))
                addView(label(item.subtitle, 13f, R.color.vb_ink2))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            addView(if (item.ok) {
                grantedPill(getText(R.string.vb_ui_s_d78cde07))
            } else {
                actionPill(item.actionLabel, VitaBridgeButtons.Tone.PRIMARY, action = item.onAction).apply {
                    contentDescription = getString(R.string.vb_permissions_action_named, item.actionLabel, item.title)
                }
            })
        }
        val content = column().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(row)
            if (item.extraTip != null) {
                addView(label(item.extraTip, 12f, R.color.vb_ink2).apply {
                    setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(10) })
                if (item.secondaryActionLabel != null && item.onSecondaryAction != null) {
                    addView(
                        actionPill(item.secondaryActionLabel, VitaBridgeButtons.Tone.SECONDARY, action = item.onSecondaryAction),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            gravity = Gravity.END
                            topMargin = dp(4)
                        },
                    )
                }
            }
        }
        cardsBox.addView(card(content).apply {
            if (!item.ok) {
                strokeWidth = dp(1)
                strokeColor = ContextCompat.getColor(context, R.color.vb_amber_border)
            }
        })
    }

    private fun renderCompanionAssociation(dp: (Int) -> Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val wearables = runCatching {
            GBApplication.app().deviceManager.devices
                .filterNot { VitaBridgeScalePowerManager.isScaleDevice(it) }
                .filterNot { VitaBridgeDeviceArchiveManager.isArchived(this, it.address) }
        }.getOrDefault(emptyList())
        if (wearables.isEmpty()) return
        val associated = wearables.count { device ->
            !device.address.isNullOrBlank() && CompanionDeviceUtil.isCompanionAssociated(this, device.address)
        }
        val allAssociated = associated == wearables.size
        val content = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(column().apply {
                addView(label(getText(R.string.vb_ui_s_4cb6eeb1), 15f, R.color.vb_ink, bold = true))
                val description = if (allAssociated) {
                    getString(R.string.vb_permissions_associated_count, associated)
                } else {
                    getString(R.string.vb_ui_s_3614c5ae)
                }
                addView(label(description, 13f, R.color.vb_ink2))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            addView(if (allAssociated) {
                grantedPill(getText(R.string.vb_ui_s_1efeec44))
            } else {
                VitaBridgeButtons.rowCapsule(
                    context = this@VitaBridgeKeepAliveActivity,
                    text = getText(
                        if (companionAssociationInFlight) R.string.vb_permissions_associating
                        else R.string.vb_ui_s_a1988454
                    ),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                    enabled = !companionAssociationInFlight,
                    onClick = { promptCompanionAssociation(wearables) },
                )
            })
        }
        cardsBox.addView(card(content))
    }

    private fun renderManualKeepAliveCards(dp: (Int) -> Int) {
        cardsBox.addView(
            VitaBridgeKeepAliveManualCardSupport.buildAutostartManualCard(
                context = this,
                dp = dp,
                tip = autostartTipForDevice(),
                confirmed = isAutostartConfirmed(),
                onOpenSettings = { openAutostartSettings() },
                onConfirm = { setAutostartConfirmed(!isAutostartConfirmed()) },
            )
        )

        cardsBox.addView(
            VitaBridgeKeepAliveManualCardSupport.buildRecentsLockManualCard(
                context = this,
                dp = dp,
                confirmed = isRecentsLockConfirmed(),
                onConfirm = { setRecentsLockConfirmed(!isRecentsLockConfirmed()) },
            )
        )
    }

    private fun autostartTipForDevice(): String {
        val manufacturer = "${Build.MANUFACTURER.orEmpty()} ${Build.BRAND.orEmpty()}"
        return when {
            manufacturer.contains("HUAWEI", ignoreCase = true) ||
                manufacturer.contains("HONOR", ignoreCase = true) ->
                getString(R.string.vb_keepalive_autostart_tip_huawei)
            manufacturer.contains("XIAOMI", ignoreCase = true) ||
                manufacturer.contains("REDMI", ignoreCase = true) ||
                manufacturer.contains("POCO", ignoreCase = true) ->
                getString(R.string.vb_keepalive_autostart_tip_xiaomi)
            manufacturer.contains("OPPO", ignoreCase = true) ||
                manufacturer.contains("ONEPLUS", ignoreCase = true) ||
                manufacturer.contains("REALME", ignoreCase = true) ->
                getString(R.string.vb_keepalive_autostart_tip_oppo)
            manufacturer.contains("VIVO", ignoreCase = true) ||
                manufacturer.contains("IQOO", ignoreCase = true) ->
                getString(R.string.vb_keepalive_autostart_tip_vivo)
            else -> getString(R.string.vb_keepalive_autostart_tip_generic)
        }
    }

    private fun openAutostartSettings() {
        val intents = autostartIntentsForDevice()
        for (intent in intents) {
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        openAppDetails()
    }

    private fun autostartIntentsForDevice(): List<Intent> {
        val manufacturer = "${Build.MANUFACTURER.orEmpty()} ${Build.BRAND.orEmpty()}"
        return when {
            manufacturer.contains("HUAWEI", ignoreCase = true) && !manufacturer.contains("HONOR", ignoreCase = true) -> listOf(
                componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity")
            )
            manufacturer.contains("HONOR", ignoreCase = true) -> listOf(
                componentIntent("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                componentIntent("com.honor.systemmanager", "com.honor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
            )
            manufacturer.contains("XIAOMI", ignoreCase = true) ||
                manufacturer.contains("REDMI", ignoreCase = true) ||
                manufacturer.contains("POCO", ignoreCase = true) -> listOf(
                componentIntent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            )
            manufacturer.contains("OPPO", ignoreCase = true) ||
                manufacturer.contains("REALME", ignoreCase = true) -> listOf(
                componentIntent("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                componentIntent("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                componentIntent("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity")
            )
            manufacturer.contains("ONEPLUS", ignoreCase = true) -> listOf(
                componentIntent("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")
            )
            manufacturer.contains("VIVO", ignoreCase = true) ||
                manufacturer.contains("IQOO", ignoreCase = true) -> listOf(
                componentIntent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                componentIntent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                componentIntent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")
            )
            else -> emptyList()
        }
    }

    private fun componentIntent(packageName: String, className: String): Intent =
        Intent().setComponent(android.content.ComponentName(packageName, className))

    private fun manualPrefs(): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(this)

    private fun isAutostartConfirmed(): Boolean =
        manualPrefs().getBoolean(VitaBridgeKeepAliveHelper.PREF_AUTOSTART_CONFIRMED, false)

    private fun setAutostartConfirmed(confirmed: Boolean) {
        manualPrefs().edit().putBoolean(VitaBridgeKeepAliveHelper.PREF_AUTOSTART_CONFIRMED, confirmed).apply()
        refreshChecks(renderCached = true)
    }

    private fun isRecentsLockConfirmed(): Boolean =
        manualPrefs().getBoolean(VitaBridgeKeepAliveHelper.PREF_RECENTS_LOCK_CONFIRMED, false)

    private fun setRecentsLockConfirmed(confirmed: Boolean) {
        manualPrefs().edit().putBoolean(VitaBridgeKeepAliveHelper.PREF_RECENTS_LOCK_CONFIRMED, confirmed).apply()
        refreshChecks(renderCached = true)
    }

    private fun promptCompanionAssociation(wearables: List<nodomain.freeyourgadget.gadgetbridge.impl.GBDevice>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val unassociated = wearables.filter { dev ->
            !dev.address.isNullOrBlank() && !CompanionDeviceUtil.isCompanionAssociated(this, dev.address)
        }
        val candidates = if (unassociated.isNotEmpty()) unassociated else wearables
        if (candidates.size == 1) {
            startCompanionAssociation(candidates.first())
            return
        }
        VitaBridgeDialogs.showSingleChoice(
            this, getText(R.string.vb_ui_s_0f48b082),
            candidates.map { VitaBridgeDialogs.ChoiceItem(it.aliasOrName) },
        ) { startCompanionAssociation(candidates[it]) }
    }

    private fun clearCompanionAssociationInFlight(refresh: Boolean = true) {
        companionTimeoutJob?.cancel()
        companionTimeoutJob = null
        val wasInFlight = companionAssociationInFlight
        companionAssociationInFlight = false
        if (refresh && wasInFlight) {
            refreshChecks(renderCached = true)
        }
    }

    private fun startCompanionAssociation(device: nodomain.freeyourgadget.gadgetbridge.impl.GBDevice) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (companionAssociationInFlight) return
        val mac = device.address?.takeIf { it.isNotBlank() } ?: return
        val usesBluetoothLe = runCatching { device.deviceCoordinator.connectionType.usesBluetoothLE() }.getOrDefault(true)
        @Suppress("MissingPermission")
        val isBonded = runCatching {
            BondingUtil.getBluetoothAdapter(this)
                ?.getRemoteDevice(mac.uppercase(java.util.Locale.ROOT))
                ?.bondState == BluetoothDevice.BOND_BONDED
        }.getOrDefault(false)
        val useLe = VitaBridgeKeepAliveHelper.shouldUseLeCompanionFilter(
            usesBluetoothLe = usesBluetoothLe,
            isBonded = isBonded,
            isConnected = device.isConnected,
        )
        companionAssociationInFlight = true
        refreshChecks(renderCached = true)
        GB.toast(this, getString(R.string.vb_permissions_association_starting), Toast.LENGTH_SHORT, GB.INFO)
        companionTimeoutJob?.cancel()
        companionTimeoutJob = lifecycleScope.launch {
            delay(COMPANION_ASSOCIATION_TIMEOUT_MS)
            if (companionAssociationInFlight) {
                clearCompanionAssociationInFlight(refresh = true)
                GB.toast(
                    this@VitaBridgeKeepAliveActivity,
                    getString(R.string.vb_permissions_association_failed, getString(R.string.vb_permissions_association_tip)),
                    Toast.LENGTH_LONG,
                    GB.WARN,
                )
            }
        }
        CompanionDeviceUtil.associateCompanion(
            this,
            mac,
            useLe,
            REQ_COMPANION_ASSOCIATE,
            {
                runOnUiThread {
                    clearCompanionAssociationInFlight(refresh = false)
                    CompanionDeviceUtil.StartObserving(this, mac)
                    GB.toast(this, getString(R.string.vb_permissions_association_success, device.aliasOrName), Toast.LENGTH_SHORT, GB.INFO)
                    refreshChecks()
                }
            },
            { err ->
                runOnUiThread {
                    clearCompanionAssociationInFlight(refresh = true)
                    GB.toast(this, getString(R.string.vb_permissions_association_failed, err ?: getString(R.string.vb_permissions_association_tip)), Toast.LENGTH_LONG, GB.WARN)
                }
            }
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_COMPANION_ASSOCIATE) {
            clearCompanionAssociationInFlight(refresh = false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { CompanionDeviceUtil.StartObservingAll(this) }
            }
            refreshChecks()
        }
    }

    private fun openAppDetails() {
        VitaBridgePermissionHelper.openAppInfo(this)
    }

    private data class CheckItem(
        val title: String,
        val subtitle: String,
        val ok: Boolean,
        val actionLabel: String,
        val extraTip: String?,
        val secondaryActionLabel: String? = null,
        val onSecondaryAction: (() -> Unit)? = null,
        val onAction: () -> Unit
    )

    companion object {
        private const val REQ_COMPANION_ASSOCIATE = 0x5643
        private const val COMPANION_ASSOCIATION_TIMEOUT_MS = 25_000L
    }
}

internal enum class ManualCardBadgeState {
    CONFIRMED_READ_ONLY,
    PENDING_ACTIONABLE,
    PENDING_READ_ONLY,
}

internal object VitaBridgeKeepAliveManualCardSupport {
    fun resolveBadgeState(
        confirmed: Boolean,
        hasPrimaryAction: Boolean,
    ): ManualCardBadgeState = when {
        confirmed -> ManualCardBadgeState.CONFIRMED_READ_ONLY
        hasPrimaryAction -> ManualCardBadgeState.PENDING_ACTIONABLE
        else -> ManualCardBadgeState.PENDING_READ_ONLY
    }

    fun resolveBadgeAction(
        confirmed: Boolean,
        onPrimaryAction: (() -> Unit)?,
    ): (() -> Unit)? = if (!confirmed) onPrimaryAction else null

    fun resolvePendingBadgeContentDescription(
        context: Context,
        pendingLabel: CharSequence,
        primaryActionLabel: CharSequence?,
        title: CharSequence,
        hasPrimaryAction: Boolean,
    ): CharSequence = if (hasPrimaryAction) {
        val target = primaryActionLabel?.takeIf { it.isNotBlank() } ?: title
        context.getString(R.string.vb_permissions_action_named, pendingLabel, target)
    } else {
        pendingLabel
    }

    fun buildTopRightBadge(
        context: Context,
        title: CharSequence,
        confirmed: Boolean,
        primaryActionLabel: CharSequence?,
        onPrimaryAction: (() -> Unit)?,
        dp: (Int) -> Int = { VitaBridgeUiMode.dp(context, it) },
    ): View = when (resolveBadgeState(confirmed, onPrimaryAction != null)) {
        ManualCardBadgeState.CONFIRMED_READ_ONLY ->
            context.grantedPill(context.getText(R.string.vb_keepalive_manual_confirmed))

        ManualCardBadgeState.PENDING_ACTIONABLE -> {
            val pendingLabel = context.getText(R.string.vb_keepalive_manual_pending)
            val action = requireNotNull(resolveBadgeAction(confirmed = false, onPrimaryAction = onPrimaryAction))
            // Route pending badge taps to the settings destination; only the bottom explicit
            // confirmation button toggles the manual confirmation state.
            VitaBridgeButtons.rowCapsule(
                context = context,
                text = pendingLabel,
                tone = VitaBridgeButtons.Tone.SECONDARY,
                onClick = action,
            ).apply {
                applyPendingAmberStyle(VitaBridgeButtons.pillOf(this), dp, outlined = true)
                contentDescription = resolvePendingBadgeContentDescription(
                    context = context,
                    pendingLabel = pendingLabel,
                    primaryActionLabel = primaryActionLabel,
                    title = title,
                    hasPrimaryAction = true,
                )
            }
        }

        ManualCardBadgeState.PENDING_READ_ONLY -> {
            val pendingLabel = context.getText(R.string.vb_keepalive_manual_pending)
            TextView(context).apply {
                text = pendingLabel
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                includeFontPadding = false
                minimumHeight = dp(VitaBridgeButtons.ROW_CAPSULE_VISUAL_HEIGHT_DP)
                setPadding(dp(14), dp(5), dp(14), dp(5))
                applyPendingAmberStyle(this, dp, outlined = false)
                isClickable = false
                isFocusable = false
                contentDescription = resolvePendingBadgeContentDescription(
                    context = context,
                    pendingLabel = pendingLabel,
                    primaryActionLabel = primaryActionLabel,
                    title = title,
                    hasPrimaryAction = false,
                )
            }
        }
    }

    private fun applyPendingAmberStyle(
        pill: TextView,
        dp: (Int) -> Int,
        outlined: Boolean,
    ) {
        val ctx = pill.context
        pill.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
        if (outlined) {
            pill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(VitaBridgeButtons.PILL_CORNER_DP).toFloat()
                setColor(ContextCompat.getColor(ctx, R.color.vb_amber_tint))
                setStroke(dp(1), ContextCompat.getColor(ctx, R.color.vb_amber_border))
            }
        } else {
            pill.setBackgroundResource(R.drawable.vb_bg_pill_amber_tint)
        }
    }

    fun buildManualCard(
        context: Context,
        dp: (Int) -> Int = { VitaBridgeUiMode.dp(context, it) },
        title: String,
        subtitle: String,
        tip: String,
        confirmed: Boolean,
        primaryActionLabel: String?,
        onPrimaryAction: (() -> Unit)?,
        confirmLabel: String,
        onConfirm: () -> Unit,
    ): MaterialCardView {
        // Level.SURFACE surface; pending/unconfirmed items keep an amber hairline accent on top of
        // the shared stroke contract, confirmed items fall back to the standard contrast hairline.
        val card = VitaBridgeSurfaces.card(
            context,
            VitaBridgeSurfaces.Level.SURFACE,
            bottomMarginDp = 12,
        ).apply {
            if (!confirmed) {
                strokeWidth = dp(1)
                strokeColor = ContextCompat.getColor(context, R.color.vb_amber_border)
            }
        }
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
                addView(
                    TextView(context).apply {
                        text = title
                        textSize = 15f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
                    }
                )
                addView(
                    TextView(context).apply {
                        text = subtitle
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                        setPadding(0, dp(3), 0, 0)
                    }
                )
            }
        )
        topRow.addView(
            buildTopRightBadge(
                context = context,
                title = title,
                confirmed = confirmed,
                primaryActionLabel = primaryActionLabel,
                onPrimaryAction = onPrimaryAction,
                dp = dp,
            )
        )
        inner.addView(topRow)

        inner.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                addView(
                    TextView(context).apply {
                        text = tip
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
            }
        )

        inner.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
                val hasPrimaryButton = !primaryActionLabel.isNullOrBlank() && onPrimaryAction != null
                if (hasPrimaryButton) {
                    addView(context.actionPill(primaryActionLabel, VitaBridgeButtons.Tone.SECONDARY, action = onPrimaryAction))
                }
                addView(
                    context.actionPill(
                        confirmLabel,
                        if (confirmed) VitaBridgeButtons.Tone.SECONDARY else VitaBridgeButtons.Tone.PRIMARY,
                        action = onConfirm,
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { if (hasPrimaryButton) marginStart = dp(8) },
                )
            }
        )

        card.addView(inner)
        return card
    }

    fun buildAutostartManualCard(
        context: Context,
        dp: (Int) -> Int = { VitaBridgeUiMode.dp(context, it) },
        tip: String,
        confirmed: Boolean,
        onOpenSettings: () -> Unit,
        onConfirm: () -> Unit,
    ): MaterialCardView = buildManualCard(
        context = context,
        dp = dp,
        title = context.getString(R.string.vb_keepalive_autostart_card_title),
        subtitle = context.getString(R.string.vb_keepalive_autostart_card_subtitle),
        tip = tip,
        confirmed = confirmed,
        primaryActionLabel = context.getString(R.string.vb_keepalive_autostart_go_settings),
        onPrimaryAction = onOpenSettings,
        confirmLabel = context.getString(
            if (confirmed) R.string.vb_keepalive_manual_undo else R.string.vb_keepalive_manual_mark_done,
        ),
        onConfirm = onConfirm,
    )

    fun buildRecentsLockManualCard(
        context: Context,
        dp: (Int) -> Int = { VitaBridgeUiMode.dp(context, it) },
        confirmed: Boolean,
        onConfirm: () -> Unit,
    ): MaterialCardView = buildManualCard(
        context = context,
        dp = dp,
        title = context.getString(R.string.vb_ui_s_996a5d49),
        subtitle = context.getString(R.string.vb_ui_s_186edf5c),
        tip = context.getString(R.string.vb_ui_s_c92e95c4),
        confirmed = confirmed,
        primaryActionLabel = null,
        onPrimaryAction = null,
        confirmLabel = context.getString(
            if (confirmed) R.string.vb_keepalive_lock_undo else R.string.vb_keepalive_lock_mark_done,
        ),
        onConfirm = onConfirm,
    )
}
