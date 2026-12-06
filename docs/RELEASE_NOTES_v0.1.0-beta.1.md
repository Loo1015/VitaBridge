# VitaBridge v0.1.0-beta.1

**首个公开 Beta 测试版**（`versionCode: 259`，包名 `nodomain.freeyourgadget.vitabridge`，可与原版 Gadgetbridge 共存）。

> VitaBridge 基于 [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/)（AGPLv3）独立二次开发，定位为**免厂商 App 的开源硬件伴侣与开放健康数据桥梁**。本版本为早期公开 Beta，欢迎在 [Issues](https://github.com/Loo1015/VitaBridge/issues) 反馈设备兼容与体验问题。

## 主要功能

- **多品牌蓝牙直连与日常重绘 UI**：继承 Gadgetbridge 驱动底座，提供中英双语与亮色 / 深色 / AMOLED 纯黑三套主题、可自定义的首页卡片布局、行内实时心率状态胶囊、数据方法论说明页与一键复制/分享今日简报。
- **体脂秤联动与本地校准**：支持体重 / 体脂双图趋势与 EWMA 平滑；针对 `MiCompositionScale`（`MIBCS`）与 `OneByoneScale` 开放本地 50 kHz 阻抗校准（入口位于趋势图下方，内置中英双语测量建议与颈围 / RFM 自动回退提示）。
- **运动轨迹海报与每公里分段**：纯 Canvas 本地渲染（配速渐变折线、公里里程碑、起终点、比例尺，可选离线 Mapsforge `.map` 叠加），支持漂移过滤、暂停剔除、3 m 海拔死区与 Health Connect 单次轨迹按需授权读取。
- **开放 `.gpx` / `.fit` 导入与心率融合**：支持手动选择、系统分享直导与 SAF 目录定时自动收口；跨来源重叠 `≥ 60%` 时自动去重合并，保留高采样密度心率并在缺失时回填本地手环连续心率，支持在详情页安全删除导入记录。
- **四通道开放数据出口（含三类 AI / 外部出口重排）**：
  - **Health Connect**：25 类标准健康数据互通；
  - **① 在线 MCP 与只读 REST API（云端热缓存，方式一）**：配合独立开源后端 `vitabridge-server`（支持自托管 Docker + Caddy），面向支持远程 MCP 或 HTTP Header 鉴权的云端 / 本地 AI 助理。采用匿名最小化账号（随机 `account_id` + 恢复码，不收集邮箱/手机号/姓名）、读写令牌严格隔离（只读 `vb_mcp_*` 支持一键轮换），支持 HTTPS 传输加密 + 可选服务端 AES-256-GCM 静态加密（非端到端加密）与 **30 天滚动热缓存**（手机本地为唯一真源）；仅上传每日汇总、睡眠结构、身体成分、运动统计与轻量单点体征白名单，强制剔除逐秒 GPS 轨迹与分钟级原始传感采样；内置独立「同步训练备注（`notes`）」开关（默认关闭）、**近 90 天 / 近 1 年 / 全部历史**倒序 Gzip 分批静默补推（带实时可视化进度条、取消与断点续传，云端临时保留 7 天）、一键清空云端数据与一键注销账号；
  - **② SAF 目录按天 JSONL 导出（方式二）**：`<yyyy-MM-dd>.jsonl` 追加写入，完整离线归档本地数据；
  - **③ HTTP Webhook 推送（方式三，进阶自托管）**：单 URL `POST JSON`，支持 Bearer Token 与 `HMAC-SHA256` 签名校验，内置自托管部署提示词（含入站可达性前置自检）、一键粘贴导入（JSON / 代码块 / 分行文本）、主机与脱敏凭证确认、`localhost` / 占位域名拦截与折叠式高级参数。*适合有公网入站的 VPS / 服务器、Tailscale 或同 Wi-Fi 局域网主机做秒级事件直推；无公网入站的云端 AI 助理请优先使用方式一（在线 MCP / REST API）。*
- **本地 ZIP 备份与迁移**：默认导出 `vitabridge_<timestamp>.zip`（导入兼容上游 `gadgetbridge_*.zip` 与自备份无缝识别），完整覆盖数据库、偏好设置、外部文件、已导入 GPX/FIT 运动轨迹、本地表盘库/封面与个人头像，严格排除 Webhook 密钥并在恢复重启后提示按需重新授权 Health Connect / SAF 目录。
- **本地表盘中心与保活引导**：品牌中立表盘管理（含通用设备降级路由至上游安装器）、通知过滤规则、Direction A 权限引导弹窗与后台保活状态检查页。

## 兼容提醒与已知限制

- 支持 **Android 7.0+（API 24+）**；**HarmonyOS 2/3/4.x** 可蓝牙直连及导出 JSONL/Webhook，但国行无原生 Health Connect（不保证侧载可用）。
- **不支持** HarmonyOS 5 / NEXT 及以上系统、不支持 iOS。
- **暂不支持** 小米体脂秤 S400（`MJTZC01YM`，MiBeacon 加密 + BindKey）及荣耀手表 5 / 6 等新版 PAKE 认证机型。
- 若此前安装过本机 Debug 签名测试包，首次切换到正式 Release 签名包前**请先备份数据并卸载旧包**；后续同签名 Release 版本均可直接覆盖升级。

## 安装包校验

- 文件：`VitaBridge-v0.1.0-beta.1-release.apk`
- 签名证书 SHA-256：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
