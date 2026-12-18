<p align="center">
  <img src="assets/readme/app-icon.png" alt="VitaBridge app icon" width="88" />
</p>

<h1 align="center">VitaBridge</h1>

<p align="center">
  <strong>Your open-source hardware companion &amp; health data bridge — not another all-in-one fitness tracking app.</strong><br/>
  Direct Bluetooth sync for wearables &amp; smart scales without vendor apps · <strong>Built-in remote MCP Server</strong> + read-only REST API · Feed your health data directly to your AI assistant<br/>
  <sub>No workout courses, strength logger, social feed, or live GPS tracker</sub>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-AGPLv3-0EA5E9.svg?style=flat-square" alt="License: AGPLv3" /></a>
  <a href="https://github.com/Loo1015/VitaBridge/releases"><img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-16A34A.svg?style=flat-square" alt="Android 7.0+ (API 24)" /></a>
  <a href="#mcp-server--ai-assistants"><img src="https://img.shields.io/badge/MCP_Server-Ready-0284C7.svg?style=flat-square" alt="MCP Server: Ready" /></a>
  <a href="https://github.com/Loo1015/VitaBridge/releases"><img src="https://img.shields.io/badge/Release-v0.2.3-16A34A.svg?style=flat-square" alt="Release: v0.2.3" /></a>
  <a href="https://codeberg.org/Freeyourgadget/Gadgetbridge/"><img src="https://img.shields.io/badge/Based%20on-Gadgetbridge-475569.svg?style=flat-square" alt="Based on Gadgetbridge" /></a>
</p>

<p align="center">
  <strong>English</strong> &nbsp;|&nbsp; <a href="README_ZH.md">简体中文</a>
</p>

<p align="center">
  <a href="#quick-start">Quick Start</a> &nbsp;·&nbsp;
  <a href="#demo-video">Demo Video</a> &nbsp;·&nbsp;
  <a href="#screenshots">Screenshots</a> &nbsp;·&nbsp;
  <a href="#features">Features</a> &nbsp;·&nbsp;
  <a href="#mcp-server--ai-assistants">MCP Server</a> &nbsp;·&nbsp;
  <a href="#architecture--privacy">Architecture</a> &nbsp;·&nbsp;
  <a href="#compatibility">Compatibility</a> &nbsp;·&nbsp;
  <a href="#contributing">Contributing</a>
</p>

<p align="center">
  <img src="assets/readme/en/hero.gif" alt="VitaBridge overview animation: Today dashboard, direct Bluetooth sync with bands and smart scales, real-time weigh-in capture (65.7 kg), Health Connect and Open Gym integration, and forwarding to personal AI assistants and coding agents" width="100%" />
</p>

## Demo Video

https://github.com/user-attachments/assets/a23810dc-6475-4337-b89a-a0da3465dab8

<details>
<summary><strong>观看中文演示视频（Chinese Demo Video）</strong></summary>

https://github.com/user-attachments/assets/df9dd0a8-3a61-42a8-9121-c90f08bdeba3

</details>

