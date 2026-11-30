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

import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen

/**
 * Cleans up legacy Gadgetbridge preference screens ("pref_screen_general" & "pref_screen_user_interface")
 * in the VitaBridge flavor without modifying upstream preferences.xml:
 * - Removes confusing legacy main-screen/drawer toggles & raw "Gadgetbridge" explanations from UI settings.
 * - Moves Language & Units to the very top of General Settings and groups startup/Bluetooth switches
 *   neatly at the bottom with plain-language descriptions.
 */
object VitaBridgeSettingsRefiner {

    @JvmStatic
    fun refine(fragment: PreferenceFragmentCompat, rootKey: String?) {
        if (!VitaBridgeUiMode.isEnabled()) return
        when (rootKey) {
            "pref_screen_user_interface" -> refineUserInterface(fragment)
            "pref_screen_general" -> refineGeneral(fragment)
        }
    }

    private fun refineUserInterface(fragment: PreferenceFragmentCompat) {
        val screen = fragment.preferenceScreen ?: return
        fragment.activity?.title = "主题外观与深色模式"

        // Hide raw Gadgetbridge dynamic color explanation & legacy main-screen drawer/bottom-nav toggles
        fragment.findPreference<Preference>("pref_theme_dynamic_colors_explanation")?.isVisible = false
        fragment.findPreference<Preference>("pref_key_contrasting_surfaces")?.isVisible = false
        fragment.findPreference<Preference>("pref_screen_main")?.isVisible = false

        // Clean plain-language copy for remaining appearance items
        fragment.findPreference<Preference>("pref_key_theme")?.apply {
            order = 10
            title = "主题模式"
        }
        fragment.findPreference<Preference>("pref_key_theme_amoled_black")?.apply {
            order = 20
            title = "深色模式下使用纯黑背景 (AMOLED)"
            summary = "在 OLED 屏幕上更省电，呈现极简纯黑底色"
        }
        fragment.findPreference<Preference>("pref_key_accent_color")?.apply {
            order = 30
            title = "主题强调色"
        }
        fragment.findPreference<Preference>("block_screenshots")?.apply {
            order = 40
            title = "隐私保护 · 禁止系统截屏"
            summary = "开启后在应用内屏蔽截屏与最近任务缩略图预览"
        }
        fragment.findPreference<Preference>("pref_refresh_on_swipe")?.apply {
            order = 50
            title = "首页下拉触发设备同步"
            summary = "在主页顶部下拉即可触发已连接手环/手表同步数据"
        }
    }

    private fun refineGeneral(fragment: PreferenceFragmentCompat) {
        val ctx = fragment.context ?: return
        val screen: PreferenceScreen = fragment.preferenceScreen ?: return
        fragment.activity?.title = "语言、单位与位置"

        // 1. Language & Units right at the very top (matching the entry description)
        fragment.findPreference<Preference>("language_category")?.apply {
            order = 10
            title = "界面语言"
        }
        fragment.findPreference<Preference>("pref_key_units")?.apply {
            order = 20
            title = "计量单位（公里 / 公斤 / ℃）"
        }
        fragment.findPreference<Preference>("pref_key_datetime")?.apply {
            order = 30
            title = "设备时间同步"
        }

        // 2. Location category right after datetime
        for (i in 0 until screen.preferenceCount) {
            val child = screen.getPreference(i)
            if (child is PreferenceCategory && child.findPreference<Preference>("location_aquire") != null) {
                child.order = 40
                child.title = "位置与天气坐标"
                child.summary = "用于手表/手环日出日落时间与天气定位（支持自动刷新）"
                child.findPreference<Preference>("location_aquire")?.apply {
                    title = "立即获取当前位置"
                    summary = "通过手机融合定位/网络定位更新下方经纬度坐标"
                }
                child.findPreference<Preference>("use_updated_location_if_available")?.apply {
                    title = "自动使用最新位置"
                    summary = "设备请求坐标时自动读取手机最新位置，无需手动重复定位"
                }
                break
            }
        }

        // 3. Move startup & Bluetooth behavior toggles neatly to the bottom with clear Chinese explanations
        val autoStart = fragment.findPreference<Preference>("general_autostartonboot")
        val autoConnectBt = fragment.findPreference<Preference>("general_autoconnectonbluetooth")
        val reconnectOnlyConnected = fragment.findPreference<Preference>("general_reconnectonlytoconnected")
        val showChangelog = fragment.findPreference<Preference>("show_changelog")

        val startupCat = fragment.findPreference<PreferenceCategory>("vb_cat_startup_bt")
            ?: PreferenceCategory(ctx).apply {
                key = "vb_cat_startup_bt"
                order = 50
                title = "启动与蓝牙连接行为"
                isIconSpaceReserved = false
                screen.addPreference(this)
            }

        listOfNotNull(autoStart, autoConnectBt, reconnectOnlyConnected, showChangelog).forEach { pref ->
            screen.removePreference(pref)
            startupCat.addPreference(pref)
        }

        autoStart?.apply {
            order = 10
            title = "开机自动启动后台服务"
            summary = "手机重启后自动在后台恢复手环/手表连接"
        }
        autoConnectBt?.apply {
            order = 20
            title = "打开系统蓝牙时自动回连"
            summary = "手机蓝牙从关闭重新打开时，自动连接已配对的常连手环/手表（省去手动重连）"
        }
        reconnectOnlyConnected?.apply {
            order = 30
            title = "仅回连上次保持连接的设备"
            summary = "重启服务时只自动连接上次在线的设备，不强行唤醒已手动断开的设备"
        }
        showChangelog?.apply {
            order = 40
            title = "版本更新后显示更新说明"
            summary = "安装新版本首次打开时弹出本次更新日志"
        }
    }
}
