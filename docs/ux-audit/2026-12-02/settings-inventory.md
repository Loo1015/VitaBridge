# 原版设置资源索引

按源文件与 XML 父子层级列出声明项。显示条件、运行时追加项以及 VitaBridge 页面归属见 [审计报告](report.md)。无标题项保留偏好键或控件类型供定位。

## preferences.xml

- com.bytehamster.lib.preferencesearch.SearchPreference — `searchPreference`
- 常规设置 — `pref_screen_general`
  - 自动启动 — `general_autostartonboot`
  - 启动时显示更新日志 — `show_changelog`
  - 当蓝牙打开时连接到 Gadgetbridge 设备 — `general_autoconnectonbluetooth`
  - 仅重新连接到已连接的设备 — `general_reconnectonlytoconnected`
  - 语言和区域设置 — `language_category`
    - 语言 — `language`
    - 从右到左支持 — `pref_screen_rtl`
      - 从右到左 — `rtl`
      - 阿拉伯语语境 — `contextualArabic`
      - 从右到左最长字数 — `rtl_max_line_length`
  - 单位 — `pref_key_units`
    - 距离单位 — `unit_distance`
    - 气温单位 — `unit_temperature`
    - 重量单位 — `unit_weight`
    - 航海单位 — `units_nautical`
  - 日期和时间 — `pref_key_datetime`
    - 同步时间 — `datetime_synconconnect`
  - 位置
    - 获取位置 — `location_aquire`
    - 纬度 — `location_latitude`
    - 经度 — `location_longitude`
    - 保持位置更新 — `use_updated_location_if_available`
- 关于你 — `pref_category_activity_personal`
- 通知 — `pref_category_notifications`
- 用户界面 — `pref_screen_user_interface`
  - 注意：对于动态色彩主题，您需要在 Android 12+ 外观设置中启用壁纸颜色或调色板。 如果不这样做，Gadgetbridge 将使用默认的 Material 3 色彩。 — `pref_theme_dynamic_colors_explanation`
  - 主题 — `pref_key_theme`
  - 在深色主题中使用黑色背景 — `pref_key_theme_amoled_black`
  - 强调色 — `pref_key_accent_color`
  - 有颜色对比的界面 — `pref_key_contrasting_surfaces`
  - 阻止截图 — `block_screenshots`
  - 滑动刷新 — `pref_refresh_on_swipe`
  - 主屏幕 — `pref_screen_main`
    - 连接新设备按钮 — `display_add_device_fab`
    - 底部导航栏 — `display_bottom_navigation_bar`
    - 主要屏幕 — `main_screens`
    - 启动时显示哪个屏幕 — `default_main_screen`
  - 设备屏幕 — `pref_screen_devices`
    - 按最近连接日期排序 — `general_prefs_key_sort_by_last_connected_ts`
- 仪表板 — `pref_category_dashboard`
- 图表设置 — `pref_charts`
- 地图 — `pref_category_maps`
- 海拔更正 — `pref_category_elevation_correction`
- 自动化 — `pref_screen_automations`
- 快捷设置和设备控制器 — `pref_screen_quick_settings`
- 外部集成 — `pref_screen_external_integrations`
  - 导航应用 — `navigation_settings`
    - 支持的设备 — `maps_warning_supported_devices`
      - intent
    - 发送导航到手表 — `navigation_forward`
    - 即使屏幕开启时也通知 — `nagivation_screen_on`
    - 允许不支持的设备 — `navigation_allow_unsupported_devices`
    - 右侧通行 — `navigation_right_hand_traffic`
    - 导航应用 — `navigation_apps_selection`
      - OsmAnd(+) — `navigation_app_osmand`
      - OsmAnd 包名 — `pref_key_osmand_packagename`
      - 谷歌地图 — `navigation_app_gmaps`
      - CoMaps — `navigation_app_comaps`
  - OpenTracks 包名 — `opentracks_packagename`
  - Sleep As Android — `pref_category_sleepasandroid`
  - Health Connect — `pref_category_healthconnect`
  - 实时数据推送 — `pref_category_vitabridge_webhook`
  - 天气 — `pref_screen_weather`
    - 天气位置 (由LineageOS天气服务提供) — `weather_city`
  - 互联网助手 — `pref_category_internethelper`
  - 在线健康追踪器 — `pref_category_online_fitness_trackers`