> **中文简介：**VitaBridge 是开源、支持多品牌的 Android 穿戴硬件伴侣与健康数据桥梁（基于 [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/)，AGPLv3），免厂商 App 蓝牙直连手环、手表与体脂秤，通过 **Health Connect** 汇总外部训练 App（如 Open Gym）并自动补全手环心率，配套开源远程 **MCP Server + 只读 REST API**（[`vitabridge-server`](https://github.com/Loo1015/vitabridge-server)，默认公共节点 `https://api.vitabridge.org`）。**[阅读完整中文文档 →](README_ZH.md)**

> [!NOTE]
> **Latest Release (`v0.2.3`)**: Direct Bluetooth sync (no Location needed on Android 12+), built-in Xiaomi / Zepp login for pairing keys, one-tap official export migration (including workouts), relaunched alarm editor, smart-wake slot management, reliable alarm sync & media controls, Xiaomi calendar reminder fixes, cleaner notification & calendar-sync defaults for new installs, temporary Bluetooth yield for NFC/firmware coexistence, and the public remote MCP Server (`https://api.vitabridge.org`, with a read-only Demo Key) are live. Feedback is welcome via **Report a device problem** or [GitHub Issues](https://github.com/Loo1015/VitaBridge/issues).

---

## Screenshots

Built on the open-source [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/) Bluetooth driver ecosystem and installable alongside upstream Gadgetbridge. Features a clean paper-card UI with unified status indicators across **Light / Dark / AMOLED Black** themes.

<p align="center">
  <img src="assets/readme/en/showcase/card-01-today.png" alt="VitaBridge Today dashboard: calories, heart rate, sleep stages, weight &amp; body composition, recent workout, steps, and walking distance" width="268" />
  <img src="assets/readme/en/showcase/card-02-dark.png" alt="VitaBridge Dark themes: Light, Midnight Dark, and AMOLED Pure Black themes" width="268" />
  <img src="assets/readme/en/showcase/card-03-devices.png" alt="VitaBridge Devices &amp; Data Flow: sources, Health Connect (25 record types), and open outlets" width="268" />
</p>

<p align="center">
  <img src="assets/readme/en/showcase/card-04-workouts.png" alt="VitaBridge Multi-Source Workouts: weekly trends, 7-day bars, and Open Gym sessions with linked band heart rate" width="268" />
  <img src="assets/readme/en/showcase/card-05-body.png" alt="VitaBridge Weight &amp; Body Trends: latest weigh-in, 7-day average body fat, muscle mass, 30-day statistics, and trend chart" width="268" />
  <img src="assets/readme/en/showcase/card-06-settings.png" alt="VitaBridge Settings &amp; Search: global search, permissions, and background operation check" width="268" />
</p>

<details>
<summary><strong>Side-by-side comparison with upstream Gadgetbridge 2026.11.1 (4 pairs)</strong></summary>

<p>If you want <strong>zero network permissions, official F-Droid distribution, or the fastest upstream driver updates</strong>, we recommend using upstream <a href="https://codeberg.org/Freeyourgadget/Gadgetbridge/">Gadgetbridge</a>. Both apps below display the exact same dataset:</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/screens/pair-01-today-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/en/screens/pair-01-today-light.png" />
    <img src="assets/readme/en/screens/pair-01-today-light.png" alt="01 Dashboard comparison: Gadgetbridge 2026.11.1 (left) vs VitaBridge (right) with 6,842 steps and 7:26 sleep" width="390" />
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/screens/pair-02-devices-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/en/screens/pair-02-devices-light.png" />
    <img src="assets/readme/en/screens/pair-02-devices-light.png" alt="02 Devices comparison: Gadgetbridge 2026.11.1 (left) vs VitaBridge (right) with band and smart scale" width="390" />
  </picture>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/screens/pair-03-workouts-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/en/screens/pair-03-workouts-light.png" />
    <img src="assets/readme/en/screens/pair-03-workouts-light.png" alt="03 Workouts comparison: Gadgetbridge 2026.11.1 (left) vs VitaBridge (right) with 6 band sessions and linked Open Gym heart rate" width="390" />
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/screens/pair-04-settings-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/en/screens/pair-04-settings-light.png" />
    <img src="assets/readme/en/screens/pair-04-settings-light.png" alt="04 Settings comparison: Gadgetbridge 2026.11.1 (left) vs VitaBridge (right)" width="390" />
  </picture>
</p>

</details>

---

## Features

Focused on reliable hardware sync and open health data flow — local-first by default, no forced account. Keep using your favorite bike computer or workout tracker for dedicated training logs.

- ⌚ **Vendor-Free Bluetooth Sync** — Powered by Gadgetbridge (600+ devices) · Bands, watches & smart scales · Built-in Xiaomi/Zepp key fetch · Temporary Bluetooth yield for NFC/firmware
- 🤖 **Built-in Remote MCP Server** — Sign up and **copy one prompt** to connect your AI assistant · Multiple labeled read-only API keys & REST API
- 🔗 **Auto-Import External Workouts** — Pull sessions from **Open Gym** and other apps via **Health Connect**, automatically backfilling continuous heart rate
- 🎨 **Clean Paper-Card Dashboard** — English & Chinese · Light / Dark / AMOLED Black themes · Reorderable cards · One-tap daily brief
- 🔌 **Open Data Outlets** — Two-way Health Connect · Daily offline JSONL (`Local export`, great for Obsidian) · HTTPS Webhook push
- 🧰 **Migration & Utilities** — Official export ZIP migration (Zepp Life / Mi Fitness / Huawei & Honor) · Local watchfaces · Full ZIP backup · Background check *(plus `.gpx`/`.fit` import)*

---

## Architecture & Privacy

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/architecture-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/en/architecture-light.svg" />
    <img src="assets/readme/en/architecture-light.svg" alt="VitaBridge end-to-end architecture: multi-source inputs on the left (wearables, scales, external apps, GPX/FIT), local Android privacy boundary in the center (Gadgetbridge core, Health Connect 25 record types, VitaBridge fusion hub &amp; local UI), and three opt-in open outlets on the right (1. MCP Server / REST, 2. Local export JSONL, 3. HTTPS Webhook)" width="100%" />
  </picture>
</p>

- 📴 **Offline by Default** — All external outlets are off until you enable them. Your phone stores your complete history locally with zero third-party telemetry.
- 🛡️ **Cloud Encryption & Privacy (Not E2EE)** — Cloud sync uses HTTPS plus optional server-side AES-256-GCM encryption at rest (**not** end-to-end encrypted; the server decrypts in memory to query). GPS routes, raw per-minute/second sensor arrays, and Bluetooth MAC addresses are stripped before upload.
- 🔑 **Keys Stay Local** — Credentials are stored encrypted on-device and automatically excluded from ZIP backups. See the [live REST API guide](https://api.vitabridge.org/v1/health/guide) for cloud fields and [`docs/vitabridge-spec.md`](docs/vitabridge-spec.md) for local JSONL / Webhook envelopes.

---

## MCP Server & AI Assistants

VitaBridge includes a companion open-source **remote MCP Server** ([`vitabridge-server`](https://github.com/Loo1015/vitabridge-server)) alongside a read-only REST API. The app connects to the public node **`https://api.vitabridge.org`** by default (no server URL typing required; self-hosting lives under Advanced). **Sign up, copy one setup prompt, and paste it to your personal agent** — built for desktop, cloud-PC, or mobile agents with remote MCP or local HTTP script support such as Claude Code, Cursor, OpenClaw, Hermes, Muse, and Dot (*plain web chat tabs generally do not support custom `Authorization` headers directly*):

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/ai-assistant-flow-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/en/ai-assistant-flow-light.png" />
    <img src="assets/readme/en/ai-assistant-flow-light.png" alt="Three-step remote MCP Server onboarding: 01 Sign up with email OTP and automatic 30-day summary sync → 02 Copy one-line setup prompt (/mcp, /v1/health/guide, vb_mcp key) → 03 Paste into Claude, ChatGPT, Grok, Hermes, Muse, Dot, or any AI agent" width="100%" />
  </picture>
</p>

### What does it look like?

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/ai-chat-demo-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="assets/readme/en/ai-chat-demo-light.png" />
    <img src="assets/readme/en/ai-chat-demo-light.png" alt="AI assistant interactions: Pull on-demand history queries via remote MCP Server / REST (left) and Push proactive morning weigh-in briefing via Webhook or /events polling (right)" width="100%" />
  </picture>
</p>

### How do "Pull" and "Push" work together?

| Mode | Channel | What it's for | When to use |
| --- | --- | --- | --- |
| **On-Demand "Pull" *(Primary)*** | **Remote MCP Server / REST** | Ask about sleep, body composition, workouts, and multi-week trends anytime | **Best for almost everyone** — no port forwarding or tunnels; one-line setup with read-only API keys |
| **Proactive "Push" *(Advanced)*** | **Webhook**<br/>*or event polling* | Automatic briefings when you step on the scale or wake up | Instant push requires **your own VPS**, Tailscale, or LAN host (setup prompt built into the app); cloud agents without inbound ports can poll the events endpoint silently |

- 🔑 **Email Signup & Multiple Read-Only API Keys** — Register and reset passwords via 6-digit email OTP (emails are stored encrypted, never plaintext; check spam for `noreply@mail.vitabridge.org`). Create and revoke separate labeled read-only `vb_mcp` keys per agent without disconnecting the others.
- ⏳ **Local-First, 30-Day Cloud Window** — Initial login automatically syncs the last **30 days** of summaries (not a backup). For deeper reviews, backfill **90 days / 1 year / all history** on demand (kept for 7 days). Workout notes are excluded by default.
- ☁️ **Public Node, Demo Key & Self-Hosted** — Uses **`https://api.vitabridge.org`** by default (MCP endpoint `/mcp`, guide & public read-only Demo Key at `/v1/health/guide`), or deploy your own Docker [`vitabridge-server`](https://github.com/Loo1015/vitabridge-server) instance in 5 minutes (prebuilt `amd64`/`arm64` GHCR image, optional anonymous mode). Wipe cloud data or delete your account anytime without touching local phone records.

---

## Quick Start

1. **Install**: Download `VitaBridge-v0.2.3-release.apk` from [Releases](https://github.com/Loo1015/VitaBridge/releases) (independent package ID `nodomain.freeyourgadget.vitabridge` — **installs alongside upstream Gadgetbridge**, with built-in update checks under **Settings → About VitaBridge**).
2. **Grant Permissions & Pair**: Allow Bluetooth and Notification access → open **Devices** and tap `+` to pair your band, watch, or scale → enable **Health Connect** if you use external workout apps like Open Gym.
3. **One-Line AI Setup *(Optional, 2 Steps)***: Open **Settings → Export & push** (or **Devices → Data Outlets → One-tap AI setup**) → sign up with email on **One-click setup** (official node pre-filled; last 30 days upload automatically) → tap **Copy one-line setup prompt** and paste it to your agent.
   - *Need advanced options?* Expand the collapsed sections to switch to a self-hosted server, copy `MCP JSON` / `REST / Token` formats, or manage multiple read-only API keys. **Local export** (daily JSONL) and **Webhook push** (bring your own VPS) live in the same screen.

> [!TIP]
> **First-Time Tips** *(more details in the [Compatibility FAQ](docs/VITABRIDGE_COMPATIBILITY_FAQ.md), Chinese)*:
> - **Android 13+ greyed-out Notification Access**: For sideloaded APKs, open system App Info → top-right menu (`⋮`) → **Allow restricted settings** first.
> - **Keep NFC transit/access cards working**: Never unbind or factory-reset in the vendor app — just force-stop it for daily use, and tap **Temporarily yield Bluetooth to vendor app** in **Devices** whenever you need NFC top-ups or firmware updates.
> - **Background keep-alive**: On aggressive OEM ROMs, lock VitaBridge in the Recents screen and enable autostart / unrestricted battery under **Settings → Background operation check**.
> - **Overnight smart-scale wake**: Stand still for **5–10 seconds** when stepping on the scale so Android's low-power BLE scan window catches the reading.
> - **Local export (JSONL)**: Pick a **local internal storage folder** — avoid selecting Google Drive directly (pair with Syncthing / FolderSync for cloud sync).
> - **Migrating history**: Import official ZIP exports from Zepp Life / Mi Fitness / Huawei & Honor Health, or an upstream `gadgetbridge_*.zip` backup, under **Settings → Backup & migration**.

<details>
<summary><strong>Verify official Release APK signing fingerprint (SHA-256)</strong></summary>

```text
F8:57:9E:EB:B8:69:68:EB:89:78:67:83:E5:35:67:04:90:9B:FF:AB:DC:E8:5C:56:E3:9D:AC:7D:59:3A:5C:9D
```

</details>

<details>
<summary><strong>Webhook HMAC-SHA256 verification headers</strong></summary>

When an HMAC Secret is configured, every `POST` request (`Content-Type: application/json; charset=utf-8`) includes:

- `Authorization: Bearer <user_token>` *(when a token is configured)*
- `X-VitaBridge-Schema: 1`
- `X-VitaBridge-Kind: sync | event`
- `X-VitaBridge-Event: <event_type>` *(only for `kind == "event"`, e.g. `scale_weighed`, `morning_wakeup`, `test_ping`)*
- `X-VitaBridge-Delivery: <uuid>` *(matches `delivery_id` in the payload for idempotency)*
- `X-VitaBridge-Timestamp: <unix_epoch_seconds>`
- `X-VitaBridge-Signature: sha256=<hex>`, computed as `HMAC-SHA256(secret, "<timestamp>.<rawBody>")`.

</details>

---

## Compatibility

### Operating Systems

| OS | Status | Notes |
| --- | --- | --- |
| **Android 7.0+ (API 24+)** | Supported | Android 14+ recommended (Health Connect built in); Android 9–13 require installing Health Connect separately. |
| **HarmonyOS 2 / 3 / 4.x** | Partial | Direct Bluetooth sync, local dashboard, and **remote MCP Server / REST** work. **Scheduled incremental** JSONL and Webhook sync require Health Connect (not built into China ROMs; sideloading is unsupported). Instant weigh-in / wake-up Webhook events still work. |
| **HarmonyOS 5 / NEXT+** | **Unsupported** | AOSP compatibility layer removed; cannot reliably maintain persistent Bluetooth, notification access, or background keep-alive. |
| **iOS / iPadOS** | **Unsupported** | Android only. |

### Wearables & Smart Scales

- **Bands & Watches**: Covers mainstream upstream brands including **Honor, Huawei (incl. Band 11 / 11 Pro), Xiaomi / Redmi, Amazfit / ZeppOS, Garmin, Pebble, Fossil, and CASIO** (encrypted Xiaomi / Zepp models can fetch their AuthKey right inside the app via **Fetch from Official Account**, or follow the offline guide at [vitabridge.org/en/docs/pairing-key](https://vitabridge.org/en/docs/pairing-key/)).
  - Known unsupported: Honor Watch 5 / 6 and other models requiring newer PAKE authentication.
- **Smart Scales**: Supports **Xiaomi Mi Scale 1 / 2**, **Mi Body Composition Scale 1 / 2**, OneByone, QN-Scale, Beurer / generic GATT scales, plus experimental support for **Xiaomi S400 / S400 Pro**, **Xiaomi S800 / S200** *(weight only)*, **OKOK / Chipsea**, **Yunmai (SE / Mini / Scale 3)**, and **PICOOC Mini Lite**. Local tape-based body-fat calibration is supported on impedance scales (`Mi Body Composition Scale 1/2`, `S400`, `OneByone`, `OKOK`, `Yunmai`, `PICOOC`).
- For full lists, check [Gadgetbridge Supported Devices](https://gadgetbridge.org/gadgets/), the in-app **Supported devices** screen, or the Chinese docs:
  - [Compatibility FAQ](docs/VITABRIDGE_COMPATIBILITY_FAQ.md)
  - [Nap & Sleep Brand Coverage](docs/SLEEP_NAPS_BRAND_COVERAGE.md)
  - [Device Compatibility Runbook](docs/DEVICE_COMPATIBILITY_RUNBOOK.md)

---

## Building from Source

Requires **JDK 21** and the Android SDK:

```bash
# Run VitaBridge unit tests
./gradlew :app:testVitabridgeDebugUnitTest --console=plain

# Build Debug APK
./gradlew :app:assembleVitabridgeDebug --console=plain

# Build unsigned Release APK
./gradlew :app:assembleVitabridgeRelease --console=plain
```

<details>
<summary><strong>Release signing environment variables</strong></summary>

Pass keystore settings via environment variables or `-P` Gradle properties:

```bash
export VITABRIDGE_STORE_FILE="/path/to/release.p12"
export VITABRIDGE_KEY_ALIAS="your-alias"
export VITABRIDGE_STORE_PASSWORD="***"
export VITABRIDGE_KEY_PASSWORD="***"
./gradlew :app:assembleVitabridgeRelease --console=plain
```

</details>

---

## Contributing

Contributions via **Issues, PRs, device compatibility reports, or AI assistant integration examples** are warmly welcome:

- **Helpful areas**: Bug fixes, multi-brand device testing & FAQ updates, UI/UX polish, translations, and MCP / Webhook consumer examples.
- **Stay lightweight & multi-brand**: Keep features working across multiple brands where possible; for larger changes, open an Issue to align first.
- **Submitting PRs**: Keep VitaBridge-specific code under `vitabridge/` to make upstream merges easier, and run the unit tests before opening a PR. *Pure low-level device drivers are also great contributions to upstream [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/).*

---

## Feedback & Issues

If you hit pairing, sync, or UI issues, please open a [GitHub Issue](https://github.com/Loo1015/VitaBridge/issues) with:

1. Phone model and OS version (including whether Health Connect is available);
2. Wearable / smart scale model and firmware version;
3. VitaBridge version (**Settings → About VitaBridge**) and steps to reproduce;
4. Optional log excerpts if possible (please remove personal info or tokens before posting).

> **Health Disclaimer**: Heart rate, sleep, body composition, and workout metrics shown by VitaBridge are for personal reference only and do not constitute medical advice or diagnosis.
>
> **Trademarks**: All brand names, device models, and product names mentioned in this repository or screenshots belong to their respective owners and are used solely to indicate interoperability. This project is not affiliated with or endorsed by any hardware manufacturer.

<p align="center">
  <a href="https://github.com/oil-oil/beautify-github-readme"><img src="assets/readme/made-with-beautify.svg" width="300" alt="README made with beautify-github-readme" /></a>
</p>

---

## Credits & License

VitaBridge is forked from [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge/). Huge thanks to all upstream maintainers and protocol contributors.

- Both VitaBridge and upstream Gadgetbridge are licensed under the **[GNU Affero General Public License v3.0 (AGPLv3)](LICENSE)**.

<details>
<summary><strong>Third-party open-source notices (11 items)</strong></summary>

- `app/src/main/java/net/osmand/` and `app/src/main/aidl/net/osmand/` from [OsmAnd](https://osmand.net/) (GPLv3)
- `app/src/main/java/net/e175/klaus/solarpositioning` from [klausbrunner/solarpositioning](https://github.com/klausbrunner/solarpositioning) (MIT)
- `app/src/main/java/org/bouncycastle` from [Bouncy Castle](https://www.bouncycastle.org/java.html) (MIT)
- `app/src/main/java/com/android/nQuant` from [nQuant.android](https://github.com/mcychan/nQuant.android/) (Apache)
- `app/src/main/java/lineageos/` from [LineageOS](https://lineageos.org/) (Apache)
- `app/src/main/java/org/concentus` from [Concentus](https://github.com/lostromb/concentus) (BSD-3)
- `GBDaoGenerator/src/de/greenrobot` from [greenDAO](https://codeberg.org/Freeyourgadget/greenDAO) (GPLv3)
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/util/SearchPreferenceHighlighter.java` from [SearchPreference](https://github.com/ByteHamster/SearchPreference) (MIT)
- Smart scale protocol parsers & body-composition regression formulas (`VitaBridgeScaleFormulaResolver.kt`, `XiaomiScaleS800Protocol.kt`, `OkOkScaleProtocol.kt`, `YunmaiScaleProtocol.kt`, `PicoocScaleProtocol.kt`) ported from [openScale](https://github.com/oliexdev/openScale) (GPLv3, combined with AGPLv3 per Section 13)
- Xiaomi Scale S800 / S200 MiBeacon v5 decoding (`XiaomiScaleS800Protocol.kt`) based on [ble-scale-sync](https://github.com/KristianP26/ble-scale-sync) (GPLv3)
- Xiaomi Scale S400 MiBeacon v5 protocol specification & test vectors (`XiaomiScaleS400Protocol.kt`) referenced from [Bluetooth-Devices/xiaomi-ble](https://github.com/Bluetooth-Devices/xiaomi-ble) (Apache-2.0)

</details>
