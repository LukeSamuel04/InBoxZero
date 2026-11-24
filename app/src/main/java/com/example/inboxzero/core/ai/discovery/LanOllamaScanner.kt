package com.example.inboxzero.core.ai.discovery

import android.os.SystemClock
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Locale

data class LanHostCandidate(
    val baseUrl: String,
    val displayHost: String,
    val latencyMs: Long,
    val models: List<String>
)

/**
 * 局域网 Ollama 算力主机自动发现与握手探测引擎
 *
 * 三层寻路策略（全程零显存开销）：
 * 1. 记忆秒连：优先探测上一次成功连接的局域网主机地址（~15ms）；
 * 2. 同网段并发雷达扫描：读取设备当前真实 Wi-Fi IPv4 所在 `/24` 网段（自动排除模拟器内部虚拟 NAT `10.0.2.*`），
 *    并发快速探测开放了 `11434` 端口的邻居主机并拉取可用对话模型列表（~1.2s）；
 * 3. 纯数字 IP 手动兜底：支持用户输入简写 IP（如 `192.168.31.222`），自动补全协议头、默认端口与 `/v1` 路径。
 */
class LanOllamaScanner(
    private val client: OpenAiCompatibleClient = OpenAiCompatibleClient()
) {

    /**
     * 探测单个指定主机或完整 URL 是否运行了可用的 Ollama 服务
     */
    fun probeSingleHost(
        rawHostOrUrl: String,
        connectTimeoutMs: Int = 1_500
    ): Result<LanHostCandidate> = runCatching {
        val normalizedUrl = normalizeManualHostToBaseUrl(rawHostOrUrl)
        require(normalizedUrl.isNotEmpty()) { "Empty LAN host input" }

        val startMs = SystemClock.elapsedRealtime()
        val models = client.fetchAvailableChatModels(
            baseUrl = normalizedUrl,
            connectTimeoutMs = connectTimeoutMs
        ).getOrThrow()
        val costMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)

        LanHostCandidate(
            baseUrl = normalizedUrl,
            displayHost = extractDisplayHost(normalizedUrl),
            latencyMs = costMs,
            models = models
        )
    }

    /**
     * 执行局域网自动寻机：
     * - [preferFastReconnect] 为 true 时，若 [rememberedBaseUrl] 在线则立即秒连返回，省去全网段扫描；
     * - 若记忆地址离线、为空或用户主动触发重扫，则自动并发扫描当前 Wi-Fi `/24` 子网。
     */
    suspend fun discoverLanHosts(
        rememberedBaseUrl: String?,
        preferFastReconnect: Boolean = true
    ): List<LanHostCandidate> = coroutineScope {
        val cleanRemembered = rememberedBaseUrl?.trim().orEmpty()
            .let { if (it.isNotEmpty()) normalizeManualHostToBaseUrl(it) else "" }

        // 第一层：记忆地址极速重连
        if (cleanRemembered.isNotEmpty() && preferFastReconnect) {
            probeSingleHost(cleanRemembered, connectTimeoutMs = 1_200).onSuccess { hit ->
                return@coroutineScope listOf(hit)
            }
        }

        val discovered = mutableMapOf<String, LanHostCandidate>()

        // 即使在强制重扫模式下，也优先把上次记忆的跨网段地址（如模拟器调试或 Tailscale 地址）纳入探测
        if (cleanRemembered.isNotEmpty()) {
            probeSingleHost(cleanRemembered, connectTimeoutMs = 1_200).onSuccess { hit ->
                discovered[hit.baseUrl] = hit
            }
        }

        // 第二层：读取本机真实局域网 IPv4 并并发轻扫同 /24 子网邻居
        val selfWifiIp = detectLocalWifiIpv4()
        if (selfWifiIp != null) {
            val neighborIps = buildSubnetNeighborIps(selfWifiIp)
            val radarSemaphore = Semaphore(permits = RADAR_CONCURRENCY)

            val hits = neighborIps.map { candidateIp ->
                async {
                    radarSemaphore.withPermit {
                        val candidateUrl = "http://$candidateIp:$DEFAULT_OLLAMA_PORT/v1"
                        if (discovered.containsKey(candidateUrl)) return@withPermit null
                        if (!isTcpPortOpen(candidateIp, DEFAULT_OLLAMA_PORT, RADAR_TCP_TIMEOUT_MS)) {
                            return@withPermit null
                        }
                        probeSingleHost(candidateUrl, connectTimeoutMs = 1_000).getOrNull()
                    }
                }
            }.awaitAll().filterNotNull()

            for (hit in hits) {
                discovered[hit.baseUrl] = hit
            }
        }

        discovered.values.sortedWith(
            compareByDescending<LanHostCandidate> { it.baseUrl == cleanRemembered }
                .thenBy { it.latencyMs }
        )
    }

    private fun isTcpPortOpen(ip: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        const val DEFAULT_OLLAMA_PORT: Int = 11434
        private const val RADAR_CONCURRENCY: Int = 48
        private const val RADAR_TCP_TIMEOUT_MS: Int = 260

        /**
         * 将用户输入的简写地址标准化为完整 OpenAI 兼容 Base URL：
         * - `"192.168.31.222"` -> `"http://192.168.31.222:11434/v1"`
         * - `"192.168.31.222:22434"` -> `"http://192.168.31.222:22434/v1"`
         * - `"http://192.168.31.222:11434/v1/"` -> `"http://192.168.31.222:11434/v1"`
         */
        fun normalizeManualHostToBaseUrl(rawInput: String): String {
            var s = rawInput.trim()
            if (s.isEmpty()) return ""

            val hasScheme = s.startsWith("http://", ignoreCase = true) ||
                s.startsWith("https://", ignoreCase = true)
            if (!hasScheme) {
                s = "http://$s"
            }

            val schemeEnd = s.indexOf("://") + 3
            val schemePrefix = s.substring(0, schemeEnd).lowercase(Locale.ROOT)
            val remainder = s.substring(schemeEnd).trimEnd('/')
            if (remainder.isEmpty()) return ""

            val slashIdx = remainder.indexOf('/')
            val authority = if (slashIdx == -1) remainder else remainder.substring(0, slashIdx)
            var path = if (slashIdx == -1) "" else remainder.substring(slashIdx).trimEnd('/')

            if (authority.isEmpty()) return ""

            val authorityWithPort = if (hasExplicitPort(authority)) {
                authority
            } else {
                "$authority:$DEFAULT_OLLAMA_PORT"
            }

            path = path
                .removeSuffix("/chat/completions")
                .removeSuffix("/models")
                .trimEnd('/')

            val finalPath = if (path.isEmpty()) "/v1" else if (path.endsWith("/v1")) path else "$path/v1"
            return "$schemePrefix$authorityWithPort$finalPath"
        }

        private fun hasExplicitPort(authority: String): Boolean {
            // 兼容 IPv6 字面量 [::1]:11434 与常规 IPv4/域名 host:11434
            val bracketClose = authority.lastIndexOf(']')
            val colonIdx = authority.lastIndexOf(':')
            return colonIdx > bracketClose && colonIdx < authority.lastIndex &&
                authority.substring(colonIdx + 1).all { it.isDigit() }
        }

        /**
         * 提取简洁人类可读主机标识：默认 11434 端口自动省略端口号，仅显示如 `192.168.31.222`
         */
        fun extractDisplayHost(baseUrl: String): String {
            val clean = baseUrl.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .substringBefore('/')
            return clean.removeSuffix(":$DEFAULT_OLLAMA_PORT")
        }

        /**
         * 生成同一 `/24` 局域网段内的全部 253 个邻居 IPv4（排除自身与模拟器内部虚拟网段 `10.0.2.*`）
         */
        fun buildSubnetNeighborIps(selfIp: String): List<String> {
            val parts = selfIp.trim().split('.')
            if (parts.size != 4) return emptyList()
            val octets = parts.map { it.toIntOrNull() ?: return emptyList() }
            if (octets.any { it !in 0..255 }) return emptyList()

            // 排除模拟器内部虚拟 NAT 子网 10.0.2.x，避免误扫 10.0.2.2 混淆真实局域网行为
            if (octets[0] == 10 && octets[1] == 0 && octets[2] == 2) {
                return emptyList()
            }

            val prefix = "${octets[0]}.${octets[1]}.${octets[2]}"
            val selfLast = octets[3]
            return (1..254)
                .filter { it != selfLast }
                .map { "$prefix.$it" }
        }

        /**
         * 获取当前设备活跃的真实局域网 Wi-Fi / 以太网私有 IPv4 地址（排除回环、蜂窝网卡及模拟器 `10.0.2.*`）
         */
        fun detectLocalWifiIpv4(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val candidates = mutableListOf<Pair<Int, String>>()

                for (nif in interfaces) {
                    if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                    val name = nif.name.orEmpty().lowercase(Locale.ROOT)
                    if (name.startsWith("rmnet") ||
                        name.startsWith("ccmni") ||
                        name.startsWith("pdp") ||
                        name.startsWith("tun") ||
                        name.startsWith("ppp") ||
                        name.startsWith("dummy")
                    ) {
                        continue
                    }

                    for (addr in nif.inetAddresses) {
                        if (addr !is Inet4Address || addr.isLoopbackAddress || addr.isLinkLocalAddress) {
                            continue
                        }
                        val hostAddr = addr.hostAddress ?: continue
                        if (hostAddr.startsWith("10.0.2.")) continue
                        if (!addr.isSiteLocalAddress) continue

                        val priority = when {
                            name.startsWith("wlan") || name.startsWith("wifi") -> 0
                            name.startsWith("eth") || name.startsWith("en") -> 1
                            else -> 2
                        }
                        candidates.add(priority to hostAddr)
                    }
                }

                candidates.minByOrNull { it.first }?.second
            }.getOrNull()
        }
    }
}
