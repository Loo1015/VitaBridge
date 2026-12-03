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
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.CompanionDeviceUtil
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission
import nodomain.freeyourgadget.gadgetbridge.util.permissions.PermissionRequestQueue
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeNotificationWatchdog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.addPrimaryButton
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.button
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.card
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.column
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.grantedPill
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.heading
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.label
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.permissionRow

object VitaBridgeKeepAliveHelper {
    /** Shared preference keys for the two keep-alive items the system cannot detect automatically. */
    const val PREF_AUTOSTART_CONFIRMED = "vitabridge_keepalive_autostart_confirmed"
    const val PREF_RECENTS_LOCK_CONFIRMED = "vitabridge_keepalive_recents_lock_confirmed"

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

    private val requestQueue = PermissionRequestQueue(ordered = true)
    private val corePermissions by lazy {
        VitaBridgePermissionCatalog.oneTapCorePermissions(GBPermission.entries.filter { it.isAvailable(this) })
    }
    private lateinit var requestCoreButton: View

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val scroll = NestedScrollView(this).apply {
            id = R.id.permissions_list
            VitaBridgeUiMode.applyPaperOrBlackBackground(this)
            clipChildren = true
            clipToPadding = true
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(36))
        }

        // Top back + title row
        val header = LinearLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(14))
        }
        val backBtn = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setBackgroundResource(R.drawable.vb_bg_round_btn)
            elevation = dp(2).toFloat()
            contentDescription = getString(R.string.vb_settings_back)
            isClickable = true
            isFocusable = true
            VitaBridgeUiMode.applyRippleForeground(this, 20)
            setOnClickListener { finish() }
            addView(
                ImageView(this@VitaBridgeKeepAliveActivity).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                    setImageResource(R.drawable.ic_vb_back)
                    setColorFilter(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink))
                }
            )
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }
        titleCol.addView(
            TextView(this).apply {
                text = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_4697a5bd)
                textSize = 22f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink))
            }
        )
        summarySubtitle = TextView(this).apply {
            text = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_a2ff7793)
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink3))
            setPadding(0, dp(2), 0, 0)
        }
        titleCol.addView(summarySubtitle)
        header.addView(backBtn)
        header.addView(titleCol)

        cardsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        rootContainer.addView(header)
        val coreButton = button(getText(R.string.vb_permissions_request_core)) {
            requestQueue.start(this, corePermissions)
        }
        requestCoreButton = coreButton
        rootContainer.addPrimaryButton(coreButton)
        rootContainer.addView(VitaBridgePrivacyTransparencyCard.create(this))
        rootContainer.addView(cardsBox)
        scroll.addView(rootContainer)
        setContentView(scroll)
        VitaBridgeUiMode.syncSystemBars(this)
        updateCoreButton()

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left + dp(20), bars.top + dp(10), bars.right + dp(20), bars.bottom + dp(36))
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

        val contrasting = VitaBridgeUiMode.isContrastingSurfaces(this)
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
                    renderManualKeepAliveCards(dp, contrasting)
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
                button(item.actionLabel, action = item.onAction).apply {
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
                        button(item.secondaryActionLabel, solid = false, action = item.onSecondaryAction),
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
            GBApplication.app().deviceManager.devices.filterNot { VitaBridgeScalePowerManager.isScaleDevice(it) }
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
                button(getText(R.string.vb_ui_s_a1988454)) { promptCompanionAssociation(wearables) }
            })
        }
        cardsBox.addView(card(content))
    }

    private fun renderManualKeepAliveCards(dp: (Int) -> Int, contrasting: Boolean) {
        val autostartConfirmed = isAutostartConfirmed()
        cardsBox.addView(
            buildManualCard(
                dp = dp,
                contrasting = contrasting,
                title = getString(R.string.vb_keepalive_autostart_card_title),
                subtitle = getString(R.string.vb_keepalive_autostart_card_subtitle),
                tip = autostartTipForDevice(),
                confirmed = autostartConfirmed,
                primaryActionLabel = getString(R.string.vb_keepalive_autostart_go_settings),
                onPrimaryAction = { openAutostartSettings() },
                confirmLabel = getString(
                    if (autostartConfirmed) R.string.vb_keepalive_manual_undo else R.string.vb_keepalive_manual_mark_done
                ),
                onConfirm = { setAutostartConfirmed(!isAutostartConfirmed()) }
            )
        )

        val lockConfirmed = isRecentsLockConfirmed()
        cardsBox.addView(
            buildManualCard(
                dp = dp,
                contrasting = contrasting,
                title = getString(R.string.vb_ui_s_996a5d49),
                subtitle = getString(R.string.vb_ui_s_186edf5c),
                tip = getString(R.string.vb_ui_s_c92e95c4),
                confirmed = lockConfirmed,
                primaryActionLabel = getString(R.string.vb_ui_s_3705e939),
                onPrimaryAction = { openAppDetails() },
                confirmLabel = getString(
                    if (lockConfirmed) R.string.vb_keepalive_lock_undo else R.string.vb_keepalive_lock_mark_done
                ),
                onConfirm = { setRecentsLockConfirmed(!isRecentsLockConfirmed()) }
            )
        )
    }

    private fun buildManualCard(
        dp: (Int) -> Int,
        contrasting: Boolean,
        title: String,
        subtitle: String,
        tip: String,
        confirmed: Boolean,
        primaryActionLabel: String?,
        onPrimaryAction: (() -> Unit)?,
        confirmLabel: String,
        onConfirm: () -> Unit
    ): MaterialCardView {
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_sheet))
            strokeWidth = if (!confirmed || contrasting) dp(1) else 0
            strokeColor = ContextCompat.getColor(
                this@VitaBridgeKeepAliveActivity,
                if (confirmed) R.color.vb_hair else R.color.vb_amber_border
            )
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
                addView(
                    TextView(this@VitaBridgeKeepAliveActivity).apply {
                        text = title
                        textSize = 15f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink))
                    }
                )
                addView(
                    TextView(this@VitaBridgeKeepAliveActivity).apply {
                        text = subtitle
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink3))
                        setPadding(0, dp(3), 0, 0)
                    }
                )
            }
        )
        topRow.addView(
            TextView(this).apply {
                text = getString(
                    if (confirmed) R.string.vb_keepalive_manual_confirmed else R.string.vb_keepalive_manual_pending
                )
                textSize = 11.5f
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        this@VitaBridgeKeepAliveActivity,
                        if (confirmed) R.color.vb_leaf_ink else R.color.vb_amber_ink
                    )
                )
                setBackgroundResource(
                    if (confirmed) R.drawable.vb_bg_pill_leaf_tint else R.drawable.vb_bg_pill_amber_tint
                )
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this, 18)
                setOnClickListener { onConfirm() }
            }
        )
        inner.addView(topRow)

        inner.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                addView(
                    TextView(this@VitaBridgeKeepAliveActivity).apply {
                        text = tip
                        textSize = 11.5f
                        setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink2))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
            }
        )

        inner.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
                if (!primaryActionLabel.isNullOrBlank() && onPrimaryAction != null) {
                    addView(
                        TextView(this@VitaBridgeKeepAliveActivity).apply {
                            text = primaryActionLabel
                            textSize = 12f
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_teal_ink))
                            setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
                            setPadding(dp(14), dp(7), dp(14), dp(7))
                            isClickable = true
                            isFocusable = true
                            VitaBridgeUiMode.applyRippleForeground(this, 18)
                            setOnClickListener { onPrimaryAction() }
                        }
                    )
                }
                addView(
                    TextView(this@VitaBridgeKeepAliveActivity).apply {
                        text = confirmLabel
                        textSize = 12f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(
                            this@VitaBridgeKeepAliveActivity,
                            if (confirmed) R.color.vb_ink2 else android.R.color.white,
                        ))
                        setBackgroundResource(
                            if (confirmed) R.drawable.vb_bg_pill_sunk_outline else R.drawable.vb_bg_pill_teal_solid
                        )
                        setPadding(dp(14), dp(7), dp(14), dp(7))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { marginStart = dp(8) }
                        isClickable = true
                        isFocusable = true
                        VitaBridgeUiMode.applyRippleForeground(this, 18)
                        setOnClickListener { onConfirm() }
                    }
                )
            }
        )

        card.addView(inner)
        return card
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

    private fun startCompanionAssociation(device: nodomain.freeyourgadget.gadgetbridge.impl.GBDevice) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mac = device.address ?: return
        val useLe = runCatching { device.deviceCoordinator.connectionType.usesBluetoothLE() }.getOrDefault(true)
        CompanionDeviceUtil.associateCompanion(
            this,
            mac,
            useLe,
            REQ_COMPANION_ASSOCIATE,
            {
                runOnUiThread {
                    CompanionDeviceUtil.StartObserving(this, mac)
                    GB.toast(this, getString(R.string.vb_permissions_association_success, device.aliasOrName), Toast.LENGTH_SHORT, GB.INFO)
                    refreshChecks()
                }
            },
            { err ->
                runOnUiThread {
                    GB.toast(this, getString(R.string.vb_permissions_association_failed, err ?: getString(R.string.vb_permissions_association_tip)), Toast.LENGTH_LONG, GB.WARN)
                }
            }
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_COMPANION_ASSOCIATE) {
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
    }
}
