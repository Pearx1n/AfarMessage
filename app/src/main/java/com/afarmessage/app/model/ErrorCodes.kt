package com.afarmessage.app.model

/**
 * AfarMessage unified error code catalog (E1xxx - E8xxx).
 * Every runtime error, watchdog alert, and channel failure maps to a stable code for fast troubleshooting.
 */
object ErrorCodes {
    // E1xxx: Watchdog & Permissions
    const val E1001_NOTIF_DISCONNECTED = "E1001"
    const val E1002_A11Y_DISCONNECTED = "E1002"
    const val E1003_PERM_REVOKED = "E1003"
    const val E1004_TASK_REMOVED = "E1004"
    const val E1005_LOW_BATTERY = "E1005"
    const val E1006_FGS_BOOT_DENIED = "E1006"

    // E2xxx: Message Capture & Full-Text
    const val E2001_FULLTEXT_A11Y_MISSING = "E2001"
    const val E2002_FULLTEXT_NODE_TIMEOUT = "E2002"
    const val E2003_FULLTEXT_OPEN_FAILED = "E2003"
    const val E2004_CALL_LOG_PERM_MISSING = "E2004"

    // E3xxx: Screen Watch
    const val E3001_WATCH_A11Y_MISSING = "E3001"
    const val E3002_WATCH_SCREENSHOT_FAIL = "E3002"

    // E4xxx: Pipeline & Rule Engine
    const val E4001_NODE_EXEC_ERROR = "E4001"
    const val E4002_REGEX_INVALID = "E4002"
    const val E4003_DSL_PARSE_ERROR = "E4003"

    // E5xxx: Push Channels & Network
    const val E5001_CHANNEL_NETWORK = "E5001"
    const val E5002_CHANNEL_HTTP_ERR = "E5002"
    const val E5003_SMTP_SEND_FAIL = "E5003"
    const val E5004_CHANNEL_CONFIG_INVALID = "E5004"
    const val E5005_RETRY_EXHAUSTED = "E5005"

    // E6xxx: Rhino JS Engine
    const val E6001_JS_SYNTAX_OR_RUNTIME = "E6001"
    const val E6002_JS_TIMEOUT = "E6002"
    const val E6003_JS_HTTP_FAIL = "E6003"

    // E7xxx: LAN / WoL / Web Studio
    const val E7001_WOL_INVALID_MAC = "E7001"
    const val E7002_WOL_SEND_FAIL = "E7002"
    const val E7003_WEB_SERVER_START_FAIL = "E7003"

    // E8xxx: Storage & Update
    const val E8001_CONFIG_IO_FAIL = "E8001"
    const val E8002_DB_IO_FAIL = "E8002"
    const val E8003_UPDATE_CHECK_FAIL = "E8003"

    fun describe(code: String): String = when (code) {
        E1001_NOTIF_DISCONNECTED -> "通知监听服务断开"
        E1002_A11Y_DISCONNECTED -> "无障碍服务中断或退出"
        E1003_PERM_REVOKED -> "核心权限被系统撤回"
        E1004_TASK_REMOVED -> "应用从最近任务被清理"
        E1005_LOW_BATTERY -> "设备低电量预警"
        E1006_FGS_BOOT_DENIED -> "开机自启拉起前台服务受限"
        E2001_FULLTEXT_A11Y_MISSING -> "长文抓取失败：无障碍服务未连接"
        E2002_FULLTEXT_NODE_TIMEOUT -> "长文抓取超时：未找到目标正文控件"
        E2003_FULLTEXT_OPEN_FAILED -> "无法跳转打开目标聊天窗口"
        E2004_CALL_LOG_PERM_MISSING -> "缺少通话记录读取权限"
        E3001_WATCH_A11Y_MISSING -> "盯屏失败：无障碍服务未连接"
        E3002_WATCH_SCREENSHOT_FAIL -> "盯屏截图采样失败"
        E4001_NODE_EXEC_ERROR -> "规则节点执行异常"
        E4002_REGEX_INVALID -> "正则表达式语法错误"
        E4003_DSL_PARSE_ERROR -> "规范代码行 (DSL) 解析失败"
        E5001_CHANNEL_NETWORK -> "推送网络超时或断网（已入重试队列）"
        E5002_CHANNEL_HTTP_ERR -> "推送平台返回 HTTP 异常"
        E5003_SMTP_SEND_FAIL -> "SMTP 邮件投递失败"
        E5004_CHANNEL_CONFIG_INVALID -> "推送通道必填参数不完整"
        E5005_RETRY_EXHAUSTED -> "离线补发重试已达上限"
        E6001_JS_SYNTAX_OR_RUNTIME -> "JS 脚本语法或运行异常"
        E6002_JS_TIMEOUT -> "JS 脚本执行超时已熔断"
        E6003_JS_HTTP_FAIL -> "JS 脚本 HTTP 请求失败"
        E7001_WOL_INVALID_MAC -> "WoL MAC 地址格式无效"
        E7002_WOL_SEND_FAIL -> "WoL 魔术包发送失败"
        E7003_WEB_SERVER_START_FAIL -> "局域网网页控制台启动失败"
        E8001_CONFIG_IO_FAIL -> "配置文件读写异常"
        E8002_DB_IO_FAIL -> "本地日志数据库读写异常"
        E8003_UPDATE_CHECK_FAIL -> "检查 GitHub 更新失败"
        else -> "未知错误"
    }
}
