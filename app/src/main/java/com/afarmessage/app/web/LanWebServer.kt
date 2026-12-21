package com.afarmessage.app.web

import android.content.Context
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.data.StateStore
import com.afarmessage.app.engine.ChannelFailoverRouter
import com.afarmessage.app.engine.ChannelSender
import com.afarmessage.app.engine.DagExecutor
import com.afarmessage.app.engine.IpCidrMatcher
import com.afarmessage.app.engine.PipelineDsl
import com.afarmessage.app.engine.RhinoJsEngine
import com.afarmessage.app.model.*
import com.afarmessage.app.service.DeviceTelemetry
import com.afarmessage.app.service.PermissionChecker
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID

class LanWebServer(private val context: Context, port: Int) : NanoHTTPD(port) {

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    override fun serve(session: IHTTPSession): Response {
        val uri = (session.uri ?: "/").trimEnd('/').ifEmpty { "/" }
        val method = session.method

        if (method == Method.OPTIONS) {
            return addCors(newFixedLengthResponse(Response.Status.OK, "text/plain", ""))
        }

        return try {
            // Static web studio HTML (public on LAN; UI prompts/sends Bearer token for /api/*)
            if ((uri == "/" || uri == "/index.html") && method == Method.GET) {
                val html = context.assets.open("web/index.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
                return addCors(newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html))
            }

            // Bearer token verification for all /api/* control plane routes
            if (uri.startsWith("/api/")) {
                if (!verifyBearerToken(session)) {
                    return addCors(
                        newFixedLengthResponse(
                            Response.Status.UNAUTHORIZED,
                            "application/json; charset=utf-8",
                            gson.toJson(mapOf("ok" to false, "error" to "Unauthorized: 缺少或无效的 Authorization: Bearer <token>"))
                        )
                    )
                }
            }

            val resp: Response = when {
                // ---- AI Self-Describing Schema ----
                uri == "/api/schema" && method == Method.GET -> jsonResp(buildSchemaPayload())

                // ---- Status & Logs ----
                uri == "/api/status" && method == Method.GET -> {
                    val perms = PermissionChecker.inspectAll(context)
                    val tel = DeviceTelemetry.capture(context)
                    val redactedCfg = redactConfig(ConfigRepository.config.value)
                    jsonResp(
                        mapOf(
                            "ok" to true,
                            "version" to "2.0.0",
                            "telemetry" to tel,
                            "permissions" to perms,
                            "channelHealth" to ChannelFailoverRouter.getHealthSnapshot(),
                            "stateStore" to StateStore.stats(),
                            "config" to redactedCfg,
                            "logs" to ConfigRepository.logs.value.take(80)
                        )
                    )
                }
                uri == "/api/logs" && method == Method.GET -> {
                    val limit = (session.parms["limit"]?.toIntOrNull() ?: 30).coerceIn(1, 300)
                    jsonResp(mapOf("ok" to true, "logs" to ConfigRepository.logs.value.take(limit)))
                }

                // ---- Config Export / Import ----
                uri == "/api/config/export" && method == Method.GET -> {
                    val includeSecrets = session.parms["includeSecrets"].equals("true", ignoreCase = true)
                    val out = if (includeSecrets) {
                        ConfigRepository.exportJson(false)
                    } else {
                        gson.toJson(redactConfig(ConfigRepository.config.value))
                    }
                    newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", out)
                }
                uri == "/api/config/import" && method == Method.POST -> {
                    val body = readBodyUtf8(session)
                    val res = ConfigRepository.importJson(body)
                    jsonResp(mapOf("ok" to res.isSuccess, "error" to res.exceptionOrNull()?.message))
                }

                // ---- StateStore Control ----
                uri == "/api/state/clear" && method == Method.POST -> {
                    val raw = readBodyUtf8(session).trim()
                    val scope = if (raw.isNotEmpty()) {
                        runCatching { JsonParser.parseString(raw).asJsonObject.get("scope")?.asString }.getOrNull() ?: "test"
                    } else "test"
                    val cleared = if (scope.equals("all", ignoreCase = true)) {
                        StateStore.clearNamespace("agg:") + StateStore.clearTestNamespace()
                    } else {
                        StateStore.clearTestNamespace()
                    }
                    jsonResp(mapOf("ok" to true, "scope" to scope, "cleared" to cleared))
                }

                // ---- Flows CRUD & Multi-Step Regression Testing ----
                uri == "/api/flows/save" && method == Method.POST -> {
                    val body = readBodyUtf8(session)
                    val parsed = gson.fromJson(body, FlowPipeline::class.java)
                        ?: return jsonResp(mapOf("ok" to false, "error" to "无效的 Flow JSON"))
                    val normalizedNodes = (parsed.nodes ?: emptyList()).map { n ->
                        FlowNode(
                            id = n.id.takeIf { !it.isNullOrBlank() } ?: UUID.randomUUID().toString().take(8),
                            type = n.type,
                            label = n.label.takeIf { !it.isNullOrBlank() } ?: n.type.label,
                            bypassed = n.bypassed,
                            params = n.params ?: emptyMap()
                        )
                    }
                    val normalized = FlowPipeline(
                        id = parsed.id.takeIf { !it.isNullOrBlank() } ?: UUID.randomUUID().toString().take(8),
                        ruleOrder = parsed.ruleOrder,
                        continueOnMatch = parsed.continueOnMatch,
                        whisperSignatureApplied = parsed.whisperSignatureApplied,
                        verifiedOnce = parsed.verifiedOnce,
                        urgentBypassDnd = parsed.urgentBypassDnd,
                        name = parsed.name.takeIf { !it.isNullOrBlank() } ?: "未命名规则",
                        groupName = parsed.groupName.orEmpty().trim(),
                        freePipeline = parsed.freePipeline,
                        scheduleIntervalSeconds = (parsed.scheduleIntervalSeconds ?: 60).coerceIn(5, 86400),
                        enabled = parsed.enabled,
                        locked = parsed.locked,
                        sourceType = parsed.sourceType ?: SourceType.APP_NOTIFICATION,
                        extraSourceTypes = parsed.extraSourceTypes ?: emptyList(),
                        conditionLogic = parsed.conditionLogic?.ifBlank { "ALL" } ?: "ALL",
                        simFilter = parsed.simFilter.orEmpty(),
                        callEventTypes = parsed.callEventTypes ?: emptyList(),
                        screenWatch = parsed.screenWatch,
                        targetPackages = parsed.targetPackages ?: emptyList(),
                        fullTextNodeId = parsed.fullTextNodeId.takeIf { !it.isNullOrBlank() } ?: "com.tencent.wework:id/iud",
                        fullTextReturnMode = parsed.fullTextReturnMode?.ifBlank { "SMART" } ?: "SMART",
                        fullTextMaxRecent = parsed.fullTextMaxRecent ?: 3,
                        preFilterKeyword = parsed.preFilterKeyword ?: "",
                        nodes = normalizedNodes,
                        todayCount = parsed.todayCount,
                        lastCountDate = parsed.lastCountDate.orEmpty(),
                        lastTriggeredAt = parsed.lastTriggeredAt
                    )
                    // Validate FILTER_IP_CIDR masks immediately before saving
                    val invalidMasks = normalized.nodes
                        .filter { it.type == NodeType.FILTER_IP_CIDR }
                        .flatMap { IpCidrMatcher.validateRules(it.params["rules"].orEmpty()) }
                    if (invalidMasks.isNotEmpty()) {
                        return addCors(
                            newFixedLengthResponse(
                                Response.Status.BAD_REQUEST,
                                "application/json; charset=utf-8",
                                gson.toJson(mapOf("ok" to false, "error" to "IP/网段规则格式无效: ${invalidMasks.joinToString(", ")}"))
                            )
                        )
                    }
                    ConfigRepository.updateConfig { cfg ->
                        val exists = cfg.flows.any { it.id == normalized.id }
                        cfg.copy(flows = if (exists) cfg.flows.map { if (it.id == normalized.id) normalized else it } else cfg.flows + normalized)
                    }
                    jsonResp(mapOf("ok" to true, "id" to normalized.id, "flow" to normalized))
                }
                uri == "/api/flows/test" && method == Method.POST -> {
                    val obj = JsonParser.parseString(readBodyUtf8(session)).asJsonObject
                    val flowId = obj.get("flowId")?.asString.orEmpty()
                    val sample = obj.get("sample")?.asString.orEmpty()
                    val flow = ConfigRepository.config.value.flows.firstOrNull { it.id == flowId }
                        ?: return jsonResp(mapOf("ok" to false, "error" to "未找到流程: $flowId"))
                    val result = runBlocking {
                        DagExecutor.execute(
                            flow,
                            IncomingMessage(sourceType = flow.sourceType, title = sample.lines().firstOrNull().orEmpty(), body = sample),
                            dryRun = true
                        )
                    }
                    jsonResp(mapOf("ok" to true, "result" to result))
                }
                uri == "/api/flows/test-batch" && method == Method.POST -> {
                    val obj = JsonParser.parseString(readBodyUtf8(session)).asJsonObject
                    val flowId = obj.get("flowId")?.asString.orEmpty()
                    val clearBefore = obj.get("clearBefore")?.asBoolean ?: false
                    if (clearBefore) StateStore.clearTestNamespace()
                    val flow = ConfigRepository.config.value.flows.firstOrNull { it.id == flowId }
                        ?: return jsonResp(mapOf("ok" to false, "error" to "未找到流程: $flowId"))
                    val samplesArr = obj.getAsJsonArray("samples")
                        ?: return jsonResp(mapOf("ok" to false, "error" to "缺少 samples 数组"))
                    val results = mutableListOf<Map<String, Any>>()
                    runBlocking {
                        samplesArr.forEachIndexed { idx, el ->
                            val text = if (el.isJsonObject) el.asJsonObject.get("body")?.asString.orEmpty() else el.asString
                            val title = if (el.isJsonObject) {
                                el.asJsonObject.get("title")?.asString?.takeIf { it.isNotBlank() }
                                    ?: text.lines().firstOrNull().orEmpty()
                            } else text.lines().firstOrNull().orEmpty()
                            val res = DagExecutor.execute(
                                flow,
                                IncomingMessage(sourceType = flow.sourceType, title = title, body = text),
                                dryRun = true
                            )
                            val verdict = when {
                                res.traces.any { it.status == "ERROR" } -> "ERROR"
                                res.held -> "HOLD"
                                res.passed -> "PASS"
                                else -> "DROP"
                            }
                            results.add(
                                mapOf(
                                    "index" to idx,
                                    "verdict" to verdict,
                                    "passed" to res.passed,
                                    "held" to res.held,
                                    "finalTitle" to res.finalTitle,
                                    "finalBody" to res.finalBody,
                                    "sentChannels" to res.sentChannels,
                                    "traces" to res.traces
                                )
                            )
                        }
                    }
                    jsonResp(mapOf("ok" to true, "flowId" to flowId, "count" to results.size, "results" to results))
                }
                uri.startsWith("/api/flows/") && uri.endsWith("/toggle") && method == Method.POST -> {
                    val id = uri.removePrefix("/api/flows/").removeSuffix("/toggle")
                    val raw = readBodyUtf8(session).trim()
                    val explicit = if (raw.isNotEmpty()) {
                        runCatching { JsonParser.parseString(raw).asJsonObject.get("enabled")?.asBoolean }.getOrNull()
                    } else null
                    var finalState: Boolean? = null
                    ConfigRepository.updateConfig { cfg ->
                        cfg.copy(flows = cfg.flows.map { f ->
                            if (f.id == id) {
                                val next = explicit ?: !f.enabled
                                finalState = next
                                f.copy(enabled = next)
                            } else f
                        })
                    }
                    if (finalState == null) jsonResp(mapOf("ok" to false, "error" to "未找到流程: $id"))
                    else jsonResp(mapOf("ok" to true, "id" to id, "enabled" to finalState))
                }
                uri.startsWith("/api/flows/") && method == Method.DELETE -> {
                    val id = uri.removePrefix("/api/flows/")
                    val existed = ConfigRepository.config.value.flows.any { it.id == id }
                    if (!existed) jsonResp(mapOf("ok" to false, "error" to "未找到流程: $id"))
                    else {
                        ConfigRepository.updateConfig { cfg -> cfg.copy(flows = cfg.flows.filterNot { it.id == id }) }
                        jsonResp(mapOf("ok" to true, "deletedId" to id))
                    }
                }

                // ---- Channels CRUD, Sentinel Secret Preservation & Active Probe ----
                uri == "/api/channels/test" && method == Method.POST -> {
                    val incoming = gson.fromJson(readBodyUtf8(session), ChannelConfig::class.java)
                    val existing = ConfigRepository.config.value.channels.firstOrNull { it.id == incoming.id }
                    val merged = mergeChannelSecrets(incoming, existing)
                    val res = runBlocking { ChannelSender.send(merged, "彼信 Web 控制台测试", "通道「${merged.name}」连通正常！", allowEnqueueRetry = false) }
                    jsonResp(mapOf("ok" to res.isSuccess, "msg" to (res.getOrNull() ?: res.exceptionOrNull()?.message)))
                }
                uri == "/api/channels/save" && method == Method.POST -> {
                    val incoming = gson.fromJson(readBodyUtf8(session), ChannelConfig::class.java)
                    val existing = ConfigRepository.config.value.channels.firstOrNull { it.id == incoming.id }
                    val merged = mergeChannelSecrets(incoming, existing).let {
                        if (it.id.isBlank()) it.copy(id = UUID.randomUUID().toString().take(8)) else it
                    }
                    ConfigRepository.updateConfig { cfg ->
                        val exists = cfg.channels.any { it.id == merged.id }
                        cfg.copy(channels = if (exists) cfg.channels.map { if (it.id == merged.id) merged else it } else cfg.channels + merged)
                    }
                    jsonResp(mapOf("ok" to true, "id" to merged.id, "channel" to redactChannel(merged)))
                }
                uri.startsWith("/api/channels/") && uri.endsWith("/probe") && method == Method.POST -> {
                    val id = uri.removePrefix("/api/channels/").removeSuffix("/probe")
                    val raw = readBodyUtf8(session).trim()
                    val mode = if (raw.isNotEmpty()) {
                        runCatching { JsonParser.parseString(raw).asJsonObject.get("mode")?.asString }.getOrNull()
                    } else null
                    val res = runBlocking { ChannelFailoverRouter.probeNow(id, mode) }
                    jsonResp(
                        mapOf(
                            "ok" to res.isSuccess,
                            "channelId" to id,
                            "msg" to (res.getOrNull() ?: res.exceptionOrNull()?.message),
                            "health" to ChannelFailoverRouter.getHealthSnapshot()[id]
                        )
                    )
                }
                uri.startsWith("/api/channels/") && method == Method.DELETE -> {
                    val id = uri.removePrefix("/api/channels/")
                    val inUse = ConfigRepository.config.value.flows.any { f ->
                        f.nodes.any { n ->
                            n.type == NodeType.OUTPUT_CHANNEL && (
                                n.params["channelIds"].orEmpty().contains(id) ||
                                    n.params["primaryChannelId"] == id ||
                                    n.params["standbyChannelIds"].orEmpty().contains(id)
                                )
                        }
                    }
                    if (inUse) {
                        jsonResp(mapOf("ok" to false, "error" to "通道正被规则卡片引用，无法直接删除"))
                    } else {
                        ConfigRepository.updateConfig { cfg -> cfg.copy(channels = cfg.channels.filterNot { it.id == id }) }
                        jsonResp(mapOf("ok" to true, "deletedId" to id))
                    }
                }

                // ---- Watchdog & TargetAppKeepAlive ----
                uri == "/api/watchdog/save" && method == Method.POST -> {
                    val wd = gson.fromJson(readBodyUtf8(session), WatchdogConfig::class.java)
                    ConfigRepository.updateConfig { cfg ->
                        cfg.copy(watchdog = wd.copy(targetKeepAlive = wd.targetKeepAlive ?: cfg.watchdog.safeTargetKeepAlive()))
                    }
                    jsonResp(mapOf("ok" to true, "watchdog" to ConfigRepository.config.value.watchdog))
                }

                // ---- Keywords, WoL, DSL, Scripts ----
                uri == "/api/keywords/save" && method == Method.POST -> {
                    val kw = gson.fromJson(readBodyUtf8(session), KeywordTag::class.java)
                    ConfigRepository.updateConfig { cfg ->
                        cfg.copy(keywords = cfg.keywords.filterNot { it.id == kw.id } + kw)
                    }
                    jsonResp(mapOf("ok" to true))
                }
                uri == "/api/wol/scan" && method == Method.GET -> {
                    val devices = runBlocking { com.afarmessage.app.service.LanScanner.scanSubnet() }
                    jsonResp(mapOf("ok" to true, "devices" to devices))
                }
                uri == "/api/wol/wake" && method == Method.POST -> {
                    val obj = JsonParser.parseString(readBodyUtf8(session)).asJsonObject
                    val mac = obj.get("mac")?.asString.orEmpty()
                    val bcast = obj.get("broadcastIp")?.asString ?: "255.255.255.255"
                    val hostIp = obj.get("hostIp")?.asString.orEmpty()
                    val res = runBlocking { com.afarmessage.app.service.WolService.wake(mac, bcast, 9) }
                    val online = if (res.isSuccess && hostIp.isNotBlank()) runBlocking { com.afarmessage.app.service.WolService.pingHost(hostIp) } else false
                    jsonResp(mapOf("ok" to res.isSuccess, "msg" to (res.getOrNull() ?: res.exceptionOrNull()?.message), "online" to online))
                }
                uri == "/api/wol/save" && method == Method.POST -> {
                    val dev = gson.fromJson(readBodyUtf8(session), WolDevice::class.java)
                    ConfigRepository.updateConfig { cfg ->
                        cfg.copy(wolDevices = cfg.wolDevices.filterNot { it.id == dev.id } + dev)
                    }
                    jsonResp(mapOf("ok" to true))
                }
                uri == "/api/dsl/export" && method == Method.GET -> {
                    val flowId = session.parms["flowId"]
                    val flow = ConfigRepository.config.value.flows.firstOrNull { it.id == flowId }
                        ?: ConfigRepository.config.value.flows.firstOrNull()
                    val dsl = flow?.let { PipelineDsl.export(it) }.orEmpty()
                    jsonResp(mapOf("ok" to (flow != null), "dsl" to dsl))
                }
                uri == "/api/dsl/import" && method == Method.POST -> {
                    val json = JsonParser.parseString(readBodyUtf8(session)).asJsonObject
                    val dsl = json.get("dsl")?.asString.orEmpty()
                    val replaceId = json.get("flowId")?.asString?.takeIf { it.isNotBlank() }
                    val res = PipelineDsl.import(dsl, replaceId)
                    if (res.isSuccess) {
                        val imported = res.getOrThrow()
                        ConfigRepository.updateConfig { cfg ->
                            val exists = cfg.flows.any { it.id == imported.id }
                            val updatedFlows = if (exists) cfg.flows.map { if (it.id == imported.id) imported else it } else cfg.flows + imported
                            cfg.copy(flows = updatedFlows)
                        }
                    }
                    jsonResp(mapOf("ok" to res.isSuccess, "flow" to res.getOrNull(), "error" to res.exceptionOrNull()?.message))
                }
                uri == "/api/scripts/run" && method == Method.POST -> {
                    val obj = JsonParser.parseString(readBodyUtf8(session)).asJsonObject
                    val script = obj.get("script")?.asString.orEmpty()
                    val res = RhinoJsEngine.runScript(script, "", "Web控制台试跑", dryRun = true)
                    jsonResp(mapOf("ok" to res.success, "logs" to res.logs, "output" to res.output, "error" to res.error))
                }
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "application/json; charset=utf-8", gson.toJson(mapOf("ok" to false, "error" to "404 Not Found: $uri")))
            }
            addCors(resp)
        } catch (e: Throwable) {
            addCors(jsonResp(mapOf("ok" to false, "error" to (e.message ?: e.toString()))))
        }
    }

    private fun verifyBearerToken(session: IHTTPSession): Boolean {
        val expected = ConfigRepository.config.value.lanApiToken.orEmpty().trim()
        if (expected.isBlank()) return true
        val authHeader = session.headers["authorization"] ?: session.headers["Authorization"] ?: ""
        val bearer = authHeader.removePrefix("Bearer ").removePrefix("bearer ").trim()
        if (bearer == expected) return true
        val queryToken = session.parms["token"].orEmpty().trim()
        return queryToken == expected
    }

    /** Forced UTF-8 raw byte reading — fixes NanoHTTPD ISO-8859-1 mojibake on Chinese JSON POST bodies. */
    private fun readBodyUtf8(session: IHTTPSession): String {
        val len = (session.headers["content-length"] ?: session.headers["Content-Length"])?.toIntOrNull() ?: 0
        if (len > 0) {
            val input = session.inputStream
            val out = ByteArrayOutputStream(len)
            val buf = ByteArray(4096)
            var remaining = len
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }
        val map = HashMap<String, String>()
        session.parseBody(map)
        return map["postData"].orEmpty()
    }

    private fun redactConfig(cfg: AppConfig): AppConfig {
        return cfg.copy(
            lanApiToken = "***",
            globalProxy = cfg.globalProxy?.let { p ->
                if (p.password.isNotBlank()) p.copy(password = "***") else p
            },
            channels = cfg.channels.map { redactChannel(it) }
        )
    }

    private fun redactChannel(ch: ChannelConfig): ChannelConfig {
        val cleanSettings = ch.settings.mapValues { (k, v) ->
            when {
                v.isBlank() -> v
                k.equals("password", true) || k.equals("token", true) || k.equals("secret", true) || k.equals("headerValue", true) -> "***"
                ch.type == ChannelType.BARK && k.equals("url", true) -> redactBarkUrl(v)
                else -> v
            }
        }
        val cleanProxy = ch.customProxy?.let { p ->
            if (p.password.isNotBlank()) p.copy(password = "***") else p
        }
        return ch.copy(settings = cleanSettings, customProxy = cleanProxy)
    }

    private fun redactBarkUrl(url: String): String {
        return runCatching {
            val uri = java.net.URI(url.trim())
            if (uri.scheme != null && uri.authority != null) {
                "${uri.scheme}://${uri.authority}/***/"
            } else "***"
        }.getOrDefault("***")
    }

    /** Preserve existing secrets when API client sends sentinel "***" or redacted Bark URL. */
    private fun mergeChannelSecrets(incoming: ChannelConfig, existing: ChannelConfig?): ChannelConfig {
        if (existing == null) return incoming
        val mergedSettings = existing.settings.toMutableMap()
        for ((k, v) in incoming.settings) {
            val isRedacted = v == "***" || (incoming.type == ChannelType.BARK && k.equals("url", true) && v.contains("/***"))
            if (!isRedacted) {
                mergedSettings[k] = v
            }
        }
        val mergedProxy = if (incoming.customProxy != null && incoming.customProxy.password == "***" && existing.customProxy != null) {
            incoming.customProxy.copy(password = existing.customProxy.password)
        } else incoming.customProxy
        return incoming.copy(settings = mergedSettings, customProxy = mergedProxy)
    }

    private fun buildSchemaPayload(): Map<String, Any> = mapOf(
        "ok" to true,
        "schemaVersion" to "2.0.0",
        "auth" to "Authorization: Bearer <lanApiToken>",
        "sourceTypes" to SourceType.values().map { mapOf("name" to it.name, "label" to it.label) },
        "channelTypes" to ChannelType.values().map { mapOf("name" to it.name, "label" to it.label) },
        "nodeTypes" to listOf(
            mapOf("type" to "FILTER_TAGS", "category" to "过滤", "params" to mapOf("matchAction" to "PARTIAL|EXACT|NOT|IGNORE", "expr" to "逗号分隔关键词/通配符/正则")),
            mapOf("type" to "FILTER_LOGIC", "category" to "过滤", "params" to mapOf("mustA" to "主条件A", "mode" to "OR|AND", "condB" to "条件B", "condC" to "条件C")),
            mapOf("type" to "FILTER_REGEX", "category" to "过滤", "params" to mapOf("pattern" to "正则表达式", "invert" to "true|false")),
            mapOf("type" to "FILTER_IP_CIDR", "category" to "过滤", "params" to mapOf(
                "rules" to "多行IP/CIDR/区间(支持/0~/32与IPv6)",
                "matchAction" to "INCLUDE|EXCLUDE",
                "extractRegex" to "可选提取正则，留空扫描全文",
                "matchSubnetOverlap" to "true|false"
            ), "injectedVars" to listOf("matched_ips", "matched_cidrs")),
            mapOf("type" to "FILTER_TIME_WINDOW", "category" to "过滤", "params" to mapOf("mode" to "ALLOW|BLOCK", "start" to "08:00", "end" to "22:00", "days" to "1,2,3,4,5")),
            mapOf("type" to "FILTER_DEDUP", "category" to "过滤", "params" to mapOf("field" to "可选字段正则", "windowMinutes" to "3")),
            mapOf("type" to "AGGREGATE_CORRELATE", "category" to "聚合", "params" to mapOf(
                "groupKeyRegex" to "分组键正则(第1捕获组)",
                "groupKeyWhitelist" to "可选白名单(多行或|分隔)",
                "whitelistMode" to "AUTO|CIDR",
                "dimensionRegex" to "来源维度正则",
                "valueRegex" to "观测值正则",
                "windowSeconds" to "180",
                "triggerMode" to "VALUE_DIFF|MIN_SOURCES|VALUE_CHANGE|PAIR_TIMEOUT",
                "targetValue" to "目标值(如 1)",
                "minSources" to "2",
                "emitPolicy" to "MATCH_VALUE|LATEST|MERGE_SUMMARY",
                "emitOncePerWindow" to "true|false"
            ), "injectedVars" to listOf("agg_key", "agg_summary", "agg_count", "agg_dims")),
            mapOf("type" to "TEXT_INSERT", "category" to "加工", "params" to mapOf("position" to "start|after|end", "anchor" to "锚点词", "content" to "插入内容")),
            mapOf("type" to "TEXT_REGEX_EXTRACT", "category" to "加工", "params" to mapOf("pattern" to "正则", "name" to "变量名", "group" to "1")),
            mapOf("type" to "TEXT_REGEX_REPLACE", "category" to "加工", "params" to mapOf("pattern" to "正则", "replace" to "替换为")),
            mapOf("type" to "FORMAT_TEMPLATE", "category" to "排版", "params" to mapOf("title" to "标题模板", "body" to "正文模板")),
            mapOf("type" to "JS_PROCESS", "category" to "脚本", "params" to mapOf("script" to "Rhino JS (可返回 __DROP__ 或 __HOLD__; 内置 kvGet/kvSet/kvDelete/ipInCidr/extractIps)")),
            mapOf("type" to "ACTION_DELAY", "category" to "动作", "params" to mapOf("seconds" to "1..3600")),
            mapOf("type" to "ACTION_WOL", "category" to "动作", "params" to mapOf("wolDeviceId" to "设备ID", "mac" to "MAC", "broadcastIp" to "广播IP", "port" to "9")),
            mapOf("type" to "ACTION_DISCARD", "category" to "动作", "params" to mapOf("silentLog" to "true|false")),
            mapOf("type" to "OUTPUT_CHANNEL", "category" to "输出", "params" to mapOf(
                "dispatchMode" to "BROADCAST|ACTIVE_STANDBY",
                "channelIds" to "BROADCAST模式通道ID列表",
                "primaryChannelId" to "ACTIVE_STANDBY主用通道ID",
                "standbyChannelIds" to "ACTIVE_STANDBY备用通道ID列表(逗号分隔)",
                "failoverNotice" to "true|false",
                "probeIntervalSeconds" to "60",
                "probeMode" to "LIGHT_PING|REAL_TEST_MSG",
                "recoverSuccessThreshold" to "1",
                "notifyOnRecover" to "true|false",
                "includeBattery" to "true|false",
                "includeSignal" to "true|false"
            ))
        ),
        "watchdogConfig" to mapOf(
            "targetKeepAlive" to mapOf(
                "enabled" to "Boolean",
                "targetPackages" to "List<String>",
                "checkIntervalSeconds" to "Int (30..60)",
                "forceBackgroundIfForeground" to "Boolean",
                "recoverOnFreezeOrCrash" to "Boolean",
                "userIdleGraceSeconds" to "Int (default 20)"
            )
        )
    )

    private fun addCors(resp: Response): Response {
        resp.addHeader("Access-Control-Allow-Origin", "*")
        resp.addHeader("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS")
        resp.addHeader("Access-Control-Allow-Headers", "Authorization, Content-Type")
        return resp
    }

    private fun jsonResp(data: Any): Response =
        newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", gson.toJson(data))

    companion object {
        @Volatile
        private var server: LanWebServer? = null

        fun isRunning(): Boolean = server?.isAlive == true

        fun start(context: Context, port: Int): Boolean {
            stop()
            return runCatching {
                val s = LanWebServer(context.applicationContext, port)
                s.start(SOCKET_READ_TIMEOUT, false)
                server = s
                true
            }.getOrDefault(false)
        }

        fun stop() {
            runCatching { server?.stop() }
            server = null
        }

        fun getLocalIp(): String {
            runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                while (interfaces.hasMoreElements()) {
                    val nif = interfaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress ?: "127.0.0.1"
                        }
                    }
                }
            }
            return "127.0.0.1"
        }
    }
}
