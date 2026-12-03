# UI 原型

VitaBridge 的 UI 优化原型。全部是自包含的 HTML，只引 Google Fonts，直接双击用浏览器打开即可。

## 方向

**以方向 A（纸张收束：卡片、药丸、暖色光晕）为主，吸纳方向 B 的统一状态灯**（形状 + 光环 + 颜色 + 数值优先，能写数值不写主观评价）。

首页已决定**取消多尺寸自由小组件网格**，改为固定精排卡片 + 3 套人群预设（健身 · 体成分 / 日常散步党 / 睡眠 · 恢复）+ 轻量开关与排序。

## 文件

| 文件 | 内容 | 状态 |
|---|---|---|
| `today_a_lamp.html` | 今日页（方向 A + B 数值灯位 · 健身/散步双人群定稿） | **最新定稿** |
| `settings.html` | 设置二级 / 三级页的基础形式 | 定稿 |
| `detail_weight.html` | 体重 + 体脂详情（W1–W5 五版对比，W5 采纳） | 定稿 |
| `detail_metrics.html` | 12 个按天聚合指标的统一骨架 | 定稿 |
| `detail_single.html` | 血糖 / 血氧 / 体温 / 血压 四个按次测量 | 定稿 |
| `detail_special.html` | 8 个套不进趋势线的特殊形态 | 定稿 |
| `hr_ecg_wave.html` | 全天心率降采样 + 平滑（已实现） | 定稿 |
| `live_heart_rate.html` | 实时心率交互 · 四类设备行为 | 定稿（未实现） |
| `index.html` | 早期小组件尺寸阶梯参考稿 | 已归档 |
| `handoff-2026-12-03/` | **详情页这轮的设计决策、批次记录、下一版本边界** | 见该目录 README |

## 与 App 的对应

原型里的尺寸不是估计值，全部取自源码：

| 项 | 取值 | 来源 |
|---|---|---|
| 网格 | 6 列，间距 6dp，卡片内 padding 12dp | `WidgetGridLayout` / `dashboard_grid_spacing` |
| 卡片圆角 | 18dp（指标卡）/ 20dp（设置卡） | `styles.xml` |
| 档位高度 | 127 / 142 / 219 / 296 / 373 dp | `WidgetVariant.kt` |
| 字号 | number 30sp、宽卡 30sp/36dp | `MetricWidget` |

色值取自 `res/values(-night)/vitabridge_colors.xml` 与 `res/vitabridge/res/values/colors_vitabridge_override.xml`。

## 注意

**原型不是配色的权威。** 原型里有些色值是为了在浏览器里好看而临时取的字面量。两者有出入时，以 `app/src/main/res/values(-night)/vitabridge_colors.xml` 的 `vb_*` token 为准；图表色实际由 `activities/charts/spec/ChartTheme.kt` 从偏好色和 `chart_*` 资源解析。

注意：早期文档提到的 `vb_chart_*` token **在代码库中并不存在**（只有本文件提到），不要再引用它。深色图表色示例：`vb_deep #7E7DF8` 对真实轨道底色 `#2D4150` 为 3.11:1。

## 不要放进这里的东西

调试截图、探针页、逐段截图这类一次性产物不放 `docs/`，它们在 `docs/_process/`（已在 `.git/info/exclude` 里忽略）。
