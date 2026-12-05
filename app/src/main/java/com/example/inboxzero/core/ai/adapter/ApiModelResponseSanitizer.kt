package com.example.inboxzero.core.ai.adapter

import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.EndpointHealthStatus
import java.util.Locale

/**
 * 归一化的云端/本地端点错误类别
 */
enum class CloudErrorCategory {
    NONE,
    UNAUTHORIZED,
    INSUFFICIENT_BALANCE,
    MODEL_NOT_FOUND,
    RATE_LIMITED,
    SERVER_OVERLOADED,
    BAD_REQUEST,
    SERVER_ERROR,
    NETWORK_UNREACHABLE;

    fun toHealthStatus(): EndpointHealthStatus {
        return when (this) {
            NONE -> EndpointHealthStatus.ONLINE
            RATE_LIMITED,
            SERVER_OVERLOADED -> EndpointHealthStatus.RATE_LIMITED
            INSUFFICIENT_BALANCE -> EndpointHealthStatus.INSUFFICIENT_BALANCE
            MODEL_NOT_FOUND -> EndpointHealthStatus.MODEL_UNAVAILABLE
            UNAUTHORIZED,
            BAD_REQUEST,
            SERVER_ERROR,
            NETWORK_UNREACHABLE -> EndpointHealthStatus.OFFLINE
        }
    }
}

/**
 * 从 HTTP 响应头与错误报文中提取的服务端实时配额反馈信号
 */
data class ServerQuotaFeedback(
    val statusCode: Int,
    val limitRequestsPerMin: Int? = null,
    val remainingRequests: Int? = null,
    val retryAfterMillis: Long? = null,
    val explicitFreeTierHint: Boolean = false
)

/**
 * 经清洗后的结构化会话评估结果（纯 Kotlin 数据契约）
 */
data class SanitizedAnalysisPayload(
    val aiScore: Int,
    val summary: String,
    val smartReplies: List<String>,
    val isVerificationCode: Boolean,
    val modelUsed: String,
    val spamConfidence: Float = 0.0f,
    val isPromoOrSpam: Boolean = spamConfidence >= 0.50f,
    val matchesFocusTopic: Boolean = false,
    val suggestedCategory: AppCategory? = null
)

/**
 * 接收侧适配器：大模型返回报文、模型清单与服务端配额信号清洗器
 *
 * 核心职责：
 * 1. 清洗远端 `/models` 清单：剥离 Google Gemini 的 `models/` 前缀，剔除生图/视频/实时语音/桌面操控/概率判别器/向量/重排等非纯文本对话模型，并将新一代可用模型优先置顶；
 * 2. 清洗 `/chat/completions` 推理输出：剥离 `<think>...</think>` 思考块与 Markdown 围栏，容错提取标准字段；
 * 3. 清洗 HTTP 响应头与异常体：提取 `x-ratelimit-*` 与 `Retry-After` 信号，精准区分 401 鉴权失败、404 模型停用、429 频率受限与 503 节点高负载拥塞。
 */
class ApiModelResponseSanitizer {

    /**
     * 清洗 `/models` 或 `/api/tags` 返回的模型列表 JSON
     */
    fun sanitizeModelListJson(
        rawJson: String,
        prioritizeRecommended: Boolean = false
    ): List<String> {
        val trimmed = rawJson.trim()
        require(trimmed.startsWith("{") && trimmed.endsWith("}")) {
            "Invalid model list JSON payload"
        }

        val cleaned = mutableListOf<String>()
        if (DATA_ARRAY_REGEX.containsMatchIn(trimmed)) {
            MODEL_ID_FIELD_REGEX.findAll(trimmed).forEach { match ->
                val normalized = normalizeModelIdentifier(match.groupValues[1])
                if (normalized.isNotEmpty() && !isNonChatUtilityModel(normalized)) {
                    cleaned.add(normalized)
                }
            }
        }
        if (MODELS_ARRAY_REGEX.containsMatchIn(trimmed)) {
            MODEL_NAME_FIELD_REGEX.findAll(trimmed).forEach { match ->
                val normalized = normalizeModelIdentifier(match.groupValues[1])
                if (normalized.isNotEmpty() && !isNonChatUtilityModel(normalized)) {
                    cleaned.add(normalized)
                }
            }
        }

        val distinctList = cleaned.distinct()
        return if (prioritizeRecommended && distinctList.size > 5) {
            distinctList.sortedWith(
                compareBy<String> { computeModelRecommendationRank(it) }
                    .thenBy { distinctList.indexOf(it) }
            )
        } else {
            distinctList
        }
    }

