package com.afarmessage.app.engine

import com.afarmessage.app.model.*

/**
 * Bidirectional AfarMessage Pipeline DSL v1
 *
 * Example:
 * @flow "服务器告警全文转发"
 * src.app_fulltext(packages="com.tencent.wework", nodeId="com.tencent.wework:id/iud")
 *   |> filter.tags(any="kw_assess", not="kw_test")
 *   |> filter.regex(pattern="/demo-\\w+/i")
 *   |> text.regex_replace(pattern="/,\\s*$/gm", replace="")
 *   |> text.split_join(split="|", join="\\n")
 *   |> text.truncate(maxChars="300", suffix="...")
 *   |> stat.count(minThreshold="1")
 *   |> format.template(title="告警 - {{line1}}", body="{{text}}")
 *   |> out.send(channelIds="ch_bark,ch_163")
 */
object PipelineDsl {

    fun export(flow: FlowPipeline): String {
        val sb = StringBuilder()
        sb.appendLine("@flow \"${escape(flow.name)}\"")
        val srcName = when (flow.sourceType) {
            SourceType.APP_NOTIFICATION -> "src.app"
            SourceType.APP_FULLTEXT -> "src.app_fulltext"
            SourceType.SMS -> "src.sms"
            SourceType.CALL -> "src.call"
            SourceType.SCREEN_WATCH -> "src.screen_watch"
            SourceType.SCHEDULE -> "src.schedule"
        }
        val srcParams = mutableListOf<String>()
        if (flow.targetPackages.isNotEmpty()) srcParams.add("packages=\"${escape(flow.targetPackages.joinToString(","))}\"")
        if (flow.sourceType == SourceType.APP_FULLTEXT && flow.fullTextNodeId.isNotBlank()) {
            srcParams.add("nodeId=\"${escape(flow.fullTextNodeId)}\"")
        }
        if (flow.preFilterKeyword.isNotBlank()) {
            srcParams.add("preFilter=\"${escape(flow.preFilterKeyword)}\"")
        }
        sb.appendLine("$srcName(${srcParams.joinToString(", ")})")

        flow.nodes.forEach { node ->
            val prefix = if (node.bypassed) "!" else ""
            val args = node.params.entries
                .filter { it.value.isNotEmpty() }
                .joinToString(", ") { (k, v) -> "$k=\"${escape(v)}\"" }
            sb.appendLine("  |> $prefix${node.type.dslName}($args)")
        }
        return sb.toString().trimEnd()
    }

    fun import(dsl: String, existingId: String? = null): Result<FlowPipeline> = runCatching {
        val lines = dsl.lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("//") && !it.startsWith("#") }
        require(lines.isNotEmpty()) { "规范代码为空" }

        var flowName = "导入流程"
        var sourceType = SourceType.APP_NOTIFICATION
        var packages = emptyList<String>()
        var fullTextNodeId = "com.tencent.wework:id/iud"
        var preFilter = ""
        val nodes = mutableListOf<FlowNode>()

        for (rawLine in lines) {
            when {
                rawLine.startsWith("@flow") -> {
                    val m = Regex("""@flow\s+"((?:[^"\\]|\\.)*)"""").find(rawLine)
                    if (m != null) flowName = unescape(m.groupValues[1])
                }
                rawLine.startsWith("src.") -> {
                    val (fn, params) = parseCall(rawLine)
                    sourceType = when (fn) {
                        "src.app_fulltext", "src.wework" -> SourceType.APP_FULLTEXT
                        "src.sms" -> SourceType.SMS
                        "src.call" -> SourceType.CALL
                        "src.screen_watch" -> SourceType.SCREEN_WATCH
                        "src.schedule" -> SourceType.SCHEDULE
                        else -> SourceType.APP_NOTIFICATION
                    }
                    packages = params["packages"]?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }
                        ?: if (fn == "src.wework") listOf("com.tencent.wework") else emptyList()
                    params["nodeId"]?.takeIf { it.isNotBlank() }?.let { fullTextNodeId = it }
                    params["preFilter"]?.let { preFilter = it }
                }
                rawLine.startsWith("|>") -> {
                    var expr = rawLine.removePrefix("|>").trim()
                    val bypassed = expr.startsWith("!")
                    if (bypassed) expr = expr.removePrefix("!").trim()
                    val (fn, params) = parseCall(expr)
                    val nodeType = NodeType.entries.firstOrNull { it.dslName == fn }
                        ?: throw IllegalArgumentException("未知节点指令: $fn")
                    nodes.add(
                        FlowNode(
                            type = nodeType,
                            label = params["label"]?.takeIf { it.isNotBlank() } ?: nodeType.label,
                            bypassed = bypassed,
                            params = params - "label"
                        )
                    )
                }
            }
        }

        FlowPipeline(
            id = existingId ?: java.util.UUID.randomUUID().toString().take(8),
            name = flowName,
            enabled = true,
            sourceType = sourceType,
            targetPackages = packages,
            fullTextNodeId = fullTextNodeId,
            preFilterKeyword = preFilter,
            nodes = nodes
        )
    }

    private fun parseCall(expr: String): Pair<String, Map<String, String>> {
        val openIdx = expr.indexOf('(')
        val closeIdx = expr.lastIndexOf(')')
        if (openIdx == -1 || closeIdx <= openIdx) {
            return expr.trim() to emptyMap()
        }
        val fn = expr.substring(0, openIdx).trim()
        val argStr = expr.substring(openIdx + 1, closeIdx)
        val params = linkedMapOf<String, String>()
        val argRegex = Regex("""([a-zA-Z_][a-zA-Z0-9_]*)\s*=\s*"((?:[^"\\]|\\.)*)"""")
        argRegex.findAll(argStr).forEach { m ->
            params[m.groupValues[1]] = unescape(m.groupValues[2])
        }
        return fn to params
    }

    private fun escape(s: String): String = s
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "")

    private fun unescape(s: String): String = s
        .replace("\\n", "\n")
        .replace("\\\"", "\"")
        .replace("\\\\", "\\")
}
