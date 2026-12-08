# VitaBridge v0.1.0-beta.1

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**First public Beta release** (`versionCode: 259`, package `nodomain.freeyourgadget.vitabridge` — installs alongside upstream Gadgetbridge).

> VitaBridge is an open-source hardware companion and health data bridge forked from [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/) (AGPLv3) — connect wearables and smart scales directly over Bluetooth without vendor apps, and share your data with personal AI assistants. This is an early public Beta; device reports and feedback are welcome in [Issues](https://github.com/Loo1015/VitaBridge/issues).

## What's Included

- **Multi-brand Bluetooth & card-based UI**: Direct local syncing built on Gadgetbridge's device drivers, with English / Simplified Chinese, Light / Dark / AMOLED Pure Black themes, customizable home cards, inline live heart-rate pill, metric explanation pages, and one-tap daily summary sharing.
- **One-tap AI assistant setup (remote MCP Server & read-only REST)**: Backed by the open-source [`vitabridge-server`](https://github.com/Loo1015/vitabridge-server) with the official public node **`https://api.vitabridge.org`** pre-configured (self-hosting tucked under **Advanced: self-hosted server**):
  - **Accounts & read-only keys**: Email verification code sign-up / sign-in / password reset (emails stored encrypted, never plaintext; anonymous mode optional when self-hosting). Create and revoke up to **10 labeled read-only `vb_mcp_*` keys** per account for separate AI clients. Preview and copy a one-line setup prompt (`MCP JSON` and `REST-only` formats also available).
  - **Synced data & 30-day rolling cache**: Your phone's local database remains the sole source of truth. Live sync keeps **30 days** of rolling summaries — including structured strength exercises (with drop-set parts), coordinate-free km splits, sleep stages, and local wearable vitals — plus on-demand intraday minute curves and per-workout high-frequency curves. On-demand historical backfills (**90 days / 1 year / all history**) support resume and expire after **7 days**.
  - **Privacy & deletion**: HTTPS in transit + optional server-side AES-256-GCM encryption at rest (**not** end-to-end encrypted). Personal identity fields (Bluetooth MAC, email, phone, name, avatar, notification text) are stripped automatically. **Workout notes and simplified GPS routes (trimmed 200 m at start/end) are off by default.** Wipe cloud cache or delete your cloud account anytime without touching phone data.
- **Health Connect, `.gpx` / `.fit` import & workout views**: Two-way sync across 25 Health Connect data types (deduplicated, with one-tap clean & rebuild for VitaBridge-owned records). Import `.gpx` / `.fit` via file picker, system share, or automatic folder watching — overlapping cross-source workouts merge automatically and backfill band heart rate when missing. Local workout route posters and per-km splits with drift/pause filtering and optional offline `.map` overlay; proper split for workouts crossing midnight.
- **Smart scales & local body-fat calibration**: Weight and body-fat trends with curve smoothing. Optional local tape-based calibration for **Mi Body Composition Scale (`MIBCS`)** and **1byone / LeFu** scales (with measurement tips and fallback estimation when optional measurements are omitted; updates sync back to Health Connect).
- **Offline export, Webhook & ZIP backups**:
  - **Local export**: Append-only daily `<yyyy-MM-dd>.jsonl` files to a local phone folder (pair with Syncthing / FolderSync if you want cloud sync).
  - **HTTP Webhook *(advanced self-hosted)***: Single-URL JSON `POST` with Bearer Token and `HMAC-SHA256` signing, plus built-in VPS setup prompt for instant weigh-in / wakeup alerts.
  - **Backup & migration**: Exports `vitabridge_<timestamp>.zip` and imports upstream `gadgetbridge_*.zip` backups (database, preferences, external files, imported tracks, local watchfaces, avatar). Excludes Webhook and cloud account secrets; prompts to re-grant Health Connect / local folder access after restore.
- **Watchface hub & background guide**: Local watchface gallery (with preview support on compatible models and automatic fallback to the upstream installer for others), notification filters, permission walkthroughs, and a background keep-alive status check.

## First-Time Install Tips

- **No server required**: Install the APK and sign up inside **Settings → Export & push** to use `https://api.vitabridge.org`, or keep VitaBridge completely offline.
- **Android 13+ notification access greyed out**: For sideloaded APKs, open system **App info → top-right menu (`⋮`) → Allow restricted settings** first.
- **Missing verification email**: Check your spam folder for **`noreply@mail.vitabridge.org`**.
- **Close official vendor apps before pairing**: Prevents background Bluetooth contention and missed syncs.
- **Switching from a local Debug build**: Back up your data and uninstall the Debug APK first; future official Release builds upgrade in place.

## Compatibility & Known Limits

- Requires **Android 7.0+ (API 24+)**.
- **HarmonyOS 2 / 3 / 4.x** (and devices without Health Connect): Bluetooth sync, local views, remote **MCP Server / REST** sync, and instant weigh-in / wakeup Webhooks all work. **Scheduled incremental** local export and Webhook sync require Health Connect.
- **Not supported**: HarmonyOS 5 / NEXT or later, iOS.
- **Not yet supported**: Xiaomi Body Composition Scale S400 (`MJTZC01YM`) and Honor Watch 5 / 6 (newer encrypted pairing protocols).

## Verification

- **APK**: `VitaBridge-v0.1.0-beta.1-release.apk` (`26,403,401` bytes / `25.18 MiB`)
- **Commit**: `43ea790334`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.1.0-beta.1-release.apk.sha256`):
  `17049e7e4ab364f8200d9596c68304cf598f168d75dd4369139ddbe506a988f2`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v010-beta1) &nbsp;|&nbsp; **简体中文**

**首个公开 Beta 测试版**（`versionCode: 259`，包名 `nodomain.freeyourgadget.vitabridge`，可与原版 Gadgetbridge 共存）。

> VitaBridge 基于 [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/)（AGPLv3）二次开发，定位为免厂商 App 的开源硬件伴侣与健康数据桥梁。当前为早期公开 Beta，欢迎在 [Issues](https://github.com/Loo1015/VitaBridge/issues) 反馈设备兼容与使用问题。

### 主要功能

- **多品牌蓝牙直连与卡片式界面**：继承 Gadgetbridge 设备驱动，支持中英双语、浅色 / 深色 / AMOLED 纯黑三套主题、可自定义首页卡片、行内实时心率胶囊、指标说明页与一键分享今日简报。
- **一键接入 AI 助理（远程 MCP Server & 只读 REST）**：配套开源后端 [`vitabridge-server`](https://github.com/Loo1015/vitabridge-server)，App 已默认内置官方节点 **`https://api.vitabridge.org`**（自托管折叠在 **「高级：自托管服务器」**）：
  - **账号与只读密钥**：支持邮箱验证码注册、登录与找回密码（邮箱加密存储不存明文，自托管可选匿名模式）。单账号最多可建 **10 把**带备注的只读 `vb_mcp_*` 密钥，可为不同 AI 工具单独撤销；支持实时预览并一键复制接入指令（提供一句话、`MCP JSON` 与 `仅 REST` 格式）。
  - **同步内容与 30 天滚动缓存**：手机本地数据库是唯一真源。日常同步保留近 **30 天**摘要——含结构化力量训练动作（含递减组）、无坐标每公里配速分段、睡眠分期与本地穿戴体征，并支持按需拉取日内分钟曲线与单次运动高频曲线。支持按需补推 **近 90 天 / 1 年 / 全部历史**（可断点续传，云端临时保留 **7 天**）。
  - **隐私与随时可删**：HTTPS 传输加密 + 可选服务端 AES-256-GCM 静态加密（**非端到端加密**）。自动剔除蓝牙 MAC、邮箱、手机号、姓名、头像、通知正文等个人隐私字段；**训练手写备注与简化 GPS 轨迹（起终点默认各裁 200 米）默认关闭**，按需开启。随时可一键清空云端数据或注销账号，不影响手机本地记录。
- **Health Connect、`.gpx` / `.fit` 导入与运动复盘**：支持 25 类标准健康数据双向互通（重复同步不产生重复记录，支持按类型一键清理并重建 VitaBridge 自有记录）。支持文件选择、系统分享与指定文件夹自动导入 `.gpx` / `.fit`，多来源同一场运动自动去重并在缺失时回填手环连续心率。本地生成运动轨迹海报与每公里分段（自动过滤定位漂移与暂停，可选离线 `.map` 底图），正确拆分跨凌晨运动热量。
- **体脂秤联动与本地体脂校准**：提供体重 / 体脂双图趋势与曲线平滑；支持对 **小米体脂秤（`MIBCS`）** 与 **1byone / 乐福体脂秤** 进行本地围度校准（入口位于趋势图下方，附测量建议，未填齐围度时自动回退估算，保存后自动回写 Health Connect）。
- **离线导出、Webhook 与 ZIP 备份**：
  - **本地导出**：按天追加写入 `<yyyy-MM-dd>.jsonl` 到手机本地目录（需要上云可配合 Syncthing / FolderSync）。
  - **HTTP Webhook *（进阶自托管）***：单 URL `POST JSON`，支持 Bearer Token 与 `HMAC-SHA256` 签名校验，内置 VPS 部署提示词，适合上秤 / 晨起秒级直推。
  - **备份与迁移**：默认导出 `vitabridge_<timestamp>.zip`，兼容直接导入原版 `gadgetbridge_*.zip`（覆盖数据库、偏好设置、外部文件、导入轨迹、本地表盘与头像）；自动排除 Webhook 与云端账号密钥，恢复重启后提示重新授权 Health Connect / 本地目录。
- **本地表盘中心与保活引导**：常见机型支持本地预览与安装，其余机型自动调用原版安装器；提供通知过滤、权限引导与后台保活状态检查。

### 首次安装提示

- **免自建服务器**：装好 APK 后在 **「设置 → 导出与推送」** 注册即可使用官方节点 `https://api.vitabridge.org`，也可完全离线使用。
- **Android 13+ 通知权限灰掉**：侧载 APK 需先在系统 **「应用信息 → 右上角三点 → 允许受限设置」** 解锁。
- **收不到邮箱验证码**：请检查垃圾箱（发件人 **`noreply@mail.vitabridge.org`**）。
- **配对前关闭官方厂商 App**：避免后台抢连蓝牙导致配对失败或漏同步。
- **从本机 Debug 测试包升级**：请先备份数据并卸载旧包再安装正式 Release；后续同签名 Release 可直接覆盖升级。

### 兼容提醒与已知限制

- 需要 **Android 7.0+（API 24+）**。
- **HarmonyOS 2 / 3 / 4.x**（及无 Health Connect 的设备）：蓝牙直连、本地查看、远程 **MCP Server / REST** 同步与即时称重 / 晨起 Webhook 均可正常使用；**定时增量** 本地导出与 Webhook 依赖 Health Connect。
- **不支持**：HarmonyOS 5 / NEXT 及以上系统、iOS。
- **暂不支持**：小米体脂秤 S400（`MJTZC01YM`）及荣耀手表 5 / 6（新版加密配对协议）。

### 安装包校验

- **文件**：`VitaBridge-v0.1.0-beta.1-release.apk`（`26,403,401` bytes / `25.18 MiB`）
- **对应提交**：`43ea790334`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.1.0-beta.1-release.apk.sha256` 校验）：
  `17049e7e4ab364f8200d9596c68304cf598f168d75dd4369139ddbe506a988f2`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