    /**
     * 剥离特定厂商模型名前缀（如 Google Gemini OpenAI 兼容层返回的 `models/gemini-flash-latest`）
     */
    fun normalizeModelIdentifier(rawModelId: String): String {
        return rawModelId.trim().removePrefix("models/").trim()
    }

    /**
     * 识别并过滤不可用于通知文本对话分级的异构/工具/多模态专用模型
     */
    fun isNonChatUtilityModel(modelId: String): Boolean {
        val lower = modelId.lowercase(Locale.ROOT)
        return NON_CHAT_KEYWORDS.any { keyword -> lower.contains(keyword) }
    }

    /**
     * 清洗 `/chat/completions` 原始 HTTP JSON 报文并提取结构化分级结果
     */
    fun sanitizeCompletionResponse(
        rawHttpBody: String,
        fallbackModelName: String,
        isReplyableChat: Boolean
    ): SanitizedAnalysisPayload {
        val rootFields = parseFlatJsonObject(rawHttpBody)
        val actualModel = (rootFields["model"] as? String)
            ?.let(::normalizeModelIdentifier)
            ?.ifBlank { fallbackModelName }
            ?: fallbackModelName

        val rawContent = extractFirstAssistantContent(rawHttpBody)
        val pureJsonBlock = extractPureJsonObject(rawContent)
        val resultMap = parseFlatJsonObject(pureJsonBlock)

        val rawScore = extractFlexibleInt(
            map = resultMap,
            keys = listOf("urgencyScore", "urgency_score", "score"),
            defaultVal = 50
        ).coerceIn(0, 100)

        val summary = extractFlexibleString(
            map = resultMap,
            keys = listOf("summary", "aiSummary", "ai_summary")
        ).replace("\n", " ").replace("\r", " ").trim()

        val smartReplies = if (!isReplyableChat) {
            emptyList()
        } else {
            extractFlexibleStringList(
                map = resultMap,
                keys = listOf("smartReplies", "smart_replies", "replies")
            ).take(2)
        }

        val isVerificationCode = extractFlexibleBoolean(
            map = resultMap,
            keys = listOf(
                "isAuthCodeOrPrompt",
                "is_auth_code_or_prompt",
                "isVerificationCode",
                "isAuthCode"
            ),
            defaultVal = false
        )

        val explicitSpamConfidence = extractFlexibleOptionalFloat(
            map = resultMap,
            keys = listOf(
                "spamConfidence",
                "spam_confidence",
                "promoOrSpamConfidence",
                "spamProbability",
                "isSpamConfidence"
            )
        )

        val legacyPromoBool = extractFlexibleOptionalBoolean(
            map = resultMap,
            keys = listOf(
                "isPromoOrSpam",
                "is_promo_or_spam",
                "isSpam",
                "isCommercialAd"
            )
        )

        val resolvedSpamConfidence = when {
            explicitSpamConfidence != null -> explicitSpamConfidence
            legacyPromoBool == true -> 0.95f
            else -> 0.0f
        }
        val isPromoOrSpam = legacyPromoBool ?: (resolvedSpamConfidence >= 0.50f)

        val matchesFocusTopic = extractFlexibleBoolean(
            map = resultMap,
            keys = listOf(
                "matchesFocusTopic",
                "matches_focus_topic",
                "hitFocusTopic"
            ),
            defaultVal = false
        )

        val rawCategory = extractFlexibleString(
            map = resultMap,
            keys = listOf("category", "sessionCategory", "session_category", "appCategory")
        )
        val suggestedCategory = AppCategory.fromLlmLabel(rawCategory)

        return SanitizedAnalysisPayload(
            aiScore = rawScore,
            summary = summary,
            smartReplies = smartReplies,
            isVerificationCode = isVerificationCode,
            modelUsed = actualModel,
            spamConfidence = resolvedSpamConfidence,
            isPromoOrSpam = isPromoOrSpam,
            matchesFocusTopic = matchesFocusTopic,
            suggestedCategory = suggestedCategory
        )
    }

