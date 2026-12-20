<div align="center">

# 彼信 · AfarMessage

**把闲置旧安卓手机，3 分钟变成 24 小时私人消息中继与自动化中枢**  
**Android 7.0 ~ 16（API 24+）· 无需 Root · 纯 JVM 零原生库 · 100% 本地运行 · MIT 开源免费**

[English](README.md) | **简体中文**

[![License: MIT](https://img.shields.io/badge/License-MIT-158A5D.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%20~%2016%20(API%2024+)-3DDC84.svg)](https://developer.android.com)
[![Release](https://img.shields.io/github/v/release/Pearx1n/AfarMessage?color=158A5D&label=Download%20APK)](https://github.com/Pearx1n/AfarMessage/releases/latest)
[![Wiki](https://img.shields.io/badge/Wiki-完整组件文档-0A5236.svg)](https://github.com/Pearx1n/AfarMessage/wiki)

[🚀 立即下载最新 APK](https://github.com/Pearx1n/AfarMessage/releases/latest) · [📖 完整组件 Wiki 文档](https://github.com/Pearx1n/AfarMessage/wiki) · [🐛 问题反馈 / 功能建议](https://github.com/Pearx1n/AfarMessage/issues)

</div>

---

## ✨ 为什么选择彼信？

很多传统转发工具字段复杂、容易写错、长消息被截断，或者把数据上传到不明云端。  
**彼信（AfarMessage）** 专为「闲置安卓旧机长期挂机」与「极简高效自动化」打造：

- **免 Root 全版本兼容**：兼容近十年安卓手机（Android 7.0 ~ 16，32/64 位通用，纯 JVM 零原生库依赖）。
- **4 段式可视化积木编排**：像搭积木一样串联规则，告别手写复杂表达式；支持一键测试、单步标红排错与双向代码导入导出。
- **纯本地、零云端、零内置密钥**：所有规则、日志、密钥均保存在本机私有目录，日志导出自动脱敏。

---

## 📱 v1.9.1 实机界面预览（虚构演示数据）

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

## 🚀 核心功能一览

### 1. 4 段式智能积木编排
每张任务卡片都按清晰顺序组织：**① 卡片信息 → ② 如果（触发与匹配）→ ③ 内容加工 → ④ 就执行**，段内组件可自由增删与排序：
- **多来源「或」触发**：单张卡片可同时勾选 `App 通知`、`长消息全文抓取`、`短信`、`来电`，或直接切换为统一 **盯屏监控卡片**。
- **双卡 SIM 与 5 种来电状态**：自动识别卡槽与运营商（`{{sim}}`），精准区分 `来电响铃 / 未接来电 / 已接 / 呼出 / 挂断`（`{{call_type}}`）。
- **完整逻辑与时间控制**：支持 `满足全部 (与)` / `满足任一 (或)`、`部分 / 全部 / 反向 / 忽略`、通配符 `*词*` 与正则、复合条件 `A AND (B OR/AND C)`、字段去重、**跨午夜时间段匹配**、**延迟执行（1–3600s）**。
- **灵活内容加工**：支持在正文开头 / **指定关键词后（字段中间）** / 末尾插入内容（如 `{{battery}}` 电量、`{{signal}}` 信号）、正则提取/替换、遇符换行、模板排版、截取后二次过滤与 **Rhino JS 脚本加工**。
- **多动作并行执行**：同时推送多通道、触发 **局域网远程唤醒电脑（WoL）**，或仅静默记日志。

### 2. 11 大推送通道 + 全局与单通道分流代理
| 类别 | 内置支持平台 |
| --- | --- |
| **自建与极客推送** | **ntfy**（支持自建/Token/优先级/标签/点击链接）、**Gotify**、**Bark**、**自定义 HTTP Webhook** |
| **办公与即时通讯** | **Telegram Bot**、**钉钉 Webhook（加签）**、**飞书 Webhook**、**企业微信机器人** |
| **邮件与国内聚合** | **SMTP 邮箱（支持无限多收件人）**、**PushPlus**、**Server酱** |

- **内置分流代理**：支持全局 **HTTP / SOCKS5** 代理与账密鉴权，侧边栏支持 **一键总开关**；每条通道可独立配置「跟随全局 / 强制直连 / 独立代理」。
- **断网自动补发队列（SQLite）**：遇网络波动或 5xx 失败自动按指数退避重试（`30s → 2m → 10m → 30m`，最多 5 次），网络恢复瞬间立即补发。

### 3. 跨应用盯屏监控 · 局域网唤醒 · 电脑网页控制台
- **盯屏监控融合进卡片**：与软件、短信、电话平级归入顶部分类栏；切到目标 App 悬浮划框，监控 **像素差 %（Android 11+ 免录屏弹窗）**、**主色变化**、**文字/数值** 与 **坐标位移**，变化结果无缝衔接后续模板与推送。
- **局域网唤醒（WoL）**：并发扫描当前 `/24` 网段 + UDP 137 NetBIOS 抓取真实 MAC（兼容 Android 11+），支持在卡片中配置「发微信/短信暗号远程开机电脑」。
- **定时 Rhino JS 脚本**：纯 JVM 引擎，支持自定义 HTTP Header、20 秒死循环熔断（`E6002`）与随机抖动防风控。
- **局域网网页控制台**：同一 Wi-Fi 下电脑浏览器直连手机管理规则、通道、脚本、唤醒与日志。
- **7×24 稳态守护与细腻手感**：守护断连延迟复查防误报 + **恢复正常自动通知**；三态免打扰与日/周/月报自动汇报；极夜黑/纯净白双主题、4 种卡片布局、触顶/触底橡皮质感弹性回弹、左滑锁定/右滑回收站、T3 双层光潮反馈、一键命中清零、中英双语切换并同步刷新桌面图标名（`彼信` ↔ `AfarMessage`）。

---

## ⚡ 3 分钟快速上手

1. 前往 [Releases 最新版本](https://github.com/Pearx1n/AfarMessage/releases/latest) 下载 `AfarMessage-v1.9.1.apk` 安装。
2. 首次打开按「权限与后台引导」开启通知使用权、允许后台无限制运行与自启动（需要长消息全文抓取或盯屏时再按需开启无障碍）。
3. 先在顶部分类切换到「转发通道」添加你的推送渠道（如 Bark / ntfy / 邮箱 / 飞书），再点右下角 `+` 创建你的第一张自动化卡片！

---

## 📖 完整 Wiki 文档

- [🏠 Wiki 首页与整体架构](https://github.com/Pearx1n/AfarMessage/wiki)
- [01 · 快速上手与权限引导](https://github.com/Pearx1n/AfarMessage/wiki/01-快速上手与权限引导)
- [02 · 四段式编排与全部组件详解](https://github.com/Pearx1n/AfarMessage/wiki/02-四段式编排与全部组件详解)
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
