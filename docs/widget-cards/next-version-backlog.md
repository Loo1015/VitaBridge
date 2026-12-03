# 下一版本待办（当前留作独立专题的部分）

> **更新记录**：原清单中的 **A1/A2（4 个 main-only 页面 vitabridge overlay）**、**B2（血氧/体温/血压）**、**C1（体重加权平滑线 + 体脂独立小多图）**、**C2（`vb_detail_*` token 接入）**、**C4（统一 `VitaBridgeConclusionView` 与多 Flavor 安全）** 以及 **D（全部剩余 10 个已有 overlay 图表页）** 均已在 `feat/ux-interaction-polish` 的 W1–W5 中全部落地完成。

当前仍保留给下一独立专题的仅剩以下 4 项（均涉及协议层、数据层或可选增强交互）：

---

## A. 架构阻塞：要拍板才能动

### A1. 四张页面只在 `main`，没有 flavor overlay

| 页面 | 布局 | 使用者 |
|---|---|---|
| 图表总览（进图表页的网格首页） | `fragment_charts_overview.xml` + `item_charts_overview.xml` | `ChartsOverviewFragment` |
| 速度区间 | `fragment_statschart.xml` | `SpeedZonesFragment` |
| 骑行 | `fragment_cycling.xml` | `CyclingChartFragment` |
| 比赛预测 | `fragment_race_prediction_month.xml` | `RacePredictionPeriodFragment` |

两条路，都有代价：

- **改 main** —— 直接污染上游，以后合并 Gadgetbridge 更新会冲突
- **新建同名 overlay 整份照抄再改** —— 不动上游源码，但复制一份布局；上游布局改结构（换 id / 换层级）时必须手动同步，漏了就崩

第三条路是**改上游让它可覆盖**（抽 `include` 子布局），但那要提上游 PR 或长期维持分叉。
**这个决定不该由实现方顺手做，需要明确倾向。**

### A2. 图表总览的 item 也是 main-only

`item_charts_overview.xml` 同样没有 overlay。就算 A1 选了照抄路线，这一层也得跟着抄。

---

## B. 数据层阻塞

### B1. 血糖：有数据，没有图表

`OneTouchCoordinator.supportsCharts()` 明确 `return false // TODO charts are not yet implemented`。

数据只有 `GlucoseSample.valueMgDl` + 时间戳，固定 mg/dL。
`PREF_GLUCOSE_THRESHOLD_HIGH / LOW` 两个偏好存在，但 OneTouch 里是**注释掉的**，而且
`OneTouchSettingsCustomizer` 把这两个偏好设成了 `isSelectable = false` —— 也就是说**阈值目前用户改不了**。

要做血糖详情页，至少需要：

1. 实现血糖的 `supportsCharts()` 与 chart data provider
2. 决定阈值从哪来（现成偏好？固定默认 70/180？）
3. 餐前餐后 / 样本来源这些字段只有 Health Connect 通道的 `BloodGlucoseEntry` 有，原生 DB 没有 —— 要么补字段，要么页面不做这些标签

### B2. 血氧 / 体温 / 血压：上游有页面，但没接 W5

三个都有完整的 Period/Daily Fragment 和 overlay 布局，但**没有一句话结论行**，也没有精读卡。
它们属于「B8 按次测量页」的一部分，难点在按次测量和按天聚合的口径不同：

- 血氧有 `MANUAL / AUTOMATIC / UNKNOWN` 来源枚举 → 精读卡要标来源
- 体温有 `BODY / SKIN / AMBIENT` + 测量部位 → 标签
- 血压有收缩压/舒张压/脉搏三个数，`measurementStatus` 在 DB 里有但上游图表没用

### B3. 实时心率：能力判定没有统一抽象

上游**没有**「能不能开实时心率」的统一 capability flag。可用的只有三个各自为政的东西：

| 现有钩子 | 语义 | 问题 |
|---|---|---|
| `DeviceCoordinator.supportsRealtimeData()` | 这个设备有没有实时活动页 | 不是「能不能开实时心率」，默认 `false`，各设备各写各的 |
| `DeviceCoordinator.supportsLiveOnlyHeartRateDisplay()` | 是不是只有实时值没有历史 | 只有 Coospo 这类 chest strap 覆盖了 |
| `DeviceCoordinator.getLiveActivityFragmentPulseInterval()` | 保活续约间隔 | 默认 1000ms |

