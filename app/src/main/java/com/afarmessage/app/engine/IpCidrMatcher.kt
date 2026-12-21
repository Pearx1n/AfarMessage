package com.afarmessage.app.engine

import java.math.BigInteger
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Pure bitwise IPv4 (/0~/32), IPv4 Range (a-b), and IPv6 (/0~/128) matcher.
 * Supports arbitrary prefix masks (/17, /19, /22, etc.) and subnet overlap checks.
 */
object IpCidrMatcher {

    sealed class IpRule(val raw: String) {
        class V4Cidr(val network: Long, val mask: Long, val prefix: Int, raw: String) : IpRule(raw)
        class V4Range(val start: Long, val end: Long, raw: String) : IpRule(raw)
        class V6Cidr(val network: BigInteger, val mask: BigInteger, val prefix: Int, raw: String) : IpRule(raw)
    }

    data class ParseResult(
        val rules: List<IpRule>,
        val invalidLines: List<String>
    )

    data class MatchResult(
        val matched: Boolean,
        val matchedIps: List<String>,
        val matchedCidrs: List<String>,
        val invalidRules: List<String>
    )

    private val IPV4_TOKEN = Regex(
        """(?<![\d.])((?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(?:\.(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3})(?:/(\d{1,3}))?(?![\d.])"""
    )
    private val IPV6_TOKEN = Regex(
        """(?<![0-9a-fA-F:])([0-9a-fA-F]{0,4}(?::[0-9a-fA-F]{0,4}){2,7})(?:/(\d{1,3}))?(?![0-9a-fA-F:])"""
    )

