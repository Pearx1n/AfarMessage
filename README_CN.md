<div align="center">

# 彼信 · AfarMessage

**把闲置旧安卓手机，3 分钟变成 24 小时私人消息中继、跨消息关联引擎与自动化中枢**  
**Android 7.0 ~ 16（API 24+）· 无需 Root · 纯 JVM 零原生库 · 100% 本地运行 · MIT 开源免费**

[English](README.md) | **简体中文**

[![License: MIT](https://img.shields.io/badge/License-MIT-158A5D.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%20~%2016%20(API%2024+)-3DDC84.svg)](https://developer.android.com)
[![Release](https://img.shields.io/github/v/release/Pearx1n/AfarMessage?color=158A5D&label=Download%20APK)](https://github.com/Pearx1n/AfarMessage/releases/latest)
[![Wiki](https://img.shields.io/badge/Wiki-完整组件文档-0A5236.svg)](https://github.com/Pearx1n/AfarMessage/wiki)

[🚀 立即下载最新 APK (v2.1.0)](https://github.com/Pearx1n/AfarMessage/releases/latest) · [📖 完整组件 Wiki 文档](https://github.com/Pearx1n/AfarMessage/wiki) · [🤖 AI Control CLI & Skill](SKILL.md) · [🐛 问题反馈](https://github.com/Pearx1n/AfarMessage/issues)

</div>

---

## ✨ 为什么选择彼信？

传统转发工具往往字段晦涩、长消息被截断、只能做无状态单条转发，或者把隐私数据上传到不明云端。  
**彼信（AfarMessage）** 专为「闲置安卓旧机 7×24 无人值守」与「极简高效自动化」打造：

- **免 Root 全版本兼容**：支持近十年安卓手机（Android 7.0 ~ 16，32/64 位通用，纯 JVM 零原生库依赖）。
- **新手防呆 + 进阶自由**：默认 4 段式可视化积木编排，进阶可一键切换「自由流水线模式」任意混排条件、加工与系统动作；支持引导线树状卡片组，把多张协作卡片折叠为一个场景组一键启停。
- **从无状态转发升级为事件流引擎**：内置跨消息有状态聚合比对、原生位运算 IP/CIDR 网段匹配、主备通道容灾自动探活切回，以及标准化 AI / CLI 控制面。
- **纯本地、零云端、零内置密钥**：所有规则、状态桶、日志与凭据均存储在本地私有目录，API 默认自动脱敏。

---

## 📱 实机界面预览（虚构演示数据）

<p align="center">
  <img src="docs/screenshots/home.png" width="185" alt="极简卡片主页" />
  &nbsp;
  <img src="docs/screenshots/editor_top.png" width="185" alt="4段式积木 · 触发与条件" />
  &nbsp;
  <img src="docs/screenshots/editor_bottom.png" width="185" alt="4段式积木 · 加工与执行" />
  &nbsp;
  <img src="docs/screenshots/screen_watch.png" width="185" alt="跨应用盯屏监控卡片" />
  &nbsp;
  <img src="docs/screenshots/drawer.png" width="185" alt="侧边栏与全局控制" />
</p>

---

## 🚀 核心功能一览（v2.1.0）

### 1. 4 段式积木 · 自由流水线 · 引导线树状卡片组
- **默认 4 段式引导**：**① 卡片信息 → ② 如果（触发与匹配）→ ③ 内容加工 → ④ 就执行**，段内积木自由增删排序，支持一键试跑、单步标红排错与通俗测试播报。
- **进阶「自由流水线模式」**：在卡片进阶选项开启后，解除 4 段限制，支持条件、延迟、启动应用、返回桌面与推送通知任意穿插排布（如 `人工空闲保护 → 启动应用 → 等待 2 秒 → 切回后台/前台`）。
- **引导线树状卡片组**：为多张协作卡片填写相同的「所属卡片组」即可在首页自动折叠为一张场景组主卡，支持**一键总开关**同步启停整组卡片，点击平滑展开左侧绿色引导线子卡片列表。
- **6 大触发来源**：`App 通知`、`长消息全文抓取`（支持多条气泡抓取与短时哈希去重）、`短信`、`来电`（区分 5 种通话状态与双卡 SIM 槽位 `{{sim}}`）、`盯屏监控` 与 **`定时循环`**（自定义 5 秒 ~ 24 小时循环，内置全局互斥锁防抢屏冲突）。
- **系统调度积木**：内置 `人工空闲保护`、`前台应用判断`、`启动 / 切换应用`、`返回桌面`、`延迟执行（1–3600s）` 与 `局域网唤醒 (WoL)`。

### 2. 跨消息有状态聚合引擎 & 原生 IP/CIDR 位运算引擎
- **跨消息联合比对（`AGGREGATE_CORRELATE`）**：基于持久化 TTL `StateStore`（内存毫秒级 + 防抖 JSON 落盘 + 500 桶 LRU 上限 + 分组键细粒度锁），支持 3 种通用触发策略：
  - `VALUE_DIFF`（多源值差异触发）：同一对象收到多个来源上报且状态不一致时自动告警（到达顺序无关）；
  - `MIN_SOURCES`（多源交叉确认）：时间窗口内达到指定数量来源同时上报才触发，防单点误报；
  - `VALUE_CHANGE`（状态跳变检测）：仅在状态由 A 变为 B 时推送，连续重复状态静默。
- **原生 IP / CIDR 位掩码筛选（`FILTER_IP_CIDR`）**：纯位运算精确支持 IPv4（`/0`~`/32`）、IPv4 区间、IPv6（`/0`~`/128`）及网段包含/重叠匹配，自动清洗注释并实时校验越界掩码，告别易错的手写 IP 正则。
- **流程三态流控**：除 `PASS`（放行）和 `DROP`（拦截）外新增 `HOLD`（暂存等待配对），日志清晰呈现每条消息的聚合轨迹。

### 3. 11 大推送通道 · 主备容灾自动探活 · 分流代理
| 类别 | 内置支持平台 |
| --- | --- |
| **自建与极客推送** | **ntfy**（自建/Token/优先级/Tags/跳转链接）、**Gotify**、**Bark**、**自定义 HTTP Webhook** |
| **办公与即时通讯** | **Telegram Bot**、**钉钉 Webhook（加签）**、**飞书 Webhook**、**企业微信机器人** |
| **邮件与国内聚合** | **SMTP 邮箱（支持无限多收件人）**、**PushPlus**、**Server酱** |

- **主备容灾与静默探活切回**：输出节点支持「同时多处推送（`BROADCAST`）」与「**主备容灾（`ACTIVE_STANDBY`）**」。主通道异常时自动切换备用通道补发并附带降级提醒（整机断网时直接入离线重试队列，绝不误切主备）；后台定时通过静默探活（`LIGHT_PING`，不刷屏）检测主通道恢复后自动切回。
- **分流代理 & SQLite 离线补发队列**：支持全局 **HTTP / SOCKS5** 代理与侧边栏一键开关，单通道可独立设「跟随全局 / 强制直连 / 独立代理」；网络波动失败按指数退避自动重发。

### 4. AI 控制面 API · `afar` CLI · 工具箱与精致动效
- **标准化 AI / CLI 控制面**：局域网 8899 端口提供强制 UTF-8 解码的 REST Control API（`/api/schema`、`/api/status`、`/api/flows/save`、`/api/flows/test-batch`、`/api/state/clear`、`/api/channels/{id}/probe`），默认 Bearer Token 鉴权与凭据自动脱敏（`"***"` 哨兵保留不覆盖）；配套仓库内置 `cli/afar.py`、`cli/afar.mjs`（支持局域网与 `--adb` USB 穿透）及 `SKILL.md`，让 AI 助手可直接编排、下发并多步回归测试复杂规则。
- **跨应用盯屏 & 局域网唤醒 (WoL)**：悬浮划框监测像素差/颜色/文本/坐标变化；并发扫描局域网 `/24` 网段 + NetBIOS MAC 抓取，支持 Ping 在线检测与远程唤醒。
- **7×24 稳态守护与克制动效**：非侵入式防漏消息守护（防止目标 App 停在前台不弹通知 + 卡死弹窗自动重启）；极夜黑 / 纯净白双主题、悬浮陶瓷卡片阴影、呼吸微星连线 + 滑动惯性 + 触发微风扫光（性能模式/系统减少动态效果自动关闭）、橡皮质感触底回弹、语义化版本号自动更新检查、中英双语切换并同步刷新桌面图标名（`彼信` ↔ `AfarMessage`）。

---

## ⚡ 3 分钟快速上手

1. 前往 [Releases 最新版本](https://github.com/Pearx1n/AfarMessage/releases/latest) 下载 `AfarMessage-v2.1.0.apk` 安装。
2. 首次打开按「权限与后台引导」开启通知使用权、允许后台无限制运行与自启动（需要长消息全文抓取、盯屏或应用切换时按需开启无障碍）。
3. 顶部分类切换到「转发通道」添加推送渠道（如 Bark / ntfy / 邮箱 / 飞书），再点右下角 `+` 创建你的第一张自动化卡片或卡片组！

---

## 📖 完整 Wiki 与文档

- [🏠 Wiki 首页与整体架构](https://github.com/Pearx1n/AfarMessage/wiki)
- [🤖 AI Control Plane & `afar` CLI 使用指南](SKILL.md)
- [01 · 快速上手与权限引导](https://github.com/Pearx1n/AfarMessage/wiki/01-快速上手与权限引导)
- [02 · 编排模型与全部组件详解](https://github.com/Pearx1n/AfarMessage/wiki/02-四段式编排与全部组件详解)
- [03 · 推送通道配置大全](https://github.com/Pearx1n/AfarMessage/wiki/03-推送通道配置大全)
- [04 · 局域网唤醒、盯屏与定时脚本](https://github.com/Pearx1n/AfarMessage/wiki/04-局域网唤醒-盯屏与定时脚本)
- [05 · 进程守护、运行报告、DSL 与导入导出](https://github.com/Pearx1n/AfarMessage/wiki/05-进程守护-数据报告与导入导出)
- [06 · 错误码与故障排查手册](docs/wiki/06-错误码与故障排查手册.md)

---

## 🛠️ 本地自行编译

环境要求：JDK 17 + Android SDK 35 + Gradle 8.10.2

```bash
git clone https://github.com/Pearx1n/AfarMessage.git
cd AfarMessage
gradle assembleRelease
```

---

## 📄 开源协议与隐私承诺

本项目基于 [MIT License](LICENSE) 开源，**100% 本地运行、零遥测上报、零云端中转、零内置个人密钥**。如果对你有帮助，欢迎点亮右上角 ⭐ **Star** 支持！