- 发现和配对选项 — `pref_discovery_pairing`
- 开发者选项 — `pref_key_development`
  - 写入日志文件 — `log_to_file`
  - Trace 记录 — `log_level_trace`
  - 初始化日志记录 — `log_restart`
  - 崩溃时通知 — `crash_notification`
  - 意图接口 — `pref_screen_intent_api`
    - 蓝牙 — `pref_header_bluetooth`
      - 蓝牙 Intent API — `prefs_key_allow_bluetooth_intent_api`
    - 同步活动 — `pref_header_activity_sync`
      - 允许活动同步触发器 — `intent_api_allow_activity_sync`
      - 活动同步完成时广播 — `intent_api_broadcast_activity_sync`
    - 自动导出数据库 — `pref_header_auto_export_db`
      - 允许数据库导出 — `intent_api_allow_trigger_export`
      - 数据库导出时广播 — `intent_api_broadcast_export`
    - 自动导出数据为zip格式 — `pref_header_auto_export_zip`
      - 允许导出为zip — `intent_api_allow_trigger_zip_export`
      - 在zip导出后广播 — `intent_api_broadcast_zip_export`
    - 设置 — `pref_header_intent_global_settings`
      - 允许第三方应用修改设置 — `intent_api_allow_global_settings`
    - 调试 — `pref_header_debug`
      - 允许调试命令 — `intent_api_allow_debug_commands`
  - 实验设置 — `experimental_settings`
  - 常规公制计算 — `experimental_metrics`
- 已弃用的功能 — `pref_screen_deprecated_functionalities`
  - 以下功能已被弃用，并将很快从软件中删除。 \n如果您需要启用以下设置之一，请务必与项目团队联系。 — `pref_key_deprecated_functionalities`
  - 启用已弃用的通知收集监视服务 — `prefs_key_enable_deprecated_notificationcollectormonitor`
  - 废弃的 SMS 接收器 — `pref_header_deprecated_sms_receiver`
    - 废弃的 SMS 接收器 — `prefs_key_enable_deprecated_smsreceiver`
    - 短信 — `notification_mode_sms`
  - 已弃用的媒体控制 — `pref_header_media_control`
    - 已弃用的媒体控制 — `pref_deprecated_media_control`
    - 广播媒体按钮直接广播意图 — `mb_intents`
    - 首选音频播放器 — `audio_player`

## about_user.xml

- 关于你 — `pref_category_activity_personal`
  - 名称/别名 — `mi_user_alias`
  - 生日 — `activity_user_date_of_birth`
  - 性别 — `activity_user_gender`
  - 身高（厘米） — `activity_user_height_cm`
  - 体重（公斤） — `activity_user_weight_kg`
  - 步伐厘米长度 — `activity_user_step_length_cm`
- 目标 — `pref_category_targets`
  - 目标重量（千克） — `activity_user_goal_weight_kg`
  - 每天步数目标 — `fitness_goal`
  - 偏好的睡眠持续时间（分钟） — `activity_user_sleep_duration_minutes`
  - 每日目标：消耗动态卡路里 — `activity_user_calories_burnt`
  - 每日目标：距离（米） — `activity_user_distance_meters`
  - 每日目标：运动时长（分钟） — `activity_user_activetime_minutes`
  - 每日目标：站立时间 — `activity_user_goal_standing_hours`
  - 每日目标：脂肪燃烧时间（分钟） — `activity_user_goal_fat_burn_time_minutes`
  - 每日目标：饮水量（毫升） — `activity_user_goal_hydration_ml`

## notifications_preferences.xml