    private val V6_ALL_ONES: BigInteger = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE)

    fun ipv4ToLong(ip: String): Long? {
        val parts = ip.trim().split(".")
        if (parts.size != 4) return null
        var acc = 0L
        for (p in parts) {
            if (p.isEmpty() || p.length > 3) return null
            val n = p.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            acc = (acc shl 8) or n.toLong()
        }
        return acc and 0xFFFFFFFFL
    }

    fun ipv6ToBigInt(ip: String): BigInteger? {
        val s = ip.trim()
        if (!s.contains(":")) return null
        return runCatching {
            val addr = InetAddress.getByName(s)
            if (addr !is Inet6Address) return null
            BigInteger(1, addr.address)
        }.getOrNull()
    }

    fun parseV4Cidr(token: String): IpRule.V4Cidr? {
        val parts = token.trim().split("/")
        if (parts.size > 2) return null
        val ip = ipv4ToLong(parts[0]) ?: return null
        val prefix = if (parts.size == 2) parts[1].toIntOrNull() else 32
        if (prefix == null || prefix !in 0..32) return null
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        return IpRule.V4Cidr(network = ip and mask, mask = mask, prefix = prefix, raw = token.trim())
    }

    fun parseV4Range(token: String): IpRule.V4Range? {
        val parts = token.trim().split("-")
        if (parts.size != 2) return null
        val a = ipv4ToLong(parts[0]) ?: return null
        val b = ipv4ToLong(parts[1]) ?: return null
        val start = minOf(a, b)
        val end = maxOf(a, b)
        return IpRule.V4Range(start = start, end = end, raw = token.trim())
    }

    fun parseV6Cidr(token: String): IpRule.V6Cidr? {
        val parts = token.trim().split("/")
        if (parts.size > 2) return null
        val ip = ipv6ToBigInt(parts[0]) ?: return null
        val prefix = if (parts.size == 2) parts[1].toIntOrNull() else 128
        if (prefix == null || prefix !in 0..128) return null
        val mask = if (prefix == 0) BigInteger.ZERO
        else V6_ALL_ONES.shiftRight(128 - prefix).shiftLeft(128 - prefix).and(V6_ALL_ONES)
        return IpRule.V6Cidr(network = ip.and(mask), mask = mask, prefix = prefix, raw = token.trim())
    }

    /** Clean comments (# ...), bullets (★/•), and split multiline/comma/semicolon rules. */
    fun parseRules(rawRules: String): ParseResult {
        val rules = mutableListOf<IpRule>()
        val invalid = mutableListOf<String>()
        rawRules.lines().forEach { rawLine ->
            val noComment = rawLine.substringBefore("#").trim()
            if (noComment.isEmpty()) return@forEach
            val tokens = noComment.split(Regex("""[,;，；\s]+"""))
                .map { it.trim().trim('★', '☆', '•', '·', '●', '▪', '*') }
                .filter { it.isNotEmpty() }
            for (tok in tokens) {
                val parsed: IpRule? = when {
                    tok.contains(":") -> parseV6Cidr(tok)
                    tok.contains("-") -> parseV4Range(tok)
                    else -> parseV4Cidr(tok)
                }
                if (parsed != null) rules.add(parsed) else invalid.add(tok)
            }
        }
        return ParseResult(rules, invalid)
    }

    fun validateRules(rawRules: String): List<String> = parseRules(rawRules).invalidLines

    fun matchV4(ip: Long, rule: IpRule.V4Cidr): Boolean = (ip and rule.mask) == rule.network

    fun overlapV4(a: IpRule.V4Cidr, b: IpRule.V4Cidr): Boolean {
        val commonMask = a.mask and b.mask
        return (a.network and commonMask) == (b.network and commonMask)
    }

    fun overlapV4Range(cidr: IpRule.V4Cidr, range: IpRule.V4Range): Boolean {
        val cidrStart = cidr.network
        val cidrEnd = (cidr.network or (cidr.mask.inv() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
        return cidrStart <= range.end && cidrEnd >= range.start
    }

    fun overlapV6(a: IpRule.V6Cidr, b: IpRule.V6Cidr): Boolean {
        val commonMask = a.mask.and(b.mask)
        return a.network.and(commonMask) == b.network.and(commonMask)
    }

    /** Extract all IPv4 / IPv4-CIDR / IPv6 / IPv6-CIDR tokens from text (or via optional extractRegex). */
    fun extractIpTokens(text: String, extractRegex: String = ""): List<String> {
        val targets = if (extractRegex.isNotBlank()) {
            runCatching {
                Regex(extractRegex).findAll(text).mapNotNull { m ->
                    val g = if (m.groupValues.size > 1) m.groupValues[1] else m.value
                    g.trim().takeIf { it.isNotEmpty() }
                }.toList()
            }.getOrDefault(emptyList())
        } else listOf(text)

        val out = linkedSetOf<String>()
        for (segment in targets) {
            IPV4_TOKEN.findAll(segment).forEach { m ->
                val ip = m.groupValues[1]
                val pfx = m.groupValues.getOrNull(2).orEmpty()
                if (pfx.isNotEmpty()) {
                    val pInt = pfx.toIntOrNull()
                    if (pInt != null && pInt in 0..32) out.add("$ip/$pInt") else out.add(ip)
                } else {
                    out.add(ip)
                }
            }
            IPV6_TOKEN.findAll(segment).forEach { m ->
                val ip = m.groupValues[1]
                val pfx = m.groupValues.getOrNull(2).orEmpty()
                if (ipv6ToBigInt(ip) != null) {
                    if (pfx.isNotEmpty()) {
                        val pInt = pfx.toIntOrNull()
                        if (pInt != null && pInt in 0..128) out.add("$ip/$pInt") else out.add(ip)
                    } else {
                        out.add(ip)
                    }
                }
            }
        }
        return out.toList()
    }

    /** Match all candidate IPs/CIDRs extracted from text against rawRules. */
    fun matchText(
        text: String,
        rawRules: String,
        extractRegex: String = "",
        matchSubnetOverlap: Boolean = true
    ): MatchResult {
        val parsed = parseRules(rawRules)
        if (parsed.rules.isEmpty()) {
            return MatchResult(false, emptyList(), emptyList(), parsed.invalidLines)
        }
        val candidates = extractIpTokens(text, extractRegex)
        if (candidates.isEmpty()) {
            return MatchResult(false, emptyList(), emptyList(), parsed.invalidLines)
        }

        val hitIps = linkedSetOf<String>()
        val hitCidrs = linkedSetOf<String>()

        for (cand in candidates) {
            if (cand.contains(":")) {
                val c6 = parseV6Cidr(cand) ?: continue
                for (rule in parsed.rules) {
                    if (rule is IpRule.V6Cidr) {
                        val hit = if (c6.prefix == 128) {
                            c6.network.and(rule.mask) == rule.network
                        } else if (matchSubnetOverlap) {
                            overlapV6(c6, rule)
                        } else {
                            c6.prefix >= rule.prefix && c6.network.and(rule.mask) == rule.network
                        }
                        if (hit) {
                            hitIps.add(cand)
                            hitCidrs.add(rule.raw)
                        }
                    }
                }
            } else {
                val c4 = parseV4Cidr(cand) ?: continue
                for (rule in parsed.rules) {
                    val hit = when (rule) {
                        is IpRule.V4Cidr -> if (c4.prefix == 32) {
                            matchV4(c4.network, rule)
                        } else if (matchSubnetOverlap) {
                            overlapV4(c4, rule)
                        } else {
                            c4.prefix >= rule.prefix && (c4.network and rule.mask) == rule.network
                        }
                        is IpRule.V4Range -> if (c4.prefix == 32) {
                            c4.network in rule.start..rule.end
                        } else if (matchSubnetOverlap) {
                            overlapV4Range(c4, rule)
                        } else {
                            val cidrEnd = (c4.network or (c4.mask.inv() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
                            c4.network >= rule.start && cidrEnd <= rule.end
                        }
                        is IpRule.V6Cidr -> false
                    }
                    if (hit) {
                        hitIps.add(cand)
                        hitCidrs.add(rule.raw)
                    }
                }
            }
        }
        return MatchResult(hitIps.isNotEmpty(), hitIps.toList(), hitCidrs.toList(), parsed.invalidLines)
    }
}
