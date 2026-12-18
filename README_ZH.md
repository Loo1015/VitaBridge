<p align="center">
  <img src="assets/readme/app-icon.png" alt="VitaBridge 应用图标" width="88" />
</p>

<h1 align="center">VitaBridge</h1>

<p align="center">
  <strong>VitaBridge 是你的开源硬件伴侣与健康数据桥梁，不是大而全的运动记录 App。</strong><br/>
  免厂商 App 蓝牙直连穿戴与体脂秤 · <strong>自带远程 MCP Server</strong> + 只读 REST API · 把健康数据直接喂给你的 AI 助理<br/>
  <sub>不内置健身课程、力量记账或实时 GPS 轨迹记录</sub>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-AGPLv3-0EA5E9.svg?style=flat-square" alt="License: AGPLv3" /></a>
  <a href="https://github.com/Loo1015/VitaBridge/releases"><img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-16A34A.svg?style=flat-square" alt="Android 7.0+ (API 24)" /></a>
  <a href="#mcp-server-与-ai-接入"><img src="https://img.shields.io/badge/MCP_Server-Ready-0284C7.svg?style=flat-square" alt="MCP Server: Ready" /></a>
  <a href="https://github.com/Loo1015/VitaBridge/releases"><img src="https://img.shields.io/badge/Release-v0.2.3-16A34A.svg?style=flat-square" alt="Release: v0.2.3" /></a>
  <a href="https://codeberg.org/Freeyourgadget/Gadgetbridge/"><img src="https://img.shields.io/badge/Based%20on-Gadgetbridge-475569.svg?style=flat-square" alt="Based on Gadgetbridge" /></a>
</p>

<p align="center">
  <a href="README.md">English</a> &nbsp;|&nbsp; <strong>简体中文</strong>
</p>

<p align="center">
  <a href="#快速上手">快速上手</a> &nbsp;·&nbsp;
  <a href="#演示视频">演示视频</a> &nbsp;·&nbsp;
  <a href="#界面一览">界面一览</a> &nbsp;·&nbsp;
  <a href="#核心能力一览">核心能力</a> &nbsp;·&nbsp;
  <a href="#mcp-server-与-ai-接入">MCP Server</a> &nbsp;·&nbsp;
  <a href="#数据流与隐私架构">数据架构</a> &nbsp;·&nbsp;
  <a href="#系统与设备支持">设备支持</a> &nbsp;·&nbsp;
  <a href="#参与贡献">参与贡献</a>
</p>

<p align="center">
  <img src="assets/readme/hero.gif" alt="VitaBridge 实机演示：手环与体脂秤蓝牙直连、实时上秤称重捕获、Health Connect 与 Open Gym 数据汇聚，并转发给个人 AI 助理与 Coding Agents" width="100%" />
</p>

## 演示视频

https://github.com/user-attachments/assets/df9dd0a8-3a61-42a8-9121-c90f08bdeba3

<details>
<summary><strong>Watch English Demo Video</strong></summary>

https://github.com/user-attachments/assets/a23810dc-6475-4337-b89a-a0da3465dab8

</details>