    /**
     * 剥离可能残留的 `<think>...</think>` 思考块、半截 `</think>` 前缀与 Markdown 代码围栏，截取最外层 `{ ... }`
     */
    fun extractPureJsonObject(rawContent: String): String {
        var cleaned = rawContent
            .replace(THINK_BLOCK_REGEX, "")
            .trim()

        val orphanCloseIdx = cleaned.indexOf("</think>", ignoreCase = true)
        if (orphanCloseIdx != -1) {
            cleaned = cleaned.substring(orphanCloseIdx + "</think>".length).trim()
        }

        val firstBrace = cleaned.indexOf('{')
        val lastBrace = cleaned.lastIndexOf('}')
        if (firstBrace == -1 || lastBrace == -1 || lastBrace <= firstBrace) {
            throw IllegalStateException("No valid JSON object found in LLM output: ${rawContent.take(200)}")
        }
        return cleaned.substring(firstBrace, lastBrace + 1)
    }

    /**
     * 从 HTTP 响应头与错误正文中提取服务端实时配额与冷却建议信号
     */
    fun extractQuotaFeedback(
        statusCode: Int,
        headers: Map<String?, List<String>> = emptyMap(),
        responseBody: String = ""
    ): ServerQuotaFeedback {
        val lowerHeaders = HashMap<String, String>(headers.size)
        for ((k, v) in headers) {
            if (k != null && v.isNotEmpty()) {
                lowerHeaders[k.lowercase(Locale.ROOT)] = v.firstOrNull()?.trim().orEmpty()
            }
        }

        val limitRpm = lowerHeaders["x-ratelimit-limit-requests"]?.toIntOrNull()
            ?: lowerHeaders["x-ratelimit-limit-rpm"]?.toIntOrNull()
        val remainingReq = lowerHeaders["x-ratelimit-remaining-requests"]?.toIntOrNull()

        val retryMsFromHeader = lowerHeaders["retry-after-ms"]?.toLongOrNull()
            ?: lowerHeaders["retry-after"]?.toDoubleOrNull()?.let { (it * 1_000.0).toLong() }

        val retryMsFromBody = if (retryMsFromHeader == null && (statusCode == 429 || statusCode == 503)) {
            extractRetryDelayMillisFromBody(responseBody)
        } else null

        val lowerBody = responseBody.lowercase(Locale.ROOT)
        val hasFreeTierHint = statusCode == 429 && (
            lowerBody.contains("freetier") || lowerBody.contains("free_tier") || lowerBody.contains("free tier")
        )

        return ServerQuotaFeedback(
            statusCode = statusCode,
            limitRequestsPerMin = limitRpm,
            remainingRequests = remainingReq,
            retryAfterMillis = retryMsFromHeader ?: retryMsFromBody,
            explicitFreeTierHint = hasFreeTierHint
        )
    }

