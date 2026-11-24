package com.example.inboxzero.data.model

import java.util.Locale

/**
 * 线上云端 API 服务商枚举（首位预置 Google Gemini AI Studio）
 */
enum class CloudProviderType(
    val shortBrandName: String,
    val defaultBaseUrl: String,
    val presetModels: List<String>,
    val keyPrefixHint: String
) {
    GEMINI(
        shortBrandName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        presetModels = listOf(
            "gemini-flash-latest",
            "gemini-flash-lite-latest",
            "gemini-3.1-flash-lite",
            "gemini-3-flash-preview",
            "gemini-2.5-flash"
        ),
        keyPrefixHint = "AIzaSy..."
    ),
    DEEPSEEK(
        shortBrandName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        presetModels = listOf(
            "deepseek-chat",
            "deepseek-reasoner"
        ),
        keyPrefixHint = "sk-..."
    ),
    QWEN(
        shortBrandName = "Qwen (百炼)",
        defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        presetModels = listOf(
            "qwen-plus",
            "qwen-max",
            "qwen-turbo"
        ),
        keyPrefixHint = "sk-..."
    ),
    SILICONFLOW(
        shortBrandName = "SiliconFlow",
        defaultBaseUrl = "https://api.siliconflow.cn/v1",
        presetModels = listOf(
            "Qwen/Qwen3-30B-A3B",
            "deepseek-ai/DeepSeek-V3"
        ),
        keyPrefixHint = "sk-..."
    ),
    OPENAI(
        shortBrandName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        presetModels = listOf(
            "gpt-4o-mini",
            "gpt-4o"
        ),
        keyPrefixHint = "sk-..."
    ),
    CUSTOM(
        shortBrandName = "Custom API",
        defaultBaseUrl = "",
        presetModels = emptyList(),
        keyPrefixHint = "sk-..."
    );

    val requiresExplicitUrl: Boolean
        get() = this == CUSTOM
}

/**
 * 经三合一探针确定性识别的云端账户配额等级
 */
enum class CloudAccountTier {
    /** 已验证商业付费账户（充值余额 > 0 / 高 RPM 响应头 / 通过付费计费门禁）-> 6 路满速并发 */
    PAID_COMMERCIAL,

    /** 已识别免费受限账户（纯赠金 / 低 RPM 响应头 / 触发免费计费门禁拦截）-> 突发 + 令牌桶匀速防 429 */
    FREE_RESTRICTED,

    /** 标准稳态通道（无公开账单接口且未携带限流头的第三方/企业兼容网关）-> 3 路稳健并发 */
    STANDARD_UNVERIFIED
}

/**
 * 算力端点活性健康状态枚举
 */
enum class EndpointHealthStatus {
    IDLE,
    CHECKING,
    ONLINE,
    RATE_LIMITED,
    INSUFFICIENT_BALANCE,
    MODEL_UNAVAILABLE,
    OFFLINE
}

/**
 * 已保存的线上云端 API 模型配置档案
 */
