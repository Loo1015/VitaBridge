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
| `index.html` | 早期小组件尺寸阶梯参考稿 | 已归档 |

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

**原型不是配色的权威。** 原型里有些色值是为了在浏览器里好看而临时取的字面量，App 里的 `vb_chart_*` 是**按真实底色重新校准过**的（含轨道环）。两者有出入时以 `vitabridge_colors.xml` 为准。

例：原型深色 `--deep #6E6FE8` 对真实轨道 `#2D4150` 只有 2.57:1，App 的 `#7E7DF8` 是 3.11:1。

## 不要放进这里的东西

调试截图、探针页、逐段截图这类一次性产物不放 `docs/`，它们在 `docs/_process/`（已在 `.git/info/exclude` 里忽略）。
