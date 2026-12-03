# 批次划分与完成度

分批次的原则：**前一批是后一批的地基**，每批小到能独立编译、独立验收、独立回滚。

## 已完成（`feat/ui-ux-upgrade-v2`，8 个 commit）

| 批次 | 内容 | commit |
|---|---|---|
| **B1 地基** | 详情页 dimen token + `VitaBridgeDetailCardView` / `VitaBridgeConclusionView` + 文档纠偏 | `718499814f` |
| **B2 样板页** | 体重详情页按 W5 重排（数据管线未动） | `bc34982080` |
| **B3 原生指标 1** | 全天心率可读性（去噪 + LTTB + 平滑）；步数一句话结论 | `3f9e10c9f9`、`ede4466f12` |
| **B4 原生指标 2** | 睡眠 / HRV / 压力 一句话结论 | `26c2dfb406` |
| **B5 自绘页** | 能量详情页对齐 W5 | `d4afa3c336` |
| **原型归档** | 10 个详情页原型 | `d3865fb8f2` |
| **B6 特殊形态（部分）** | 实时活动 / 海拔 / ECG 列表 的页面外壳对齐 | `506eb3e1c4` |

## 未做

| 批次 | 内容 | 为什么没做 |
|---|---|---|
| **B7 实时心率** | 显式开关 + 状态机 + 超时 + 四类设备能力判定 | 牵扯协议/广播/保活，不是纯 UI 批次 |
| **B8 按次测量页** | 血糖 / 血氧 / 体温 / 血压 上 W5 | 血糖要先补图表数据层，见 `next-version-backlog.md` |

---

## 完成度矩阵（按实际代码核对，不是按计划）

### 已上 W5 一句话结论（`VitaBridgeConclusionView` 逻辑 / `*_conclusion` TextView）

| 指标 | overlay 布局 | 状态 |
|---|---|---|
| 心率 | `fragment_heart_rate.xml` | ✅ 结论行 + 降采样图表 |
| 步数 | `fragment_steps.xml` | ✅ 结论行 |
| 睡眠 | `fragment_sleepchart.xml` | ✅ 结论行 |
| HRV | `fragment_hrv_status.xml` | ✅ 结论行 |
| 压力 | `fragment_stresschart.xml` | ✅ 结论行 |
| 能量 | 自绘 Activity | ✅ 卡片 + 结论 |

存疑：**结论行用的是普通 `TextView` + `strings.xml` 拼接，不是 `VitaBridgeConclusionView`。**
`VitaBridgeConclusionView` 目前只有体重页和能量页在用。两种做法视觉接近但字号/色值来源不同
（`TextView` 走布局里的 XML 属性），下一批统一时应该收敛到同一个组件。

### 有 overlay 布局但**还没**加结论行

`fragment_steps_period` · `fragment_spo2` · `fragment_spo2_period` · `fragment_temperature` ·
`fragment_temperature_period` · `fragment_temperaturechart` · `fragment_blood_pressure_chart` ·
`fragment_blood_pressure_period` · `fragment_pai_chart` · `fragment_weeksleep_chart` ·
`fragment_weekstress_chart` · `fragment_vo2max_month` · `fragment_vo2max_period` ·
`fragment_battery_chart` · `fragment_weightchart` · `fragment_generic_metric_chart` ·
`fragment_calories_period` · `fragment_hydration_period` · `fragment_respiratory_rate_period` ·
`fragment_steps_list`

这些页面**已经吃到了 flavor 的底色和圆角**（overlay 存在），只是还没有 W5 的结论行。

### 只有 main、没有 overlay —— 想改必须动上游

| 页面 | 用到的布局 | 被谁用 |
|---|---|---|
| 图表总览 | `fragment_charts_overview` + `item_charts_overview` | `ChartsOverviewFragment` |
| 速度区间 | `fragment_statschart` | `SpeedZonesFragment` |
| 骑行 | `fragment_cycling` | `CyclingChartFragment` |
| 比赛预测 | `fragment_race_prediction_month` | `RacePredictionPeriodFragment` |

这四张要改只有两条路：**污染 `main`**，或者**新建同名 overlay 文件整份照抄再改**。
后者不会动上游源码，但会复制一份布局，上游改版后要手动对齐。**这是个需要拍板的架构决定，不该由实现方顺手决定。**

---

## 实施细节里与原型不一致的地方（如实记录）

### 1. 体重趋势线是折线，不是加权平均平滑线

`VitaBridgeWeightDetailActivity` 里：

```kotlin
val trendPoints = recent30.asReversed().map { it.sample.weightKg }
// → VitaBridgeMiniSparkView，内部是 lineTo 直连
```

`VitaBridgeMiniSparkView.onDraw()` 逐点 `lineTo`，没有平滑、没有加权平均、没有舍入。
也就是说 **`decisions.md` 第 2 条定下的「加权平均趋势线 + 原始点为背景」在代码里还没实现**，
现在是最近 30 次原始称重值的直连折线。

原型 W5 的画法是：加权平均线做主角、原始点退成背景小点、两端钉住实际值。
这一条是明确的待办，不是设计变更。

### 2. dimen token 加了但没人用

`dimens.xml` 里的 6 个 `vb_detail_*` token **在代码里零引用**
（`grep vb_detail_` 只命中 `activity_vb_workout_detail.xml` 的控件 id，和这些 token 无关）。

`VitaBridgeDetailCardView` 里是硬编码的 `dp(20)` / `dp(16)` / `textSize = 44f`。
而且 `vb_detail_hero_size` 写的是 **48sp**，实际用的是 **44f** —— 值和 token 对不上。

要么下一批把 View 改成读 token，要么把 token 删掉，**不要留着一组说了不算的数**。

### 3. 心率死区阈值是固定的 3 bpm

`VitaBridgeHrDownsample.DEFAULT_DEADBAND_BPM = 3.0`，不可配置。
对不同设备采样密度差异很大的情况，3 bpm 可能偏大也可能偏小。目前没有暴露设置项。

---

## 复现验证

```bash
# 编译
wsl -d Ubuntu-24.04 -e bash -lc "~/bin/gb-test.sh 'C:\Users\Administrator\orca\workspaces\VitaBridge\feat-ui-ux-upgrade-v2' :app:compileVitabridgeDebugKotlin --offline --console=plain"

# 心率降采样定向单测（7 个）
wsl -d Ubuntu-24.04 -e bash -lc "~/bin/gb-test.sh 'C:\Users\Administrator\orca\workspaces\VitaBridge\feat-ui-ux-upgrade-v2' :app:testVitabridgeDebugUnitTest --tests '*VitaBridgeHrDownsampleTest*' --offline --console=plain"
```

## 已知环境约束

这台机器 16 GB 物理内存、WSL 上限约 7.8 GB。`gradle.properties` 里是 `-Xmx4096m` + `org.gradle.parallel=true`，
全量 `--rerun-tasks` 会打爆内存（实测 `GC overhead limit exceeded`）。
开发阶段用 `--max-workers=2 --no-parallel`，别在 Windows 本机直接跑 Gradle。