data class CloudApiProfile(
    val id: String,
    val provider: CloudProviderType,
    val baseUrl: String,
    val apiKey: String,
    val modelName: String,
    val accountTier: CloudAccountTier = CloudAccountTier.STANDARD_UNVERIFIED,
    val healthStatus: EndpointHealthStatus = EndpointHealthStatus.ONLINE,
    val lastLatencyMs: Long? = null
) {
    val displayTitle: String
        get() = "${provider.shortBrandName} · $modelName"

    val maskedApiKey: String
        get() = maskSecretKey(apiKey)

    companion object {
        fun maskSecretKey(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "••••••••"
            if (trimmed.length <= 8) return "${trimmed.take(2)}••••${trimmed.takeLast(2)}"
            return "${trimmed.take(4)}••••${trimmed.takeLast(4)}"
        }

        /**
         * 将云端配置档案列表序列化为纯 Kotlin JSON 数组字符串（供本地私有 SharedPreferences 落盘）
         */
        fun serializeListToJson(profiles: List<CloudApiProfile>): String {
            if (profiles.isEmpty()) return "[]"
            val items = profiles.map { p ->
                val persistedStatus = if (p.healthStatus == EndpointHealthStatus.CHECKING) {
                    EndpointHealthStatus.IDLE
                } else {
                    p.healthStatus
                }
                val latencyJson = p.lastLatencyMs?.toString() ?: "null"
                buildString {
                    append('{')
                    append("\"id\":\"").append(escapeJson(p.id)).append("\",")
                    append("\"provider\":\"").append(p.provider.name).append("\",")
                    append("\"baseUrl\":\"").append(escapeJson(p.baseUrl)).append("\",")
                    append("\"apiKey\":\"").append(escapeJson(p.apiKey)).append("\",")
                    append("\"modelName\":\"").append(escapeJson(p.modelName)).append("\",")
                    append("\"accountTier\":\"").append(p.accountTier.name).append("\",")
                    append("\"healthStatus\":\"").append(persistedStatus.name).append("\",")
                    append("\"lastLatencyMs\":").append(latencyJson)
                    append('}')
                }
            }
            return "[${items.joinToString(",")}]"
        }

        /**
         * 从本地私有 JSON 数组字符串反序列化还原云端配置列表
         */
        fun deserializeListFromJson(rawJson: String?): List<CloudApiProfile> {
            val trimmed = rawJson?.trim().orEmpty()
            if (trimmed.length <= 2 || !trimmed.startsWith("[") || !trimmed.endsWith("]")) {
                return emptyList()
            }

            val objects = splitTopLevelJsonObjects(trimmed)
            return objects.mapNotNull { objStr ->
                runCatching { parseSingleProfileJson(objStr) }.getOrNull()
            }
        }

        private fun parseSingleProfileJson(objStr: String): CloudApiProfile? {
            val fields = LinkedHashMap<String, String?>()
            var idx = 1
            val end = objStr.length - 1

            fun skipWs() {
                while (idx < end && objStr[idx].isWhitespace()) idx++
            }

            fun readQuoted(): String {
                if (idx >= end || objStr[idx] != '"') return ""
                idx++
                val sb = StringBuilder()
                while (idx < end) {
                    val ch = objStr[idx++]
                    if (ch == '"') break
                    if (ch == '\\' && idx < end) {
                        when (val esc = objStr[idx++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (idx + 4 <= end) {
                                    objStr.substring(idx, idx + 4).toIntOrNull(16)
                                        ?.let { sb.append(it.toChar()) }
                                    idx += 4
                                }
                            }
                            else -> sb.append(esc)
                        }
                    } else {
                        sb.append(ch)
                    }
                }
                return sb.toString()
            }

            while (idx < end) {
                skipWs()
                if (idx >= end) break
                if (objStr[idx] == ',') {
                    idx++
                    continue
                }
                if (objStr[idx] != '"') break
                val key = readQuoted()
                skipWs()
                if (idx >= end || objStr[idx] != ':') break
                idx++
                skipWs()
                if (idx >= end) break

                val value: String? = if (objStr[idx] == '"') {
                    readQuoted()
                } else {
                    val start = idx
                    while (idx < end && objStr[idx] != ',' && !objStr[idx].isWhitespace()) idx++
                    val lit = objStr.substring(start, idx).trim()
                    if (lit.equals("null", ignoreCase = true)) null else lit
                }
                fields[key] = value
                skipWs()
                if (idx < end && objStr[idx] == ',') idx++
            }

            val id = fields["id"]?.trim().orEmpty()
            val baseUrl = fields["baseUrl"]?.trim().orEmpty()
            val apiKey = fields["apiKey"]?.trim().orEmpty()
            val modelName = fields["modelName"]?.trim().orEmpty()
            if (id.isEmpty() || baseUrl.isEmpty() || apiKey.isEmpty() || modelName.isEmpty()) {
                return null
            }

            val provider = runCatching {
                CloudProviderType.valueOf(fields["provider"].orEmpty())
            }.getOrDefault(CloudProviderType.CUSTOM)

            val accountTier = runCatching {
                CloudAccountTier.valueOf(fields["accountTier"].orEmpty())
            }.getOrDefault(CloudAccountTier.STANDARD_UNVERIFIED)

            val rawHealth = runCatching {
                EndpointHealthStatus.valueOf(fields["healthStatus"].orEmpty())
            }.getOrDefault(EndpointHealthStatus.IDLE)
            val normalizedHealth = if (rawHealth == EndpointHealthStatus.CHECKING) {
                EndpointHealthStatus.IDLE
            } else {
                rawHealth
            }

            val latency = fields["lastLatencyMs"]?.toLongOrNull()

            return CloudApiProfile(
                id = id,
                provider = provider,
                baseUrl = baseUrl,
                apiKey = apiKey,
                modelName = modelName,
                accountTier = accountTier,
                healthStatus = normalizedHealth,
                lastLatencyMs = latency
            )
        }

        private fun splitTopLevelJsonObjects(arrayJson: String): List<String> {
            val result = mutableListOf<String>()
            var depth = 0
            var objStart = -1
            var inStr = false
            var esc = false

            for (i in 1 until arrayJson.length - 1) {
                val c = arrayJson[i]
                if (inStr) {
                    if (esc) esc = false
                    else if (c == '\\') esc = true
                    else if (c == '"') inStr = false
                } else {
                    when (c) {
                        '"' -> inStr = true
                        '{' -> {
                            if (depth == 0) objStart = i
                            depth++
                        }
                        '}' -> {
                            depth--
                            if (depth == 0 && objStart != -1) {
                                result.add(arrayJson.substring(objStart, i + 1))
                                objStart = -1
                            }
                        }
                    }
                }
            }
            return result
        }

        private fun escapeJson(raw: String): String {
            val sb = StringBuilder(raw.length + 8)
            for (ch in raw) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> {
                        if (ch.code < 0x20) {
                            sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                        } else {
                            sb.append(ch)
                        }
                    }
                }
            }
            return sb.toString()
        }
    }
}
