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
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider

object VitaBridgeKeepAliveHelper {
    data class CheckStatus(
        val bluetoothOk: Boolean,
        val notificationListenerOk: Boolean,
        val postNotificationsOk: Boolean,
        val batteryOptimizationIgnored: Boolean,
        val hcBackgroundReadOk: Boolean
    ) {
        val pendingCount: Int
            get() = listOf(
                bluetoothOk,
                notificationListenerOk,
                postNotificationsOk,
                batteryOptimizationIgnored,
                hcBackgroundReadOk
            ).count { !it }
    }

    fun evaluateSyncPart(context: Context): CheckStatus {
        val btOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val listenerOk = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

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
            hcBackgroundReadOk = true
        )
    }

    suspend fun evaluateFull(context: Context): CheckStatus {
        val base = evaluateSyncPart(context)
        val hcBgOk = withContext(Dispatchers.IO) {
            try {
                val client = HealthConnectClientProvider.healthConnectInit(context) ?: return@withContext false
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
            setBackgroundResource(R.drawable.vb_bg_paper_canvas)
            clipChildren = false
            clipToPadding = false
            isFillViewport = true
        }
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(36))
        }

        // Top back + title row
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(14))
        }
        val backBtn = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setBackgroundResource(R.drawable.vb_bg_round_btn)
            elevation = dp(2).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
            addView(
                ImageView(this@VitaBridgeKeepAliveActivity).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                    rotation = 180f
                    setImageResource(R.drawable.ic_vb_chev)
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
                text = "权限与后台保活体检"
                textSize = 22f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_ink))
            }
        )
        summarySubtitle = TextView(this).apply {
            text = "正在检查 5 项运行条件…"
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
        refreshChecks()
    }

    private fun refreshChecks() {
        lifecycleScope.launch {
            val status = VitaBridgeKeepAliveHelper.evaluateFull(this@VitaBridgeKeepAliveActivity)
            render(status)
        }
    }

    @SuppressLint("BatteryLife")
    private fun render(status: VitaBridgeKeepAliveHelper.CheckStatus) {
        val pending = status.pendingCount
        summarySubtitle.text = if (pending == 0) {
            "5 项关键权限全部正常 · 防系统后台杀进程"
        } else {
            "有 $pending 项待开启 · 开启后可显著降低系统杀后台与断连风险"
        }
        summarySubtitle.setTextColor(
            ContextCompat.getColor(this, if (pending == 0) R.color.vb_leaf_ink else R.color.vb_amber_ink)
        )

        cardsBox.removeAllViews()
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        val items = listOf(
            CheckItem(
                title = "蓝牙连接与扫描权限",
                subtitle = "用于自动连接穿戴设备与休眠型体脂秤唤醒监听",
                ok = status.bluetoothOk,
                actionLabel = "去授权",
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
            CheckItem(
                title = "通知使用权",
                subtitle = "用于将手机上勾选的应用消息推送到手环",
                ok = status.notificationListenerOk,
                actionLabel = "去开启",
                extraTip = "侧载安装若开关为灰色，请在系统应用详情右上角允许「受限设置」",
                secondaryActionLabel = "打开应用详情",
                onSecondaryAction = { openAppDetails() },
                onAction = {
                    runCatching {
                        startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                    }.onFailure { openAppDetails() }
                }
            ),
            CheckItem(
                title = "常驻保活通知权限",
                subtitle = "Android 13+ 未开启常驻通知会被系统更容易清理后台服务",
                ok = status.postNotificationsOk,
                actionLabel = "去开启",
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
                title = "忽略电池优化",
                subtitle = "允许后台保持蓝牙连接与定时 Health Connect 数据同步",
                ok = status.batteryOptimizationIgnored,
                actionLabel = "去设置",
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
                title = "Health Connect 后台读取",
                subtitle = "锁屏或后台状态下自动拉取外部运动与体征数据并推送出口",
                ok = status.hcBackgroundReadOk,
                actionLabel = "去授权",
                extraTip = null,
                onAction = {
                    startActivity(Intent(this, HealthConnectPreferencesActivity::class.java))
                }
            )
        )

        for (item in items) {
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                radius = dp(20).toFloat()
                cardElevation = dp(2).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_sheet))
                strokeWidth = if (item.ok) 0 else dp(1)
                strokeColor = ContextCompat.getColor(this@VitaBridgeKeepAliveActivity, R.color.vb_amber_border)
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
                        text = "已开启"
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
}