> [!NOTE]
> **最新版本（`v0.2.3`）**：支持免定位蓝牙直连（Android 12+）、App 内直登小米 / Zepp 拉配对密钥、官方导出包一键迁移历史数据（含锻炼记录）、全新闹钟编辑抽屉、智能唤醒槽位管理与多品牌闹钟刷新、更稳的闹钟同步与媒体控制、小米设备日历提醒修复、新安装更合理的通知与日历同步默认值、NFC 共存临时让出蓝牙，以及公共远程 MCP 节点 `https://api.vitabridge.org`（含公开只读 Demo Key）；欢迎通过 App 内 **「报告设备问题」** 或 [GitHub Issues](https://github.com/Loo1015/VitaBridge/issues) 反馈。

---

## 界面一览

基于 [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/) 开源蓝牙驱动生态，可与原版共存；采用清爽纸张卡片风格与统一状态灯，支持**浅色 / 深色 / AMOLED 纯黑**三套主题。

<p align="center">
  <img src="assets/readme/showcase/card-01-today.png" alt="VitaBridge 今日看板：热量、心率、四环目标与睡眠分期一屏总览" width="268" />
  <img src="assets/readme/showcase/card-02-dark.png" alt="VitaBridge 深色主题：浅色、深海蓝与 AMOLED 纯黑三套主题" width="268" />
  <img src="assets/readme/showcase/card-03-devices.png" alt="VitaBridge 设备与数据链路：来源、Health Connect 25 类与开放出口总览" width="268" />
</p>

<p align="center">
  <img src="assets/readme/showcase/card-04-workouts.png" alt="VitaBridge 多源运动汇总：周同比、7 日柱条与心率融合" width="268" />
  <img src="assets/readme/showcase/card-05-body.png" alt="VitaBridge 体成分与跨 App 融合：睡眠分期、体脂趋势与外部训练关联心率" width="268" />
  <img src="assets/readme/showcase/card-06-settings.png" alt="VitaBridge 设置与全局搜索：独立设置 Tab、权限与后台保活体检" width="268" />
</p>

<details>
<summary><strong>查看与原版 Gadgetbridge 2026.11 的同数据界面对照（4 组）</strong></summary>

<p>追求<strong>零网络权限、F-Droid 官方通道或最快新设备支持</strong>，推荐使用原版 <a href="https://codeberg.org/Freeyourgadget/Gadgetbridge/">Gadgetbridge</a>。以下为同一份数据下的界面对照：</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/screens/pair-01-today-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/screens/pair-01-today-light.png" />
    <img src="assets/readme/screens/pair-01-today-light.png" alt="01 仪表板与今日看板对照：左 Gadgetbridge 2026.11，右 VitaBridge（同源 6,842 步、7:26 睡眠）" width="390" />
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/screens/pair-02-devices-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/screens/pair-02-devices-light.png" />
    <img src="assets/readme/screens/pair-02-devices-light.png" alt="02 设备管理与链路对照：左 Gadgetbridge 2026.11，右 VitaBridge（同源手环与体脂秤）" width="390" />
  </picture>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/screens/pair-03-workouts-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/screens/pair-03-workouts-light.png" />
    <img src="assets/readme/screens/pair-03-workouts-light.png" alt="03 锻炼与运动记录对照：左 Gadgetbridge 2026.11，右 VitaBridge（同源 6 次训练）" width="390" />
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/screens/pair-04-settings-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/screens/pair-04-settings-light.png" />
    <img src="assets/readme/screens/pair-04-settings-light.png" alt="04 设置与偏好对照：左 Gadgetbridge 2026.11，右 VitaBridge" width="390" />
  </picture>
</p>

</details>

---

## 核心能力一览

专注硬件连接与健康数据流转——默认全存本机、不强制注册，专业训练记录继续交给码表或你顺手的运动 App。

- ⌚ **免厂商 App 蓝牙直连** — 基于 Gadgetbridge（600+ 设备）· 内置小米 / Zepp 密钥拉取 · 支持临时让出蓝牙与官方 App 共存办 NFC / 升固件
- 🤖 **自带远程 MCP Server** — 注册后**复制一句话**即可接入 AI 助理 · 支持多把只读 API 密钥与 REST API
- 🔗 **外部训练 App 自动导入** — 通过 **Health Connect** 自动接入 **Open Gym** 等外部 App，并补全手环连续心率
- 🎨 **清爽纸张看板** — 中英双语 · 浅色 / 深色 / 纯黑主题 · 卡片排序 · 一键复制简报
- 🔌 **多通道开放导出** — Health Connect 双向互通 · 本地导出（按天离线 JSONL，接 Obsidian）· Webhook 推送
- 🧰 **迁移与实用工具** — 官方导出包一键迁移（Zepp Life / 小米 / 华为荣耀）· 本地表盘 · ZIP 整库备份 · 后台检查 *（另支持 `.gpx`/`.fit` 导入）*

---

## 数据流与隐私架构

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/architecture-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/architecture-light.svg" />
    <img src="assets/readme/architecture-light.svg" alt="VitaBridge 完整生态与数据流架构图：左侧多源输入（穿戴与体脂秤、外部专业 App、GPX/FIT），中间 Android 本机隐私边界（Gadgetbridge 底座、Health Connect 25 类标准枢纽、VitaBridge 核心融合与本地看板），右侧默认关闭的三类已上线开放出口（方式一在线 MCP/REST 热缓存、方式二本地 JSONL 导出、方式三 HTTPS Webhook）" width="100%" />
  </picture>
</p>

- 📴 **默认纯本地离线** — 所有外部出口默认关闭，手机本地保存完整历史数据，零第三方遥测
- 🛡️ **云端加密与隐私（非 E2EE）** — 云端走 HTTPS + 可选 AES-256-GCM 静态加密（非端到端加密）；上传前剔除 GPS 轨迹、原始采样与蓝牙 MAC
- 🔑 **密钥只留本机** — 凭证加密保存在手机本地，ZIP 备份自动排除密钥；云端字段见 [在线 REST 文档](https://api.vitabridge.org/v1/health/guide)，本地/Webhook 格式见 [`docs/vitabridge-spec.md`](docs/vitabridge-spec.md)

---

## MCP Server 与 AI 接入

VitaBridge 配套开源 **远程 MCP Server**（[`vitabridge-server`](https://github.com/Loo1015/vitabridge-server)，同时提供只读 REST API）。App 已默认连好官方节点 **`https://api.vitabridge.org`**（免填地址，自托管折叠在高级选项里），**注册后复制一句话发给你的个人 Agent 就配好了**——支持 Claude Code、Cursor、OpenClaw、Hermes、Muse、小豆等具备远程 MCP 或本地 HTTP 脚本能力的客户端（*纯网页端临时对话暂不支持自定义请求头直连*）：

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/ai-assistant-flow-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/ai-assistant-flow-light.png" />
    <img src="assets/readme/ai-assistant-flow-light.png" alt="远程 MCP Server 一句话极简接入流程：01 邮箱验证码注册登录（默认官方节点，自动上传近 30 天摘要）→ 02 点一下复制一句话接入指令（更多格式如 MCP JSON / 仅 REST 折叠可选）→ 03 粘贴给小豆、Hermes、Muse、Grok、GPT Dot、Claude、ChatGPT 等任意个人助理或 Coding Agents" width="100%" />
  </picture>
</p>

### 接上之后能干嘛？

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/ai-chat-demo-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/ai-chat-demo-light.png" />
    <img src="assets/readme/ai-chat-demo-light.png" alt="VitaBridge 接入个人 AI 助理后的对话效果：左侧为主力按需拉取（远程 MCP Server / 只读 REST 追问睡眠与 Push Day 恢复趋势），右侧为进阶主动推送（Webhook / 事件轮询晨间称重简报）" width="100%" />
  </picture>
</p>

### 「拉」+「推」怎么配合？

| 方向 | 通道 | 干什么用 | 怎么选 |
| --- | --- | --- | --- |
| **按需「拉」（Pull · 主力）** | **远程 MCP Server / REST** | 聊天时随时追问睡眠、体脂、训练与多周趋势 | **绝大多数用户首选**，免内网穿透；发一句话自动配置，多把只读 API 密钥隔离 |
| **主动「推」（Push · 进阶）** | **Webhook**<br/>*或事件轮询* | 上秤、醒来时**主动提醒与早安简报** | 需**自备 VPS** / Tailscale / 局域网主机才能秒级直推（App 内自带部署提示词）；无公网入站的云端 Agent 可用事件接口定时轮询，无新事件保持静默 |

- 🔑 **邮箱注册 & 多把只读密钥** — 邮箱验证码注册与找回密码，服务端加密存储邮箱；未收到验证码请看垃圾箱（`noreply@mail.vitabridge.org`）。支持像常规 API Key 一样为每个 AI 工具单独签发、撤销只读密钥，互不影响
- ⏳ **本地为主，云端暂存 30 天** — 首次登录自动同步近 **30 天**摘要（非云备份）；复盘可一键补推 **近 90 天 / 1 年 / 全部历史**（临时保留 7 天），训练备注默认不上传
- ☁️ **公共节点、公开 Demo Key & 开源自托管** — 默认使用 **`https://api.vitabridge.org`**（MCP 端点 `/mcp`，文档与公开只读体验密钥见 `/v1/health/guide`），也可用 GHCR 预构建镜像 5 分钟自建 [`vitabridge-server`](https://github.com/Loo1015/vitabridge-server)（支持 Cloudflare Tunnel / Caddy / Tailscale 与免邮箱匿名模式）；随时可一键清空云端数据或注销账号，不影响手机本地记录

---

## 快速上手

1. **下载安装**：前往 [Releases](https://github.com/Loo1015/VitaBridge/releases) 下载 `VitaBridge-v0.2.3-release.apk`（独立包名 `nodomain.freeyourgadget.vitabridge`，**可与原版 Gadgetbridge 共存**，后续可在 **「设置 → 关于 VitaBridge」** 直接检查更新）。
2. **授权并配对**：按引导授予蓝牙与通知权限 → 在 **「设备」** 页点 `+` 配对手环 / 手表 / 体脂秤 → 有外部训练 App（如 Open Gym）就顺手开启 **Health Connect**。
3. **一句话接入 AI（可选，2 步搞定）**：打开 **「设置 → 导出与推送」**（或 **「设备 → 数据出口 → 一键接入 AI 助理」**）→ 在 **「一键配置」** 页完成邮箱注册登录（已默认官方节点，自动上传近 30 天摘要）→ 点 **「复制一句话接入指令」**，粘贴发给你的个人 Agent 就完了。
   - *需要进阶选项？* 折叠区支持切换自托管服务器、查看 `MCP JSON` / `仅 REST` 与管理多把只读 API 密钥；同页也可按需开启 **本地导出**（按天 JSONL）或 **Webhook 推送**（需自备 VPS）。

> [!TIP]
> **首次上手避坑**（更多详见 [设备兼容性 FAQ](docs/VITABRIDGE_COMPATIBILITY_FAQ.md)）：
> - **Android 13+ 通知权限开关灰掉**：侧载 APK 需先在系统「应用信息 → 右上角三点 → **允许受限设置**」解锁。
> - **配对前先强停官方厂商 App（不要解绑）**：日常强停防止抢连，手环内已开的 NFC 公交卡 / 门禁卡可继续离线照常刷卡；偶发需要充值或升固件时，在 **「设备」** 页点 **「临时让出蓝牙给官方 App」** 即可共存操作。
> - **国产手机防杀后台**：请在多任务界面给 VitaBridge 卡片**加锁**，并在 **「设置 → 后台运行检查」** 放行自启动与电池优化。
> - **体脂秤免开 App 读数**：隔夜自动唤醒需等待蓝牙低功耗扫描窗口，上秤后请**站稳 5–10 秒**直至测量完成。
> - **本地导出（JSONL）**：请选择**手机本地目录**（勿直选 Google 云盘，需要上云推荐配合 Syncthing / FolderSync）。
> - **迁移历史数据**：在 **「设置 → 备份与迁移」** 支持一键导入 Zepp Life / 小米 / 华为荣耀官方导出 ZIP，也支持直接导入原版 `gadgetbridge_*.zip` 备份。

<details>
<summary><strong>校验官方 Release APK 签名指纹（SHA-256）</strong></summary>

```text
F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D
```

</details>

<details>
<summary><strong>Webhook HMAC-SHA256 签名校验要点</strong></summary>

开启 HMAC Secret 后，每次 `POST` 请求（`Content-Type: application/json; charset=utf-8`）会附带以下 Header：

- `Authorization: Bearer <user_token>`（配置 Token 时附带）
- `X-VitaBridge-Schema: 1`
- `X-VitaBridge-Kind: sync | event`
- `X-VitaBridge-Event: <event_type>`（仅 `kind == "event"` 时附带，如 `scale_weighed`、`morning_wakeup`、`test_ping`）
- `X-VitaBridge-Delivery: <uuid>`（等于 JSON 中 `delivery_id`，用于消费端幂等去重）
- `X-VitaBridge-Timestamp: <unix_epoch_seconds>`
- `X-VitaBridge-Signature: sha256=<hex>`，使用 `HMAC-SHA256(secret, "<timestamp>.<rawBody>")` 计算。

</details>

---

## 系统与设备支持

### 手机系统

| 系统 | 支持情况 | 说明 |
| --- | --- | --- |
| **Android 7.0+（API 24+）** | 支持 | 推荐 Android 14+（原生内置 Health Connect）；Android 9–13 需单独安装 Health Connect 应用。 |
| **HarmonyOS 2 / 3 / 4.x** | 部分支持 | 蓝牙直连、本地查看与 **远程 MCP Server / REST** 可用；**定时增量** JSONL 与 Webhook 同步依赖 Health Connect，国行无原生支持（不保证侧载可用；即时称重/晨起事件 Webhook 不受影响）。 |
| **HarmonyOS 5 / NEXT+** | **不支持** | 已移除 AOSP 兼容层，容器环境无法稳定维持蓝牙长连、通知监听与后台保活。 |
| **iOS / iPadOS** | **不支持** | 仅提供 Android 版本。 |

### 穿戴与体脂秤

- **手环 / 手表**：覆盖 **荣耀、华为（含 Band 11 / 11 Pro）、小米 / Redmi、华米 Amazfit / ZeppOS、Garmin、Pebble、Fossil、CASIO** 等上游生态主流品牌（加密机型如小米 / 华米可在配对密钥页点 **「从官方账号一键获取配对密钥」** 直接拉取，也可按站内离线图文或官网 [配对密钥指南](https://vitabridge.org/docs/pairing-key/) 操作）。
  - 已知暂不支持：荣耀手表 5 / 6 等采用新版 PAKE 认证的机型。
- **智能体脂秤**：支持 **小米体重秤 1 / 2**、**小米体脂秤 1 / 2**、OneByone、QN-Scale 芯海公版、通用蓝牙秤，以及实验性支持的 **小米体脂秤 S400 / S400 Pro**、**小米 S800 / S200**（*仅体重*）、**OKOK / 芯海广播秤**、**云麦好轻（SE / Mini / 3 代）** 与 **有品 PICOOC Mini Lite**；带原始阻抗上报的秤均支持本地围度校准。
- 更多型号请查 [Gadgetbridge Supported Devices](https://gadgetbridge.org/gadgets/)、App 内 **「支持设备」** 页，或阅读：
  - [设备兼容性 FAQ](docs/VITABRIDGE_COMPATIBILITY_FAQ.md)
  - [各品牌零星小睡支持覆盖说明](docs/SLEEP_NAPS_BRAND_COVERAGE.md)
  - [设备兼容性排查手册](docs/DEVICE_COMPATIBILITY_RUNBOOK.md)

---

## 从源码构建

需要 **JDK 21** 与 Android SDK：

```bash
# 运行 VitaBridge 单元测试
./gradlew :app:testVitabridgeDebugUnitTest --console=plain

# 构建 Debug APK
./gradlew :app:assembleVitabridgeDebug --console=plain

# 构建未签名 Release APK
./gradlew :app:assembleVitabridgeRelease --console=plain
```

<details>
<summary><strong>本地签名 Release APK 环境变量</strong></summary>

通过环境变量或 `-P` 参数传入签名信息：

```bash
export VITABRIDGE_STORE_FILE="/path/to/release.p12"
export VITABRIDGE_KEY_ALIAS="your-alias"
export VITABRIDGE_STORE_PASSWORD="***"
export VITABRIDGE_KEY_PASSWORD="***"
./gradlew :app:assembleVitabridgeRelease --console=plain
```

</details>

---

## 参与贡献

欢迎通过 **Issue、PR、设备实测反馈或 AI 助理接入示例** 一起完善 VitaBridge：

- **欢迎的方向**：Bug 修复、多品牌设备兼容验证与 FAQ 补充、界面与交互打磨、多语言翻译、MCP / Webhook 接入示例。
- **保持轻量与通用**：新功能尽量兼容多品牌设备；较大的改动建议先开 Issue 讨论确认方向。
- **提交 PR**：改动尽量放在 `vitabridge/` 目录下以便同步上游更新，提交前跑一下单元测试即可；纯新设备的蓝牙驱动也欢迎同步贡献给上游 [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/)。

---

## 问题反馈

如遇配对、同步异常或界面问题，欢迎提交 [GitHub Issue](https://github.com/Loo1015/VitaBridge/issues) 并附带：

1. 手机型号与系统版本（含是否具备 Health Connect）；
2. 穿戴 / 体脂秤型号与固件版本；
3. VitaBridge 版本号（见 **「设置 → 关于 VitaBridge」**）与复现步骤；
4. 如有条件，可附带相关日志片段（提交前请去掉个人信息或密钥）。

> **免责声明**：VitaBridge 输出的心率、睡眠、体脂与运动分析仅供个人健康参考，不构成医疗诊断或治疗建议。
>
> **商标声明**：文中及界面示例中提及的所有品牌、设备型号与产品名称均归其各自商标持有人所有，仅用于说明设备互操作性；本项目与任何硬件厂商无官方关联或背书。

<p align="center">
  <a href="https://github.com/oil-oil/beautify-github-readme"><img src="assets/readme/made-with-beautify.svg" width="300" alt="README made with beautify-github-readme" /></a>
</p>

---

## 致谢与开源协议

VitaBridge 基于 [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/) 构建，衷心感谢上游所有核心维护者与设备协议贡献者。

- VitaBridge 与上游 Gadgetbridge 均采用 **[GNU Affero General Public License v3.0 (AGPLv3)](LICENSE)** 协议开源。

<details>
<summary><strong>第三方开源代码许可声明（11 项）</strong></summary>

- `app/src/main/java/net/osmand/` 与 `app/src/main/aidl/net/osmand/` 来自 [OsmAnd](https://osmand.net/)（GPLv3）
- `app/src/main/java/net/e175/klaus/solarpositioning` 来自 [klausbrunner/solarpositioning](https://github.com/klausbrunner/solarpositioning)（MIT）
- `app/src/main/java/org/bouncycastle` 来自 [Bouncy Castle](https://www.bouncycastle.org/java.html)（MIT）
- `app/src/main/java/com/android/nQuant` 来自 [nQuant.android](https://github.com/mcychan/nQuant.android/)（Apache）
- `app/src/main/java/lineageos/` 来自 [LineageOS](https://lineageos.org/)（Apache）
- `app/src/main/java/org/concentus` 来自 [Concentus](https://github.com/lostromb/concentus)（BSD-3）
- `GBDaoGenerator/src/de/greenrobot` 来自 [greenDAO](https://codeberg.org/Freeyourgadget/greenDAO)（GPLv3）
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/util/SearchPreferenceHighlighter.java` 来自 [SearchPreference](https://github.com/ByteHamster/SearchPreference)（MIT）
- 体脂秤蓝牙协议解析与体成分回归公式（`VitaBridgeScaleFormulaResolver.kt`、`XiaomiScaleS800Protocol.kt`、`OkOkScaleProtocol.kt`、`YunmaiScaleProtocol.kt`、`PicoocScaleProtocol.kt`）移植自 [openScale](https://github.com/oliexdev/openScale)（GPLv3，依据 GPLv3/AGPLv3 第 13 条组合使用）
- 小米体脂秤 S800 / S200 MiBeacon v5 解码（`XiaomiScaleS800Protocol.kt`）源自 [ble-scale-sync](https://github.com/KristianP26/ble-scale-sync)（GPLv3）
- 小米体脂秤 S400 MiBeacon v5 协议规范与测试向量（`XiaomiScaleS400Protocol.kt`）参考自 [Bluetooth-Devices/xiaomi-ble](https://github.com/Bluetooth-Devices/xiaomi-ble)（Apache-2.0）

</details>
