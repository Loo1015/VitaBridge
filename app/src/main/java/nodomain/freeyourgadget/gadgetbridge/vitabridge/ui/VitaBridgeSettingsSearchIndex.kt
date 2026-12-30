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

import java.util.Locale

/** Search entries are also the stable identifiers used by the settings screens. */
internal object VitaBridgeSettingsSearchIndex {
    enum class Area(val zh: String, val en: String) {
        PROFILE("个人资料", "Profile"),
        NOTIFICATIONS("通知转发", "Notification forwarding"),
        HEALTH("健康数据", "Health data"),
        CONNECTION("连接与服务", "Connection & services"),
        PREFERENCES("应用偏好", "App preferences"),
        WEATHER("天气推送", "Weather push"),
        ADVANCED("高级设置", "Advanced settings"),
        HELP("关于与帮助", "About & help");

        fun title(chinese: Boolean) = if (chinese) zh else en
    }

    enum class Destination { SETTINGS_ROW, NOTIFICATION_ROW, WEATHER_ROW, ADVANCED_ROW, PAGE }

    enum class Entry(
        val area: Area,
        private val zh: String,
        private val en: String,
        private val aliases: String = "",
        val destination: Destination = Destination.PAGE,
    ) {
        PROFILE(Area.PROFILE, "个人资料", "Profile", "身高 体重 步数目标 height weight steps goal"),
        NOTIFICATIONS(Area.NOTIFICATIONS, "通知转发", "Notification forwarding"),
        FORWARDED_APPS(Area.NOTIFICATIONS, "转发应用", "Forwarded apps", "白名单 黑名单 通知应用 whitelist blacklist"),
        CALLS(Area.NOTIFICATIONS, "来电提醒", "Incoming calls", "电话 短信 call notification", Destination.NOTIFICATION_ROW),
        VOIP(Area.NOTIFICATIONS, "应用通话提醒", "App call alerts", "微信语音 语音通话 视频通话 应用语音通话提醒 VoIP voice calls", Destination.NOTIFICATION_ROW),
        CALL_MUTE_PHONE(Area.NOTIFICATIONS, "来电静音时同步静音手机", "Silence phone on call mute", "停止震动 静音来电 运营商来电 手机静音 情景模式 call mute silence ringer vibrate cellular", Destination.NOTIFICATION_ROW),
        SCREEN_ON(Area.NOTIFICATIONS, "亮屏时不推送", "Pause while screen is on", "亮屏不推 锁屏 notification screen on", Destination.NOTIFICATION_ROW),
        PHONE_DND(Area.NOTIFICATIONS, "手机勿扰时不推送", "Silence during phone Do Not Disturb", "勿扰 勿扰模式 免打扰 定时勿扰 睡眠模式 do not disturb dnd scheduled zen mode", Destination.NOTIFICATION_ROW),
        PUSH_HOURS(Area.NOTIFICATIONS, "允许推送时段", "Allowed notification hours", "勿扰 免打扰 静默 quiet hours do not disturb DND", Destination.NOTIFICATION_ROW),
        HEALTH_CONNECT(Area.HEALTH, "Health Connect", "Health Connect", "健康互联 健康连接 HC 授权 permissions 心率 heart rate"),
        OUTLETS(Area.HEALTH, "导出与推送", "Export & push", "数据出口 数据同步 data outlets"),
        JSONL(Area.HEALTH, "JSONL 文件导出", "JSONL file export", "自动导出 SAF 网盘 本地目录 file export"),
        WEBHOOK(Area.HEALTH, "Webhook 推送", "Webhook push", "服务器 HTTP web hook"),
        BACKUP(Area.HEALTH, "备份与迁移", "Backup & migration", "恢复 整库备份 厂商数据导入 restore import"),
        VENDOR_MIGRATION(Area.HEALTH, "官方导出包迁移", "Vendor export migration", "官方导出包 历史迁移 小米运动健康 华为运动健康 荣耀 Zepp Life Mi Fitness Huawei Health vendor migration export import"),
        HC_HISTORY_RECOVERY(Area.HEALTH, "从 Health Connect 恢复历史", "Recover history from Health Connect", "恢复 历史 丢失 数据 找回 Health Connect recover restore history"),
        BLUETOOTH_RECONNECT(Area.ADVANCED, "蓝牙开启后自动重连", "Reconnect when Bluetooth turns on", "蓝牙重连 自动连接 auto connect", Destination.ADVANCED_ROW),
        KEEP_ALIVE(Area.CONNECTION, "后台运行检查", "Background operation check", "连接与服务 保活 电池优化 权限 keep alive keepalive battery optimization"),
        WEATHER_AUTO(Area.WEATHER, "自动推送天气", "Automatic weather push", "天气自动推送 内置天气 Open-Meteo OpenMeteo forecast", Destination.WEATHER_ROW),
        WEATHER_LOCATION(Area.WEATHER, "天气位置", "Weather location", "位置 定位 手动坐标 经纬度 location GPS coordinates", Destination.WEATHER_ROW),
        WEATHER_INTERVAL(Area.WEATHER, "推送间隔", "Update interval", "天气推送间隔 频率 weather push interval schedule", Destination.WEATHER_ROW),
        WEATHER_REFRESH(Area.WEATHER, "立即刷新", "Refresh weather now", "天气更新 更新天气 update weather", Destination.WEATHER_ROW),
        THEME(Area.PREFERENCES, "主题", "Theme", "主题模式 深色 浅色 跟随系统 dark mode light mode system", Destination.SETTINGS_ROW),
        LANGUAGE(Area.PREFERENCES, "应用语言", "App language", "语言与单位 中文 英文 locale", Destination.SETTINGS_ROW),
        UNITS(Area.PREFERENCES, "计量单位", "Measurement units", "公制 英制 距离单位 体重单位 温度单位 metric imperial kg lb Celsius Fahrenheit", Destination.SETTINGS_ROW),
        SCREENSHOTS(Area.ADVANCED, "截屏保护", "Screenshot protection", "截图 录屏 screenshot secure 隐私 隐私保护 privacy", Destination.ADVANCED_ROW),
        TODAY_LAYOUT(Area.PREFERENCES, "首页展示方案", "Today layout", "今日 卡片 人群预设 首页布局 dashboard cards preset", Destination.SETTINGS_ROW),
        WATCHFACES(Area.CONNECTION, "表盘中心", "Watchface center", "表盘 watch face watchfaces"),
        SCALE_POWER(Area.CONNECTION, "体脂秤唤醒策略", "Scale wake policy", "体脂秤 体重秤 功耗 智能秤 smart body fat scale Bluetooth power"),
        ADVANCED(Area.ADVANCED, "高级设置", "Advanced settings"),
        BOOT(Area.ADVANCED, "开机自启", "Start on boot", "自启动 autostart reboot", Destination.ADVANCED_ROW),
        SYNC_TIME(Area.ADVANCED, "连接校时", "Sync time on connect", "同步时间 时钟 time clock", Destination.ADVANCED_ROW),
        AMOLED(Area.PREFERENCES, "纯黑背景", "Pure black background", "AMOLED OLED 暗色 深色 dark", Destination.SETTINGS_ROW),
        CONTRAST(Area.PREFERENCES, "卡片对比度", "Card contrast", "对比色 表面 contrasting surfaces", Destination.SETTINGS_ROW),
        TILES(Area.ADVANCED, "系统快捷磁贴", "Quick Settings tiles", "系统磁贴 快捷设置 QS"),
        NOTIFICATION_RULES(Area.ADVANCED, "高级通知规则", "Advanced notification rules", "通知细则 通知管理 超时 提醒间隔 长文本 过滤 notification rules timeout filtering"),
        AUTOMATIONS(Area.ADVANCED, "定时导出任务", "Scheduled export tasks", "定时任务 自动化 工具 DB ZIP GPX FIT scheduled tasks automations"),
        INTEGRATIONS(Area.ADVANCED, "第三方集成", "Third-party integrations", "第三方应用"),
        NAVIGATION_APPS(Area.ADVANCED, "导航应用转发", "Navigation apps", "导航 OsmAnd Google Maps CoMaps navigation"),
        OPENTRACKS(Area.ADVANCED, "OpenTracks", "OpenTracks", "轨迹 运动记录 opentracks"),
        SLEEP_AS_ANDROID(Area.ADVANCED, "Sleep as Android", "Sleep as Android", "睡眠追踪 sleep as android"),
        MAPS_SETTINGS(Area.ADVANCED, "地图设置", "Map settings", "地图 轨迹地图 maps"),
        ELEVATION_SETTINGS(Area.ADVANCED, "海拔修正", "Elevation correction", "海拔 高度 DEM HGT elevation"),
        DIAGNOSTICS(Area.ADVANCED, "诊断与兼容", "Diagnostics & compatibility", "兼容性"),
        DIAGNOSTICS_FEEDBACK(Area.ADVANCED, "诊断与反馈", "Diagnostics & feedback", "问题反馈 日志导出 排查 feedback bug report"),
        DEBUG_CONSOLE(Area.ADVANCED, "调试台", "Debug console", "调试 手动添加 添加测试设备 MAC debug add test device manual mac"),
        DISCOVERY_PAIRING(Area.ADVANCED, "蓝牙配对与发现", "Bluetooth discovery & pairing", "蓝牙配对 发现设备 扫描 配对 discovery pairing scan"),
        DEVELOPER_OPTIONS(Area.ADVANCED, "开发者选项", "Developer options", "开发者 文件日志 追踪 实验性功能 Intent developer logs trace experimental"),
        ABOUT(Area.HELP, "关于与帮助", "About & help", "VitaBridge 许可证 版本 license version"),
        FAQ(Area.HELP, "常见问题", "FAQ", "帮助 frequently asked questions"),
        SUPPORTED_DEVICES(Area.HELP, "兼容设备", "Supported devices", "设备兼容性 兼容列表 compatibility");

        val id: String get() = name
        fun title(chinese: Boolean) = if (chinese) zh else en

        fun matchScore(query: String, terms: List<String>): Int? {
            val titles = listOf(normalize(zh), normalize(en))
            if (query in titles) return 0
            if (titles.any { it.startsWith(query) }) return 1
            if (titles.any { query in it }) return 2
            val searchable = normalize("$zh $en $aliases ${area.zh} ${area.en}")
            return 3.takeIf { terms.all { term -> term in searchable } }
        }
    }

