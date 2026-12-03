# 批次划分与完成度

分批次的原则：**前一批是后一批的地基**，每批小到能独立编译、独立验收、独立回滚。

## 已完成（`feat/ui-ux-upgrade-v2` 8 个 commit + `feat/ux-interaction-polish` 全量补齐 W1–W5）

| 批次 | 内容 | 状态 |
|---|---|---|
| **B1 地基** | 详情页 dimen token + `VitaBridgeDetailCardView` / `VitaBridgeConclusionView` + 文档纠偏 | ✅ 已完成并收敛（token 真实接入，字号 ≥12sp） |
| **B2 样板页** | 体重详情页按 W5 重排 + **加权平均平滑趋势线（两端钉值）+ 原始点退背景 + 体脂独立小多图** | ✅ 已完成（`VitaBridgeWeightTrendMath` + `VitaBridgeWeightTrendChartView` + 单测） |
| **B3 原生指标 1** | 全天心率可读性（去噪 + LTTB + 平滑）；步数日/周/月结论 | ✅ 已完成（统一 `VitaBridgeConclusionView`） |
| **B4 原生指标 2** | 睡眠 / HRV / 压力（含周/月周期图）结论 | ✅ 已完成（统一 `VitaBridgeConclusionView`） |
| **B5 自绘页** | 能量详情页对齐 W5 | ✅ 已完成 |
| **原型归档** | 10 个详情页原型 | ✅ 已完成 |
| **B6 特殊形态 + A1** | 实时活动 / 海拔 / ECG 列表与详情 + **4 个 main-only 页面（图表总览/速度区间/骑行/比赛预测）新建 vitabridge overlay** | ✅ 已完成（0 改动 `src/main/res/layout/`） |
| **B8 按次测量（非血糖）+ D 全部其余指标** | 血氧（日/周期）/ 体温（3 页）/ 血压（2 页）/ 卡路里 / 饮水 / 呼吸率 / VO2Max / PAI / 电量 / 上游体重 / 通用指标 / 步数列表 | ✅ 已全部接入统一 `@id/vb_detail_conclusion` + 双语资源（多 Flavor 编译安全） |

## 留作独立专题（非纯 UI）

| 批次 | 内容 | 为什么留作独立专题 |
|---|---|---|
| **B7 实时心率** | 显式开关 + 状态机 + 超时 + 26 个设备驱动能力抽象 | 牵扯底层设备协议/广播/保活，单独做协议专题 |
| **B1 血糖图表数据层** | `OneTouchCoordinator.supportsCharts()` + 阈值偏好 | 缺底层图表数据层，单独做数据层专题 |

---

## 完成度矩阵（已按实际代码核对）

- **结论行与 Token 收敛（C2 + C4）**：✅ 全部 25+ 个原生/周期/按次测量/特殊图表页及自绘体重/能量页均已统一收敛至 `VitaBridgeConclusionView` + 共享 ID `@id/vb_detail_conclusion`（`src/main/res/values/vitabridge_detail_ids.xml`）与中英双语字符串，`mainline` / `vitabridge` 双 Flavor 编译安全；6 个 `vb_detail_*` token 已全部接入组件（`hero=44sp`，正文/标签 `≥12sp`）。
- **体重与体脂双图（C1）**：✅ 已落地 `VitaBridgeWeightTrendMath`（距离加权移动平均、首尾严格钉住实际值、体脂仅实测参与平滑）和 `VitaBridgeWeightTrendChartView`（体重在上、体脂在下独立刻度小多图、实心实测/空心沿用双通道编码、无体脂提示），并配套单元测试。
- **4 个 main-only 页面（A1）**：✅ 已拍板采用 `app/src/vitabridge/res/layout/` 新建同名 overlay（`fragment_charts_overview.xml`、`item_charts_overview.xml`、`fragment_statschart.xml`、`fragment_cycling.xml`、`fragment_race_prediction_month.xml`），上游 `main` 布局零改动。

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