- 通知 — `pref_key_notifications`
  - Android 通知设置 — `notifications_settings`
  - 通知使用权 — `notifications_generic`
  - 即使屏幕开启时也通知 — `notifications_generic_whenscreenon`
  - …以及当开启屏保时 — `notifications_generic_when_screen_saver`
  - 忽略低优先级通知 — `notifications_ignore_low_priority`
  - 忽略工作资料通知 — `notifications_ignore_work_profile`
  - 忽略其他用户配置文件 — `notifications_ignore_other_users`
  - 首选长通知文本 — `notification_prefer_long_text`
  - 超出范围外时的缓存 — `notification_cache_while_disconnected`
  - 隐藏 Gadgetbridge 通知 — `minimize_priority`
  - Ping 铃声 — `ping_tone`
  - 来电 — `notification_mode_calls`
  - 启用 VoIP 应用呼叫 — `notification_support_voip_calls`
  - 来电通知延迟 — `notification_delay_calls`
  - Pebble 消息 — `notification_mode_pebblemsg`
  - 通知间隔最短时间 — `notifications_timeout`
  - 勿扰模式 — `notification_filter`
- 通知时间
  - 通知时间 — `notification_times_enabled`
  - 开始时间 — `notification_times_start`
  - 结束时间 — `notification_times_end`
- 单个应用设定
  - 应用列表 — `pref_key_blacklist`
- 隐私
  - 来电隐私模式 — `pref_call_privacy_mode`
  - 消息隐私模式 — `pref_message_privacy_mode`

## notification_app_settings.xml

- Preference — `notif_app_header`
- 发送通知 — `notif_app_send_state`
- Pebble 消息 — `notif_app_pebble_state`
- 过滤器
  - 过滤模式 — `notif_app_filter_mode`
  - 匹配 — `notif_app_filter_match`
  - 匹配为 — `notif_app_filter_syntax`
  - 忽略大小写 — `notif_app_filter_ignore_case`
  - 过滤单词 — `notif_app_filter_entries`
- 替换
  - 编辑替换 — `notif_app_replacements`
- 覆盖 — `notif_app_overrides_category`
  - 消息隐私模式 — `notif_app_privacy`
  - 屏幕开启时发送 — `notif_app_when_screen_on`
  - 首选长通知文本 — `notif_app_prefer_long_text`
  - 通知时间 — `notif_app_block_if_out_of_notification_times`
  - 忽略低优先级通知 — `notif_app_ignore_low_priority`
  - 转发仅本地的通知 — `notif_app_forward_local_only`
- 设备特殊设置 — `notif_app_devices_category`

## dashboard_preferences.xml

- 常规设置 — `pref_key_dashboard_general`
  - 在卡片上显示小组件 — `dashboard_cards_enabled`
  - 管理小组件 — `pref_dashboard_manage_widgets`
- 要包括的设备 — `pref_key_dashboard_devices`
  - 所有设备 — `dashboard_devices_all`
  - 选择设备… — `dashboard_devices_multiselect`

## charts_preferences.xml

- PreferenceCategory — `pref_charts_device`
- 图表设置 — `pref_charts`
  - 最大心率 — `chart_max_heart_rate`
  - 最小心率 — `chart_min_heart_rate`
  - 心率颜色 — `chart_heartrate_color_mode`
  - 启用左右滑动切换图表 — `charts_allow_swipe`
  - 睡眠范围 — `chart_sleep_range_mode`
  - 睡眠图表 — `chart_sleep_day_chart`
  - 在图表中显示平均值 — `charts_show_average`
  - 人体成分值 — `chart_weight_body_composition`
  - 图表范围 — `charts_range_period`
  - 显示睡眠平衡 — `charts_show_balance_sleep`
  - 显示步数平衡周期 — `charts_show_balance_steps`
  - 显示正在进行活动的弹出窗口 — `charts_show_ongoing_activity`
  - 在滚动前显示多少行睡眠信息 — `chart_sleep_lines_limit`
