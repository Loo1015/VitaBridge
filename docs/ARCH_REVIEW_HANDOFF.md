# VitaBridge 架构审查后续收敛交接文档（2026-12-05）

> **用途**：供后续迭代会话直接按单推进架构收口，无需重新做全仓扫描。
> **前置基线**：
> - 全量架构审查产物：`.archify/explainer-vitabridge-arch-review-20261204-215323/vitabridge-arch-review.html`
> - UI/UX v2 + 增量架构修复整合分支：`Loo1015/overnight-consolidated`（含 P0 主线程改名写库协程化、动态广播 `RECEIVER_NOT_EXPORTED`、Flavor Manifest 隔离、应用内语言 `localizedAppContext` 与缓存键隔离、全量 `vitabridge_strings*.xml` 守卫、常驻通知栏免主线程查库修复 `4797f14522`），已以非快进方式合入 `master`，合并提交 SHA：`a3f4e508be`。
> - 全量回归验证（`master` @ `a3f4e508be`，经 WSL `~/bin/gb-test.sh` 离线执行）：`:app:testVitabridgeDebugUnitTest` 全部通过（491 suites / 3,467 tests，0 failures，0 errors，39 skipped；新增 `VitaBridgeNotificationBuilderTest` 4/4 通过），`:app:assembleVitabridgeDebug` 编译打包 `BUILD SUCCESSFUL`（无回归修复提交）。

---

## 一、已拍板的 3 条架构与协议准则（后续会话直接遵循，无需重复确认）

1. **多语言资源文件组织（`app/src/main/res/values*/vitabridge_strings*.xml`）**
   - **保留按业务域拆分**，不合并成单个超大 XML（避免多分支并行冲突）；`VitaBridgeLocalizationParityTest.kt` 已自动覆盖全部 `vitabridge_strings*.xml`（零汉字、零重复键、转义与多参数位置占位符对齐）。
   - **命名约定**：后续新增词条统一放入按功能域命名的文件（如 `today` / `devices` / `workouts` / `settings`），**不再新建带轮次号前缀（如 `r4_`、`r5_`）的资源文件**。
   - **旧哈希键名（`vb_ui_s_<hash>`）**：采用「触碰即改」策略，修改对应页面时顺手替换为语义化键名，不单独发起全仓机械重命名。

2. **华为/荣耀压力历史同步门控（`HuaweiSupportProvider.java:3149`）**
   - **现状原因**：`HuaweiState.supportsAutoStress()` 检查 `0x20 / 0x09`（走上游成熟的 `rriFileRequest` 文件下载），而 `supportsStressHistorySync()` 检查 `0x20 / 0x01 && 0x20 / 0x02`（走 `HonorStressHistorySyncRequest`）。部分老款华为手表同时上报两组能力位，若直接删掉 `DeviceType.HONORBAND10` 且排在 `supportsAutoStress()` 之前，会劫持原有华为设备的正常压力同步。
   - **演进规则**：在未有其他荣耀/华为真机验证前保持现状；后续若做品牌中立扩展，**必须调整分支优先级为「`supportsAutoStress()` 优先，仅当 `!supportsAutoStress() && supportsStressHistorySync()` 时回退 `HonorStressHistorySyncRequest`」**，严禁抢占已有 RRI 通道。

3. **巨型 Fragment 拆分与 `ViewModel` 化节奏**
   - **必须在 `master` 稳定基线上逐页独立开分支拆分**，建议顺序：`VitaBridgeTodayFragment.kt`（~2,046 行）→ `VitaBridgeDevicesFragment.kt`（~1,593 行）→ `VitaBridgeWorkoutsFragment.kt`（~1,148 行）。
   - **拆法约束**：第一步先抽离无状态的纯 `CardBinder` / `SheetController` 类把单文件降到 600 行以内；第二步再引入轻量的 `ViewModel` + `StateFlow` + `SavedStateHandle` 保存 `selectedDate` / `selectedCategory`（旋转屏幕与深浅色切换不丢状态），保持与上游 Gadgetbridge 低耦合，不为用 Hilt 而做重型过度封装。