    /**
     * 将各家云端异构 HTTP 状态码与错误报文统一归类
     */
    fun classifyHttpFailure(
        statusCode: Int?,
        errorBody: String = "",
        throwable: Throwable? = null
    ): CloudErrorCategory {
        val lowerBody = errorBody.lowercase(Locale.ROOT)
        val lowerMsg = throwable?.message?.lowercase(Locale.ROOT).orEmpty()
        val combined = "$lowerBody $lowerMsg"

        if (statusCode == null) {
            return CloudErrorCategory.NETWORK_UNREACHABLE
        }

        if (statusCode == 401 || statusCode == 403 ||
            combined.contains("api_key_invalid") ||
            combined.contains("api key not valid") ||
            combined.contains("invalid_api_key") ||
            combined.contains("incorrect api key") ||
            combined.contains("authentication fails")
        ) {
            return CloudErrorCategory.UNAUTHORIZED
        }

        if (statusCode == 402 ||
            combined.contains("insufficient balance") ||
            combined.contains("insufficient_balance") ||
            combined.contains("arrears")
        ) {
            return CloudErrorCategory.INSUFFICIENT_BALANCE
        }

        if (statusCode == 429 ||
            combined.contains("resource_exhausted") ||
            combined.contains("rate_limit") ||
            combined.contains("too many requests")
        ) {
            return CloudErrorCategory.RATE_LIMITED
        }

        if (statusCode == 503 || statusCode == 529 ||
            combined.contains("high demand") ||
            combined.contains("overloaded") ||
            combined.contains("\"unavailable\"")
        ) {
            return CloudErrorCategory.SERVER_OVERLOADED
        }

        if (statusCode == 404 ||
            combined.contains("model_not_found") ||
            combined.contains("model not found") ||
            combined.contains("no longer available") ||
            combined.contains("does not exist")
        ) {
            return CloudErrorCategory.MODEL_NOT_FOUND
        }

        if (statusCode in 400..499) {
            return CloudErrorCategory.BAD_REQUEST
        }

        if (statusCode >= 500) {
            return CloudErrorCategory.SERVER_ERROR
        }

        return CloudErrorCategory.NONE
    }

    private fun extractRetryDelayMillisFromBody(body: String): Long? {
        if (body.isBlank()) return null
        RETRY_SECONDS_REGEX.find(body)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { sec ->
            return (sec * 1_000.0).toLong().coerceIn(500L, 30_000L)
        }
        return null
    }

    /**
     * 模型推荐置顶权重：优先置顶对全量账号开放的长青别名 (`gemini-flash-latest` / `gemini-flash-lite-latest`) 与新一代 `3.x` 系列
     */
    private fun computeModelRecommendationRank(modelId: String): Int {
        val lower = modelId.lowercase(Locale.ROOT)
        return when {
            lower == "gemini-flash-latest" ||
                lower == "gemini-flash-lite-latest" ||
                lower == "gemini-3.1-flash-lite" ||
                lower == "deepseek-chat" ||
                lower == "qwen-plus" ||
                lower == "gpt-4o-mini" -> 0
            lower.startsWith("gemini-3") && lower.contains("flash") -> 1
            lower == "gemini-pro-latest" ||
                lower.startsWith("gemini-3") ||
                lower.startsWith("deepseek-") -> 2
            lower.contains("qwen3") || lower.startsWith("qwen-") -> 3
            lower.startsWith("gpt-4.1") || lower.startsWith("gpt-4o") || lower.startsWith("o4-") || lower.startsWith("o3") -> 4
            lower.startsWith("gemini-2.5-") -> 5
            else -> 10
        }
    }

    private fun extractFirstAssistantContent(rawBody: String): String {
        val choicesIdx = rawBody.indexOf("\"choices\"")
        if (choicesIdx == -1) {
            throw IllegalStateException("Missing 'choices' array in response")
        }
        val messageIdx = rawBody.indexOf("\"message\"", startIndex = choicesIdx)
        if (messageIdx == -1) {
            throw IllegalStateException("Missing 'message' object in choice[0]")
        }
        val msgStartBrace = rawBody.indexOf('{', startIndex = messageIdx)
        if (msgStartBrace == -1) {
            throw IllegalStateException("Malformed 'message' object in choice[0]")
        }
        val msgBlock = extractBalancedJsonBraceBlock(rawBody, msgStartBrace)
        val msgMap = parseFlatJsonObject(msgBlock)
        return (msgMap["content"] as? String)?.trim().orEmpty()
    }

