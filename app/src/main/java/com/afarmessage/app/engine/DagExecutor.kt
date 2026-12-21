package com.afarmessage.app.engine

import com.afarmessage.app.AfarMessageApp
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.model.*
import com.afarmessage.app.service.DeviceTelemetry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

object DagExecutor {
    // key = flowId:md5 -> timestamp
    private val dedupCache = ConcurrentHashMap<String, Long>()
    // key = flowId:nodeId -> count
    private val statCounters = ConcurrentHashMap<String, Int>()
    // DND queued digest messages: Triple(channelId, title, body)
    private val dndBuffer = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String, String>>()

    fun activeDndWindow(cfg: AppConfig): DndWindow? {
        if (!cfg.dndEnabled) return null
        val windows = cfg.dndWindows ?: return null
        return windows.firstOrNull { w -> isNowInTimeWindow(w.startTime, w.endTime, w.days) }
    }

    fun isNowInTimeWindow(startHHmm: String, endHHmm: String, days: List<Int>): Boolean {
        val cal = java.util.Calendar.getInstance()
        val dow = when (cal.get(java.util.Calendar.DAY_OF_WEEK)) {
            java.util.Calendar.MONDAY -> 1
            java.util.Calendar.TUESDAY -> 2
            java.util.Calendar.WEDNESDAY -> 3
            java.util.Calendar.THURSDAY -> 4
            java.util.Calendar.FRIDAY -> 5
            java.util.Calendar.SATURDAY -> 6
            else -> 7
        }
        if (days.isNotEmpty() && dow !in days) return false
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        fun parseMin(s: String): Int? {
            val parts = s.trim().split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            return (h.coerceIn(0, 23)) * 60 + (m.coerceIn(0, 59))
        }
        val startMin = parseMin(startHHmm) ?: return true
        val endMin = parseMin(endHHmm) ?: return true
        return if (startMin <= endMin) {
            nowMin in startMin..endMin
        } else {
            // Midnight crossing (e.g. 22:00 - 07:00)
            nowMin >= startMin || nowMin <= endMin
        }
    }

    suspend fun flushDndQueueIfEnded() {
        val cfg = ConfigRepository.config.value
        if (activeDndWindow(cfg) != null || dndBuffer.isEmpty()) return
        val items = dndBuffer.toList()
        dndBuffer.clear()
        val grouped = items.groupBy { it.first }
        for ((chId, list) in grouped) {
            val ch = cfg.channels.firstOrNull { it.id == chId && it.enabled } ?: continue
            val digest = list.joinToString("\n────────\n") { "【${it.second}】\n${it.third.take(160)}" }
            ChannelSender.send(ch, "彼信免打扰汇总 (${list.size} 条)", digest)
        }
    }

    suspend fun dispatchSingleFlow(flow: FlowPipeline, message: IncomingMessage) {
        val result = execute(flow, message, dryRun = false)
        val logCat = when (message.sourceType) {
            SourceType.SMS -> "SMS"
            SourceType.CALL -> "CALL"
            SourceType.SCREEN_WATCH -> "WATCH"
            SourceType.SCHEDULE -> "SCRIPT"
            else -> "APP"
        }
        val errTraces = result.traces.filter { it.status == "ERROR" }
        val traceSummary = result.traces.joinToString("\n") { "[${it.status}] ${it.nodeLabel}: ${it.note}" }
        if (result.passed && errTraces.isEmpty()) {
            ConfigRepository.incrementFlowCount(flow.id)
            ConfigRepository.addLog(
                LogEntry(
                    category = logCat,
                    title = "#${flow.ruleOrder} ${flow.name} → ${result.sentChannels.joinToString(", ").ifBlank { "完成" }}",
                    detail = "${result.finalTitle}\n${result.finalBody.take(180)}",
                    success = true,
                    rawMessage = message.body,
                    traceJson = traceSummary
                )
            )
        } else if (result.held) {
            val holdNote = result.traces.lastOrNull { it.status == "HOLD" }?.note ?: "已暂存等待关联配对"
            ConfigRepository.addLog(
                LogEntry(
                    category = logCat,
                    title = "#${flow.ruleOrder} ${flow.name} [等待配对中]",
                    detail = holdNote,
                    success = true,
                    rawMessage = message.body,
                    traceJson = traceSummary
                )
            )
        } else if (errTraces.isNotEmpty()) {
            val code = if (errTraces.any { it.nodeType == NodeType.OUTPUT_CHANNEL }) ErrorCodes.E5001_CHANNEL_NETWORK else ErrorCodes.E4001_NODE_EXEC_ERROR
            ConfigRepository.addLog(
                LogEntry(
                    category = logCat,
                    title = "#${flow.ruleOrder} ${flow.name} 执行异常 [$code]",
                    detail = errTraces.joinToString(" | ") { "${it.nodeLabel}: ${it.note}" },
                    success = false,
                    rawMessage = message.body,
                    errorCode = code,
                    traceJson = traceSummary
                )
            )
        }
    }