---

## 二、待执行架构收敛清单（按投入产出比排序）

### 待办 1（高优）：4 个体脂秤驱动内的重复钩子下沉收口
- **问题定位**：
  `VitaBridgeScaleBanner.showWeightRecorded` / `showBodyCompositionRecorded` 与 `VitaBridgeScalePowerManager.onScaleReadingRecorded` 目前重复侵入在 4 个上游设备驱动中：
  1. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/devices/miscale/MiCompositionScaleDeviceSupport.java`（~L191–195）
  2. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/devices/miscale/MiSmartScaleDeviceSupport.java`（~L298–299）
  3. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/devices/onebyone/OneByoneScaleDeviceSupport.java`（~L268–280）
  4. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/devices/qnscale/QnScaleDeviceSupport.kt`（~L260–269）
- **收敛方案**：
  - 排查这 4 个驱动及全仓所有体脂秤入库共用的样本持久化入口或广播出口（确认体重与体成分样本落库点，注意核对时间戳去重：仅针对「本次实时测量的新样本」触发横幅与休眠断连，历史补传的旧样本不得误弹横幅或提前断连！）。
  - 在通用入库/事件层新增极薄的单点旁路挂钩（以 `VitaBridgeUiMode.isEnabled()` + `VitaBridgeScalePowerManager.isScaleDevice(device)` 门控），随后还原上述 4 个驱动中的 VitaBridge 侵入代码，一举降低 upstream 合并冲突并自动兼容全生态 `DeviceKind.SCALE` 设备。
- **验收标准**：4 个体脂秤驱动零 `vitabridge` 导入；新增单测覆盖实时称重触发 vs 历史样本静默跳过。

---

### 待办 2（中优）：60 天连续达标 & 日历月视图按天循环查库改为单次区间聚合
- **问题定位**：
  1. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeTodaySnapshotLoader.kt`（`computeGoals` / `didDayMeetAllGoalsInDb`，~L1095–1120）：当日全部目标达成时，按天向前回溯最多 60 天逐设备发 DAO 查询（最坏 120+ 次 SQLite 查询）。
  2. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeCalendarSheet.kt`（`loadMonthData`，~L463–474）：按 `1..month.lengthOfMonth()` 循环 31 次调用 `DailyTotals.getDailyTotalsForDevice`。
- **收敛方案**：
  - 按 `[windowStart, windowEnd]` 对每个支持计步/睡眠的设备执行**单次区间样本/睡眠会话拉取**，在内存中按 `ZoneId` 自然日分桶计算每日步数、距离、活动时长与睡眠时长，再从 `day.minusDays(1)` 向前扫描连续达标天数（日历月视图同理单次拉取整月样本按日汇总步数圆点）。
- **验收标准**：单测验证跨自然日边界、多设备叠加及连续达标断档逻辑与原逐日查询结果 100% 一致，DAO 查询次数降至 `O(设备数)`。

---

### 待办 3（中优）：运动页列表虚拟化（`RecyclerView` + `ListAdapter` / `DiffUtil`）
- **问题定位**：
  - `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeWorkoutsFragment.kt`（~L220–555）：虽然数据层已有 `VitaBridgeWorkoutCache`，但每次切换筛选标签或周次仍对列表容器执行 `removeAllViews()`，同步全量销毁并重新 inflate 所有运动卡片与迷你心率曲线。
- **收敛方案**：
  - 将运动记录区替换为 `RecyclerView`（严守 `clipChildren = true` 红线！）+ `ListAdapter<WorkoutListItem, ViewHolder>`（含日期分组头与运动卡片两类 `viewType` 及稳定 `DiffUtil.ItemCallback`）。
  - 注意检查嵌套滚动体验：若外层已有 `NestedScrollView`，评估改为单 `RecyclerView` 多 `viewType`（把周概览/筛选条作为 Header Item）以避免嵌套 `RecyclerView` 丧失回收复用能力！
