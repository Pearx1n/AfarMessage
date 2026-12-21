<div align="center">

# AfarMessage (彼信)

**Turn Any Spare Android Phone Into a 24/7 Private Event Correlation Engine, Message Relay & Automation Hub**  
**Android 7.0 ~ 16 (API 24+) · No Root Required · Pure JVM Zero Native Libs · 100% Local & Open Source**

**English** | [简体中文](README_CN.md)

[![License: MIT](https://img.shields.io/badge/License-MIT-158A5D.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%20~%2016%20(API%2024+)-3DDC84.svg)](https://developer.android.com)
[![Release](https://img.shields.io/github/v/release/Pearx1n/AfarMessage?color=158A5D&label=Download%20APK)](https://github.com/Pearx1n/AfarMessage/releases/latest)
[![Wiki](https://img.shields.io/badge/Wiki-Full%20Docs-0A5236.svg)](https://github.com/Pearx1n/AfarMessage/wiki)

[🚀 Download Latest APK (v2.1.0)](https://github.com/Pearx1n/AfarMessage/releases/latest) · [📖 Component Wiki](https://github.com/Pearx1n/AfarMessage/wiki) · [🤖 AI Control CLI & Skill](SKILL.md) · [🐛 Report Issue](https://github.com/Pearx1n/AfarMessage/issues)

</div>

---

## ✨ Why AfarMessage?

**AfarMessage** breathes new life into any idle Android phone (Android 7.0–16, 32-bit or 64-bit, **no Root required**), transforming it into a rock-solid stateful event correlation engine, message relay, cross-app screen watcher, Wake-on-LAN controller, and scheduled automation hub — with zero cloud dependencies and zero bundled keys.

---

## 📱 Screenshots (Demo Data Only)

<p align="center">
  <img src="docs/screenshots/home.png" width="185" alt="Home Screen" />
  &nbsp;
  <img src="docs/screenshots/editor_top.png" width="185" alt="4-Section Builder - Triggers & Rules" />
  &nbsp;
  <img src="docs/screenshots/editor_bottom.png" width="185" alt="4-Section Builder - Processing & Actions" />
  &nbsp;
  <img src="docs/screenshots/screen_watch.png" width="185" alt="Unified Screen Watch Card" />
  &nbsp;
  <img src="docs/screenshots/drawer.png" width="185" alt="Navigation Drawer & Controls" />
</p>

---

## 🚀 Key Features (v2.1.0)

### 1. Guided 4-Section Builder, Free Pipeline Mode & Tree Card Groups
- **Beginner-Friendly 4-Section Flow**: **① Card Info → ② If (Triggers & Conditions) → ③ Transform Blocks → ④ Do Actions**, with free in-section reordering, live step-by-step test diagnostics, and plain-language test summaries.
- **Advanced Free Pipeline Mode**: Toggle on per card to lift section boundaries and freely interleave conditions, transforms, delays, app launches, and notifications in any order.
- **Guided Tree Card Groups**: Assign multiple collaborating cards to the same `groupName` to collapse them into a single scenario card on the Home screen with a **one-tap master toggle**, status summary pills, and expandable left-guided child cards.
- **6 Trigger Sources**: `App Notifications`, `Full-Text Long Message Reader` (multi-bubble capture + hash dedup), `SMS`, `Phone Calls` (5 call states + dual-SIM `{{sim}}`), `Screen Watch`, and **`Scheduled Cycle`** (`5s–24h` interval, mutex-protected against screen-switch collisions).
- **System Scheduling Blocks**: Built-in `User Idle Guard`, `Foreground App Check`, `Launch / Switch App`, `Go Home`, `Delay (1–3600s)`, and `Wake-on-LAN`.

### 2. Stateful Cross-Message Correlation & Bitwise IP/CIDR Engine
- **Cross-Message Correlation (`AGGREGATE_CORRELATE`)**: Powered by a persistent TTL `StateStore` (in-memory `ConcurrentHashMap` + debounced atomic JSON persistence + 500-bucket LRU cap + per-key `Mutex`), supporting:
  - `VALUE_DIFF`: Order-independent multi-source diff detection;
  - `MIN_SOURCES`: Quorum confirmation across multiple sources within a time window;
  - `VALUE_CHANGE`: State-transition detection that silences duplicate unchanged reports.
- **Native Bitwise IP / CIDR Filter (`FILTER_IP_CIDR`)**: Exact bitwise matching for IPv4 (`/0`–`/32`), IPv4 ranges, IPv6 (`/0`–`/128`), and subnet overlap with comment stripping and out-of-range mask validation.
- **3-State Flow Control**: `PASS`, `HOLD` (buffered waiting for correlation), and `DROP`.

### 3. 11 Push Channels, Active-Standby Failover & Proxy Routing
- **11 Built-in Platforms**: **ntfy** (self-hosted / token / priority / tags / click URL), **Gotify**, **Telegram Bot**, **Bark**, **SMTP Email** (unlimited recipients), **DingTalk** (HMAC-SHA256), **Feishu**, **WeCom Bot**, **PushPlus**, **ServerChan**, and **Custom HTTP Webhook**.
- **Active-Standby Failover & Silent Probing**: Switch any output node between `BROADCAST` and `ACTIVE_STANDBY` primary/standby routing. Automatically degrades to standby on single-channel failures (while routing full-device offline events directly to the SQLite retry queue) and auto-recovers via silent background `LIGHT_PING` probes.
- **Per-Channel Proxy Routing**: Global **HTTP / SOCKS5** proxy with a one-tap Drawer toggle plus per-channel override (`Follow Global / Direct / Custom Proxy`).

### 4. AI Control Plane, `afar` CLI & Refined UI
- **Standardized AI / CLI Control Plane**: UTF-8 REST Control API on port `8899` (`/api/schema`, `/api/status`, `/api/flows/save`, `/api/flows/test-batch`, `/api/state/clear`, `/api/channels/{id}/probe`) with Bearer Token auth and automatic secret redaction (`"***"` sentinel preservation); ships with `cli/afar.py`, `cli/afar.mjs` (LAN & `--adb` USB tunnel), and `SKILL.md`.
- **Toolbox & 24/7 Watchdog**: Unified Screen Watch cards (pixel diff %, color, text, position), LAN `/24` scanner with NetBIOS MAC discovery & WoL, Pure-JVM Rhino JS scripts, non-intrusive foreground-occupy & ANR recovery keep-alive, semantic version update checks, floating porcelain card UI with breathing micro-star constellation rhythm (auto-disabled in Performance Mode / Reduce Motion), and dynamic launcher label (`AfarMessage` ↔ `彼信`).

---

## 📦 Download & Build

- **Direct APK Download**: [GitHub Releases (v2.1.0)](https://github.com/Pearx1n/AfarMessage/releases/latest)
- **Build from Source** (JDK 17 + Android SDK 35 + Gradle 8.10.2):

```bash
git clone https://github.com/Pearx1n/AfarMessage.git
cd AfarMessage
gradle assembleRelease
```

---

## 📄 License & Privacy

MIT License — **100% local execution, zero telemetry, zero cloud relay, zero bundled keys.** If you find AfarMessage useful, consider giving it a ⭐ **Star**!
