package com.afarmessage.app.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

object WolService {

    suspend fun wake(macRaw: String, broadcastIp: String = "255.255.255.255", port: Int = 9): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = macRaw.trim().replace("-", ":").replace(".", ":")
            val hexParts = clean.split(":")
            require(hexParts.size == 6) { "MAC 地址格式不正确（示例 AA:BB:CC:DD:EE:FF）" }
            val macBytes = ByteArray(6) { i -> hexParts[i].toInt(16).toByte() }
            val packetBytes = ByteArray(6 + 16 * 6)
            for (i in 0 until 6) packetBytes[i] = 0xFF.toByte()
            for (i in 6 until packetBytes.size step 6) {
                System.arraycopy(macBytes, 0, packetBytes, i, 6)
            }
            val addr = InetAddress.getByName(broadcastIp.ifBlank { "255.255.255.255" })
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val packet = DatagramPacket(packetBytes, packetBytes.size, addr, port.coerceIn(1, 65535))
                socket.send(packet)
            }
            "已向 $clean 广播 WoL 魔术包 ($broadcastIp:$port)"
        }
    }

    suspend fun pingHost(hostIp: String, timeoutMs: Int = 2000): Boolean = withContext(Dispatchers.IO) {
        if (hostIp.isBlank()) return@withContext false
        runCatching { InetAddress.getByName(hostIp.trim()).isReachable(timeoutMs) }.getOrDefault(false)
    }
}
