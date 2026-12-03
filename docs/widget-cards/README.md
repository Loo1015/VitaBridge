# 小组件卡片（Widget Cards）

VitaBridge 每个小组件点进去的二级详情页，如何收敛成一套统一骨架。
本目录是这轮工作的**设计决策记录 + 中间产物 + 未完成边界**。

代码改动已在 `feat/ui-ux-upgrade-v2` 上提交（8 个 commit，见 [batch-plan.md](batch-plan.md)）。

---

## 一句话说明

原来心率、睡眠、步数、体重各画各的：有的先来一个 180dp 圆环，有的先来一条 240dp 曲线。
现在统一成 **上「单次精读卡」→ 中「趋势卡（一句话结论 + 平滑趋势线）」→ 下「逐日明细」**。

## 目录

| 文件 | 是什么 |
|---|---|
| [decisions.md](decisions.md) | 设计决策：W5 为什么赢、分桶/分位数轴为什么被否决、心率峰值为什么保留而不是抹平 |
| [batch-plan.md](batch-plan.md) | B1–B8 批次划分、每批落在哪个 commit、**对照代码核对过的**完成度矩阵 |
| [next-version-backlog.md](next-version-backlog.md) | 当前没做的部分：架构阻塞、数据层阻塞、已知技术债 |
| [superseded/](superseded/) | 已被取代的原型，只作留档，**不要照着实现** |

## 定稿原型在哪

原型文件本身在 [`docs/_proto_a/`](../_proto_a/)，不在本目录（本目录只放文档和废稿）。

| 定稿原型 | 覆盖范围 |
|---|---|
| `detail_weight.html` | 体重 + 体脂（W1–W5 五版对比，W5 是采纳版） |
| `detail_metrics.html` | 12 个按天聚合指标的统一骨架 |
| `detail_single.html` | 4 个按次测量指标（血糖 / 血氧 / 体温 / 血压） |
| `detail_special.html` | 8 个套不进趋势线的特殊形态 |
| `hr_ecg_wave.html` | 全天心率降采样 + 平滑的**已实现版** |
| `live_heart_rate.html` | 实时心率交互（四类设备行为） |

`superseded/` 里是过程稿：`detail_cards.html`（三方案对比）、`detail_trend.html`（下半部分三形态）、
`detail_final.html`（早期融合版）、`hr_readability.html`（心率可读性 A/E/F/D 对比，被 `hr_ecg_wave.html` 取代）。

## 怎么读这些原型

全部自包含 HTML，双击用浏览器打开，深色主题跟随系统。
`hr_ecg_wave.html` 有「只看 LTTB」开关；`detail_weight.html` / `detail_cards.html` 有方案切换按钮。

## 代码落在哪

| 层 | 位置 |
|---|---|
| 详情页尺寸 token | `app/src/main/res/values/dimens.xml` 的 `vb_detail_*` |
| 卡片 / 结论组件 | `app/src/main/java/.../vitabridge/ui/VitaBridgeCustomViews.kt` |
| 体重页（自绘） | `app/src/main/java/.../vitabridge/ui/VitaBridgeWeightDetailActivity.kt` |
| 能量页（自绘） | `app/src/main/java/.../vitabridge/ui/VitaBridgeEnergyDetailActivity.kt` |
| 心率降采样 | `app/src/main/java/.../vitabridge/VitaBridgeHrDownsample.kt` |
| 原生指标布局 | `app/src/vitabridge/res/layout/fragment_*.xml`（flavor 覆盖，不改上游） |
