<div align="center">

# AfarMessage (彼信)

**Turn Any Spare Android Phone Into a 24/7 Private Automation Hub & Message Relay**  
**Android 7.0 ~ 16 (API 24+) · No Root Required · Pure JVM Zero Native Libs · 100% Local & Open Source**

**English** | [简体中文](README_CN.md)

[![License: MIT](https://img.shields.io/badge/License-MIT-158A5D.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%20~%2016%20(API%2024+)-3DDC84.svg)](https://developer.android.com)
[![Release](https://img.shields.io/github/v/release/Pearx1n/AfarMessage?color=158A5D&label=Download%20APK)](https://github.com/Pearx1n/AfarMessage/releases/latest)
[![Wiki](https://img.shields.io/badge/Wiki-Full%20Docs-0A5236.svg)](https://github.com/Pearx1n/AfarMessage/wiki)

[🚀 Download Latest APK](https://github.com/Pearx1n/AfarMessage/releases/latest) · [📖 Component Wiki](https://github.com/Pearx1n/AfarMessage/wiki) · [🐛 Report Issue](https://github.com/Pearx1n/AfarMessage/issues)

</div>

---

## ✨ Why AfarMessage?

**AfarMessage** breathes new life into any idle Android phone (Android 7.0–16, 32-bit or 64-bit, **no Root required**), turning it into a rock-solid message relay, cross-app screen watcher, Wake-on-LAN controller, and scheduled JS runner — built with a clean 4-section visual card builder, tactile physics, and zero cloud dependencies.

---

## 📱 v1.9.1 Screenshots (Demo Data Only)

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

## 🚀 Key Features

### 1. 4-Section Visual Automation Builder
Every card follows a clean top-to-bottom flow (**① Card Info → ② If (Triggers & Conditions) → ③ Transform Blocks → ④ Do Actions**) with free reordering inside each section, live step-by-step test diagnostics, and one-tap hit count reset:
- **Multi-Source OR Triggers**: Combine `App Notifications`, `Full-Text Long Message Reader`, `SMS`, `Phone Calls`, and unified `Screen Watch` cards.
- **Dual-SIM & 5 Call States**: Reads `SIM 1 / SIM 2` + carrier name (`{{sim}}`); distinguishes `Incoming Ring`, `Missed`, `Answered`, `Outgoing`, and `Ended` (`{{call_type}}`).
- **Full Logic & Time Controls**: `ALL (AND)` / `ANY (OR)`, `Partial / Exact / Not / Ignore` with `*wildcard*` & `/regex/`, `A AND (B OR/AND C)`, field deduplication, **Time Window Filter** (cross-midnight supported), and **Delay Action** (1–3600s).
- **Rich Text Processing**: Insert text at start / **middle (after anchor)** / end (with `{{battery}}`, `{{signal}}`), regex extract & replace, split-by-delimiter newline, field extraction, template assembly, secondary post-extract filter, and Rhino JS transform.
- **Multi-Action Execution**: Push to multiple channels in parallel, trigger **Wake-on-LAN** remotely via chat command, or silently log/discard.

### 2. 11 Push Channels + Per-Channel Proxy Routing
- **11 Built-in Platforms**: **ntfy** (self-hosted / token / priority / tags / click URL), **Gotify**, **Telegram Bot**, **Bark**, **SMTP Email** (unlimited recipients), **DingTalk** (HMAC-SHA256), **Feishu**, **WeCom Bot**, **PushPlus**, **ServerChan**, and **Custom HTTP Webhook**.
- **Flexible Proxy Routing**: Global **HTTP / SOCKS5** proxy with a **one-tap Drawer toggle**, plus per-channel override (**Follow Global / Direct / Custom Proxy**).
- **Offline Retry Queue (SQLite)**: Network/5xx failures automatically retry with exponential backoff (`30s → 2m → 10m → 30m`, up to 5 attempts) and flush immediately upon reconnect.

### 3. Built-in Automation Toolbox & 24/7 Reliability
- **Unified Screen Watch Cards**: Floating ROI box picker on any target app; monitors **pixel diff % (Android 11+ zero-popup)**, **dominant color**, **text/numbers**, and **position** with in-memory baseline.
- **Wake-on-LAN & LAN Scanner**: Concurrent `/24` subnet scan with UDP 137 NetBIOS MAC discovery (works on Android 11+), Magic Packet wake, and Ping check.
- **Scheduled Rhino JS Scripts**: Pure-JVM Mozilla Rhino engine with HTTP headers, 20s infinite-loop fuse (`E6002`), and random jitter scheduling.
- **Embedded LAN Web Studio**: Manage rules, channels, scripts, WoL, and logs from any desktop browser on the same Wi-Fi.
- **Watchdog, DND & Diagnostics**: Delayed disconnect verification + **recovery alerts**, 3-mode DND (`Queue / Silent / Log-Only`) with urgent bypass, Daily/Weekly/Monthly reports, `E1xxx–E8xxx` error codes, sanitized `.log` export, `.afarc`/`.afarm` backup, bidirectional DSL, rubber-band overscroll physics, and dynamic launcher label (`AfarMessage` ↔ `彼信`).

---

## 📦 Download & Build

- **Direct APK Download**: [GitHub Releases](https://github.com/Pearx1n/AfarMessage/releases/latest)
- **Build from Source** (JDK 17 + Android SDK 35 + Gradle 8.10.2):

```bash
git clone https://github.com/Pearx1n/AfarMessage.git
cd AfarMessage
gradle assembleRelease
```

---

## 📄 License & Privacy

MIT License — **100% local execution, zero telemetry, zero cloud relay, zero bundled keys.** If you find AfarMessage useful, consider giving it a ⭐ **Star**!
