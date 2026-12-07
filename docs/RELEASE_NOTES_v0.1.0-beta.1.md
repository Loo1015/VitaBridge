# VitaBridge v0.1.0-beta.1

**首个公开 Beta 测试版**（`versionCode: 259`，包名 `nodomain.freeyourgadget.vitabridge`，可与原版 Gadgetbridge 共存）。

> VitaBridge 基于 [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/)（AGPLv3）独立二次开发，定位为**免厂商 App 的开源硬件伴侣与开放健康数据桥梁**。本版本为早期公开 Beta，欢迎在 [Issues](https://github.com/Loo1015/VitaBridge/issues) 反馈设备兼容与体验问题。

## 主要功能

- **多品牌蓝牙直连与日常重绘 UI**：继承 Gadgetbridge 驱动底座，提供中英双语与亮色 / 深色 / AMOLED 纯黑三套主题、可自定义的首页卡片布局、行内实时心率状态胶囊、数据方法论说明页与一键复制/分享今日简报。
- **体脂秤联动与本地校准**：支持体重 / 体脂双图趋势与 EWMA 平滑；针对 `MiCompositionScale`（`MIBCS`）与 `OneByoneScale` 开放本地 50 kHz 阻抗校准（入口位于趋势图下方，内置中英双语测量建议与颈围 / RFM 自动回退提示）。
- **运动轨迹海报与每公里分段**：纯 Canvas 本地渲染（配速渐变折线、公里里程碑、起终点、比例尺，可选离线 Mapsforge `.map` 叠加），支持漂移过滤、暂停剔除、3 m 海拔死区与 Health Connect 单次轨迹按需授权读取。
- **开放 `.gpx` / `.fit` 导入与心率融合**：支持手动选择、系统分享直导与 SAF 目录定时自动收口；跨来源重叠 `≥ 60%` 时自动去重合并，保留高采样密度心率并在缺失时回填本地手环连续心率，支持在详情页安全删除导入记录。
- **四通道开放数据出口**：
  - **Health Connect**：25 类标准健康数据互通；
  - **① 远程 MCP Server 与只读 REST API（一键接入）**：配套独立开源后端 [`vitabridge-server`](https://github.com/Loo1015/vitabridge-server)（App 内默认官方节点 `https://api.vitabridge.org`，自托管折叠在高级入口，支持 Docker + Nginx），面向电脑 / 云电脑 / 手机端具备远程 MCP 或本地 HTTP 脚本能力的个人 AI 助理：
    - 账号与密钥：**邮箱验证码注册 / 登录 / 找回密码**（加密存储邮箱不存明文，自托管可选匿名模式）；主屏一键**复制一句话接入指令**（`MCP JSON` / `仅 REST` 折叠可选）；支持**每账号多把带备注的只读 API 密钥**（`vb_mcp_*`），可为不同 Agent 独立签发与撤销；
    - 隐私与保留期：HTTPS 传输加密 + 可选服务端 AES-256-GCM 静态加密（**非端到端加密**）；首次登录自动上传近 **30 天**滚动摘要（手机本地为唯一真源），双端剔除逐秒 GPS 轨迹与分钟级原始传感采样，训练备注（`notes`）默认关闭不上传；
    - 历史补推与注销：支持**近 90 天 / 近 1 年 / 全部历史**倒序 Gzip 分批静默补推（带进度条与断点续传，云端临时保留 7 天），支持一键清空云端数据与一键注销账号；
  - **② 本地目录按天 JSONL 导出**：`<yyyy-MM-dd>.jsonl` 追加写入，完整离线归档本地数据（建议选择手机本地目录，配合 Syncthing / FolderSync 同步上云）；
  - **③ HTTP Webhook 推送（进阶自托管）**：单 URL `POST JSON`，支持 Bearer Token 与 `HMAC-SHA256` 签名校验，内置自托管部署提示词与一键粘贴导入。*适合有公网入站的 VPS、Tailscale 或同 Wi-Fi 局域网主机做秒级事件直推；无公网入站的云端 AI 助理请优先使用方式一。*
- **本地 ZIP 备份与迁移**：默认导出 `vitabridge_<timestamp>.zip`（导入兼容上游 `gadgetbridge_*.zip` 与自备份无缝识别），完整覆盖数据库、偏好设置、外部文件、已导入 GPX/FIT 运动轨迹、本地表盘库/封面与个人头像，严格排除 **Webhook 与云端账号密钥**，并在恢复重启后提示按需重新授权 Health Connect / 本地导出目录。
- **本地表盘中心与保活引导**：品牌中立表盘管理（含通用设备降级路由至上游安装器）、通知过滤规则、统一风格权限引导弹窗与后台保活状态检查页。

## 兼容提醒与已知限制

- 支持 **Android 7.0+（API 24+）**；**HarmonyOS 2/3/4.x**（及无 Health Connect 的设备）可蓝牙直连、本地查看并使用 **远程 MCP Server / REST** 同步；**定时增量** JSONL 导出与 Webhook 同步依赖 Health Connect，国行无原生支持（不保证侧载可用；即时称重/晨起事件 Webhook 不受影响）。
- **不支持** HarmonyOS 5 / NEXT 及以上系统、不支持 iOS。
- **暂不支持** 小米体脂秤 S400（`MJTZC01YM`，MiBeacon 加密 + BindKey）及荣耀手表 5 / 6 等新版 PAKE 认证机型。
- 若此前安装过本机 Debug 签名测试包，首次切换到正式 Release 签名包前**请先备份数据并卸载旧包**；后续同签名 Release 版本均可直接覆盖升级。

## 安装包校验

- 文件：`VitaBridge-v0.1.0-beta.1-release.apk`
- 签名证书 SHA-256：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