    val entries: List<Entry> get() = Entry.entries

    /**
     * Brand-neutral quick suggestions shown while the query is blank. Each query is a literal
     * search phrase (Chinese for the CJK suggestions, English for Health Connect) so a tap fills
     * the box and re-runs the same [search] path as typed input. The UI resolves its own display
     * labels from string resources; [query] is the canonical, normalization-stable value.
     */
    enum class Suggestion(val query: String) {
        KEEP_ALIVE("保活"),
        HEALTH_CONNECT("Health Connect"),
        WATCHFACES("表盘"),
        HEART_RATE("心率"),
        PRIVACY("隐私"),
    }

    /** Exact blank-query suggestion set, in display order. */
    fun blankQuerySuggestions(): List<Suggestion> = Suggestion.entries

    /** Every suggestion must lead to at least one real settings entry. */
    fun suggestionsResolve(): Boolean = blankQuerySuggestions().all { search(it.query).isNotEmpty() }

    /** Case-insensitive, punctuation-insensitive match for a tapped suggestion. */
    fun suggestionForQuery(rawQuery: String): Suggestion? {
        val normalized = normalize(rawQuery)
        return blankQuerySuggestions().firstOrNull { normalize(it.query) == normalized }
    }

    /** True when a non-blank query produced no hits; drives the no-result card. */
    fun isNoResult(rawQuery: String, results: List<Entry>): Boolean =
        rawQuery.isNotBlank() && results.isEmpty() && normalize(rawQuery).isNotEmpty()

    fun find(id: String?): Entry? = entries.firstOrNull { it.id == id }

    fun originalNotificationEntry(key: String?): Entry? = when (key) {
        "notification_mode_calls" -> Entry.CALLS
        "notification_support_voip_calls" -> Entry.VOIP
        "notification_mute_phone_ringer" -> Entry.CALL_MUTE_PHONE
        "notifications_generic_whenscreenon" -> Entry.SCREEN_ON
        "notification_filter" -> Entry.PHONE_DND
        "notification_times_enabled", "notification_times_start", "notification_times_end",
        "notification_times_category" -> Entry.PUSH_HOURS
        "pref_key_blacklist" -> Entry.FORWARDED_APPS
        else -> null
    }

    fun search(rawQuery: String): List<Entry> {
        val query = normalize(rawQuery)
        if (query.isEmpty()) return entries
        val terms = query.split(' ')
        return entries.mapNotNull { entry -> entry.matchScore(query, terms)?.let { entry to it } }
            .sortedBy { (_, score) -> score }
            .map { (entry, _) -> entry }
    }

    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private fun normalize(text: String) = text.lowercase(Locale.ROOT).replace(separators, " ").trim()
}
