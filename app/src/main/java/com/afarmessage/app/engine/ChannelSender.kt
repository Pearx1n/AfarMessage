package com.afarmessage.app.engine

import android.util.Base64
import com.afarmessage.app.model.ChannelConfig
import com.afarmessage.app.model.ChannelType
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.Properties
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.mail.Authenticator
import javax.mail.Message
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage

object ChannelSender {
    private val gson = Gson()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val proxyClientCache = java.util.concurrent.ConcurrentHashMap<String, OkHttpClient>()

    private fun resolveClient(channel: ChannelConfig): OkHttpClient {
        val mode = channel.safeProxyMode().uppercase()
        if (mode == "DIRECT") return httpClient
        val cfg = if (mode == "CUSTOM") channel.customProxy else com.afarmessage.app.data.ConfigRepository.config.value.globalProxy
        if (cfg == null || (!cfg.enabled && mode != "CUSTOM") || cfg.host.isBlank() || cfg.port !in 1..65535) return httpClient
        val cacheKey = "${cfg.type}:${cfg.host}:${cfg.port}:${cfg.username}:${cfg.password}"
        return proxyClientCache.getOrPut(cacheKey) {
            val proxyType = if (cfg.type.equals("SOCKS5", true)) java.net.Proxy.Type.SOCKS else java.net.Proxy.Type.HTTP
            val proxy = java.net.Proxy(proxyType, java.net.InetSocketAddress(cfg.host.trim(), cfg.port))
            val builder = httpClient.newBuilder().proxy(proxy)
            if (cfg.username.isNotBlank()) {
                val cred = okhttp3.Credentials.basic(cfg.username, cfg.password)
                builder.proxyAuthenticator { _, response ->
                    response.request.newBuilder().header("Proxy-Authorization", cred).build()
                }
            }
            builder.build()
        }
    }

    suspend fun send(
        channel: ChannelConfig,
        title: String,
        body: String,
        allowEnqueueRetry: Boolean = true
    ): Result<String> = withContext(Dispatchers.IO) {
        val client = resolveClient(channel)
        val sent = runCatching {
            when (channel.type) {
                ChannelType.BARK -> sendBark(client, channel.settings, title, body)
                ChannelType.SMTP -> sendSmtp(channel.settings, title, body)
                ChannelType.DINGTALK -> sendDingTalk(client, channel.settings, title, body)
                ChannelType.FEISHU -> sendFeishu(client, channel.settings, title, body)
                ChannelType.WECOM_BOT -> sendWeComBot(client, channel.settings, title, body)
                ChannelType.TELEGRAM -> sendTelegram(client, channel.settings, title, body)
                ChannelType.PUSHPLUS -> sendPushPlus(client, channel.settings, title, body)
                ChannelType.SERVERCHAN -> sendServerChan(client, channel.settings, title, body)
                ChannelType.NTFY -> sendNtfy(client, channel.settings, title, body)
                ChannelType.GOTIFY -> sendGotify(client, channel.settings, title, body)
                ChannelType.WEBHOOK -> sendWebhook(client, channel.settings, title, body)
            }
        }
        if (sent.isSuccess) {
            com.afarmessage.app.data.ConfigRepository.emitCardPulse(channel.id)
            com.afarmessage.app.data.ConfigRepository.updateConfig { cfg ->
                val next = cfg.channelSendCounts.toMutableMap()
                next[channel.id] = (next[channel.id] ?: 0) + 1
                cfg.copy(channelSendCounts = next)
            }
        } else if (allowEnqueueRetry) {
            val err = sent.exceptionOrNull()
            val msg = err?.message.orEmpty()
            val retryable = err is java.io.IOException ||
                msg.contains("HTTP 5", ignoreCase = true) ||
                msg.contains("timeout", ignoreCase = true) ||
                msg.contains("UnknownHost", ignoreCase = true) ||
                msg.contains("Connect", ignoreCase = true)
            if (retryable) {
                com.afarmessage.app.data.ConfigRepository.enqueueRetry(channel.id, channel.name, title, body, msg)
            }
        }
        sent
    }