    suspend fun dispatchIncoming(message: IncomingMessage) {
        val cfg = ConfigRepository.config.value
        // Evaluate enabled flows strictly in ascending ruleOrder (#10 -> #20 -> #30)
        val matchedFlows = cfg.flows
            .filter { flow ->
                if (!flow.enabled) return@filter false
                if (message.sourceType !in flow.allSourceTypes()) return@filter false
                if (message.sourceType == SourceType.APP_NOTIFICATION || message.sourceType == SourceType.APP_FULLTEXT) {
                    if (flow.targetPackages.isNotEmpty() && !flow.targetPackages.contains(message.packageName)) return@filter false
                }
                if (message.sourceType == SourceType.SMS || message.sourceType == SourceType.CALL) {
                    val sf = flow.safeSimFilter().uppercase()
                    if (sf == "SIM1" && !(message.simSlotIndex == 0 || message.simSlot.contains("卡1") || message.simSlot.contains("SIM1", true))) return@filter false
                    if (sf == "SIM2" && !(message.simSlotIndex == 1 || message.simSlot.contains("卡2") || message.simSlot.contains("SIM2", true))) return@filter false
                }
                if (message.sourceType == SourceType.CALL) {
                    val allowedCalls = flow.safeCallEventTypes()
                    if (allowedCalls.isNotEmpty() && message.callEventType != null && message.callEventType !in allowedCalls) return@filter false
                }
                true
            }
            .sortedBy { it.ruleOrder }

        for (flow in matchedFlows) {
            val result = execute(flow, message, dryRun = false)
            val logCat = when (message.sourceType) {
                SourceType.SMS -> "SMS"
                SourceType.CALL -> "CALL"
                SourceType.SCHEDULE -> "SCRIPT"
                else -> "APP"
            }
            val errTraces = result.traces.filter { it.status == "ERROR" }
            val traceSummary = result.traces.joinToString("\n") { "[${it.status}] ${it.nodeLabel}: ${it.note}" }
            if (result.passed && errTraces.isEmpty()) {
                ConfigRepository.incrementFlowCount(flow.id)
                ConfigRepository.addLog(
                    LogEntry(
                        category = logCat,
                        title = "#${flow.ruleOrder} ${flow.name} → ${result.sentChannels.joinToString(", ").ifBlank { "完成" }}",
                        detail = "${result.finalTitle}\n${result.finalBody.take(180)}",
                        success = true,
                        rawMessage = message.body,
                        traceJson = traceSummary
                    )
                )
                if (!flow.continueOnMatch) break
            } else if (result.held) {
                val holdNote = result.traces.lastOrNull { it.status == "HOLD" }?.note ?: "已暂存等待关联配对"
                ConfigRepository.addLog(
                    LogEntry(
                        category = logCat,
                        title = "#${flow.ruleOrder} ${flow.name} [等待配对中]",
                        detail = holdNote,
                        success = true,
                        rawMessage = message.body,
                        traceJson = traceSummary
                    )
                )
                if (!flow.continueOnMatch) break
            } else if (errTraces.isNotEmpty()) {
                val isNetErr = errTraces.any { it.nodeType == NodeType.OUTPUT_CHANNEL }
                val code = if (isNetErr) ErrorCodes.E5001_CHANNEL_NETWORK else ErrorCodes.E4001_NODE_EXEC_ERROR
                ConfigRepository.addLog(
                    LogEntry(
                        category = logCat,
                        title = "#${flow.ruleOrder} ${flow.name} 执行异常 [$code]",
                        detail = errTraces.joinToString(" | ") { "${it.nodeLabel}: ${it.note}" },
                        success = false,
                        rawMessage = message.body,
                        errorCode = code,
                        traceJson = traceSummary
                    )
                )
            }
        }
    }

