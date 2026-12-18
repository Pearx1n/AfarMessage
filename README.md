<div align="center">

# 彼信 · AfarMessage

**跨越设备的极简节点式安卓消息中继与自动化工具**  
**Android 7.0 ~ 16（API 24+）· 无需 Root · 纯 JVM 零原生库 · 极简卡片式设计**

[![License: MIT](https://img.shields.io/badge/License-MIT-158A5D.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%20~%2016%20(API%2024+)-3DDC84.svg)](https://developer.android.com)
[![Release](https://img.shields.io/github/v/release/Pearx1n/AfarMessage?color=158A5D&label=Download%20APK)](https://github.com/Pearx1n/AfarMessage/releases/latest)
[![Wiki](https://img.shields.io/badge/Wiki-详细组件文档-0A5236.svg)](https://github.com/Pearx1n/AfarMessage/wiki)

[立即下载 APK](https://github.com/Pearx1n/AfarMessage/releases/latest) · [完整组件文档 (Wiki)](https://github.com/Pearx1n/AfarMessage/wiki) · [提交建议 / Issue](https://github.com/Pearx1n/AfarMessage/issues)

</div>

---

## ✨ 为什么做「彼信」？

传统安卓转发工具往往界面繁杂、匹配字段难记，面对“长通知被系统截断”“多条件与或非组合”“截取后插入自定义内容再转发”“局域网远程唤醒”“跨应用盯屏监控”等场景时力不从心。

**彼信 (AfarMessage)** 将 **极简卡片式交互**、**4 段式智能编排** 与 **段内自由积木加工** 融为一体，无需 Root，全面兼容近十年 32/64 位安卓机型，一部闲置旧机即可变身 7×24 小时可靠的消息中继与自动化中枢。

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

### 1. 4 段式智能编排 + 段内自由积木
大框架从上到下固定 **① 卡片信息 → ② 如果（触发+匹配） → ③ 内容加工 → ④ 就执行**，段内积木可任意增删、上下移动、替换与旁路跳过：
- **规则优先级与级联**：每张卡片拥有独立序号（如 `#10`、`#20`），按序号顺序匹配；默认命中即停，亦可开启「命中后继续向后匹配」。
- **多来源「或」触发**：单张卡片可同时勾选 `App 通知`、`长消息全文抓取`、`短信`、`来电`；目标应用支持带真实图标的搜索多选。
- **双卡 SIM 槽位 & 5 种电话状态**：自动读取双卡 **`卡1 / 卡2` 及运营商名称**（变量 `{{sim}}`）；电话精细区分 **`来电响铃` / `未接来电` / `已接来电` / `去电/呼出` / `通话结束`**（变量 `{{call_type}}`）。
- **完整「与 / 或 / 非 / 忽略」条件层**：顶部切换 `满足全部 (与)` / `满足任一 (或)`；每条关键词条件支持 `部分匹配`、`全部匹配`、`反向匹配(非)`、`忽略(直接丢弃)`，原生支持 `*通配符*` 与 `/正则表达式/`，并提供 `A 且 (B 或/且 C)` 复合条件与字段时间窗去重。
- **自由内容加工积木**：支持 `插入内容`（开头 / **指定关键词字段中间** / 末尾小尾巴）、`正则提取`、`遇字符换行与追加`、`字段抽取`、`正则替换`、`内容截断`、`模板排版`、`后续再匹配（截取后二次过滤）` 以及 `Rhino JS 加工`。
- **多动作并行执行**：命中后不必局限于发推送——可单选 `局域网唤醒 (WoL)`、单选 `丢弃/静默记日志`，也可多动作组合（如「收到特定消息 → 唤醒电脑 + 推送 Bark 回执」）。
- **测试通过后才保存**：所有流程卡片与推送通道均内置试跑校验，未通过的积木自动标红定位。

### 2. 全平台 9 大推送通道
| 通道类型 | 核心特性 |
| :--- | :--- |
| **Bark** | 原生支持自定义分组、时效级别（`timeSensitive`）与铃声 |
| **SMTP 邮箱** | 支持 163 / QQ / 企业邮 / 自建邮局 SSL/TLS，**不限收件人数量**（逗号/分号/换行分隔），支持动态主题模板 |
| **钉钉机器人** | 支持自定义 Webhook + HMAC-SHA256 加签 Secret |
| **飞书机器人** | 支持自定义 Webhook 文本推送 |
| **企业微信机器人** | 支持群机器人 Webhook 推送 |
| **Telegram Bot** | 支持 Bot Token + Chat ID 直推 |
| **PushPlus** | 支持 Token 一键微信推送 |
| **Server酱** | 支持 SendKey 直推 |
| **自定义 HTTP** | 支持任意 JSON POST Webhook 接入自建服务 |

> 推送时可一键勾选附带 **设备实时电量/充电状态**（`{{battery}}`）与 **网络类型/信号质量**（`{{signal}}`）；已被规则引用的通道自动受删改保护，避免误删。

### 3. 进阶自动化工具箱
- **长通知全文抓取（非 Root）**：针对企业微信等会被系统通知栏截断的长消息，借助无障碍服务自动读取聊天正文完整文本再匹配过滤。
- **局域网设备唤醒（WoL）**：内置局域网并发扫描（含 Android 11+ NetBIOS `NBSTAT` 真实 MAC 抓取）、一键发送魔术包与在线 Ping 检测，也可作为规则动作远程触发开机。
- **123木头人（跨 App 盯屏监控）**：引导切换到目标 App 后悬浮划框选区，每 5 秒自动检测区域内的 **像素变动率（Android 11+ 免弹窗）**、**区域主色**、**数值/文本** 与 **位置坐标** 变化并告警。
- **每日定时 JS 脚本**：内置纯 JVM Mozilla Rhino 引擎（无 `.so` 兼容问题），支持定时随机抖动、HTTP 请求、无障碍点击/识字与执行异常告警。
- **局域网网页控制台**：手机端一键开启内置 HTTP 服务，同局域网电脑浏览器直接可视化编排节点、试跑规则与管理通道。

### 4. 极简交互、可靠守护与数据流转
- **极简卡片式 UI**：极夜黑 OLED / 纯净白 / 跟随系统三主题；支持 `宽卡片 / 中卡片 / 窄列表 / 双列` 切换；左滑锁定/解锁、右滑开盖垃圾桶删除（50% 阈值震动反馈）、内置回收站画中画恢复；触发时播放 **T3 双层平直光潮动画**；支持「性能模式（关闭动画）」与「后台隐藏（最近任务隐身）」。
- **高可靠守护与报告**：切回自动体检全部权限（支持小米 MIUI/澎湃 OS `AppOps` 自动识别自启动状态）；支持低电量预警、服务断开/权限撤回告警（可指定接收通道）、外部心跳上报、实时内存/CPU/性能压力监控与 **日 / 周 / 月运行报告**。
- **双向 DSL 与配置迁移**：支持单张卡片导入导出（`.afarc`）、全局配置备份恢复（`.afarm`）以及双向规范代码行（DSL）粘贴生成规则；内置 **GitHub Releases 自动检查更新**。

---

## 📦 下载与安装

### 方式一：直接下载安装包（推荐）
前往 [**GitHub Releases**](https://github.com/Pearx1n/AfarMessage/releases/latest) 下载最新 `AfarMessage-v*.apk`，在 Android 7.0 及以上设备安装即可使用。

> 首次安装自带的示例卡片与示例通道默认均为 **关闭且无任何内置密钥**，请先在「转发通道」填入你的 Bark / 邮箱 / Webhook 并测试通过后启用。

### 方式二：从源码编译
环境要求：**JDK 17**、**Android SDK (compileSdk 35)**、**Gradle 8.10.2**。

```bash
git clone https://github.com/Pearx1n/AfarMessage.git
cd AfarMessage

# 构建调试版 APK
gradle assembleDebug

# 构建发布版 APK（可在根目录放置 keystore.properties 配置自定义签名，否则使用默认签名）
gradle assembleRelease
```

---

## 📖 详细 Wiki 文档导航

项目 Wiki 已按模块与组件逐一拆解编写，欢迎按需查阅：

- [🏠 Wiki 首页与整体架构](https://github.com/Pearx1n/AfarMessage/wiki)
- [01 · 快速上手、权限引导与各机型保活](https://github.com/Pearx1n/AfarMessage/wiki/01-快速上手与权限引导)
- [02 · 四段式编排与全部 17 个组件参数详解](https://github.com/Pearx1n/AfarMessage/wiki/02-四段式编排与全部组件详解)
- [03 · 9 大推送通道配置与多收件人指南](https://github.com/Pearx1n/AfarMessage/wiki/03-推送通道配置大全)
- [04 · 局域网唤醒 (WoL)、123木头人盯屏、Rhino JS 与网页控制台](https://github.com/Pearx1n/AfarMessage/wiki/04-局域网唤醒-盯屏与定时脚本)
- [05 · 进程守护、运行报告、DSL 规范与导入导出](https://github.com/Pearx1n/AfarMessage/wiki/05-进程守护-数据报告与导入导出)

---

## 🛡️ 隐私与安全声明

- **纯本地运行**：彼信不包含任何统计 SDK、广告或第三方云端中转服务器；所有消息匹配、脚本执行、配置存储均在你的手机本地完成。
- **零内置密钥**：开源代码与发布安装包不包含任何个人密钥、邮箱密码或测试数据；导出配置支持敏感字段脱敏。

---

## 📄 开源协议

本项目基于 [MIT License](LICENSE) 开源，欢迎 Star、Fork 与 PR！
