# VitaBridge v0.1.0-beta.2

**English** &nbsp;|&nbsp; [简体中文](#简体中文)

**Second public Beta release** (`versionCode: 260`, package `nodomain.freeyourgadget.vitabridge` — upgrades in place over `v0.1.0-beta.1` and installs alongside upstream Gadgetbridge).

> This release focuses on real-device reliability (sedentary reminders, Honor Band 10 auto-stress, body-composition recalibration), five newly added smart scale families, built-in in-app updates, and smoother AI assistant key management.

## What's New

- **5 New Smart Scale Families *(Experimental)***:
  - **Xiaomi Body Composition Scale S400 / S400 Pro** (`MJTZC01YM` / `MJTZC03YM`, MiBeacon v5 with 32-char Mi Home bindkey, dual-frequency impedance & body-fat calibration).
  - **Xiaomi Scale S800 / S200** (`xiaomi.scales.ms116` / `MJTZC02YM`, MiBeacon v5 with Mi Home bindkey — *weight only* over passive broadcast).
  - **OKOK / Chipsea broadcast scales** (V20 / V11 / VF0 / C0 — zero-config passive BLE, with impedance & body-fat calibration).
  - **Yunmai Smart Scales** (SE / Mini / Color / Scale 3 — GATT weight + impedance & body-fat calibration).
  - **PICOOC Mini Lite** (`PICOOC-L` — zero-config passive BLE with impedance & body-fat calibration).
  - Experimental devices now display an in-sheet notice with a direct **Submit diagnostic log** button so hardware issues can be reported and fixed quickly.
- **Built-In In-App Updates**:
  - Automatic 24-hour update checks and manual **Check for updates** under **Settings → About**, with automatic fallback across `api.vitabridge.org`, GitHub Releases API, and GitHub Atom feed (avoids shared-IP GitHub API 403 rate limits), SHA-256 verification before install, and direct browser fallback if offline.
- **Body Calibration & BMR Full-Pipeline Recalculation**:
  - Saving or resetting local tape-based calibration now recalculates affected historical body-composition and BMR records locally, replaces stale entries in Health Connect, and updates synced cloud history automatically.
- **Smarter AI Key Management & One-Line Setup Prompt**:
  - Keys created on your phone are stored in an encrypted local vault so you can see which key the one-line prompt is using, copy any local key again anytime, or create a separate labeled key for a new assistant in one tap.
  - Relaxed the opening instruction in the one-line AI prompt so general assistants (such as ChatGPT) no longer mistakenly refuse to connect.
  - Added clear early-beta cloud sync notes (free during beta; early-bird discounts or bonus months for beta testers when paid plans launch; self-hosting always free), capacity waitlist sign-up, and calm maintenance/outage banners confirming that local wearables and phone data are unaffected.
- **Wearable Fixes & Built-In Device Diagnostics**:
  - Fixed sedentary/inactivity reminders across supported wearables where weekday checkboxes defaulted to all-off and connection init could silently turn off sedentary reminders or TruSleep.
  - Added calibration-free automatic stress toggle for **Honor Band 10** and hid the unsupported legacy calibration button.
  - Added **Report device issue** inside each device's control sheet to send sanitized diagnostic timelines directly to the maintainer inbox.
- **UI & Settings Polish**:
  - Flattened shallow device settings subpages, redesigned the device control sheet (full-width connect/disconnect at top, grouped danger action at bottom), grouped destructive cloud account actions at the bottom of the Account screen, showed your full signed-in email address, set Weight & Body Composition default range to **This week**, matched Workout filter card corners, tightened Weekly Summary layout for 4-digit calories, simplified in-app language picker to English / Simplified Chinese, and fixed several minor English spacing/formatting glitches.

## Upgrading

- **From `v0.1.0-beta.1`**: Install the APK directly over `beta.1` — your database, paired devices, and cloud session are preserved (same signing key).
- **From a local Debug build**: Back up your data (`Settings → Data management`), uninstall the Debug APK, then install this Release APK.

## Verification

- **APK**: `VitaBridge-v0.1.0-beta.2-release.apk` (`26,541,627` bytes / `25.31 MiB`)
- **Code Commit**: `794d3944ef`
- **APK SHA-256** (also attached as `.sha256` — run `sha256sum -c VitaBridge-v0.1.0-beta.2-release.apk.sha256`):
  `550493873f0a1e775d946b2d7f19f70c75d35f2d5af10d898f5151087c3bd5ec`
- **Signing certificate SHA-256** (APK Signature Scheme v2):
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`

---

## 简体中文

[English](#vitabridge-v010-beta2) &nbsp;|&nbsp; **简体中文**

**第二个公开 Beta 测试版**（`versionCode: 260`，包名 `nodomain.freeyourgadget.vitabridge`，可直接覆盖 `v0.1.0-beta.1` 升级，并可与原版 Gadgetbridge 共存）。

> 本版重点解决首轮真机实测暴露的问题（久坐提醒、荣耀手环 10 自动压力、体型校准全链路重算），新增 5 类国内主流体脂秤实验性直连、应用内自动更新，以及更顺手的 AI 密钥管理与云端异常提示。

### 更新亮点

- **新增 5 类体脂秤支持 *（实验性）***：
  - **小米体脂秤 S400 / S400 Pro**（`MJTZC01YM` / `MJTZC03YM`，填入 32 位米家 bindkey 解密 MiBeacon v5 广播，支持双频阻抗与围度校准）。
  - **小米体脂秤 S800 / 体重秤 S200**（`xiaomi.scales.ms116` / `MJTZC02YM`，填入米家 bindkey，被动广播*仅支持体重*）。
  - **OKOK / 芯海公版广播体脂秤**（V20 / V11 / VF0 / C0 四变体，免配对被动接收，支持阻抗与围度校准）。
  - **云麦好轻体脂秤**（SE / Mini / 3 代，蓝牙直连读取体重与阻抗，支持围度校准）。
  - **有品 PICOOC Mini Lite**（`PICOOC-L`，免配对被动接收，支持阻抗与围度校准）。
  - 所有实验性支持设备均在详情卡片与连接提示中提供一键 **「上报诊断日志」** 入口，方便快速反馈与适配修复。
- **应用内自动更新**：
  - 支持每 24 小时静默检查与 **「设置 → 关于 → 检查更新」** 手动检查；内置 `api.vitabridge.org` → GitHub API → `releases.atom` 三级容错回退（避开国内共享 IP 访问 GitHub API 的 403 限流），下载后强制校验 `.sha256` 再拉起安装，断网时可直接跳转浏览器。
- **体型校准与基础代谢全链路重算**：
  - 保存或重置围度校准后，自动重算本地历史体成分与基础代谢（BMR），并同步更新 Health Connect 与云端对应历史记录。
- **AI 密钥联动管理 & 提示词体验优化**：
  - 本机新建的只读 API 密钥加密保存在本地保险箱中：外层直接显示当前复用密钥名称，管理页可随时对任意一把本机密钥点「复制」，也可一步为新助理新建独立密钥并复制指令。
  - 放宽一句话接入指令的开头限制，避免 ChatGPT 等通用助手误判拒绝连接。
  - 补充内测云同步权益说明（内测期免费开放，正式版转小额收费后内测用户享早鸟折扣或赠送时长，自托管始终开源免费），新增名额满员候补登记与维护/断网友好提示（明确提示本地手环与记录不受影响）。
- **手环协议修复 & 内置设备诊断上报**：
  - 修复久坐提醒星期默认全不选导致不触发、以及重连初始化可能静默关闭久坐提醒或科学睡眠的通用问题。
  - 为 **荣耀手环 10** 接入免校准自动压力开关，隐藏无效的旧版校准按钮。
  - 设备控制卡片内新增 **「报告设备问题」**，可一键发送不含个人隐私的连接时间线到开发者诊断收件箱。
- **界面与细节打磨**：
  - 扁平化只有两三项的设备子设置页；调整设备控制抽屉（全宽主连接按钮顶置、移除配对沉底）；账号页完整显示本人邮箱并将「一键清空云端数据」「一键注销账号」成组下沉至底部独立危险卡；体重详情默认切到「本周」；运动页筛选卡对齐圆角风格并优化四位数热量排布；应用内语言精简为英语与简体中文；修复多处英文界面排版与千分位格式细节。

### 升级方式

- **从 `v0.1.0-beta.1` 升级**：直接下载覆盖安装即可，签名一致，本地数据库、已配对设备与云端登录态完整保留。
- **从本机 Debug 包切换**：请先在 **「设置 → 数据管理」** 导出备份，卸载旧 Debug 包后再安装此正式包。

### 安装包校验

- **文件**：`VitaBridge-v0.1.0-beta.2-release.apk`（`26,541,627` bytes / `25.31 MiB`）
- **代码提交**：`794d3944ef`
- **APK SHA-256**（附件已含 `.sha256`，可执行 `sha256sum -c VitaBridge-v0.1.0-beta.2-release.apk.sha256` 校验）：
  `550493873f0a1e775d946b2d7f19f70c75d35f2d5af10d898f5151087c3bd5ec`
- **签名证书 SHA-256**（APK Signature Scheme v2）：
  `F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D`
