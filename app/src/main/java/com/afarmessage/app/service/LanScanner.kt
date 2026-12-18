package com.afarmessage.app.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

data class LanDeviceInfo(
    val ip: String,
    val mac: String,
    val hostname: String,
    val deviceType: String,
    val openPorts: List<Int>,
    val broadcastIp: String
)

/**
 * Multi-protocol non-Root LAN Device Scanner (inspired by fnOS / Fing):
 * - Auto-detects local /24 subnet
 * - Parallel TCP probe (fnOS 5666, SMB 445, SSH 22, HTTP 80/443, RDP 3389, Web 8000/8080) + ICMP reachability
 * - NetBIOS (UDP 137) hostname query for Windows/NAS devices
 * - ARP / ip-neigh table MAC lookup (Android 7~16 safe)
 */
object LanScanner {

    private val probePorts = listOf(5666, 445, 3389, 22, 80, 443, 8080, 5000)

    fun detectLocalSubnet(): Pair<String, String> {
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val parts = ip.split(".")
                        if (parts.size == 4) {
                            val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
                            return prefix to "$prefix.255"
                        }
                    }
                }
            }
        }
        return "192.168.1" to "192.168.1.255"
    }

    suspend fun scanSubnet(onProgress: (scanned: Int, found: Int) -> Unit = { _, _ -> }): List<LanDeviceInfo> = withContext(Dispatchers.IO) {
        val (prefix, broadcastIp) = detectLocalSubnet()
        val semaphore = Semaphore(40)
        var scannedCount = 0
        val foundList = java.util.Collections.synchronizedList(mutableListOf<LanDeviceInfo>())

        coroutineScope {
            (1..254).map { host ->
                async {
                    semaphore.withPermit {
                        val ip = "$prefix.$host"
                        val open = probeHostPorts(ip)
                        val reachable = open.isNotEmpty() || runCatching { InetAddress.getByName(ip).isReachable(220) }.getOrDefault(false)
                        if (reachable) {
                            val (nbName, nbMac) = queryNetBiosNameAndMac(ip)
                            val dnsName = runCatching {
                                val n = InetAddress.getByName(ip).canonicalHostName
                                if (n == ip) "" else n
                            }.getOrDefault("")
                            val name = nbName.ifBlank { dnsName }.ifBlank { "局域网设备 .$host" }
                            val type = classifyDevice(open, name)
                            foundList.add(LanDeviceInfo(ip, nbMac, name, type, open, broadcastIp))
                        }
                        synchronized(foundList) {
                            scannedCount++
                            if (scannedCount % 8 == 0 || scannedCount == 254) {
                                onProgress(scannedCount, foundList.size)
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        // Enrich discovered hosts with MAC addresses from ARP / ip neigh if NBSTAT didn't already return MAC
        val arpMap = readArpTable()
        foundList
            .map { dev -> dev.copy(mac = dev.mac.ifBlank { arpMap[dev.ip].orEmpty() }) }
            .sortedBy { it.ip.substringAfterLast(".").toIntOrNull() ?: 999 }
    }

    private fun probeHostPorts(ip: String): List<Int> {
        val open = mutableListOf<Int>()
        for (port in probePorts) {
            val ok = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress(ip, port), 140)
                    true
                }
            }.getOrDefault(false)
            if (ok) open.add(port)
        }
        return open
    }

    private fun classifyDevice(ports: List<Int>, name: String): String {
        val lower = name.lowercase()
        return when {
            5666 in ports || lower.contains("fnos") || lower.contains("feiniu") -> "飞牛 NAS (fnOS)"
            5000 in ports || lower.contains("synology") || lower.contains("nas") -> "NAS 存储"
            3389 in ports || 445 in ports -> "Windows / SMB 主机"
            22 in ports -> "Linux / SSH 设备"
            80 in ports || 443 in ports || 8080 in ports -> "路由器 / Web 设备"
            else -> "在线主机"
        }
    }

    /**
     * Queries UDP 137 NetBIOS NBSTAT:
     * Returns BOTH hostname AND the 6-byte Unit ID (real MAC address) right after the name table!
     * Works on Android 11+ even when /proc/net/arp is blocked by OS privacy restrictions!
     */
    private fun queryNetBiosNameAndMac(ip: String): Pair<String, String> = runCatching {
        val query = byteArrayOf(
            0x82.toByte(), 0x28, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x20, 0x43, 0x4b, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
            0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41,
            0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x00, 0x00, 0x21, 0x00, 0x01
        )
        DatagramSocket().use { sock ->
            sock.soTimeout = 220
            sock.send(DatagramPacket(query, query.size, InetAddress.getByName(ip), 137))
            val buf = ByteArray(1024)
            val resp = DatagramPacket(buf, buf.size)
            sock.receive(resp)
            if (resp.length > 57) {
                val count = buf[56].toInt() and 0xFF
                val hostName = if (count > 0 && resp.length >= 57 + 15) {
                    String(buf, 57, 15, Charsets.US_ASCII).trim()
                } else ""
                val macOffset = 57 + count * 18
                val mac = if (resp.length >= macOffset + 6) {
                    val bytes = (0 until 6).map { buf[macOffset + it].toInt() and 0xFF }
                    val candidate = bytes.joinToString(":") { "%02X".format(it) }
                    if (candidate == "00:00:00:00:00:00") "" else candidate
                } else ""
                return hostName to mac
            }
        }
        "" to ""
    }.getOrDefault("" to "")

    private fun readArpTable(): Map<String, String> {
        val map = mutableMapOf<String, String>()
        // 1. Try /proc/net/arp (Android 7~10)
        runCatching {
            val f = File("/proc/net/arp")
            if (f.canRead()) {
                f.readLines().drop(1).forEach { line ->
                    val cols = line.trim().split(Regex("\\s+"))
                    if (cols.size >= 4 && cols[3] != "00:00:00:00:00:00" && cols[3].contains(":")) {
                        map[cols[0]] = cols[3].uppercase()
                    }
                }
            }
        }
        // 2. Fallback: ip neigh show (Android 11+)
        if (map.isEmpty()) {
            runCatching {
                val proc = Runtime.getRuntime().exec(arrayOf("ip", "neigh", "show"))
                BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                    br.lineSequence().forEach { line ->
                        val parts = line.trim().split(Regex("\\s+"))
                        val llIdx = parts.indexOf("lladdr")
                        if (llIdx > 0 && llIdx + 1 < parts.size) {
                            val mac = parts[llIdx + 1].uppercase()
                            if (mac.contains(":")) map[parts[0]] = mac
                        }
                    }
                }
            }
        }
        return map
    }
}
