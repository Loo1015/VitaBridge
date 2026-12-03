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
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.lifecycleScope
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
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeNotificationWatchdog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager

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
            get() = listOf(
                bluetoothOk,
                notificationListenerOk && notificationListenerBound,
                postNotificationsOk,
                batteryOptimizationIgnored,
                hcBackgroundReadOk
            ).count { !it }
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
        val btOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val listenerOk = VitaBridgeNotificationWatchdog.hasNotificationListenerPermission(context)
        val listenerBound = listenerOk && VitaBridgeNotificationWatchdog.isListenerConnected()

        val postNotifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryOk = pm?.isIgnoringBatteryOptimizations(context.packageName) == true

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

/**
 * 5-item Permission & Background Keep-Alive Health Check screen (vendor-agnostic):
 * 1. Bluetooth connect & scan permissions
 * 2. Notification Listener access (+ sideload restricted-settings tip)
 * 3. Persistent keep-alive notification permission (Android 13+)
 * 4. Ignore battery optimizations
 * 5. Health Connect background read permission
 */
class VitaBridgeKeepAliveActivity : AppCompatActivity() {

    private lateinit var rootContainer: LinearLayout
    private lateinit var summarySubtitle: TextView
    private lateinit var cardsBox: LinearLayout
    private var lastCheckStatus: VitaBridgeKeepAliveHelper.CheckStatus? = null
    private var checkJob: Job? = null

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshChecks()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val scroll = NestedScrollView(this).apply {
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
        rootContainer.addView(cardsBox)
        scroll.addView(rootContainer)
        setContentView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(20), bars.top + dp(10), dp(20), bars.bottom + dp(36))
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        if (VitaBridgeNotificationWatchdog.hasNotificationListenerPermission(this)
            && !VitaBridgeNotificationWatchdog.isListenerConnected()
        ) {
            if (VitaBridgeNotificationWatchdog.requestRebindIfNeeded(this, "keep_alive_resume", false)) {
                rootContainer.postDelayed({
                    if (!isFinishing && !isDestroyed) {
                        refreshChecks()
                    }
                }, 1200L)
            }
        }
        refreshChecks()
    }

    private fun refreshChecks(renderCached: Boolean = false) {
        val cached = lastCheckStatus.takeIf { renderCached }
        cached?.let(::render)
        checkJob?.cancel()
        checkJob = lifecycleScope.launch {
            val status = VitaBridgeKeepAliveHelper.evaluateFull(this@VitaBridgeKeepAliveActivity)
            lastCheckStatus = status
            if (status != cached) render(status)
        }
    }

    @SuppressLint("BatteryLife")
    private fun render(status: VitaBridgeKeepAliveHelper.CheckStatus) {
        val summary = VitaBridgeKeepAliveHelper.KeepAliveSummary(
            autoPendingCount = status.pendingCount,
            manualPendingCount = VitaBridgeKeepAliveHelper.evaluateManualPendingCount(this),
        )
        val decision = summary.decision
        summarySubtitle.text = when (decision.label) {
            LampLabel.AUTO_PENDING -> "有 ${decision.count} 项待开启 · 开启后可降低后台断连风险"
            LampLabel.MANUAL_PENDING -> getString(R.string.vb_keepalive_summary_manual_pending, decision.count)
            else -> getString(R.string.vb_ui_s_6b5b71aa)
        }
        summarySubtitle.setTextColor(
            ContextCompat.getColor(this, if (decision.state == LampState.OK) R.color.vb_leaf_ink else R.color.vb_amber_ink)
        )

        cardsBox.removeAllViews()
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        val items = listOf(
            CheckItem(
                title = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_f159b442),
                subtitle = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_5c643b12),
                ok = status.bluetoothOk,
                actionLabel = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_762ec4b3),
                extraTip = null,
                onAction = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        permLauncher.launch(
                            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                        )
                    } else {
                        openAppDetails()
                    }
                }
            ),
            if (status.notificationListenerOk && !status.notificationListenerBound) {
                CheckItem(
                    title = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_1ae29aef),
                    subtitle = "已授予通知使用权，但系统当前未绑定监听服务（杀后台后常见），通知暂时无法送达",
                    ok = false,
                    actionLabel = "立即重连",
                    extraTip = "若点击重连后仍未恢复，请点右侧进入系统开关，关闭后再重新打开一次",
                    secondaryActionLabel = "系统开关",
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
                        GB.toast(this@VitaBridgeKeepAliveActivity, "已请求系统重新连接通知监听…", Toast.LENGTH_SHORT, GB.INFO)
                        rootContainer.postDelayed({
                            if (!isFinishing && !isDestroyed) {
                                refreshChecks()
                            }
                        }, 1200L)
                    }
                )
            } else {
                CheckItem(
                    title = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_1ae29aef),
                    subtitle = if (status.notificationListenerOk) {
                        "通知监听已连接并实时运行，可稳定转发微信、邮件、短信等应用提醒"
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
            },
            CheckItem(
                title = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_530ebc15),
                subtitle = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_c5431ab8),
                ok = status.postNotificationsOk,
                actionLabel = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_13ec1708),
                extraTip = null,
                onAction = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                    } else {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        }
                        runCatching { startActivity(intent) }.onFailure { openAppDetails() }
                    }
                }
            ),
            CheckItem(
                title = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_f8818810),
                subtitle = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_4c3fdb83),
                ok = status.batteryOptimizationIgnored,
                actionLabel = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_1f2998c9),
                extraTip = null,
                onAction = {
                    val req = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    runCatching { startActivity(req) }.onFailure {
                        runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                            .onFailure { openAppDetails() }
                    }
                }
            ),
            CheckItem(
                title = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_2217d123),
                subtitle = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_c9eb9d48),
                ok = status.hcBackgroundReadOk,
                actionLabel = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_762ec4b3),
                extraTip = null,
                onAction = {
                    startActivity(Intent(this, VitaBridgeHealthConnectActivity::class.java))
                }
            )
        )

        val contrasting = VitaBridgeUiMode.isContrastingSurfaces(this)
        for (item in items) {
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                radius = dp(20).toFloat()
                cardElevation = dp(2).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_sheet))
                strokeWidth = when {
                    !item.ok -> dp(1)
                    contrasting -> dp(1)
                    else -> 0
                }
                strokeColor = ContextCompat.getColor(
                    this@VitaBridgeKeepAliveActivity,
                    if (!item.ok) R.color.vb_amber_border else R.color.vb_hair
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

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            }
            textCol.addView(
                TextView(this).apply {
                    text = item.title
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink))
                }
            )
            textCol.addView(
                TextView(this).apply {
                    text = item.subtitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink3))
                    setPadding(0, dp(3), 0, 0)
                }
            )
            topRow.addView(textCol)

            if (item.ok) {
                topRow.addView(
                    TextView(this).apply {
                        text = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_d78cde07)
                        textSize = 11.5f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_leaf_ink))
                        setBackgroundResource(R.drawable.vb_bg_pill_leaf_tint)
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                    }
                )
            } else {
                topRow.addView(
                    TextView(this).apply {
                        text = item.actionLabel
                        textSize = 12f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, android.R.color.white))
                        setBackgroundResource(R.drawable.vb_bg_pill_teal_solid)
                        setPadding(dp(14), dp(7), dp(14), dp(7))
                        isClickable = true
                        isFocusable = true
                        VitaBridgeUiMode.applyRippleForeground(this, 18)
                        setOnClickListener { item.onAction() }
                    }
                )
            }
            inner.addView(topRow)

            if (!item.extraTip.isNullOrBlank()) {
                val tipRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                    setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }
                tipRow.addView(
                    TextView(this).apply {
                        text = item.extraTip
                        textSize = 11.5f
                        setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink2))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
                if (!item.secondaryActionLabel.isNullOrBlank() && item.onSecondaryAction != null) {
                    tipRow.addView(
                        TextView(this).apply {
                            text = item.secondaryActionLabel
                            textSize = 11.5f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_teal_ink))
                            setPadding(dp(8), dp(2), 0, dp(2))
                            isClickable = true
                            isFocusable = true
                            setOnClickListener { item.onSecondaryAction.invoke() }
                        }
                    )
                }
                inner.addView(tipRow)
            }

            card.addView(inner)
            cardsBox.addView(card)
        }

        renderAdvancedKeepAliveGuide(dp, contrasting)
        renderManualKeepAliveCards(dp, contrasting)
        VitaBridgeUiMode.disableClippingRecursively(cardsBox)
    }

    private fun renderAdvancedKeepAliveGuide(dp: (Int) -> Int, contrasting: Boolean) {
        cardsBox.addView(
            TextView(this).apply {
                text = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_da56ff3b)
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink3))
                setPadding(dp(4), dp(8), dp(4), dp(8))
            }
        )

        // 1. CompanionDeviceManager association card (Android 8+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val wearables = runCatching {
                GBApplication.app().deviceManager.devices.filterNot { VitaBridgeScalePowerManager.isScaleDevice(it) }
            }.getOrDefault(emptyList())
            val associated = wearables.filter { dev ->
                !dev.address.isNullOrBlank() && CompanionDeviceUtil.isCompanionAssociated(this, dev.address)
            }
            val allAssociated = wearables.isNotEmpty() && associated.size == wearables.size

            val compCard = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                radius = dp(20).toFloat()
                cardElevation = dp(2).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_sheet))
                strokeWidth = if (contrasting) dp(1) else 0
                strokeColor = ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_hair)
            }
            val compInner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            val compRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            compRow.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(10)
                    }
                    addView(
                        TextView(this@VitaBridgeKeepAliveActivity).apply {
                            text = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_4cb6eeb1)
                            textSize = 15f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink))
                        }
                    )
                    addView(
                        TextView(this@VitaBridgeKeepAliveActivity).apply {
                            text = when {
                                wearables.isEmpty() -> this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_4053a97c)
                                allAssociated -> "已关联 ${associated.size} 台穿戴设备，系统会优先保留后台蓝牙连接与通知服务"
                                else -> this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_3614c5ae)
                            }
                            textSize = 12f
                            setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink3))
                            setPadding(0, dp(3), 0, 0)
                        }
                    )
                }
            )
            when {
                allAssociated -> {
                    compRow.addView(
                        TextView(this).apply {
                            text = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_1efeec44)
                            textSize = 11.5f
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_leaf_ink))
                            setBackgroundResource(R.drawable.vb_bg_pill_leaf_tint)
                            setPadding(dp(12), dp(6), dp(12), dp(6))
                        }
                    )
                }
                wearables.isNotEmpty() -> {
                    compRow.addView(
                        TextView(this).apply {
                            text = this@VitaBridgeKeepAliveActivity.getString(R.string.vb_ui_s_a1988454)
                            textSize = 12f
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, android.R.color.white))
                            setBackgroundResource(R.drawable.vb_bg_pill_teal_solid)
                            setPadding(dp(14), dp(7), dp(14), dp(7))
                            isClickable = true
                            isFocusable = true
                            VitaBridgeUiMode.applyRippleForeground(this, 18)
                            setOnClickListener { promptCompanionAssociation(wearables) }
                        }
                    )
                }
            }
            compInner.addView(compRow)
            compCard.addView(compInner)
            cardsBox.addView(compCard)
        }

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
                    GB.toast(this, "已完成 ${device.aliasOrName} 伴侣设备关联", Toast.LENGTH_SHORT, GB.INFO)
                    refreshChecks()
                }
            },
            { err ->
                runOnUiThread {
                    GB.toast(this, "伴侣设备关联未完成：${err ?: "请确认设备已开启并靠近手机"}", Toast.LENGTH_LONG, GB.WARN)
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
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }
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
