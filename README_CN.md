<div align="center">

# 彼信 · AfarMessage

**跨越设备的极简节点式安卓消息中继与自动化工具**  
**Android 7.0 ~ 16（API 24+）· 无需 Root · 纯 JVM 零原生库 · 极简卡片式设计**

[English](README.md) | **简体中文**

[![License: MIT](https://img.shields.io/badge/License-MIT-158A5D.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%20~%2016%20(API%2024+)-3DDC84.svg)](https://developer.android.com)
[![Release](https://img.shields.io/github/v/release/Pearx1n/AfarMessage?color=158A5D&label=Download%20APK)](https://github.com/Pearx1n/AfarMessage/releases/latest)
[![Wiki](https://img.shields.io/badge/Wiki-详细组件文档-0A5236.svg)](https://github.com/Pearx1n/AfarMessage/wiki)

[立即下载 APK](https://github.com/Pearx1n/AfarMessage/releases/latest) · [完整组件文档 (Wiki)](https://github.com/Pearx1n/AfarMessage/wiki) · [提交建议 / Issue](https://github.com/Pearx1n/AfarMessage/issues)

</div>

---

## 📱 实机界面预览

<p align="center">
  <img src="docs/screenshots/home.png" width="215" alt="主界面 · 极夜黑" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/editor_top.png" width="215" alt="4段式编排 · 触发与匹配" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/editor_bottom.png" width="215" alt="4段式编排 · 加工与执行" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/drawer.png" width="215" alt="侧边栏 · 纯净白" />
</p>

---

## 🚀 核心能力一览

- **4 段式智能编排 + 段内自由积木**：① 卡片信息 → ② 如果（触发+匹配） → ③ 内容加工 → ④ 就执行；支持多来源「或」、双卡 SIM 槽位（`{{sim}}`）、5 种电话状态（`{{call_type}}`）、统一 **盯屏监控卡片**、时间段匹配（跨午夜）、延迟执行（1–3600s）、插入字段中间、正则提取/替换、二次过滤与多动作并行（推送 / 局域网唤醒 / 静默记日志）。
- **11 大推送通道 + 分流代理**：支持 **ntfy、Gotify、Telegram、Bark、SMTP 邮箱（不限收件人）、钉钉加签、飞书、企微、PushPlus、Server酱、自定义 HTTP**；内置全局 HTTP/SOCKS5 代理与通道级「跟随全局 / 强制直连 / 独立代理」分流。
- **7×24 稳态底座**：SQLite 日志库 + 断网指数退避自动补发队列；守护断连延迟复查与**恢复通知**；长文抓取智能返回原应用或息屏锁屏；三态免打扰与日/周/月报自动汇报；`E1xxx–E8xxx` 错误码与一键脱敏 `.log` 导出。
- **全屏二级页 + 翻书转场 + 橡皮质感阻尼**：触顶/触底橡皮拉伸回弹、T3 光潮动画、性能模式、后台隐身、中英双语切换同步刷新桌面图标名（`彼信` ↔ `AfarMessage`）。

---

## 📖 详细 Wiki 文档

- [🏠 Wiki 首页与整体架构](https://github.com/Pearx1n/AfarMessage/wiki)
- [01 · 快速上手与权限引导](https://github.com/Pearx1n/AfarMessage/wiki/01-快速上手与权限引导)
- [02 · 四段式编排与全部组件详解](https://github.com/Pearx1n/AfarMessage/wiki/02-四段式编排与全部组件详解)
- [03 · 推送通道配置大全](https://github.com/Pearx1n/AfarMessage/wiki/03-推送通道配置大全)
- [04 · 局域网唤醒、盯屏与定时脚本](https://github.com/Pearx1n/AfarMessage/wiki/04-局域网唤醒-盯屏与定时脚本)
- [05 · 进程守护、运行报告、DSL 与导入导出](https://github.com/Pearx1n/AfarMessage/wiki/05-进程守护-数据报告与导入导出)
- [06 · 错误码与故障排查手册](docs/wiki/06-错误码与故障排查手册.md)

---

## 📄 开源协议

本项目基于 [MIT License](LICENSE) 开源，纯本地运行，零内置个人密钥。
