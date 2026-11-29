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

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.preference.PreferenceManager
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractSettingsActivityV2
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.activities.DataManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.NotificationManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SleepAsAndroidPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.automations.AutomationsSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartsPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.debug.DebugActivityV2
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryPairingPreferenceActivity
import nodomain.freeyourgadget.gadgetbridge.activities.elevation.ElevationSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.maps.MapsSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppListActivity
import nodomain.freeyourgadget.gadgetbridge.activities.quicksettings.QuickSettingsPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper

/**
 * Clean VitaBridge-styled grouped settings hub ensuring every P4 settings entry
 * opens content 100% consistent with its title and plain-language description.
 */
class VitaBridgeSettingsGroupActivity : AppCompatActivity() {

    private lateinit var contentBox: LinearLayout
    private var mode: String = MODE_NOTIFICATIONS

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_NOTIFICATIONS
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        val scroll = NestedScrollView(this).apply {
            setBackgroundResource(R.drawable.vb_bg_paper_canvas)
            clipChildren = false
            clipToPadding = false
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(36))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(14))
        }
        header.addView(
            FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setBackgroundResource(R.drawable.vb_bg_round_btn)
                elevation = dp(2).toFloat()
                isClickable = true
                isFocusable = true
                setOnClickListener { finish() }
                addView(
                    ImageView(this@VitaBridgeSettingsGroupActivity).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                        rotation = 180f
                        setImageResource(R.drawable.ic_vb_chev)
                        setColorFilter(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink))
                    }
                )
            }
        )
        header.addView(
            TextView(this).apply {
                text = titleForMode(mode)
                textSize = 22f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                }
            }
        )

        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        root.addView(header)
        root.addView(contentBox)
        scroll.addView(root)
        setContentView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(20), bars.top + dp(10), dp(20), bars.bottom + dp(36))
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        renderMode()
    }

    private fun renderMode() {
        contentBox.removeAllViews()
        when (mode) {
            MODE_NOTIFICATIONS -> renderNotifications()
            MODE_APPEARANCE -> renderAppearance()
            MODE_CONNECTION -> renderConnection()
            MODE_DATA_BACKUP -> renderDataBackup()
            MODE_OTHER -> renderOther()
            MODE_DEVELOPER -> renderDeveloper()
        }
        VitaBridgeUiMode.disableClippingRecursively(contentBox)
    }

    private fun renderNotifications() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)

        // Top primary entry: App whitelist / filter list
        addSectionTitle("应用白名单与过滤")
        addActionCard(
            listOf(
                ActionRow(
                    title = "选择要推送的应用",
                    subtitle = "勾选允许转发到手环/手表的应用（社交与支付类已自动置顶）"
                ) { startActivity(Intent(this, NotificationAppListActivity::class.java)) }
            )
        )

        // High-frequency global rules directly accessible on the same screen
        addSectionTitle("全局高频规则")
        val pushWhenScreenOn = prefs.getBoolean("notifications_generic_whenscreenon", false)
        val callsEnabled = prefs.getString("notification_mode_calls", "always") != "never"
        val voipCalls = prefs.getBoolean("notification_support_voip_calls", false)
        val quietHoursEnabled = prefs.getBoolean("notification_times_enabled", false)
        val startStr = prefs.getString("notification_times_start", "08:00") ?: "08:00"
        val endStr = prefs.getString("notification_times_end", "22:00") ?: "22:00"

        addSwitchCard(
            listOf(
                SwitchRow(
                    title = "手机亮屏时不推送",
                    subtitle = "正在看手机时避免手环/手表重复震动打扰",
                    checked = !pushWhenScreenOn
                ) { checked ->
                    prefs.edit { putBoolean("notifications_generic_whenscreenon", !checked) }
                },
                SwitchRow(
                    title = "来电提醒",
                    subtitle = "手机来电时手环/手表同步震动并显示来电信息",
                    checked = callsEnabled
                ) { checked ->
                    prefs.edit { putString("notification_mode_calls", if (checked) "always" else "never") }
                },
                SwitchRow(
                    title = "微信 / 语音通话提醒",
                    subtitle = "同步转发 VoIP 网络通话提醒",
                    checked = voipCalls
                ) { checked ->
                    prefs.edit { putBoolean("notification_support_voip_calls", checked) }
                },
                SwitchRow(
                    title = "启用通知时段（夜间勿扰）",
                    subtitle = "仅在 $startStr – $endStr 转发通知，其余时段静默免打扰",
                    checked = quietHoursEnabled
                ) { checked ->
                    prefs.edit { putBoolean("notification_times_enabled", checked) }
                }
            )
        )

        addSectionTitle("更多通知选项")
        addActionCard(
            listOf(
                ActionRow(
                    title = "调整勿扰起止时间与详细规则",
                    subtitle = "设置允许时段起止点、超时、长文本与通知过滤细项"
                ) { startActivity(Intent(this, NotificationManagementActivity::class.java)) }
            )
        )
    }

    private fun renderAppearance() {
        addSectionTitle("外观、语言与单位")
        addActionCard(
            listOf(
                ActionRow(
                    title = "主题外观与深色模式",
                    subtitle = "切换浅色 / 深色 / 跟随系统与纯黑背景"
                ) { openSettingsScreen("pref_screen_user_interface") },
                ActionRow(
                    title = "语言与计量单位（公里 / 公斤 / ℃）",
                    subtitle = "切换界面语言、距离、体重与温度单位"
                ) { openSettingsScreen("pref_screen_general") }
            )
        )
    }

    private fun renderConnection() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)

        addSectionTitle("连接与自动重连")
        addSwitchCard(
            listOf(
                SwitchRow(
                    title = "开机自动启动服务",
                    subtitle = "手机重启后自动恢复设备后台连接",
                    checked = prefs.getBoolean("general_autostartonboot", true)
                ) { checked ->
                    prefs.edit { putBoolean("general_autostartonboot", checked) }
                },
                SwitchRow(
                    title = "开启蓝牙时自动重连",
                    subtitle = "系统蓝牙重新打开后自动回连已配对常连设备",
                    checked = prefs.getBoolean("general_autoconnectonbluetooth", false)
                ) { checked ->
                    prefs.edit { putBoolean("general_autoconnectonbluetooth", checked) }
                },
                SwitchRow(
                    title = "连接时自动同步时间",
                    subtitle = "手环重连后自动校准时间与时区",
                    checked = prefs.getBoolean("datetime_synconconnect", true)
                ) { checked ->
                    prefs.edit { putBoolean("datetime_synconconnect", checked) }
                }
            )
        )

        // Core selling point: Scale power-saving & reconnect strategy
        addSectionTitle("体脂秤省电与重连策略")
        val scales = GBApplication.app().deviceManager.devices.filter { dev ->
            runCatching { dev.deviceCoordinator.getDeviceKind(dev) }.getOrNull() == DeviceCoordinator.DeviceKind.SCALE
        }
        val scaleRows = mutableListOf<ActionRow>()
        if (scales.isNotEmpty()) {
            for (scale in scales) {
                scaleRows.add(
                    ActionRow(
                        title = "${scale.aliasOrName} · 省电与唤醒配置",
                        subtitle = "管理休眠型传感器按时段监听、称重后自动断开休眠等设备策略"
                    ) {
                        DeviceSettingsActivity.start(this, scale)
                    }
                )
            }
        }
        scaleRows.add(
            ActionRow(
                title = "称重后立即触发推送",
                subtitle = "称重完成后立即发送数据，无需保持体脂秤长连接"
            ) { startActivity(Intent(this, nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSettingsActivity::class.java)) }
        )
        addActionCard(scaleRows)
    }

    private fun renderDataBackup() {
        addSectionTitle("本机数据库与运动轨迹导出")
        addActionCard(
            listOf(
                ActionRow(
                    title = "数据库备份与还原",
                    subtitle = "导出或恢复本机完整健康数据库，更换手机时迁移历史记录"
                ) { startActivity(Intent(this, DataManagementActivity::class.java)) },
                ActionRow(
                    title = "定时导出 DB / GPX / FIT",
                    subtitle = "自动定时导出本机数据库、压缩包或运动轨迹文件（与 JSONL 出口独立）"
                ) { startActivity(Intent(this, AutomationsSettingsActivity::class.java)) }
            )
        )
    }

    private fun renderOther() {
        addSectionTitle("低频与扩展功能")
        addActionCard(
            listOf(
                ActionRow(
                    title = "图表与心率区间细节",
                    subtitle = "调整图表样式、心率分区阈值与步数目标细节"
                ) { startActivity(Intent(this, ChartsPreferencesActivity::class.java)) },
                ActionRow(
                    title = "地图瓦片与轨迹显示",
                    subtitle = "配置运动轨迹地图源与离线瓦片缓存"
                ) { startActivity(Intent(this, MapsSettingsActivity::class.java)) },
                ActionRow(
                    title = "海拔高度校正",
                    subtitle = "运动爬升与气压海拔修正参数"
                ) { startActivity(Intent(this, ElevationSettingsActivity::class.java)) },
                ActionRow(
                    title = "外部集成（导航转发 / 天气 / 第三方）",
                    subtitle = "OsmAnd、CoMaps、OpenTracks、天气推送等扩展"
                ) { openSettingsScreen("pref_screen_external_integrations") },
                ActionRow(
                    title = "Sleep as Android",
                    subtitle = "外部睡眠应用联动设置"
                ) { startActivity(Intent(this, SleepAsAndroidPreferencesActivity::class.java)) },
                ActionRow(
                    title = "下拉快捷磁贴",
                    subtitle = "自定义系统控制中心快捷开关"
                ) { startActivity(Intent(this, QuickSettingsPreferencesActivity::class.java)) }
            )
        )
    }

    private fun renderDeveloper() {
        addSectionTitle("调试与日志工具")
        addActionCard(
            listOf(
                ActionRow(
                    title = "设备调试台",
                    subtitle = "查看连接日志、发送测试指令、模拟事件与诊断设备状态"
                ) { startActivity(Intent(this, DebugActivityV2::class.java)) },
                ActionRow(
                    title = "蓝牙扫描与底层发现参数",
                    subtitle = "扫描兼容模式、底层配对绑定策略与设备发现选项"
                ) { startActivity(Intent(this, DiscoveryPairingPreferenceActivity::class.java)) },
                ActionRow(
                    title = "开发者选项（文件日志 / Trace / Intent）",
                    subtitle = "开启调试日志落盘、详细抓包追踪与外部 Intent 接口"
                ) { openSettingsScreen("pref_key_development") },
                ActionRow(
                    title = "完整传统设置树（调试用）",
                    subtitle = "打开未分组的全部历史兼容配置项"
                ) { startActivity(Intent(this, SettingsActivity::class.java)) }
            )
        )

        // Diagnostic manual system LE Bluetooth bonding moved to Developer Options
        val bands = GBApplication.app().deviceManager.devices.filter { dev ->
            runCatching { dev.deviceCoordinator.getDeviceKind(dev) }.getOrNull() != DeviceCoordinator.DeviceKind.SCALE
        }
        if (bands.isNotEmpty()) {
            addSectionTitle("系统蓝牙 LE 绑定诊断")
            val btRows = bands.map { dev ->
                val bonded = VitaBridgeBluetoothBondHelper.isSystemBonded(this, dev.address)
                ActionRow(
                    title = "${dev.aliasOrName} · ${if (bonded) "已建立系统 BLE 绑定" else "手动发起系统 BLE 配对"}",
                    subtitle = if (bonded) {
                        "设备已在系统蓝牙已配对列表可见（无需重复操作）"
                    } else {
                        "排障用：当系统蓝牙管理页未显示该设备时，点击手动触发 createBond(TRANSPORT_LE)"
                    }
                ) {
                    val res = VitaBridgeBluetoothBondHelper.requestSystemBondManually(this, dev)
                    val msg = when (res) {
                        VitaBridgeBluetoothBondHelper.BondTriggerResult.ALREADY_BONDED -> "设备已在系统蓝牙列表中显示"
                        VitaBridgeBluetoothBondHelper.BondTriggerResult.STARTED -> "已发起系统 BLE 配对，请留意系统弹窗与设备确认"
                        VitaBridgeBluetoothBondHelper.BondTriggerResult.MISSING_PERMISSION -> "缺少蓝牙连接权限，请先完成体检页授权"
                        else -> "发起系统配对未成功，请确认设备已亮屏并靠近手机"
                    }
                    GB.toast(this, msg, Toast.LENGTH_LONG, GB.INFO)
                    renderMode()
                }
            }
            addActionCard(btRows)
        }
    }

    private fun openSettingsScreen(screenKey: String) {
        startActivity(
            Intent(this, SettingsActivity::class.java).apply {
                putExtra(AbstractSettingsActivityV2.EXTRA_PREF_SCREEN, screenKey)
            }
        )
    }

    private fun addSectionTitle(title: String) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        contentBox.addView(
            TextView(this).apply {
                text = title
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink2))
                setPadding(dp(2), dp(14), 0, dp(8))
            }
        )
    }

    private fun addActionCard(rows: List<ActionRow>) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_sheet))
            strokeWidth = 0
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rows.forEachIndexed { idx, row ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(16), dp(14), dp(14), dp(14))
                setOnClickListener { row.onClick() }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            }
            col.addView(
                TextView(this).apply {
                    text = row.title
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink))
                }
            )
            col.addView(
                TextView(this).apply {
                    text = row.subtitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink3))
                    setPadding(0, dp(3), 0, 0)
                }
            )
            item.addView(col)
            item.addView(
                ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                    setImageResource(R.drawable.ic_vb_chev)
                    setColorFilter(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink4))
                }
            )
            box.addView(item)
            if (idx < rows.lastIndex) {
                box.addView(
                    View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                            marginStart = dp(16)
                            marginEnd = dp(16)
                        }
                        setBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_hair))
                    }
                )
            }
        }
        card.addView(box)
        contentBox.addView(card)
    }

    private fun addSwitchCard(rows: List<SwitchRow>) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_sheet))
            strokeWidth = 0
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rows.forEachIndexed { idx, row ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(14), dp(12))
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
            }
            col.addView(
                TextView(this).apply {
                    text = row.title
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink))
                }
            )
            col.addView(
                TextView(this).apply {
                    text = row.subtitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink3))
                    setPadding(0, dp(2), 0, 0)
                }
            )
            val sw = MaterialSwitch(this).apply {
                isChecked = row.checked
                setOnCheckedChangeListener { _, isChecked -> row.onToggle(isChecked) }
            }
            item.addView(col)
            item.addView(sw)
            box.addView(item)
            if (idx < rows.lastIndex) {
                box.addView(
                    View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                            marginStart = dp(16)
                            marginEnd = dp(16)
                        }
                        setBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_hair))
                    }
                )
            }
        }
        card.addView(box)
        contentBox.addView(card)
    }

    private fun titleForMode(mode: String): String = when (mode) {
        MODE_NOTIFICATIONS -> "手机通知推送到手环/手表"
        MODE_APPEARANCE -> "外观与语言"
        MODE_CONNECTION -> "连接与自动重连"
        MODE_DATA_BACKUP -> "数据与备份"
        MODE_OTHER -> "其他功能"
        MODE_DEVELOPER -> "开发者选项"
        else -> "设置"
    }

    private data class ActionRow(
        val title: String,
        val subtitle: String,
        val onClick: () -> Unit
    )

    private data class SwitchRow(
        val title: String,
        val subtitle: String,
        val checked: Boolean,
        val onToggle: (Boolean) -> Unit
    )

    companion object {
        private const val EXTRA_MODE = "vb_settings_group_mode"
        const val MODE_NOTIFICATIONS = "notifications"
        const val MODE_APPEARANCE = "appearance"
        const val MODE_CONNECTION = "connection"
        const val MODE_DATA_BACKUP = "data_backup"
        const val MODE_OTHER = "other"
        const val MODE_DEVELOPER = "developer"

        fun createIntent(context: Context, mode: String): Intent =
            Intent(context, VitaBridgeSettingsGroupActivity::class.java).apply {
                putExtra(EXTRA_MODE, mode)
            }
    }
}