    suspend fun execute(flow: FlowPipeline, message: IncomingMessage, dryRun: Boolean = false): PipelineRunResult {
        val cfg = ConfigRepository.config.value
        val traces = mutableListOf<NodeStepTrace>()
        var currentTitle = message.title.ifBlank { message.body.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty().ifBlank { flow.name } }
        var currentText = message.body
        val telemetry = DeviceTelemetry.capture(AfarMessageApp.instance)
        val vars = mutableMapOf(
            "title" to currentTitle,
            "sender" to message.sender.ifBlank { currentTitle },
            "app" to message.appName.ifBlank { message.packageName },
            "sim" to message.simSlot,
            "call_type" to (message.callEventType?.label.orEmpty()),
            "battery" to "${telemetry.batteryPercent}%${if (telemetry.isCharging) "(充电中)" else ""}",
            "network" to telemetry.networkType,
            "signal" to telemetry.signalQuality,
            "device_info" to telemetry.formatSummary(includeBattery = true, includeSignal = true),
            "line1" to (message.body.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty().ifBlank { currentTitle })
        )
        if (message.extraVars.isNotEmpty()) vars.putAll(message.extraVars)
        val sentChannels = mutableListOf<String>()
        var passed = true
        var held = false

        // Partition leading condition nodes (Section ②) so conditionLogic == "ANY" (或) works cleanly
        fun isConditionType(t: NodeType) = t in setOf(
            NodeType.FILTER_TAGS, NodeType.FILTER_LOGIC, NodeType.FILTER_REGEX, NodeType.FILTER_IP_CIDR, NodeType.FILTER_TIME_WINDOW, NodeType.FILTER_DEDUP, NodeType.STAT_COUNT
        )
        val leadingCondCount = flow.nodes.takeWhile { isConditionType(it.type) }.size
        val condNodes = flow.nodes.take(leadingCondCount)
        val restNodes = flow.nodes.drop(leadingCondCount)
        val isAnyMode = flow.safeConditionLogic().equals("ANY", ignoreCase = true)

        fun evalPattern(rawPattern: String, haystack: String): Boolean {
            val v = cfg.keywords.firstOrNull { it.id == rawPattern || it.name == rawPattern }?.value ?: rawPattern
            if (v.isBlank()) return true
            return when {
                v.startsWith("/") && v.lastIndexOf('/') > 0 -> compileRegex(v).containsMatchIn(haystack)
                v.contains("*") -> {
                    val rx = Regex(v.split("*").joinToString(".*") { Regex.escape(it) }, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    rx.containsMatchIn(haystack)
                }
                else -> haystack.contains(v, ignoreCase = true)
            }
        }

        fun runConditionNode(node: FlowNode): Pair<Boolean, Boolean> {
            // returns Pair(nodePassed, forceHardDropForIgnore)
            val inputSnapshot = currentText
            if (node.bypassed) {
                traces.add(NodeStepTrace(node.id, node.label, node.type, "BYPASS", inputSnapshot, currentText, "已旁路跳过"))
                return true to false
            }
            return when (node.type) {
                NodeType.FILTER_TAGS -> {
                    val haystack = "$currentTitle\n$currentText"
                    val matchAction = node.params["matchAction"].orEmpty().uppercase()
                    if (matchAction == "PASS_ALL") {
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "直通转发（不做过滤，全部放行）"))
                        return true to false
                    }
                    val singleExpr = node.params["expr"].orEmpty().trim()
                    if (matchAction.isNotBlank() && singleExpr.isNotBlank()) {
                        val terms = splitCsv(singleExpr)
                        val hit = when (matchAction) {
                            "EXACT" -> terms.any { term ->
                                val v = cfg.keywords.firstOrNull { it.id == term || it.name == term }?.value ?: term
                                currentText.trim().equals(v.trim(), ignoreCase = true) || currentTitle.trim().equals(v.trim(), ignoreCase = true)
                            }
                            else -> terms.any { evalPattern(it, haystack) }
                        }
                        when (matchAction) {
                            "IGNORE" -> {
                                if (hit) {
                                    traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "命中忽略词，直接丢弃: $singleExpr"))
                                    false to true
                                } else {
                                    traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "未命中忽略词，放行"))
                                    true to false
                                }
                            }
                            "NOT" -> {
                                if (hit) {
                                    traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "反向匹配未通过(包含): $singleExpr"))
                                    false to false
                                } else {
                                    traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "反向匹配通过(不包含 $singleExpr)"))
                                    true to false
                                }
                            }
                            "EXACT" -> {
                                if (!hit) {
                                    traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "全部匹配未通过(不完全等于): $singleExpr"))
                                    false to false
                                } else {
                                    traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "全部匹配通过"))
                                    true to false
                                }
                            }
                            else -> { // PARTIAL
                                if (!hit) {
                                    traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "部分匹配未命中: $singleExpr"))
                                    false to false
                                } else {
                                    traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "部分匹配命中: $singleExpr"))
                                    true to false
                                }
                            }
                        }
                    } else {
                        val allIds = splitCsv(node.params["all"])
                        val anyIds = splitCsv(node.params["any"])
                        val notIds = splitCsv(node.params["not"])
                        val hitNot = notIds.firstOrNull { evalPattern(it, haystack) }
                        if (hitNot != null) {
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "命中排除词: $hitNot"))
                            return false to true
                        }
                        val missAll = allIds.firstOrNull { !evalPattern(it, haystack) }
                        if (missAll != null) {
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "未命中必含词: $missAll"))
                            return false to false
                        }
                        if (anyIds.isNotEmpty() && anyIds.none { evalPattern(it, haystack) }) {
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "未命中任一关键词"))
                            return false to false
                        }
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "关键词过滤通过"))
                        true to false
                    }
                }
                NodeType.FILTER_LOGIC -> {
                    val haystack = "$currentTitle\n$currentText"
                    val mustA = node.params["mustA"].orEmpty().trim()
                    val mode = (node.params["mode"] ?: "OR").uppercase()
                    val condB = node.params["condB"].orEmpty().trim()
                    val condC = node.params["condC"].orEmpty().trim()
                    val okA = evalPattern(mustA, haystack)
                    val hasB = condB.isNotBlank()
                    val hasC = condC.isNotBlank()
                    val okBC = when {
                        !hasB && !hasC -> true
                        hasB && !hasC -> evalPattern(condB, haystack)
                        !hasB && hasC -> evalPattern(condC, haystack)
                        mode == "AND" -> evalPattern(condB, haystack) && evalPattern(condC, haystack)
                        else -> evalPattern(condB, haystack) || evalPattern(condC, haystack)
                    }
                    if (!okA || !okBC) {
                        val reason = if (!okA) "主条件 A ($mustA) 未满足" else "附加条件 ($condB $mode $condC) 未满足"
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", reason))
                        false to false
                    } else {
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "复合条件通过"))
                        true to false
                    }
                }
                NodeType.FILTER_REGEX -> {
                    val rawPattern = node.params["pattern"].orEmpty()
                    val invert = node.params["invert"] == "true"
                    val matched = compileRegex(rawPattern).containsMatchIn("$currentTitle\n$currentText")
                    val ok = if (invert) !matched else matched
                    if (!ok) {
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "正则未通过: $rawPattern"))
                        false to false
                    } else {
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "正则匹配通过"))
                        true to false
                    }
                }
                NodeType.FILTER_IP_CIDR -> {
                    val rules = node.params["rules"].orEmpty()
                    val action = (node.params["matchAction"] ?: "INCLUDE").uppercase()
                    val extractRx = node.params["extractRegex"].orEmpty()
                    val overlap = node.params["matchSubnetOverlap"] != "false"
                    val res = IpCidrMatcher.matchText("$currentTitle\n$currentText", rules, extractRx, overlap)
                    if (res.invalidRules.isNotEmpty()) {
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "ERROR", inputSnapshot, "", "网段/掩码格式无效: ${res.invalidRules.joinToString(", ")}"))
                        return false to true
                    }
                    if (res.matched) {
                        vars["matched_ips"] = res.matchedIps.joinToString(", ")
                        vars["matched_cidrs"] = res.matchedCidrs.joinToString(", ")
                    }
                    val ok = if (action == "EXCLUDE") !res.matched else res.matched
                    if (!ok) {
                        val reason = if (action == "EXCLUDE") "命中屏蔽网段: ${res.matchedCidrs.joinToString()}" else "未命中目标 IP/网段"
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", reason))
                        false to (action == "EXCLUDE")
                    } else {
                        val note = if (action == "EXCLUDE") "未命中屏蔽网段，放行" else "命中 IP(${res.matchedIps.joinToString()}) ∈ ${res.matchedCidrs.joinToString()}"
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, note))
                        true to false
                    }
                }
                NodeType.FILTER_TIME_WINDOW -> {
                    val mode = (node.params["mode"] ?: "ALLOW").uppercase() // ALLOW or BLOCK
                    val start = node.params["start"] ?: "08:00"
                    val end = node.params["end"] ?: "22:00"
                    val days = splitCsv(node.params["days"]).mapNotNull { it.toIntOrNull() }
                    val inWin = isNowInTimeWindow(start, end, days)
                    val ok = if (mode == "BLOCK") !inWin else inWin
                    if (!ok) {
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "当前不在允许时段 ($mode $start-$end)"))
                        false to false
                    } else {
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "时段匹配通过 ($mode $start-$end)"))
                        true to false
                    }
                }
                NodeType.FILTER_DEDUP -> {
                    val windowSec = node.params["windowSeconds"]?.toLongOrNull()
                        ?: ((node.params["windowMinutes"]?.toLongOrNull() ?: 10L) * 60L)
                    val fieldKey = node.params["dedupField"].orEmpty().trim()
                    val dedupTarget = when {
                        fieldKey.equals("title", true) -> currentTitle
                        fieldKey.isNotBlank() -> vars[fieldKey] ?: currentText.lines().firstOrNull { it.contains(fieldKey) } ?: currentText
                        else -> currentText
                    }
                    val key = "${flow.id}:${md5(dedupTarget)}"
                    val now = System.currentTimeMillis()
                    if (dedupCache.size > 400) {
                        val cutoff = now - 24L * 3_600_000L
                        dedupCache.entries.removeIf { it.value < cutoff }
                    }
                    val prev = dedupCache[key]
                    if (!dryRun && prev != null && (now - prev) < windowSec * 1_000L) {
                        val winLbl = com.afarmessage.app.ui.components.formatDurationSeconds(windowSec.toInt())
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "${winLbl}内相同内容已去重"))
                        false to true
                    } else {
                        if (!dryRun) dedupCache[key] = now
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "字段去重通过 (${fieldKey.ifBlank { "正文" }})"))
                        true to false
                    }
                }
                NodeType.STAT_COUNT -> {
                    val counterKey = "${flow.id}:${node.id}"
                    val nextCount = (statCounters[counterKey] ?: flow.todayCount) + 1
                    if (!dryRun) statCounters[counterKey] = nextCount
                    vars["count"] = nextCount.toString()
                    val minThreshold = node.params["minThreshold"]?.toIntOrNull() ?: 1
                    if (nextCount < minThreshold) {
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "当前第 $nextCount 次，未达阈值 $minThreshold"))
                        false to false
                    } else {
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "累计计数: $nextCount"))
                        true to false
                    }
                }
                else -> true to false
            }
        }

        // Evaluate Section ② Condition Layer (AND vs OR)
        if (condNodes.isNotEmpty()) {
            val activeConds = condNodes.filterNot { it.bypassed }
            if (isAnyMode && activeConds.isNotEmpty()) {
                var anyPositivePassed = false
                var hasPositiveCond = false
                var hardDropped = false
                for (cn in condNodes) {
                    try {
                        val isIgnoreOrDedup = cn.type == NodeType.FILTER_DEDUP || cn.params["matchAction"].equals("IGNORE", true)
                        if (!isIgnoreOrDedup && !cn.bypassed) hasPositiveCond = true
                        val (ok, hardDrop) = runConditionNode(cn)
                        if (hardDrop) {
                            hardDropped = true
                            break
                        }
                        if (!isIgnoreOrDedup && ok && !cn.bypassed) anyPositivePassed = true
                    } catch (e: Throwable) {
                        hardDropped = true
                        traces.add(NodeStepTrace(cn.id, cn.label, cn.type, "ERROR", currentText, currentText, e.message ?: e.toString()))
                        break
                    }
                }
                if (hardDropped || (hasPositiveCond && !anyPositivePassed)) {
                    passed = false
                }
            } else {
                for (cn in condNodes) {
                    try {
                        val (ok, _) = runConditionNode(cn)
                        if (!ok) {
                            passed = false
                            break
                        }
                    } catch (e: Throwable) {
                        passed = false
                        traces.add(NodeStepTrace(cn.id, cn.label, cn.type, "ERROR", currentText, currentText, e.message ?: e.toString()))
                        break
                    }
                }
            }
        }

        if (!passed) {
            return PipelineRunResult(flow.id, false, false, currentTitle, currentText, traces, sentChannels)
        }

        for (node in restNodes) {
            val inputSnapshot = currentText
            if (node.bypassed) {
                traces.add(NodeStepTrace(node.id, node.label, node.type, "BYPASS", inputSnapshot, currentText, "已旁路跳过"))
                continue
            }

            try {
                when (node.type) {
                    NodeType.FILTER_TAGS, NodeType.FILTER_LOGIC, NodeType.FILTER_REGEX, NodeType.FILTER_TIME_WINDOW, NodeType.FILTER_DEDUP, NodeType.STAT_COUNT -> {
                        // Post-processing secondary filter inside Section ③!
                        val (ok, _) = runConditionNode(node)
                        if (!ok) {
                            passed = false
                            break
                        }
                    }

                    NodeType.TEXT_TRUNCATE -> {
                        val maxChars = node.params["maxChars"]?.toIntOrNull() ?: 0
                        val maxLines = node.params["maxLines"]?.toIntOrNull() ?: 0
                        val suffix = node.params["suffix"] ?: "..."
                        var out = currentText
                        if (maxLines > 0) {
                            val lines = out.lines()
                            if (lines.size > maxLines) out = lines.take(maxLines).joinToString("\n") + suffix
                        }
                        if (maxChars > 0 && out.length > maxChars) {
                            out = out.take(maxChars) + suffix
                        }
                        currentText = out
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "已截断"))
                    }

                    NodeType.TEXT_SPLIT_JOIN -> {
                        val splitBy = node.params["split"].orEmpty().replace("\\n", "\n")
                        val joinBy = (node.params["join"] ?: "\\n").replace("\\n", "\n")
                        val keepSep = node.params["keepSep"] == "true"
                        val appendText = node.params["appendText"].orEmpty().replace("\\n", "\n")
                        val exemptWords = splitCsv(node.params["exempt"])
                        val trimLines = node.params["trim"] != "false"

                        val processed = if (splitBy.isNotEmpty()) {
                            // Apply per-line so exempt lines containing protected words remain untouched
                            currentText.lines().joinToString("\n") { line ->
                                if (exemptWords.any { ex -> line.contains(ex, ignoreCase = true) }) {
                                    line
                                } else {
                                    val parts = line.split(splitBy).map { if (trimLines) it.trim() else it }.filter { it.isNotEmpty() }
                                    val sepOut = if (keepSep) "$splitBy$joinBy" else joinBy
                                    parts.joinToString(sepOut)
                                }
                            }
                        } else {
                            currentText.lines().map { if (trimLines) it.trim() else it }.filter { it.isNotEmpty() }.joinToString(joinBy)
                        }
                        currentText = if (appendText.isNotBlank()) {
                            "$processed\n${renderTemplate(appendText, vars)}"
                        } else processed
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "换行/追加完成"))
                    }

                    NodeType.TEXT_INSERT -> {
                        val pos = (node.params["position"] ?: "end").lowercase() // start, end, after
                        val anchor = node.params["anchor"].orEmpty()
                        val content = renderTemplate(node.params["content"].orEmpty(), vars)
                        currentText = when {
                            content.isBlank() -> currentText
                            pos == "start" -> "$content\n$currentText"
                            pos == "after" && anchor.isNotBlank() && currentText.contains(anchor) -> {
                                val idx = currentText.indexOf(anchor) + anchor.length
                                currentText.substring(0, idx) + content + currentText.substring(idx)
                            }
                            else -> "$currentText\n$content"
                        }
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "已插入内容 ($pos)"))
                    }

                    NodeType.TEXT_REGEX_REPLACE -> {
                        val rawPattern = node.params["pattern"].orEmpty()
                        val replace = (node.params["replace"].orEmpty()).replace("\\n", "\n")
                        if (rawPattern.isNotBlank()) {
                            val regex = compileRegex(rawPattern)
                            currentText = regex.replace(currentText, replace)
                        }
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "正则替换完成"))
                    }

                    NodeType.TEXT_REGEX_EXTRACT -> {
                        val rawPattern = node.params["pattern"].orEmpty()
                        val varName = node.params["name"]?.ifBlank { "extract" } ?: "extract"
                        val groupIdx = node.params["group"]?.toIntOrNull() ?: 1
                        val regex = compileRegex(rawPattern)
                        val match = regex.find(currentText)
                        val extracted = match?.groupValues?.getOrNull(groupIdx) ?: match?.value.orEmpty()
                        vars[varName] = extracted
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "提取 $varName = $extracted"))
                    }

                    NodeType.TEXT_FIELD_EXTRACT -> {
                        val fields = splitCsv(node.params["fields"])
                        val lines = currentText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        val firstLine = lines.firstOrNull().orEmpty()
                        val outLines = mutableListOf<String>()
                        if (firstLine.isNotEmpty()) outLines.add("告警标题：$firstLine")
                        for (field in fields) {
                            val hit = lines.firstOrNull { it.contains(field) }
                            if (hit != null) {
                                val idx = hit.indexOf(field)
                                val rest = hit.substring(idx + field.length)
                                    .replace(Regex("""^[\s:：]+"""), "")
                                    .replace(Regex(""",\s*$"""), "")
                                    .trim()
                                if (rest.isNotEmpty()) {
                                    outLines.add("$field：$rest")
                                    vars[field] = rest
                                }
                            }
                        }
                        if (outLines.isNotEmpty()) currentText = outLines.joinToString("\n")
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "已抽取 ${outLines.size} 行"))
                    }

                    NodeType.FORMAT_TEMPLATE -> {
                        vars["text"] = currentText
                        val titleTpl = node.params["title"].orEmpty()
                        val bodyTpl = node.params["body"].orEmpty()
                        if (titleTpl.isNotBlank()) currentTitle = renderTemplate(titleTpl, vars)
                        if (bodyTpl.isNotBlank()) currentText = renderTemplate(bodyTpl, vars)
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, "$currentTitle\n---\n$currentText", "模板组装完成"))
                    }

                    NodeType.FILTER_IP_CIDR -> {
                        val (ok, _) = runConditionNode(node)
                        if (!ok) {
                            passed = false
                            break
                        }
                    }

                    NodeType.AGGREGATE_CORRELATE -> {
                        val aggRes = evaluateAggregateCorrelate(flow.id, node, currentTitle, currentText, vars, dryRun)
                        when (aggRes.status) {
                            "PASS" -> {
                                currentText = aggRes.outputBody
                                traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, aggRes.note))
                            }
                            "HOLD" -> {
                                passed = false
                                held = true
                                traces.add(NodeStepTrace(node.id, node.label, node.type, "HOLD", inputSnapshot, "", aggRes.note))
                                break
                            }
                            else -> {
                                passed = false
                                traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", aggRes.note))
                                break
                            }
                        }
                    }

                    NodeType.JS_PROCESS -> {
                        val globalTaskId = node.params["globalTaskId"].orEmpty()
                        val script = if (globalTaskId.isNotBlank()) {
                            cfg.jsTasks.firstOrNull { it.id == globalTaskId }?.script.orEmpty()
                        } else {
                            node.params["script"].orEmpty()
                        }
                        if (script.isNotBlank()) {
                            val res = RhinoJsEngine.runScript(script, currentText, node.label, dryRun = dryRun)
                            if (!res.success) throw IllegalStateException(res.error)
                            val trimmed = res.output.trim()
                            if (trimmed == "__DROP__") {
                                passed = false
                                traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", inputSnapshot, "", "JS 返回 __DROP__ 拦截"))
                                break
                            }
                            if (trimmed == "__HOLD__") {
                                passed = false
                                held = true
                                traces.add(NodeStepTrace(node.id, node.label, node.type, "HOLD", inputSnapshot, "", "JS 返回 __HOLD__ 暂存等待"))
                                break
                            }
                            if (res.output.isNotBlank()) currentText = res.output
                        }
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", inputSnapshot, currentText, "JS 执行完成"))
                    }

                    NodeType.FILTER_USER_IDLE -> {
                        val idleSec = (node.params["idleSeconds"]?.toIntOrNull() ?: 20).coerceIn(3, 600)
                        val a11y = com.afarmessage.app.service.AfarAccessibilityService.instance
                        if (dryRun) {
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "试跑放行：人工空闲保护（≥${idleSec}秒）"))
                        } else if (a11y == null) {
                            passed = false
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", currentText, "", "无障碍服务未开启，跳过本轮"))
                            break
                        } else {
                            val elapsedSec = (System.currentTimeMillis() - a11y.lastUserInteractionAt) / 1000L
                            if (elapsedSec < idleSec) {
                                passed = false
                                traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", currentText, "", "最近 ${elapsedSec}秒 有人工操作（小于 ${idleSec}秒），跳过防打扰"))
                                break
                            }
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "空闲已满 ${elapsedSec}秒，允许执行"))
                        }
                    }

                    NodeType.FILTER_FOREGROUND_APP -> {
                        val matchMode = (node.params["matchMode"] ?: "NOT_EQUALS").uppercase()
                        val targetPkg = node.params["packageName"].orEmpty().trim().ifBlank { AfarMessageApp.instance.packageName }
                        val a11y = com.afarmessage.app.service.AfarAccessibilityService.instance
                        val fgPkg = a11y?.currentForegroundPackage().orEmpty()
                        if (dryRun) {
                            val desc = if (matchMode == "EQUALS") "当前前台 = $targetPkg" else "当前前台 ≠ $targetPkg"
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "试跑放行：前台判断（$desc，当前: ${fgPkg.ifBlank { "未知" }}）"))
                        } else if (a11y == null) {
                            passed = false
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", currentText, "", "无障碍服务未开启，无法判断前台应用"))
                            break
                        } else {
                            val isEq = fgPkg.equals(targetPkg, ignoreCase = true)
                            val ok = if (matchMode == "EQUALS") isEq else !isEq
                            if (!ok) {
                                passed = false
                                traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", currentText, "", "前台应用为 $fgPkg，未命中条件"))
                                break
                            }
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "前台判断命中（当前: ${fgPkg.ifBlank { "桌面" }}）"))
                        }
                    }

                    NodeType.ACTION_DELAY -> {
                        val sec = (node.params["seconds"]?.toIntOrNull() ?: 5).coerceIn(1, 3600)
                        if (dryRun) {
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "试跑跳过延迟 ${sec} 秒"))
                        } else {
                            kotlinx.coroutines.delay(sec * 1000L)
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "已延迟 ${sec} 秒继续执行"))
                        }
                    }

                    NodeType.ACTION_LAUNCH_APP -> {
                        val targetPkg = node.params["packageName"].orEmpty().trim().ifBlank { AfarMessageApp.instance.packageName }
                        val skipIfFg = node.params["skipIfForeground"] != "false"
                        val a11y = com.afarmessage.app.service.AfarAccessibilityService.instance
                        val fgPkg = a11y?.currentForegroundPackage().orEmpty()
                        val onNonHomeAfar = fgPkg.equals(AfarMessageApp.instance.packageName, ignoreCase = true) && !AutomationLocks.isOnHomeScreen
                        if (dryRun) {
                            sentChannels.add("切换:$targetPkg")
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "试跑动作：启动 / 切换应用 → $targetPkg"))
                        } else if (AutomationLocks.isEditingCard || onNonHomeAfar) {
                            passed = false
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", currentText, "", "当前处于非首页界面，暂停应用切换"))
                            break
                        } else if (skipIfFg && fgPkg.equals(targetPkg, ignoreCase = true)) {
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "$targetPkg 已在前台，跳过重复启动"))
                        } else {
                            val ctx = AfarMessageApp.instance
                            val launchIntent = ctx.packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                            } ?: throw IllegalStateException("未找到应用：$targetPkg")
                            ctx.startActivity(launchIntent)
                            AutomationLocks.lastAppSwitchAt = System.currentTimeMillis()
                            sentChannels.add("切换:$targetPkg")
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "已启动 / 切换至 $targetPkg"))
                        }
                    }

                    NodeType.ACTION_GO_HOME -> {
                        val fgPkg = com.afarmessage.app.service.AfarAccessibilityService.instance?.currentForegroundPackage().orEmpty()
                        val onNonHomeAfar = fgPkg.equals(AfarMessageApp.instance.packageName, ignoreCase = true) && !AutomationLocks.isOnHomeScreen
                        if (dryRun) {
                            sentChannels.add("返回桌面")
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "试跑动作：返回桌面"))
                        } else if (AutomationLocks.isEditingCard || onNonHomeAfar) {
                            passed = false
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "DROP", currentText, "", "当前处于非首页界面，暂停返回桌面"))
                            break
                        } else {
                            val a11y = com.afarmessage.app.service.AfarAccessibilityService.instance
                                ?: throw IllegalStateException("返回桌面需要开启无障碍权限")
                            a11y.performHome()
                            AutomationLocks.lastAppSwitchAt = System.currentTimeMillis()
                            sentChannels.add("返回桌面")
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "已执行返回桌面"))
                        }
                    }

                    NodeType.ACTION_WOL -> {
                        val devId = node.params["wolDeviceId"].orEmpty()
                        val savedDev = cfg.wolDevices.firstOrNull { it.id == devId }
                        val mac = savedDev?.mac ?: node.params["mac"].orEmpty().trim()
                        val bcast = savedDev?.broadcastIp ?: node.params["broadcastIp"]?.ifBlank { "255.255.255.255" } ?: "255.255.255.255"
                        val port = savedDev?.port ?: node.params["port"]?.toIntOrNull() ?: 9
                        val devLabel = savedDev?.name ?: mac
                        if (dryRun) {
                            sentChannels.add("唤醒:$devLabel")
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, "试跑 WoL 魔术包 → $devLabel ($mac)"))
                        } else {
                            val r = com.afarmessage.app.service.WolService.wake(mac, bcast, port)
                            if (r.isFailure) throw r.exceptionOrNull()!!
                            sentChannels.add("唤醒:$devLabel")
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, r.getOrDefault("已唤醒 $devLabel")))
                        }
                    }

                    NodeType.ACTION_DISCARD -> {
                        val silentLog = node.params["silentLog"] != "false"
                        val tag = if (silentLog) "静默记日志(不推送)" else "已丢弃"
                        sentChannels.add(tag)
                        traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, currentText, tag))
                    }

                    NodeType.OUTPUT_CHANNEL -> {
                        val dispatchMode = node.params["dispatchMode"]?.uppercase()?.ifBlank { "BROADCAST" } ?: "BROADCAST"
                        val channelIds = splitCsv(node.params["channelIds"])
                        val incBattery = node.params["includeBattery"] == "true"
                        val incSignal = node.params["includeSignal"] == "true"
                        val deviceFooter = telemetry.formatSummary(incBattery, incSignal)
                        val finalBodyToSend = if (deviceFooter.isNotBlank()) "$currentText\n\n$deviceFooter" else currentText

                        val dnd = if (!dryRun && !flow.urgentBypassDnd) activeDndWindow(cfg) else null
                        if (dnd != null && dnd.mode.equals("LOG_ONLY", true)) {
                            sentChannels.add("免打扰(仅记日志)")
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, finalBodyToSend, "免打扰时段内仅记日志不推送"))
                        } else if (dnd != null && dnd.mode.equals("QUEUE", true)) {
                            val qIds = if (dispatchMode == "ACTIVE_STANDBY") {
                                listOfNotNull(node.params["primaryChannelId"]?.takeIf { it.isNotBlank() })
                            } else channelIds
                            val qTargets = cfg.channels.filter { it.enabled && (qIds.contains(it.id) || qIds.contains(it.name)) }
                            qTargets.forEach { ch -> dndBuffer.add(Triple(ch.id, currentTitle, finalBodyToSend)) }
                            sentChannels.add("免打扰(暂存汇总)")
                            traces.add(NodeStepTrace(node.id, node.label, node.type, "PASS", currentText, finalBodyToSend, "免打扰时段内已暂存，结束后汇总推送"))
                        } else {
                            val effectiveChannels = if (dnd != null && dnd.mode.equals("SILENT", true)) {
                                cfg.channels.map { ch ->
                                    if (ch.type == ChannelType.BARK) ch.copy(settings = ch.settings + ("level" to "passive")) else ch
                                }
                            } else cfg.channels

                            // Support matching channel names as well as IDs in BROADCAST mode
                            val normalizedNode = if (dispatchMode == "BROADCAST" && channelIds.isNotEmpty()) {
                                val resolvedIds = effectiveChannels
                                    .filter { it.enabled && (channelIds.contains(it.id) || channelIds.contains(it.name)) }
                                    .joinToString(",") { it.id }
                                node.copy(params = node.params + ("channelIds" to resolvedIds))
                            } else node

                            val res = ChannelFailoverRouter.dispatch(normalizedNode, effectiveChannels, currentTitle, finalBodyToSend, dryRun = dryRun)
                            sentChannels.addAll(res.sentChannelNames)
                            traces.add(
                                NodeStepTrace(
                                    node.id, node.label, node.type,
                                    if (res.ok) "PASS" else "ERROR",
                                    currentText, finalBodyToSend,
                                    res.note
                                )
                            )
                        }
                    }
                }
            } catch (e: Throwable) {
                passed = false
                traces.add(NodeStepTrace(node.id, node.label, node.type, "ERROR", inputSnapshot, currentText, e.message ?: e.toString()))
                break
            }
        }

        return PipelineRunResult(flow.id, passed, held, currentTitle, currentText, traces, sentChannels)
    }

    private data class AggResult(val status: String, val outputBody: String = "", val note: String = "")

    private suspend fun evaluateAggregateCorrelate(
        flowId: String,
        node: FlowNode,
        currentTitle: String,
        currentText: String,
        vars: MutableMap<String, String>,
        dryRun: Boolean
    ): AggResult {
        val p = node.params
        val groupKeyRegex = p["groupKeyRegex"].orEmpty().trim()
        val groupKeyWhitelist = p["groupKeyWhitelist"].orEmpty().trim()
        val whitelistMode = (p["whitelistMode"] ?: "AUTO").uppercase() // AUTO, CIDR
        val dimensionRegex = p["dimensionRegex"].orEmpty().trim()
        val valueRegex = p["valueRegex"].orEmpty().trim()
        val windowSeconds = (p["windowSeconds"]?.toIntOrNull() ?: 180).coerceAtLeast(0)
        val triggerMode = (p["triggerMode"] ?: "VALUE_DIFF").uppercase()
        val targetValue = p["targetValue"].orEmpty().trim()
        val minSources = (p["minSources"]?.toIntOrNull() ?: 2).coerceAtLeast(1)
        val emitPolicy = (p["emitPolicy"] ?: "MATCH_VALUE").uppercase()
        val emitOncePerWindow = p["emitOncePerWindow"] != "false"

        val haystack = "$currentTitle\n$currentText"

        // 1. Extract GroupKey & check whitelist
        val groupKey = if (groupKeyRegex.isBlank()) {
            "__global__"
        } else {
            extractFirstGroup(groupKeyRegex, haystack) ?: return AggResult("DROP", note = "未提取到分组键 ($groupKeyRegex)")
        }

        if (groupKeyWhitelist.isNotBlank()) {
            val allowed = if (whitelistMode == "CIDR") {
                IpCidrMatcher.matchText(groupKey, groupKeyWhitelist).matched
            } else {
                val rules = groupKeyWhitelist.split(Regex("""[\r\n|]+""")).map { it.trim() }.filter { it.isNotEmpty() }
                rules.any { rule ->
                    when {
                        rule.startsWith("/") && rule.lastIndexOf('/') > 0 -> compileRegex(rule).containsMatchIn(groupKey)
                        else -> groupKey.contains(rule, ignoreCase = true)
                    }
                }
            }
            if (!allowed) {
                return AggResult("DROP", note = "分组键 [$groupKey] 不在白名单内")
            }
        }

        // 2. Extract Dimension & Value
        val dimension = if (dimensionRegex.isBlank()) {
            "src_${System.nanoTime()}"
        } else {
            extractFirstGroup(dimensionRegex, haystack) ?: "src_${System.nanoTime()}"
        }
        val value = if (valueRegex.isBlank()) {
            "HIT"
        } else {
            extractFirstGroup(valueRegex, haystack) ?: return AggResult("DROP", note = "未提取到观测值 ($valueRegex)")
        }

        val ns = if (dryRun) "test:" else ""
        val lockKey = "${ns}$flowId:${node.id}:$groupKey"
        val bucketKey = "${ns}agg:$flowId:${node.id}:$groupKey"

        return com.afarmessage.app.data.StateStore.withKeyLock(lockKey) {
            val now = System.currentTimeMillis()
            val bucket = com.afarmessage.app.data.StateStore.getBucket(bucketKey, windowSeconds, now)
                ?: com.afarmessage.app.data.CorrelationBucket(groupKey = groupKey, windowStartAt = now)

            val prevRecord = bucket.records[dimension]
            bucket.records[dimension] = com.afarmessage.app.data.DimensionRecord(
                dimension = dimension,
                value = value,
                rawText = currentText,
                rawTitle = currentTitle,
                receivedAt = now
            )

            val triggered = when (triggerMode) {
                "VALUE_DIFF" -> {
                    val vals = bucket.records.values.map { it.value }.toSet()
                    bucket.records.size >= minSources &&
                        vals.size >= 2 &&
                        (targetValue.isBlank() || targetValue in vals)
                }
                "MIN_SOURCES" -> {
                    val matched = bucket.records.values.count { targetValue.isBlank() || it.value == targetValue }
                    matched >= minSources
                }
                "VALUE_CHANGE" -> {
                    prevRecord != null && prevRecord.value != value &&
                        (targetValue.isBlank() || value == targetValue)
                }
                else -> false
            }

            if (!triggered) {
                com.afarmessage.app.data.StateStore.saveBucket(bucketKey, bucket, windowSeconds, now)
                val summary = bucket.records.entries.joinToString(", ") { "${it.key}=${it.value.value}" }
                return@withKeyLock AggResult("HOLD", note = "已暂存等待关联 [$groupKey] 当前: $summary")
            }

            // Select target records according to emitPolicy + targetValue
            val targetRecords = when (emitPolicy) {
                "MATCH_VALUE" -> {
                    val matched = if (targetValue.isNotBlank()) {
                        bucket.records.values.filter { it.value == targetValue }
                    } else listOfNotNull(bucket.records[dimension])
                    matched.ifEmpty { listOfNotNull(bucket.records[dimension]) }
                }
                "MERGE_SUMMARY" -> {
                    if (targetValue.isNotBlank()) {
                        bucket.records.values.filter { it.value == targetValue }.ifEmpty { bucket.records.values.toList() }
                    } else bucket.records.values.toList()
                }
                else -> listOfNotNull(bucket.records[dimension]) // LATEST
            }

            if (emitOncePerWindow && bucket.emittedCount > 0) {
                com.afarmessage.app.data.StateStore.saveBucket(bucketKey, bucket, windowSeconds, now)
                return@withKeyLock AggResult("DROP", note = "当前窗口已触发过推送，跳过重复")
            }

            val toEmit = targetRecords.filter { it.dimension !in bucket.emittedDimensions }
            if (toEmit.isEmpty()) {
                com.afarmessage.app.data.StateStore.saveBucket(bucketKey, bucket, windowSeconds, now)
                return@withKeyLock AggResult("DROP", note = "目标维度均已推送过")
            }

            bucket.emittedCount += 1
            toEmit.forEach { bucket.emittedDimensions.add(it.dimension) }
            com.afarmessage.app.data.StateStore.saveBucket(bucketKey, bucket, windowSeconds, now)

            val aggSummary = bucket.records.entries.joinToString(" | ") { "${it.key}=${it.value.value}" }
            val finalBody = when (emitPolicy) {
                "MATCH_VALUE" -> toEmit.joinToString("\n\n---\n\n") { it.rawText }
                "MERGE_SUMMARY" -> "【跨源聚合命中】$groupKey\n状态对比：$aggSummary\n\n" +
                    toEmit.joinToString("\n\n---\n\n") { it.rawText }
                else -> currentText
            }

            vars["agg_key"] = groupKey
            vars["agg_summary"] = aggSummary
            vars["agg_count"] = bucket.records.size.toString()
            vars["agg_dims"] = toEmit.joinToString(",") { it.dimension }

            AggResult("PASS", outputBody = finalBody, note = "聚合命中: $aggSummary")
        }
    }

    /**
     * Supports BOTH beginner-friendly plain field names (e.g. "订单号", "状态")
     * and advanced custom regexes (e.g. "url:\s*([^,\s]+)").
     */
    private fun extractFirstGroup(pattern: String, text: String): String? {
        val trimmed = pattern.trim()
        if (trimmed.isEmpty()) return null
        val looksLikeRegex = trimmed.any { it in "()[]\\^\$*+?|/" }
        val rx = if (looksLikeRegex) {
            compileRegex(trimmed)
        } else {
            Regex("""${Regex.escape(trimmed)}\s*[:：=]\s*([^\r\n,，;；]+)""", RegexOption.IGNORE_CASE)
        }
        val m = rx.find(text) ?: return null
        val g = if (m.groupValues.size > 1) m.groupValues[1] else m.value
        return g.trim().takeIf { it.isNotEmpty() }
    }

    private fun compileRegex(raw: String): Regex {
        val trimmed = raw.trim()
        val slashMatch = Regex("""^/(.*)/([imsgu]*)$""", RegexOption.DOT_MATCHES_ALL).find(trimmed)
        if (slashMatch != null) {
            val body = slashMatch.groupValues[1]
            val flags = slashMatch.groupValues[2]
            val opts = mutableSetOf<RegexOption>()
            if ('i' in flags) opts.add(RegexOption.IGNORE_CASE)
            if ('m' in flags) opts.add(RegexOption.MULTILINE)
            if ('s' in flags) opts.add(RegexOption.DOT_MATCHES_ALL)
            return Regex(body, opts)
        }
        return Regex(trimmed)
    }

    private fun renderTemplate(tpl: String, vars: Map<String, String>): String {
        var out = tpl.replace("\\n", "\n")
        vars.forEach { (k, v) -> out = out.replace("{{$k}}", v) }
        return out
    }

    private fun splitCsv(raw: String?): List<String> =
        raw.orEmpty().split(",", "\n").map { it.trim() }.filter { it.isNotEmpty() }

    private fun md5(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
