# VitaBridge Phase 3 定稿：极简 4-Tab 交互与代码落地规格

> **项目定位**：基于 Gadgetbridge 魔改的开源、轻量化、强解耦个人健康数据看板与 Health Connect 事件驱动转发中心（独立变体包名：`nodomain.freeyourgadget.vitabridge`）。
> **核心原则**：极简浅色视觉、零侧边栏、以 Health Connect 标准 Record 为唯一界面契约（零第三方 App 专属耦合）、最大化复用已有底座并降低上游合并冲突。

---

## 一、已有代码底座盘点（Phase 1–2 已完成）

Phase 3 不重写任何底层逻辑，直接建立在以下已完成模块之上：

- **独立构建变体与权限**：`app/build.gradle.kts`、`app/src/vitabridge/AndroidManifest.xml`（开启网络权限与 Health Connect 读写权限，可与原版 Gadgetbridge 共存）。
- **硬件与写入修复**：
  - `MiCompositionScaleDeviceSupport.java`：修复小米体脂秤写入 `CURRENT_TIME` 8 小时时区偏移。
  - `BodyCompositionSyncer.kt`：补全身体水分、瘦体重、骨量、基础代谢率等体成分向 Health Connect 写入。
- **Health Connect 统一授权与 25 类数据模型**：
  - `HealthConnectPreferencesActivity.java`：已合并写入与读取/后台读取权限为单次授权清单。
  - `VitaBridgeHealthReader.kt`、`VitaBridgeModels.kt`、`VitaBridgeRecordMapper.kt`：基于 Changes API，支持 25 类标准 HC 记录（含运动、力量分段与 GPS 轨迹），为 `webhook` 与 `saf` 维护独立游标。
- **双出口投递、调度与加密配置**：
  - Webhook 出口：`VitaBridgeSettingsActivity.kt`、`VitaBridgeWebhookClient.kt`（Bearer Token / HMAC-SHA256、分级重试）。
  - SAF 单文件出口：`VitaBridgeSafExportSettingsActivity.kt`、`VitaBridgeSafExporter.kt`（单一路径 `vitabridge-export.jsonl`，滚动保留最近 500 行，支持本机与 Google 云盘）。
  - 调度与存储：`VitaBridgeSyncCoordinator.kt`、`VitaBridgeScheduler.kt`、`VitaBridgeSyncWorker.kt`、`VitaBridgePrefs.kt`（`EncryptedSharedPreferences`）、`VitaBridgeUiHelpers.kt`。
- **硬件即时事件监听**：`NewDataReceiver.java` + `VitaBridgeEventWorker.kt`（触发 `scale_weighed`、`morning_wakeup`、`device_synced`）。
- **返回动效修复**：`AbstractPreferenceFragment.java` + `settings_screen_enter.xml` / `settings_screen_exit.xml`（解决预测性侧滑返回重叠问题）。

---

## 二、品牌视觉与浅色极简 Token

直接从新图标 `VitaBridge_Icon_master.png`（青蓝 → 清绿 → 暖橙双链环 + 中心心电波 + 云朵与哑铃轨道）提取语义色板，保持纯白与极浅冷灰画布，仅在关键状态点、趋势条与激活 Tab 使用低躁度色彩：

| 语义角色 | 推荐色值 | 使用场景 |
|---|---|---|
| 画布主背景 | `#FFFFFF` / `#F5F7FA` | 全局浅色极简底色与轻分层区 |
| 主品牌色（青蓝） | `#0EA5E9`（文字 `#035388`） | 「今日」/「设备」/「设置」激活态、网关正常状态、体征趋势 |
| 在线状态色（清绿） | `#16A34A` | 常连穿戴设备在线点、同步完成指示 |
| 活力/告警色（暖橙） | `#EA580C`（文字 `#9A3412`） | 「运动」Tab 激活态、运动大类卡片高亮与打卡点、队列积压轻提示 |
| 中性次级色（冷灰） | `#64748B` / `#DCE3EC` | 体脂秤智能休眠态、次要说明、1px 细分割线 |

**图标打包注意**：导出 `ic_launcher_foreground` 时将 `VitaBridge_Icon_master.png` 缩放至中心 **66% 安全圆**内，避免左上蓝云和右下橙哑铃在各厂商桌面遮罩下被裁边，并附带 Android 13+ `monochrome` 单色图标。

---