- 活动列表 — `pref_charts_activity_list`
  - 最小活动长度（分钟） — `chart_list_min_session_length`
  - 以暂停长度来分割活动（分钟） — `chart_list_max_idle_phase_length`
  - 每分钟检测到的最小活动步数 — `chart_list_min_steps_per_minute`
  - 每分钟检测跑步的最小步数 — `chart_list_min_steps_per_minute_for_run`
- 关于你 — `pref_category_activity_personal_title`
  - 关于你 — `pref_category_activity_personal`

## map_settings.xml

- 主题 — `pref_header_theme`
  - 主题 — `maps_theme`
  - 自定义主题文件 — `maps_theme_custom_file`
  - 深色模式主题 — `maps_theme_dark`
  - 自定义主题文件 — `maps_theme_dark_custom_file`
  - 轨迹颜色 — `maps_track_color`
- 地图 — `pref_header_maps`
  - 下载地图 — `maps_download`
  - 文件夹 — `maps_folder`
- 地图文件 — `pref_category_map_files`

## elevation_settings.xml

- 海拔更正 — `pref_header_elevation_correction`
  - Preference — `elevation_correction_about`
  - 更正来自图块的海拔值 — `elevation_correction_per_device`
  - 去哪里获得图块 — `elevation_tiles_download`
  - 导入海拔图块 — `elevation_tiles_import`
- 海拔图块 — `pref_category_elevation_tiles`

## automations_settings.xml

- 自动导出
  - 自动导出数据库
    - intent
  - 自动导出数据为zip格式
    - intent
  - 自动导出 GPX 轨迹
    - intent
  - 自动导出 FIT 轨迹
    - intent
- 自动获取
  - 自动获取活动数据 — `auto_fetch_enabled`
  - 刷新最小间隔 — `auto_fetch_interval_limit`

## auto_export_settings.xml

- 启用自动导出 — `auto_export_enabled`
- 导出位置 — `auto_export_location`
- 导出间隔 — `auto_export_interval`
- 开始时间 — `auto_export_start_time`
- 状态 — `pref_header_status`
  - 状态 — `auto_export_status`
  - 上次执行 — `auto_export_last_execution`
  - 下次执行 — `auto_export_next_execution`
- 测试 — `pref_header_test`
  - 立刻运行自动导出 — `auto_export_run_now`

## auto_export_gpx_settings.xml

- 启用自动导出 — `gpx_auto_export_enabled`
- 导出目录 — `gpx_auto_export_directory`
- 设备 — `pref_header_gpx_auto_export_devices`
  - 所有设备 — `gpx_auto_export_all_devices`
  - 所选设备 — `gpx_auto_export_selected_devices`

## auto_export_fit_settings.xml

- 启用自动导出 — `fit_auto_export_enabled`
- 导出目录 — `fit_auto_export_directory`
- 设备 — `pref_header_fit_auto_export_devices`
  - 所有设备 — `fit_auto_export_all_devices`
  - 所选设备 — `fit_auto_export_selected_devices`

## sleepasandroid_preferences.xml

- Preference — `pref_proprietary_app_warning`
- 常规设置 — `pref_key_sleepasandroid_general`
  - 启用 — `pref_key_sleepasandroid_enable`
  - 设备提供者 — `sleepasandroid_device`
  - 闹钟槽 — `sleepasandroid_alarm_slot`
- 特点 — `pref_key_sleepasandroid_features`
  - 闹钟 — `pref_key_sleepasandroid_feat_alarms`
  - 最长闹铃振动（分钟） — `pref_key_sleepasandroid_alarm_max_minutes`
  - 通知 — `pref_key_sleepasandroid_feat_notifications`
  - 加速计 — `pref_key_sleepasandroid_feat_movement`
  - 心率 — `pref_key_sleepasandroid_feat_hr`
  - R-R 间期 — `pref_key_sleepasandroid_feat_rr_intervals`
  - 血氧饱和度 — `pref_key_sleepasandroid_feat_oximetry`
  - 血氧饱和度 — `pref_key_sleepasandroid_feat_spo2`