- **验收标准**：切换分类筛选条不重走整树销毁重建，列表复用正常且通过 `VitaBridgeDesignSystemGuardTest`。

---

### 待办 4（中低优）：`vitabridge` ↔ `vitabridge.ui` 解环与表盘多品牌适配器接口化
- **问题定位**：
  1. **双向包耦合**：根包 `vitabridge/` 下有 8 个文件反向导入 `vitabridge.ui.*`（如 `VitaBridgeMetricDetailRepository.kt`、`VitaBridgePrefs.kt`、`VitaBridgeDailyBriefFormatter.kt`、`VitaBridgeDeviceCapabilityRouter.kt`），根因是 `TodayCardId`、`VitaBridgeTodayLayoutEngine`、`VitaBridgeTodaySnapshotLoader`、`VitaBridgeStatusLampView.Kind` 与 `VitaBridgeUiMode` 放在了 `vitabridge.ui` 下，而 `VitaBridgeSettingsActivity.kt` / `VitaBridgeSafExportSettingsActivity.kt` 却留在根包。
  2. **表盘扩展接口**：虽然已抽出 `VitaBridgeHuaweiWatchfaceAdapter.kt`，但 `VitaBridgeWatchfaceActivity.kt` 仍直接内嵌 `renderHuaweiDevice(device)` 分支，且 `VitaBridgeWatchfaces.kt` 的 `publish(...)` 方法仍直接暴露华为内部类型 `Watchface.InstalledWatchfaceInfo`。
- **收敛方案**：
  - 将纯枚举与非视图契约（如 `TodayCardId`、状态灯语义枚举、今日布局方案模型、快照数据模型）下沉至 `vitabridge/model/` 或 `vitabridge/` 根包（保留必要的 `typealias` 过渡避免一次性炸开太多改动），消除非 UI 层对 `vitabridge.ui.*` 的反向依赖；
  - 抽象 `VitaBridgeWatchfaceBrandAdapter` 接口（能力判定、包元数据解析、已装列表订阅、激活/删除指令），让华为实现作为其中一个注册适配器，其他支持安装表盘的品牌继续平滑降级路由至上游 `AppManagerActivity` / `FwAppInstallerActivity`。

---

### 待办 5（低优）：双通道同步共享 Health Connect 读取与后台执行器微调
- **问题定位**：
  1. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/VitaBridgeSyncCoordinator.kt`（~L98–126）：当 Webhook 与 SAF 导出同时开启且两者的 `ChangesToken` / 游标一致时，`syncSingleSink` 分别独立调用两次 Health Connect IPC 拉取完全相同的增量数据。
  2. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/VitaBridgeWatchfacePreviewResolver.kt`（~L98）：持有无关闭入口的静态 `Executors.newFixedThreadPool(2)`，可平滑替换为 `Dispatchers.IO.limitedParallelism(2)` 共享线程池。
  3. `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/VitaBridgeWeatherWorker.kt`（~L82–96）：检查动态广播注册对称性与幂等保护。

---

## 三、开发与测试铁律提醒（来自 `AGENTS.md`）
- **严禁直接在 Windows 或 `/mnt/d/` 下裸跑 Gradle**；所有单测与编译统一经 WSL 排他锁镜像脚本执行：
  - 开发期定向单测：`wsl -d Ubuntu-24.04 -e bash -lc "~/bin/gb-test.sh '<工作区路径>' :app:testVitabridgeDebugUnitTest --tests '*YourTest*' --offline --console=plain"`
  - 收尾合入 `master` 全量回归：`wsl -d Ubuntu-24.04 -e bash -lc "~/bin/gb-test.sh 'D:\Studio\projects\VitaBridge' :app:testVitabridgeDebugUnitTest :app:assembleVitabridgeDebug --offline --console=plain"`
- **UI 红线**：严禁对任何滚动或视口容器关闭 `clipChildren`；全部新增文案必须中英双语同步并跑通 `VitaBridgeLocalizationParityTest` 与 `VitaBridgeDesignSystemGuardTest`。