## 三、导航重构：取消侧边栏，采用对称 4-Tab 架构

彻底移除左侧 `NavigationView` 抽屉（消除与 Android 全面屏左边缘返回手势的冲突，消除顶部汉堡按钮噪音），所有功能收敛至对称 **4-Tab 底栏**：

### 1. 今日（`Today`）— 默认首屏
- **保留原版自由小组件网格**：直接沿用原版 Gadgetbridge 已支持长按拖拽排序、自由增删与多尺寸变体的 Dashboard 小组件体系，尊重开源用户千人千面的指标偏好，零重写成本。
- **顶部插入一行 VitaBridge 轻状态条**：直接读取 `VitaBridgePrefs`，以极简一行展示同步/出口状态（例如 `● 今早 07:20 已推送至 Webhook`），点击可手动触发一次同步；未授权 Health Connect 时变为柔和引导条，点击直达 `HealthConnectPreferencesActivity`。
- **视觉统一与可选增量**：仅做浅色极简圆角/留白微调；后续可按原版 Widget 接口按需注册 1–2 个 VitaBridge 专属小组件（如“体重 + 体脂率 + 较 7 日均值”）。

### 2. 运动（`Workouts`）— 零耦合通用运动看板
- **严格面向 Health Connect 标准契约**：仅消费标准 `ExerciseSessionRecord.exerciseType` 与 `metadata.dataOrigin`，**绝不为 Open Gym 或任何单一第三方 App 写死私有适配代码**，天然兼容手环、Open Gym、Hevy、Strava 等任意写入 Health Connect 的来源。
- **顶部轻量本周总览**：一行展示 `本周运动 N 次 · 总时长` + 周一至周日 7 天打卡圆点。
- **一种运动一张卡片（有记录才出卡，无空卡片）**：将 Health Connect 几十种运动枚举归并为 6 个标准大类：

| 运动大类卡片 | 归并的 Health Connect `exerciseType` 示例 | 自适应主指标（缺失字段自动隐藏，不留 `--`） |
|---|---|---|
| 力量训练 | `STRENGTH_TRAINING` / `WEIGHTLIFTING` / `CALISTHENICS` | 本月次数 · 累计时长 · 均心率（同时间窗关联） |
| 跑步 | `RUNNING` / `RUNNING_TREADMILL` | 本月总里程 · 平均配速 · 累计时长 |
| 骑行 | `BIKING` / `BIKING_STATIONARY` | 本月总里程 · 平均速度 · 累计时长 |
| 步行与徒步 | `WALKING` / `HIKING` | 本月总里程 · 累计时长 · 消耗热量 |
| 游泳 | `SWIMMING_POOL` / `SWIMMING_OPEN_WATER` | 本月总距离 · 累计时长 · 均心率 |
| 其他 / 综合运动 | 球类、瑜伽、HIIT 及所有未命中大类的兜底项 | 本月次数 · 累计时长 · 消耗热量 |

- **单卡布局**：顶行（线性图标 + 大类名称 + 最近一次时间与来源小标如 `昨天 · Open Gym` / `2天前 · 手环`）→ 中行（2–3 个汇总指标）→ 底行（近 4 周极简打卡点）。
- **二级历史列表**：点击任意运动大类卡片进入该类历史流水，按起止时间戳自动拉取手环写入 Health Connect 的同时间段 `HeartRateRecord`，实现“第三方记动作 + 手环补心率”的无感串联。

### 3. 设备（`Devices`）— 硬件分层与双出口脉搏
- **常连穿戴区**：手环/手表卡片展示连接绿点、电量、上次同步时间与快速同步按钮。
- **休眠采集器区**：体脂秤（`MiCompositionScaleDeviceSupport`）不再显示刺眼的“未连接”，改为柔和灰 **「智能休眠中 · 上次称重 HH:mm」**，附带省电策略摘要与一枚轻量 **「临时唤醒称重」** 按钮（解决非监听时段临时称重痛点）。
- **底部出口脉搏区**：两行极简状态摘要，分别展示 `Webhook` 最近触发事件/HTTP 状态与 `JSONL` 最近追加时间，点击直达对应设置页；仅在连续失败或队列积压时亮暖橙并提供一键重试。

