# 详情页统一设计 · 交接（2026-12-03）

这一轮把「每个小组件点进去各画各的」收敛成一套详情页骨架，并完成了第一批落地。
本目录存放**设计决策记录、中间产物、以及给下一个版本的边界说明**。

代码改动已经在 `feat/ui-ux-upgrade-v2` 分支上提交（8 个 commit，见 `batch-plan.md`），
工作区干净。本目录只是文档，不含可运行代码。

## 目录

| 文件 | 是什么 |
|---|---|
| `decisions.md` | 设计决策记录：W5 为什么赢、分桶/分位数轴为什么被否决、心率峰值为什么保留而不是抹平 |
| `batch-plan.md` | B1–B8 批次划分、每个批次落在哪个 commit、完成度矩阵 |
| `next-version-backlog.md` | **当前没做的部分**：架构阻塞、数据层阻塞、已知技术债 |
| `superseded/` | 已被取代的原型，只作留档，不要照着实现 |

## 和 `docs/_proto_a/` 的关系

`_proto_a/` 是设计参考目录的根（`today_a_lamp.html`、`settings.html` 在那边）。
本目录是这次详情页工作的**归档子目录**，定稿原型仍在 `_proto_a/` 顶层：

| 定稿原型 | 覆盖范围 |
|---|---|
| `detail_weight.html` | 体重 + 体脂（W1–W5 五版对比，W5 是采纳版） |
| `detail_metrics.html` | 12 个按天聚合指标的统一骨架 |
| `detail_single.html` | 4 个按次测量指标（血糖 / 血氧 / 体温 / 血压） |
| `detail_special.html` | 8 个套不进趋势线的特殊形态 |
| `hr_ecg_wave.html` | 全天心率降采样 + 平滑的**已实现版** |
| `live_heart_rate.html` | 实时心率交互（四类设备行为） |

`superseded/` 里放的是过程稿：`detail_cards.html`（三方案对比）、`detail_trend.html`（下半部分三形态）、
`detail_final.html`（早期融合版）、`hr_readability.html`（心率可读性 A/E/F/D 对比，被 `hr_ecg_wave.html` 取代）。

## 怎么读这些原型

全部自包含 HTML，双击用浏览器打开。深色主题直接跟随系统。
`hr_ecg_wave.html` 有「只看 LTTB」开关；`detail_weight.html` / `detail_cards.html` 有方案切换按钮。