- 血氧饱和度自动获取设置 — `pref_key_sleepasandroid_spo2_autofetch`
  - 获取间隔（秒） — `pref_key_sleepasandroid_spo2_autofetch_interval`

## discovery_pairing_preferences.xml

- 发现未支持的设备 — `discover_unsupported_devices`
- 通过低功耗蓝牙扫描重新连接 — `prefs_general_key_auto_reconnect_scan`
- Pebble 设置
  - 总是优先使用低功耗蓝牙 — `pebble_force_le`

## external_service_preferences.xml

- Preference — `pref_key_external_service_status`
- Preference — `pref_key_external_service_log_in`
- Preference — `pref_key_external_service_log_out`

## health_connect_preferences.xml

- 常规设置 — `pref_key_healthconnect_general`
  - 启用 Health Connect 导出 — `health_connect_enabled`
  - 缺少权限 — `health_connect_request_permissions`
  - 管理 Health Connect 数据 — `health_connect_manual_settings`
  - Health Connect 设置 — `health_connect_settings`
  - Preference — `health_connect_disable_notice`
- 同步 — `pref_key_healthconnect_sync`
  - 同步状态 — `health_connect_sync_status`
  - 设备同步后进行同步 — `health_connect_sync_on_event`
  - 详细的锻炼数据同步 — `health_connect_detailed_workout_sync`
  - Preference — `health_connect_sync_notice`
- 设备 — `pref_key_healthconnect_devices`
  - 选择设备 — `health_connect_devices_multiselect`

## internethelper_preferences.xml

- 需要附加组件应用 — `pref_key_internethelper_not_installed`
- 常规设置
  - 拦截支持的请求 — `pref_key_internethelper_force_local`
- 允许的连接 — `pref_key_internethelper_allowed_connections`
  - Pebble 应用商店 — `pref_key_internethelper_allow_pebble_appstore`
  - 来自 Pebble 应用的请求 — `pref_key_internethelper_allow_pebble_background_js`
  - Pebble 应用配置页 — `pref_key_internethelper_allow_pebble_configs`
  - Bangle 应用加载器 — `pref_key_internethelper_allow_bangle_app_loader`

## online_fitness_trackers_preferences.xml

- 需要网络 — `pref_key_network_required`

## preferences_vitabridge.xml

- HTTPS Webhook
  - 启用自动推送 — `vitabridge_webhook_enabled`
  - 接收地址 (URL) — `vitabridge_webhook_url`
  - Bearer Token（可选） — `vitabridge_webhook_bearer_token_ui`
  - HMAC-SHA256 密钥（可选） — `vitabridge_webhook_hmac_secret_ui`
  - 自动推送频率 — `vitabridge_webhook_interval_minutes`
  - 发送测试通知 — `vitabridge_test_webhook`
- 硬件即时事件
  - 上秤称重后立刻推送 — `vitabridge_event_scale_weighed`
  - 清晨醒来后立刻推送 — `vitabridge_event_morning_wakeup`
  - 设备每次同步后推送 — `vitabridge_event_device_synced`
- 状态与操作
  - 立即同步一次 — `vitabridge_sync_now`
  - 最近执行状态 — `vitabridge_status_summary`
  - Health Connect 权限状态 — `vitabridge_grant_hc_read`
- 高级设置
  - 历史回溯天数 — `vitabridge_initial_lookback_days`
  - 重新拉取历史数据 — `vitabridge_reset_cursors`

## preferences_vitabridge_saf.xml

- 自动导出文件
  - 启用自动导出 — `vitabridge_saf_enabled`
  - 导出文件夹 — `vitabridge_saf_pick_dir`
  - 自动导出频率 — `vitabridge_saf_interval_minutes`
- 状态与操作
  - 立即导出一次 — `vitabridge_saf_sync_now`
  - 最近执行状态 — `vitabridge_saf_status_summary`
  - Health Connect 权限状态 — `vitabridge_grant_hc_read`
- 高级设置
  - 历史回溯天数 — `vitabridge_initial_lookback_days`
  - 重新拉取历史数据 — `vitabridge_saf_reset_cursor`