    private fun postJson(client: OkHttpClient, url: String, payload: Any, headers: Map<String, String> = emptyMap()): String {
        val bodyStr = gson.toJson(payload)
        val reqBuilder = Request.Builder()
            .url(url)
            .post(bodyStr.toRequestBody(jsonMedia))
        headers.forEach { (k, v) -> reqBuilder.addHeader(k, v) }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: ${respBody.take(200)}")
            }
            return respBody.ifBlank { "HTTP ${resp.code} OK" }
        }
    }

    private fun sendBark(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        val rawUrl = s["url"]?.trim().orEmpty()
        require(rawUrl.isNotBlank()) { "Bark 推送地址未配置" }
        val url = rawUrl.trimEnd('/') + "/"
        val payload = linkedMapOf<String, Any>(
            "title" to title,
            "body" to body,
            "group" to (s["group"]?.ifBlank { "彼信" } ?: "彼信"),
            "level" to (s["level"]?.ifBlank { "timeSensitive" } ?: "timeSensitive")
        )
        s["sound"]?.takeIf { it.isNotBlank() }?.let { payload["sound"] = it }
        return postJson(client, url, payload)
    }

    private fun sendSmtp(s: Map<String, String>, title: String, body: String): String {
        val host = s["host"]?.trim().orEmpty().ifBlank { "smtp.163.com" }
        val port = s["port"]?.trim().orEmpty().ifBlank { "465" }
        val user = s["username"]?.trim().orEmpty()
        val pass = s["password"]?.trim().orEmpty()
        val toRaw = s["to"]?.trim().orEmpty()
        val useSsl = (s["ssl"] ?: "true").equals("true", ignoreCase = true)
        require(user.isNotBlank() && pass.isNotBlank() && toRaw.isNotBlank()) { "SMTP 发件账号/授权码/收件人未配置完整" }
        val recipients = toRaw.split(Regex("""[,;，；\s]+"""))
            .map { it.trim() }
            .filter { it.contains("@") }
            .distinct()
        require(recipients.isNotEmpty()) { "请至少填写 1 个有效收件人邮箱（多个可用逗号、分号或换行分隔）" }

        val subjectTpl = s["subject"]?.trim().orEmpty()
        val line1 = body.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty().ifBlank { title }
        val finalSubject = if (subjectTpl.isNotBlank()) {
            subjectTpl.replace("{{TITLE}}", title).replace("{{line1}}", line1)
        } else title

        val props = Properties().apply {
            put("mail.smtp.host", host)
            put("mail.smtp.port", port)
            put("mail.smtp.auth", "true")
            put("mail.smtp.connectiontimeout", "15000")
            put("mail.smtp.timeout", "15000")
            if (useSsl) {
                put("mail.smtp.ssl.enable", "true")
                put("mail.smtp.ssl.protocols", "TLSv1.2")
                put("mail.smtp.socketFactory.port", port)
                put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory")
            } else {
                put("mail.smtp.starttls.enable", "true")
                put("mail.smtp.ssl.protocols", "TLSv1.2")
            }
        }

        val session = Session.getInstance(props, object : Authenticator() {
            override fun getPasswordAuthentication() = PasswordAuthentication(user, pass)
        })
        val addresses = recipients.map { InternetAddress(it) }.toTypedArray()
        val msg = MimeMessage(session).apply {
            setFrom(InternetAddress(user, s["nickname"]?.ifBlank { "彼信" } ?: "彼信", "UTF-8"))
            setRecipients(Message.RecipientType.TO, addresses)
            setSubject(finalSubject, "UTF-8")
            setText(body, "UTF-8")
        }
        Transport.send(msg)
        return "SMTP 邮件已发送至 ${recipients.size} 个收件人"
    }

    private fun sendDingTalk(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        var url = s["webhook"]?.trim().orEmpty()
        require(url.isNotBlank()) { "钉钉 Webhook 未配置" }
        val secret = s["secret"]?.trim().orEmpty()
        if (secret.isNotBlank()) {
            val ts = System.currentTimeMillis()
            val stringToSign = "$ts\n$secret"
            val mac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            }
            val sign = URLEncoder.encode(Base64.encodeToString(mac.doFinal(stringToSign.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP), "UTF-8")
            url += if (url.contains("?")) "&timestamp=$ts&sign=$sign" else "?timestamp=$ts&sign=$sign"
        }
        val payload = mapOf(
            "msgtype" to "markdown",
            "markdown" to mapOf("title" to title, "text" to "### $title\n\n$body")
        )
        return postJson(client, url, payload)
    }

    private fun sendFeishu(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        val url = s["webhook"]?.trim().orEmpty()
        require(url.isNotBlank()) { "飞书 Webhook 未配置" }
        val payload = linkedMapOf<String, Any>(
            "msg_type" to "text",
            "content" to mapOf("text" to "$title\n$body")
        )
        val secret = s["secret"]?.trim().orEmpty()
        if (secret.isNotBlank()) {
            val ts = (System.currentTimeMillis() / 1000).toString()
            val key = "$ts\n$secret"
            val mac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            }
            payload["timestamp"] = ts
            payload["sign"] = Base64.encodeToString(mac.doFinal(ByteArray(0)), Base64.NO_WRAP)
        }
        return postJson(client, url, payload)
    }

    private fun sendWeComBot(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        val url = s["webhook"]?.trim().orEmpty()
        require(url.isNotBlank()) { "企业微信机器人 Webhook 未配置" }
        val payload = mapOf(
            "msgtype" to "markdown",
            "markdown" to mapOf("content" to "**$title**\n$body")
        )
        return postJson(client, url, payload)
    }

    private fun sendTelegram(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        val token = s["token"]?.trim().orEmpty()
        val chatId = s["chatId"]?.trim().orEmpty()
        val apiBase = s["apiBase"]?.trim().orEmpty().ifBlank { "https://api.telegram.org" }.trimEnd('/')
        require(token.isNotBlank() && chatId.isNotBlank()) { "Telegram Bot Token 或 Chat ID 未配置" }
        val payload = mapOf("chat_id" to chatId, "text" to "$title\n\n$body")
        return postJson(client, "$apiBase/bot$token/sendMessage", payload)
    }

    private fun sendPushPlus(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        val token = s["token"]?.trim().orEmpty()
        require(token.isNotBlank()) { "PushPlus Token 未配置" }
        return postJson(client, "https://www.pushplus.plus/send", mapOf("token" to token, "title" to title, "content" to body, "template" to "txt"))
    }

    private fun sendServerChan(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        val key = s["sendKey"]?.trim().orEmpty()
        require(key.isNotBlank()) { "Server酱 SendKey 未配置" }
        return postJson(client, "https://sctapi.ftqq.com/$key.send", mapOf("title" to title, "desp" to body))
    }

    private fun sendNtfy(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        val server = s["url"]?.trim().orEmpty().ifBlank { "https://ntfy.sh" }.trimEnd('/')
        val topic = s["topic"]?.trim().orEmpty()
        require(topic.isNotBlank()) { "ntfy Topic 未配置" }
        val reqBuilder = Request.Builder()
            .url("$server/$topic")
            .post(body.toRequestBody("text/plain; charset=utf-8".toMediaType()))
            .header("Title", title.replace("\n", " "))
        s["priority"]?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("Priority", it) }
        s["tags"]?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("Tags", it) }
        s["clickUrl"]?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("Click", it) }
        val token = s["token"]?.trim().orEmpty()
        val user = s["username"]?.trim().orEmpty()
        val pass = s["password"]?.trim().orEmpty()
        when {
            token.isNotBlank() -> reqBuilder.header("Authorization", "Bearer $token")
            user.isNotBlank() -> reqBuilder.header("Authorization", okhttp3.Credentials.basic(user, pass))
        }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("ntfy HTTP ${resp.code}: ${respBody.take(180)}")
            return "ntfy 已送达 $topic"
        }
    }

    private fun sendGotify(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        val server = s["url"]?.trim().orEmpty().trimEnd('/')
        val token = s["token"]?.trim().orEmpty()
        require(server.isNotBlank() && token.isNotBlank()) { "Gotify 服务器地址或 Token 未配置" }
        val priority = s["priority"]?.toIntOrNull() ?: 5
        val payload = mapOf("title" to title, "message" to body, "priority" to priority)
        return postJson(client, "$server/message?token=$token", payload)
    }

    private fun sendWebhook(client: OkHttpClient, s: Map<String, String>, title: String, body: String): String {
        val url = s["url"]?.trim().orEmpty()
        require(url.isNotBlank()) { "自定义 Webhook 地址未配置" }
        val headers = mutableMapOf<String, String>()
        s["headerKey"]?.takeIf { it.isNotBlank() }?.let { k ->
            headers[k] = s["headerValue"].orEmpty()
        }
        return postJson(client, url, mapOf("title" to title, "content" to body, "timestamp" to System.currentTimeMillis()), headers)
    }

    /**
     * Silent connectivity probe (LIGHT_PING) or active test send (REAL_TEST_MSG)
     * used by ChannelFailoverRouter background recovery & /api/channels/{id}/probe.
     */
    suspend fun probe(channel: ChannelConfig, mode: String = "LIGHT_PING"): Result<String> = withContext(Dispatchers.IO) {
        if (mode.equals("REAL_TEST_MSG", ignoreCase = true)) {
            return@withContext send(channel, "彼信通道探活", "主用通道「${channel.name}」连通性探活测试", allowEnqueueRetry = false)
        }
        val client = resolveClient(channel)
        val s = channel.settings
        runCatching {
            when (channel.type) {
                ChannelType.BARK -> {
                    val raw = s["url"]?.trim().orEmpty()
                    require(raw.isNotBlank()) { "Bark URL 未配置" }
                    val uri = java.net.URI(raw)
                    val base = "${uri.scheme}://${uri.authority}"
                    val req = Request.Builder().url("$base/ping").get().build()
                    client.newCall(req).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) throw IllegalStateException("Bark ping HTTP ${resp.code}")
                        "Bark /ping OK (${text.take(40).ifBlank { "200" }})"
                    }
                }
                ChannelType.SMTP -> {
                    val host = s["host"]?.trim().orEmpty().ifBlank { "smtp.163.com" }
                    val port = s["port"]?.trim().orEmpty().ifBlank { "465" }
                    val user = s["username"]?.trim().orEmpty()
                    val pass = s["password"]?.trim().orEmpty()
                    val useSsl = (s["ssl"] ?: "true").equals("true", ignoreCase = true)
                    require(user.isNotBlank() && pass.isNotBlank()) { "SMTP 凭据未配置" }
                    val props = Properties().apply {
                        put("mail.smtp.host", host)
                        put("mail.smtp.port", port)
                        put("mail.smtp.auth", "true")
                        put("mail.smtp.connectiontimeout", "10000")
                        put("mail.smtp.timeout", "10000")
                        if (useSsl) {
                            put("mail.smtp.ssl.enable", "true")
                            put("mail.smtp.ssl.protocols", "TLSv1.2")
                            put("mail.smtp.socketFactory.port", port)
                            put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory")
                        } else {
                            put("mail.smtp.starttls.enable", "true")
                        }
                    }
                    val session = Session.getInstance(props)
                    val transport = session.getTransport("smtp")
                    transport.connect(host, port.toIntOrNull() ?: 465, user, pass)
                    transport.close()
                    "SMTP EHLO+AUTH OK ($host:$port)"
                }
                ChannelType.TELEGRAM -> {
                    val token = s["token"]?.trim().orEmpty()
                    require(token.isNotBlank()) { "Telegram Token 未配置" }
                    val apiBase = s["apiBase"]?.trim().orEmpty().ifBlank { "https://api.telegram.org" }.trimEnd('/')
                    val req = Request.Builder().url("$apiBase/bot$token/getMe").get().build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IllegalStateException("TG getMe HTTP ${resp.code}")
                        "Telegram getMe OK"
                    }
                }
                ChannelType.NTFY -> {
                    val server = s["url"]?.trim().orEmpty().ifBlank { "https://ntfy.sh" }.trimEnd('/')
                    val req = Request.Builder().url("$server/v1/health").get().build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful && resp.code != 404) throw IllegalStateException("ntfy HTTP ${resp.code}")
                        "ntfy reachability OK (${resp.code})"
                    }
                }
                ChannelType.GOTIFY -> {
                    val server = s["url"]?.trim().orEmpty().trimEnd('/')
                    require(server.isNotBlank()) { "Gotify 地址未配置" }
                    val req = Request.Builder().url("$server/health").get().build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful && resp.code != 404) throw IllegalStateException("Gotify HTTP ${resp.code}")
                        "Gotify health OK (${resp.code})"
                    }
                }
                else -> {
                    val targetUrl = (s["webhook"] ?: s["url"] ?: "").trim()
                    require(targetUrl.isNotBlank()) { "通道地址未配置" }
                    val req = Request.Builder().url(targetUrl).head().build()
                    client.newCall(req).execute().use { resp ->
                        // Any HTTP response (<500) confirms TCP+TLS+endpoint reachability
                        if (resp.code >= 500) throw IllegalStateException("Endpoint HTTP ${resp.code}")
                        "Endpoint reachable (HTTP ${resp.code})"
                    }
                }
            }
        }
    }
}