    private fun extractBalancedJsonBraceBlock(text: String, openBraceIndex: Int): String {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in openBraceIndex until text.length) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return text.substring(openBraceIndex, i + 1)
                        }
                    }
                }
            }
        }
        throw IllegalStateException("Unbalanced JSON object starting at $openBraceIndex")
    }

    internal fun parseFlatJsonObject(jsonObjectStr: String): Map<String, Any?> {
        val s = jsonObjectStr.trim()
        if (!s.startsWith("{") || !s.endsWith("}")) return emptyMap()

        val map = LinkedHashMap<String, Any?>()
        var idx = 1
        val end = s.length - 1

        fun skipWs() {
            while (idx < end && s[idx].isWhitespace()) idx++
        }

        fun readJsonString(): String {
            if (idx >= end || s[idx] != '"') return ""
            idx++
            val sb = StringBuilder()
            while (idx < end) {
                val c = s[idx++]
                if (c == '"') break
                if (c == '\\' && idx < end) {
                    when (val esc = s[idx++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (idx + 4 <= end) {
                                val hex = s.substring(idx, idx + 4)
                                hex.toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                idx += 4
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        fun skipBalancedBlock(openChar: Char, closeChar: Char): String {
            val start = idx
            var depth = 0
            var inStr = false
            var esc = false
            while (idx < end) {
                val c = s[idx++]
                if (inStr) {
                    if (esc) esc = false
                    else if (c == '\\') esc = true
                    else if (c == '"') inStr = false
                } else {
                    if (c == '"') inStr = true
                    else if (c == openChar) depth++
                    else if (c == closeChar) {
                        depth--
                        if (depth == 0) return s.substring(start, idx)
                    }
                }
            }
            return s.substring(start, idx)
        }

        fun readJsonArrayOfStrings(): List<String> {
            val rawArr = skipBalancedBlock('[', ']').trim()
            if (rawArr.length <= 2) return emptyList()
            val items = mutableListOf<String>()
            var aIdx = 1
            val aEnd = rawArr.length - 1
            while (aIdx < aEnd) {
                while (aIdx < aEnd && (rawArr[aIdx].isWhitespace() || rawArr[aIdx] == ',')) aIdx++
                if (aIdx >= aEnd) break
                if (rawArr[aIdx] == '"') {
                    aIdx++
                    val itemSb = StringBuilder()
                    while (aIdx < aEnd) {
                        val ch = rawArr[aIdx++]
                        if (ch == '"') break
                        if (ch == '\\' && aIdx < aEnd) {
                            when (val esc = rawArr[aIdx++]) {
                                '"', '\\', '/' -> itemSb.append(esc)
                                'n' -> itemSb.append('\n')
                                'r' -> itemSb.append('\r')
                                't' -> itemSb.append('\t')
                                'u' -> {
                                    if (aIdx + 4 <= aEnd) {
                                        rawArr.substring(aIdx, aIdx + 4).toIntOrNull(16)
                                            ?.let { itemSb.append(it.toChar()) }
                                        aIdx += 4
                                    }
                                }
                                else -> itemSb.append(esc)
                            }
                        } else {
                            itemSb.append(ch)
                        }
                    }
                    val str = itemSb.toString().trim()
                    if (str.isNotEmpty()) items.add(str)
                } else {
                    while (aIdx < aEnd && rawArr[aIdx] != ',') aIdx++
                }
            }
            return items
        }

        while (idx < end) {
            skipWs()
            if (idx >= end) break
            if (s[idx] == ',') {
                idx++
                continue
            }
            if (s[idx] != '"') break
            val key = readJsonString()
            skipWs()
            if (idx >= end || s[idx] != ':') break
            idx++
            skipWs()
            if (idx >= end) break

            val value: Any? = when (s[idx]) {
                '"' -> readJsonString()
                '[' -> readJsonArrayOfStrings()
                '{' -> skipBalancedBlock('{', '}')
                else -> {
                    val litStart = idx
                    while (idx < end && s[idx] != ',' && !s[idx].isWhitespace()) idx++
                    val literal = s.substring(litStart, idx).trim()
                    when {
                        literal.equals("null", ignoreCase = true) -> null
                        literal.equals("true", ignoreCase = true) -> true
                        literal.equals("false", ignoreCase = true) -> false
                        else -> literal.toDoubleOrNull() ?: literal
                    }
                }
            }
            map[key] = value
            skipWs()
            if (idx < end && s[idx] == ',') idx++
        }

        return map
    }

    private fun extractFlexibleInt(map: Map<String, Any?>, keys: List<String>, defaultVal: Int): Int {
        for (key in keys) {
            val value = map[key] ?: continue
            when (value) {
                is Number -> return value.toInt()
                is String -> value.trim().toFloatOrNull()?.toInt()?.let { return it }
            }
        }
        return defaultVal
    }

    private fun extractFlexibleString(map: Map<String, Any?>, keys: List<String>): String {
        for (key in keys) {
            val value = map[key] ?: continue
            if (value is String && value.isNotBlank()) {
                return value.trim()
            }
        }
        return ""
    }

    private fun extractFlexibleStringList(map: Map<String, Any?>, keys: List<String>): List<String> {
        for (key in keys) {
            val value = map[key] ?: continue
            when (value) {
                is List<*> -> {
                    return value.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
                }
                is String -> {
                    val trimmed = value.trim()
                    if (trimmed.isNotEmpty()) return listOf(trimmed)
                }
            }
        }
        return emptyList()
    }

    private fun extractFlexibleOptionalFloat(map: Map<String, Any?>, keys: List<String>): Float? {
        for (key in keys) {
            val value = map[key] ?: continue
            val rawFloat: Float? = when (value) {
                is Number -> value.toFloat()
                is Boolean -> if (value) 0.95f else 0.0f
                is String -> {
                    val cleaned = value.trim().removeSuffix("%").trim()
                    when {
                        cleaned.equals("true", ignoreCase = true) -> 0.95f
                        cleaned.equals("false", ignoreCase = true) -> 0.0f
                        else -> cleaned.toFloatOrNull()
                    }
                }
                else -> null
            }
            if (rawFloat != null && rawFloat.isFinite()) {
                return if (rawFloat in 1.0001f..100.0f) {
                    (rawFloat / 100.0f).coerceIn(0.0f, 1.0f)
                } else {
                    rawFloat.coerceIn(0.0f, 1.0f)
                }
            }
        }
        return null
    }

    private fun extractFlexibleOptionalBoolean(map: Map<String, Any?>, keys: List<String>): Boolean? {
        for (key in keys) {
            val value = map[key] ?: continue
            when (value) {
                is Boolean -> return value
                is String -> {
                    if (value.equals("true", ignoreCase = true)) return true
                    if (value.equals("false", ignoreCase = true)) return false
                }
            }
        }
        return null
    }

    private fun extractFlexibleBoolean(map: Map<String, Any?>, keys: List<String>, defaultVal: Boolean): Boolean {
        return extractFlexibleOptionalBoolean(map, keys) ?: defaultVal
    }

    companion object {
        private val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
        private val DATA_ARRAY_REGEX = Regex(""""data"\s*:\s*\[""")
        private val MODELS_ARRAY_REGEX = Regex(""""models"\s*:\s*\[""")
        private val MODEL_ID_FIELD_REGEX = Regex(""""id"\s*:\s*"([^"]+)"""")
        private val MODEL_NAME_FIELD_REGEX = Regex(""""name"\s*:\s*"([^"]+)"""")
        private val RETRY_SECONDS_REGEX = Regex(
            """(?:retry in|retryDelay"\s*:\s*")\s*([0-9]+(?:\.[0-9]+)?)s""",
            RegexOption.IGNORE_CASE
        )

        private val NON_CHAT_KEYWORDS = listOf(
            "embed",
            "bge-",
            "rerank",
            "whisper",
            "tts-",
            "-tts",
            "cosyvoice",
            "paraformer",
            "sensevoice",
            "chirp",
            "lyria",
            "all-minilm",
            "paraphrase-",
            "imagen",
            "nano-banana",
            "genie-",
            "antigravity-",
            "-image",
            "image-preview",
            "dall-e",
            "gpt-image",
            "wanx",
            "wan2",
            "flux",
            "stable-diffusion",
            "sdxl",
            "kolors",
            "cogview",
            "veo",
            "sora",
            "seedream",
            "moderation",
            "aqa",
            "decision",
            "computer-use",
            "native-audio",
            "-audio",
            "audio-preview",
            "robotics",
            "deep-research",
            "customtools",
            "-live",
            "davinci-002",
            "babbage-002",
            "text-davinci",
            "realtime",
            "transcribe",
            "llama-guard",
            "shieldgemma"
        )
    }
}
