package com.afarmessage.app.web

import android.content.Context
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.engine.ChannelSender
import com.afarmessage.app.engine.DagExecutor
import com.afarmessage.app.engine.PipelineDsl
import com.afarmessage.app.engine.RhinoJsEngine
import com.afarmessage.app.model.*
import com.afarmessage.app.service.DeviceTelemetry
import com.afarmessage.app.service.PermissionChecker
import com.google.gson.Gson
import com.google.gson.JsonParser
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import java.net.Inet4Address
import java.net.NetworkInterface

class LanWebServer(private val context: Context, port: Int) : NanoHTTPD(port) {

    private val gson = Gson()

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri ?: "/"
        val method = session.method

        return try {
            when {
                uri == "/" || uri == "/index.html" -> {
                    val html = context.assets.open("web/index.html").bufferedReader().use { it.readText() }
                    newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
                }
                uri == "/api/status" && method == Method.GET -> {
                    val perms = PermissionChecker.inspectAll(context)
                    val tel = DeviceTelemetry.capture(context)
                    jsonResp(mapOf("ok" to true, "telemetry" to tel, "permissions" to perms, "config" to ConfigRepository.config.value, "logs" to ConfigRepository.logs.value.take(80)))
                }
                uri == "/api/channels/test" && method == Method.POST -> {
                    val ch = gson.fromJson(readBody(session), ChannelConfig::class.java)
                    val res = runBlocking { ChannelSender.send(ch, "彼信 Web 控制台测试", "通道「${ch.name}」连通正常！") }
                    jsonResp(mapOf("ok" to res.isSuccess, "msg" to (res.getOrNull() ?: res.exceptionOrNull()?.message)))
                }
                uri == "/api/channels/save" && method == Method.POST -> {
                    val ch = gson.fromJson(readBody(session), ChannelConfig::class.java)
                    ConfigRepository.updateConfig { cfg ->
                        val exists = cfg.channels.any { it.id == ch.id }
                        cfg.copy(channels = if (exists) cfg.channels.map { if (it.id == ch.id) ch else it } else cfg.channels + ch)
                    }
                    jsonResp(mapOf("ok" to true))
                }
                uri == "/api/keywords/save" && method == Method.POST -> {
                    val kw = gson.fromJson(readBody(session), KeywordTag::class.java)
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
                    val obj = JsonParser.parseString(readBody(session)).asJsonObject
                    val mac = obj.get("mac")?.asString.orEmpty()
                    val bcast = obj.get("broadcastIp")?.asString ?: "255.255.255.255"
                    val hostIp = obj.get("hostIp")?.asString.orEmpty()
                    val res = runBlocking { com.afarmessage.app.service.WolService.wake(mac, bcast, 9) }
                    val online = if (res.isSuccess && hostIp.isNotBlank()) runBlocking { com.afarmessage.app.service.WolService.pingHost(hostIp) } else false
                    jsonResp(mapOf("ok" to res.isSuccess, "msg" to (res.getOrNull() ?: res.exceptionOrNull()?.message), "online" to online))
                }
                uri == "/api/wol/save" && method == Method.POST -> {
                    val dev = gson.fromJson(readBody(session), WolDevice::class.java)
                    ConfigRepository.updateConfig { cfg ->
                        cfg.copy(wolDevices = cfg.wolDevices.filterNot { it.id == dev.id } + dev)
                    }
                    jsonResp(mapOf("ok" to true))
                }
                uri == "/api/config/export" && method == Method.GET -> {
                    newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", ConfigRepository.exportJson(false))
                }
                uri == "/api/config/import" && method == Method.POST -> {
                    val body = readBody(session)
                    val res = ConfigRepository.importJson(body)
                    jsonResp(mapOf("ok" to res.isSuccess, "error" to res.exceptionOrNull()?.message))
                }
                uri == "/api/dsl/export" && method == Method.GET -> {
                    val flowId = session.parms["flowId"]
                    val flow = ConfigRepository.config.value.flows.firstOrNull { it.id == flowId }
                        ?: ConfigRepository.config.value.flows.firstOrNull()
                    val dsl = flow?.let { PipelineDsl.export(it) }.orEmpty()
                    jsonResp(mapOf("ok" to (flow != null), "dsl" to dsl))
                }
                uri == "/api/dsl/import" && method == Method.POST -> {
                    val json = JsonParser.parseString(readBody(session)).asJsonObject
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
                uri == "/api/flows/save" && method == Method.POST -> {
                    val flow = gson.fromJson(readBody(session), FlowPipeline::class.java)
                    ConfigRepository.updateConfig { cfg ->
                        val exists = cfg.flows.any { it.id == flow.id }
                        cfg.copy(flows = if (exists) cfg.flows.map { if (it.id == flow.id) flow else it } else cfg.flows + flow)
                    }
                    jsonResp(mapOf("ok" to true))
                }
                uri == "/api/flows/test" && method == Method.POST -> {
                    val obj = JsonParser.parseString(readBody(session)).asJsonObject
                    val flowId = obj.get("flowId")?.asString.orEmpty()
                    val sample = obj.get("sample")?.asString.orEmpty()
                    val flow = ConfigRepository.config.value.flows.firstOrNull { it.id == flowId }
                        ?: return jsonResp(mapOf("ok" to false, "error" to "未找到流程"))
                    val result = runBlocking {
                        DagExecutor.execute(
                            flow,
                            IncomingMessage(sourceType = flow.sourceType, title = sample.lines().firstOrNull().orEmpty(), body = sample),
                            dryRun = true
                        )
                    }
                    jsonResp(mapOf("ok" to true, "result" to result))
                }
                uri == "/api/scripts/run" && method == Method.POST -> {
                    val obj = JsonParser.parseString(readBody(session)).asJsonObject
                    val script = obj.get("script")?.asString.orEmpty()
                    val res = RhinoJsEngine.runScript(script, "", "Web控制台试跑")
                    jsonResp(mapOf("ok" to res.success, "logs" to res.logs, "output" to res.output, "error" to res.error))
                }
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "404 Not Found")
            }
        } catch (e: Throwable) {
            jsonResp(mapOf("ok" to false, "error" to (e.message ?: e.toString())))
        }
    }

    private fun readBody(session: IHTTPSession): String {
        val map = HashMap<String, String>()
        session.parseBody(map)
        return map["postData"].orEmpty()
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