### 4. 设置（`Settings`）— 顶部全局检索 + 高频前置 + 双折叠目录
- **顶部全局检索框**：实时穿透所有子层级（含折叠目录），基于轻量 Kotlin 声明式 `SettingsSearchIndex`（中文标题、英文/拼音关键词、路径标签、目标 Intent/Fragment）实现毫秒级内存过滤，点击结果直达并定位。
- **主屏高频核心区（直接提拔至第一屏）**：
  1. **通知白名单与过滤**（状态筛选、批量管理、勿扰时段）
  2. **Health Connect 统一权限**（直达 `HealthConnectPreferencesActivity`，副标题显示读写权限完整态）
  3. **Webhook 实时推送**（直达 `VitaBridgeSettingsActivity`，副标题显示已启用事件与最近执行态）
  4. **JSONL 文件自动导出**（直达 `VitaBridgeSafExportSettingsActivity`，副标题显示 `vitabridge-export.jsonl` 状态）
  5. **省电策略、外观与个人资料**（体脂秤监听时段/休眠时长、浅色主题、身高/年龄/单位）
- **底部双折叠目录（彻底隔离原版噪音）**：
  - **其他功能**：收纳天气提供方、导航指令转发、音乐控制、找手机、世界时钟、闹钟、联系人同步、Sleep as Android / OpenTracks / 原生 Intent 自动化等低频原版能力。
  - **开发者选项**：收纳原版侧栏与 Debug 中的调试台、蓝牙日志抓取与导出、原生数据库/ZIP/GPX/FIT 导入导出备份、测试设备模拟、Webhook 同步游标重置与回溯天数。

---

## 四、分阶段低冲突实施路线（3 个独立 PR）

> 前置动作：先将当前本地待提交改动（菜单分拆、统一权限、SAF 单文件 JSONL、返回重叠修复、25 类新指标 + GPS 轨迹）整理提交为基线 Commit。

### PR 1：品牌图标、4-Tab 壳层（去侧边栏）与设置页重组检索
1. 在 `app/src/vitabridge/res/` 下替换 `VitaBridge_Icon_master.png` 自适应图标与浅色极简主题 Token。
2. 在 `vitabridge` 变体中移除/隐藏原版 `NavigationView` 侧边栏，主界面切为对称 4-Tab（`Today` / `Workouts` / `Devices` / `Settings`）。
3. 重组「设置」Tab：前置 3 个 VitaBridge 核心入口，将原版低频与调试项归入「其他功能」与「开发者选项」两个二级目录，并落地顶部 `SettingsSearchIndex` 全局检索框（复用已修好的 `AbstractPreferenceFragment` 返回动画）。
4. **验收**：无侧边栏、左滑返回无手势冲突；在设置页搜索“日志”“JSONL”“Webhook”“体脂”均可 1 秒直达。

### PR 2：复用 `VitaBridgeHealthReader` 落地通用「运动」Tab
1. 在 `VitaBridgeHealthReader.kt` 中新增面向 UI 的按时段查询方法（如 `readWorkoutSummaries(days = 30)`），复用 `VitaBridgeModels.kt` 读取 `ExerciseSessionRecord` 及关联的 `HeartRateRecord`、`DistanceRecord`、`ActiveCaloriesBurnedRecord`。
2. 实现标准 `exerciseType` 到 6 大类卡片的纯映射逻辑，按“有数据才出卡、最近练过优先”渲染「运动」Tab。
3. 实现二级单类历史列表页，展示单次时长、来源包名可读标签与同时间窗均心率。
4. **验收**：Open Gym 力量训练与手环跑步自动分成两张独立卡片呈现，无空卡片、零第三方 App 定制代码。

### PR 3：「今日」状态条、「设备」休眠分层与开源发布打磨
1. 「今日」Tab 保持原版 Dashboard 小组件网格不动，仅在顶部叠入一行 VitaBridge 同步/推送状态条（含首次启动 3 步轻引导：`授权 HC → 绑定设备 → 配置出口`，完成后自动消失）。
2. 「设备」Tab 区分常连穿戴与休眠类传感器（体脂秤映射柔和休眠态 + 临时唤醒按钮），底部追加两行 Webhook / JSONL 出口脉搏摘要。
3. 可选顺手补齐两个极轻的 Android 系统下拉快捷磁贴（`TileService`）：「唤醒体脂秤」与「立即同步并推送」。
4. **验收**：用户可自由拖拽定制今日小组件，首屏 1 秒确认推送绿勾；体脂秤告别刺眼断连提示。