`onEnableRealtimeHeartRateMeasurement` 在 **26 个 device support 里各有实现**（`grep` 实测，
含 Garmin 的 communicator 两个版本和 ZeppOS 的四个实现），行为分四类：

- **A 连续流**：小米 / 华米 / ZeppOS，需要每秒 pulse 续约
- **B 一次性**：Amazfit Neo / ZeppOS one-shot，首值后设备自动停
- **C 设备侧常开**：华为 / 荣耀 —— **注意：`service/devices/huawei/` 里根本没有覆写这个方法**，
  它走 `PREF_HUAWEI_HEART_RATE_REALTIME_MODE`，由 `SetAutomaticHeartrateRequest` 写成设备端设置
- **D 不支持**：`GloryFitSupport` 是空实现，方法体只有一行 `// TODO`

要做「显式开关 + 状态机 + 超时」，先得**加一个 capability 枚举或特性标记**，让 UI 能区分这四类。
这属于**协议层设计**，不是纯 UI 工作，所以从 B7 移到下一版本。

参考原型：`docs/_proto_a/live_heart_rate.html`（四类行为、等待态、超时态、显式关流都画好了）。

---

## C. 已知技术债（本轮留下的）

### C1. 体重趋势线还不是加权平均

`VitaBridgeWeightDetailActivity` 用 `VitaBridgeMiniSparkView`，内部是逐点 `lineTo`。
设计定的是「加权平均趋势线做主角 + 原始点退成背景小点 + 两端钉住实际值」，
**代码里是最近 30 次原始称重值的直连折线。**

### C2. `vb_detail_*` token 零引用，且有一处值对不上

`dimens.xml` 里 6 个 token 没有被任何代码读取；`VitaBridgeDetailCardView` 里是硬编码。
`vb_detail_hero_size = 48sp`，实际用的是 `44f`。

要么让 View 读 token，要么删掉 token。留着一组"说了不算"的数值只会误导下一个人。

### C3. 心率死区阈值不可配

`VitaBridgeHrDownsample.DEFAULT_DEADBAND_BPM = 3.0` 是常量。
不同设备采样密度差异大，3 bpm 可能偏大或偏小，目前没有设置项也没有 per-device 覆盖。

### C4. 结论行有两种实现，需要收敛

心率/步数/睡眠/HRV/压力用的是布局里的普通 `TextView` + `strings.xml` 拼接；
体重/能量用的是 `VitaBridgeConclusionView` 组件。视觉接近，但字号和色值来源不同。

### C5. 图表交互没做

原型里有「点尖峰展开 6 小时窗口」的探索（`hr_readability.html` 方案 F），
以及渐变线色、scrubbing 十字准星。已实现的只有 LTTB + 平滑线，交互层没做。

---

## D. 还没排期的指标

以下指标在 App 里有页面但**没有覆盖进这轮设计**，也没做 W5：

| 指标 | 现状 |
|---|---|
| 卡路里 | overlay 有，`fragment_calories_period` 无结论行 |
| 饮水 | overlay 有，无结论行 |
| 呼吸率 | overlay 有，无结论行 |
| VO2Max | overlay 有两个布局，无结论行 |
| 训练准备度 / 训练负荷 | 走 generic metric 通道，未单独设计 |
| PAI | overlay 有，无结论行 |
| ECG 详情页 | `activity_ecg_detail.xml` overlay 有，没上统一骨架 |
| 周睡眠 / 周压力 | overlay 有，无结论行 |

这些都在 `detail_metrics.html` 里有设计稿，落地属于重复性工作，按 B4 的模式一批批加即可。

---

## 建议的下一版本顺序

1. **B3 + B7 实时心率**（需先设计跨 26 个设备驱动的 capability 抽象与状态机）
2. **B1 血糖图表数据层**（实现 `OneTouchCoordinator.supportsCharts()` + 阈值偏好后再接 W5）
3. **C3 / C5 可选心率增强**（心率死区阈值可配 / 点尖峰展开 6 小时窗口）
