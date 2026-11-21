package com.example.inboxzero.core.ai.client

import android.os.SystemClock
import android.util.Log
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.ui.theme.AppLanguage
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * LLM 单次会话分析结构化输出契约
 */
data class LlmSessionAnalysisResult(
    val aiScore: Int,
    val summary: String,
    val smartReplies: List<String>,
    val isVerificationCode: Boolean,
    val modelUsed: String,
    val latencyMs: Long
)

/**
 * 通用 OpenAI 兼容协议推理客户端 (`/v1/chat/completions`)
 *
 * 兼容范围：
 * 1. 本地宿主机 Ollama (`llama3.1:latest` 8B、`qwen3.5:2b` 2B 等轻量私有模型)；
 * 2. 自建私有 GPU 推理服务 (vLLM / Ollama Server / SGLang)；
 * 3. 云端主流商业 API (DeepSeek / Qwen / OpenAI / SiliconFlow / Gemini OpenAI-Endpoint)。
 */
class OpenAiCompatibleClient {

    /**
     * 对指定会话的近期消息上下文发起结构化评估请求
     *
     * @param contextMessages 按时间正序排列的近期会话消息（含未分析新消息及少量前序语境消息）
     */
    fun analyzeSession(
        endpoint: AiEndpointConfig,
        sessionId: String,
        appDisplayName: String,
        contextMessages: List<MessageEntity>,
        targetLanguage: AppLanguage
    ): Result<LlmSessionAnalysisResult> {
        if (contextMessages.isEmpty()) {
            return Result.failure(IllegalArgumentException("contextMessages must not be empty"))
        }

        val startElapsed = SystemClock.elapsedRealtime()
        val latestMsg = contextMessages.last()
        val isReplyableChat = latestMsg.senderInfo.messageType != 3

        val systemPrompt = buildSystemPrompt(
            targetLanguage = targetLanguage,
            isReplyableChat = isReplyableChat,
            modelName = endpoint.modelName
        )
        val userPrompt = buildUserPrompt(
            appDisplayName = appDisplayName,
            contextMessages = contextMessages,
            modelName = endpoint.modelName
        )

        // 优先启用 json_object 语法锁与混合推理模型 (Qwen3/3.5/3.6) 的 reasoning_effort="none" 直出模式；
        // 若遇到不支持扩展字段的旧服务端返回 400，则自动剥离扩展字段无缝重试一次。
        val rawResponseText = executeChatCompletionHttp(
            endpoint = endpoint,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            enforceExtendedParams = true
        ).recoverCatching { firstError ->
            if (firstError is HttpStatusException && firstError.statusCode == 400) {
                Log.w(TAG, "端点返回 HTTP 400，自动移除扩展字段重试: ${firstError.message}")
                executeChatCompletionHttp(
                    endpoint = endpoint,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    enforceExtendedParams = false
                ).getOrThrow()
            } else {
                throw firstError
            }
        }

        return rawResponseText.mapCatching { responseBody ->
            val latencyMs = SystemClock.elapsedRealtime() - startElapsed
            val parsed = parseCompletionResponse(
                rawHttpBody = responseBody,
                fallbackModelName = endpoint.modelName,
                isReplyableChat = isReplyableChat,
                latencyMs = latencyMs
            )

            Log.i(
                TAG_BENCHMARK,
                """
                📊 [AI 推理基准记录]
                Model: ${parsed.modelUsed} | Latency: ${parsed.latencyMs} ms | Endpoint: ${endpoint.baseUrl}
                Session: $sessionId (ContextMsgs=${contextMessages.size})
                Score: ${parsed.aiScore} | VerificationCode: ${parsed.isVerificationCode} | Summary: ${parsed.summary}
                SmartReplies: ${parsed.smartReplies}
                """.trimIndent()
            )
            parsed
        }
    }

    /**
     * 轻量扫描指定端点的可用对话模型列表 (`GET /v1/models`)：
     * - 零显存开销（仅读取服务端模型清单，绝不触发模型权重加载）；
     * - 自动过滤剔除 `embed` / `bge` / `rerank` 等纯向量或重排工具模型，仅保留可对话生成模型。
     */
    fun fetchAvailableChatModels(
        baseUrl: String,
        apiKey: String = "",
        connectTimeoutMs: Int = 2_000
    ): Result<List<String>> = runCatching {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val fullUrl = "$cleanBase/models"
        val connection = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = 3_500
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
        }

        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = if (stream != null) {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }

            if (code !in 200..299) {
                throw HttpStatusException(
                    statusCode = code,
                    message = "HTTP $code from $fullUrl"
                )
            }

            parseModelListJson(responseText)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * 任务启动前显存清场哨兵（需在本地单卡串行锁 `localGpuSemaphore` 内调用）：
     * 1. 查询本机 Ollama `/api/ps` 当前实际驻留在显存/内存中的所有模型；
     * 2. 若仅驻留即将使用的目标模型（或显存为空），0 开销直接放行，完整保留热缓存；
     * 3. 若发现任何异构旧模型（包括切换前的模型或终端外部残留模型），先同步发送 `keep_alive = 0` 并等待释放完成，再放行新模型加载，彻底杜绝双模型重叠 OOM。
     */
    fun prepareCleanLocalVramForTask(
        endpoint: AiEndpointConfig,
        lastTaskModel: String? = null,
        fetchRunning: (String) -> Result<List<String>> = ::fetchLoadedOllamaModels,
        unloader: (String, String) -> Boolean = ::unloadLocalOllamaModel
    ): List<String> {
        val targetModel = endpoint.modelName.trim()
        if (targetModel.isEmpty()) return emptyList()

        val evicted = mutableListOf<String>()
        val runningResult = fetchRunning(endpoint.baseUrl)

        runningResult.fold(
            onSuccess = { loadedModels ->
                val foreignModels = loadedModels.filter { loaded ->
                    !isSameOllamaModelTag(loaded, targetModel)
                }
                for (foreign in foreignModels) {
                    val startNs = System.nanoTime()
                    val ok = unloader(endpoint.baseUrl, foreign)
                    val costMs = (System.nanoTime() - startNs) / 1_000_000L
                    if (ok) {
                        evicted.add(foreign)
                        runCatching {
                            Log.i(
                                TAG_BENCHMARK,
                                "🧹 [任务前显存清场] 已清空旧驻留模型 [$foreign] (耗时 ${costMs}ms) -> 即将装载 [$targetModel]"
                            )
                        }
                    }
                }
            },
            onFailure = {
                // 若目标服务端不支持 /api/ps，回退依据上一次本地实际推理模型判断是否发生切换
                val prev = lastTaskModel?.trim().orEmpty()
                if (prev.isNotEmpty() && !isSameOllamaModelTag(prev, targetModel)) {
                    if (unloader(endpoint.baseUrl, prev)) {
                        evicted.add(prev)
                    }
                }
            }
        )

        return evicted
    }

    /**
     * 查询本机 Ollama 当前实际驻留在显存/内存中的模型列表 (`GET /api/ps`)
     */
    fun fetchLoadedOllamaModels(baseUrl: String): Result<List<String>> = runCatching {
        val ollamaRoot = baseUrl.trim()
            .trimEnd('/')
            .removeSuffix("/v1")
            .trimEnd('/')
        val psUrl = "$ollamaRoot/api/ps"

        val connection = (URL(psUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 1_500
            readTimeout = 2_500
            setRequestProperty("Accept", "application/json")
        }

        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = if (stream != null) {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }

            if (code !in 200..299) {
                throw HttpStatusException(statusCode = code, message = "HTTP $code from $psUrl")
            }

            parseRunningOllamaModelsJson(responseText)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * 同步通知本机 Ollama 卸载指定模型权重 (`keep_alive = 0`) 并等待服务端完成内存解绑返回：
     * @return 是否成功收到服务端 2xx 卸载确认
     */
    fun unloadLocalOllamaModel(
        baseUrl: String,
        modelName: String
    ): Boolean {
        val trimmedModel = modelName.trim()
        if (trimmedModel.isEmpty()) return false

        return runCatching {
            val ollamaRoot = baseUrl.trim()
                .trimEnd('/')
                .removeSuffix("/v1")
                .trimEnd('/')
            val unloadUrl = "$ollamaRoot/api/generate"

            val connection = (URL(unloadUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 2_000
                // 22GB 大模型从显存+内存解绑页表可能耗时 1~5s，预留 15s 确保同步等其彻底退场后再返回
                readTimeout = 15_000
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            try {
                val escapedModel = trimmedModel.replace("\\", "\\\\").replace("\"", "\\\"")
                val payload = """{"model":"$escapedModel","keep_alive":0}"""

                OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { writer ->
                    writer.write(payload)
                    writer.flush()
                }
                val code = connection.responseCode
                val respStream = if (code in 200..299) connection.inputStream else connection.errorStream
                if (respStream != null) {
                    BufferedReader(InputStreamReader(respStream, StandardCharsets.UTF_8)).use { it.readText() }
                }
                Log.i(TAG, "🧹 [防 OOM 显存保护] Ollama 已完成旧模型 [$trimmedModel] 显存释放 (HTTP $code)")
                code in 200..299
            } finally {
                connection.disconnect()
            }
        }.onFailure { err ->
            Log.d(TAG, "卸载旧模型 [$trimmedModel] 跳过: ${err.message}")
        }.getOrDefault(false)
    }

    internal fun parseRunningOllamaModelsJson(rawJson: String): List<String> {
        val trimmed = rawJson.trim()
        require(trimmed.startsWith("{") && trimmed.endsWith("}")) {
            "Invalid /api/ps JSON payload"
        }
        if (!MODELS_ARRAY_REGEX.containsMatchIn(trimmed)) return emptyList()

        return MODEL_NAME_FIELD_REGEX.findAll(trimmed)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    internal fun isSameOllamaModelTag(modelA: String, modelB: String): Boolean {
        fun normalize(raw: String): String {
            val lower = raw.trim().lowercase(Locale.ROOT)
            return if (':' in lower) lower else "$lower:latest"
        }
        return normalize(modelA) == normalize(modelB)
    }

    internal fun parseModelListJson(rawJson: String): List<String> {
        val trimmed = rawJson.trim()
        require(trimmed.startsWith("{") && trimmed.endsWith("}")) {
            "Invalid model list JSON payload"
        }

        val result = mutableListOf<String>()
        if (DATA_ARRAY_REGEX.containsMatchIn(trimmed)) {
            MODEL_ID_FIELD_REGEX.findAll(trimmed).forEach { match ->
                val id = match.groupValues[1].trim()
                if (id.isNotEmpty() && !isNonChatUtilityModel(id)) {
                    result.add(id)
                }
            }
        }
        if (MODELS_ARRAY_REGEX.containsMatchIn(trimmed)) {
            MODEL_NAME_FIELD_REGEX.findAll(trimmed).forEach { match ->
                val name = match.groupValues[1].trim()
                if (name.isNotEmpty() && !isNonChatUtilityModel(name)) {
                    result.add(name)
                }
            }
        }

        return result.distinct()
    }

    internal fun isNonChatUtilityModel(modelId: String): Boolean {
        val lower = modelId.lowercase(Locale.ROOT)
        return lower.contains("embed") ||
            lower.contains("bge-") ||
            lower.contains("rerank") ||
            lower.contains("whisper") ||
            lower.contains("tts-") ||
            lower.contains("all-minilm") ||
            lower.contains("paraphrase-")
    }

    private fun executeChatCompletionHttp(
        endpoint: AiEndpointConfig,
        systemPrompt: String,
        userPrompt: String,
        enforceExtendedParams: Boolean
    ): Result<String> = runCatching {
        val fullUrl = "${endpoint.baseUrl.trimEnd('/')}/chat/completions"
        val connection = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = endpoint.connectTimeoutMs
            readTimeout = endpoint.readTimeoutMs
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            if (endpoint.apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${endpoint.apiKey}")
            }
        }

        try {
            val payload = JSONObject().apply {
                put("model", endpoint.modelName)
                put("temperature", 0.15)
                put("max_tokens", 512)
                put("stream", false)
                if (enforceExtendedParams) {
                    put("response_format", JSONObject().put("type", "json_object"))
                    if (isHybridThinkingModel(endpoint.modelName)) {
                        // 关闭 Qwen 3.5 / 3.6 MoE 默认开启的深度长思考链，使耗时从 15s+ 降至 ~1.2s 直吐纯净 JSON
                        put("reasoning_effort", "none")
                    }
                }
                val messagesArray = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userPrompt))
                put("messages", messagesArray)
            }

            OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = if (stream != null) {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }

            if (code !in 200..299) {
                throw HttpStatusException(
                    statusCode = code,
                    message = "HTTP $code from $fullUrl: ${responseText.take(300)}"
                )
            }

            responseText
        } finally {
            connection.disconnect()
        }
    }

    private fun parseCompletionResponse(
        rawHttpBody: String,
        fallbackModelName: String,
        isReplyableChat: Boolean,
        latencyMs: Long
    ): LlmSessionAnalysisResult {
        val root = JSONObject(rawHttpBody)
        val actualModel = root.optString("model").ifBlank { fallbackModelName }
        val choices = root.optJSONArray("choices")
            ?: throw IllegalStateException("Missing 'choices' array in response")
        if (choices.length() == 0) {
            throw IllegalStateException("Empty 'choices' array in response")
        }

        val messageObj = choices.getJSONObject(0).optJSONObject("message")
            ?: throw IllegalStateException("Missing 'message' object in choice[0]")

        val rawContent = messageObj.optString("content", "").trim()
        val cleanJsonStr = extractPureJsonObject(rawContent)
        val resultJson = JSONObject(cleanJsonStr)

        // 兼容 2B / 8B 模型可能出现的同义键名或字符串型数字
        val rawScore = extractFlexibleInt(
            json = resultJson,
            keys = listOf("urgencyScore", "urgency_score", "score"),
            defaultVal = 50
        ).coerceIn(0, 100)

        val summary = extractFlexibleString(
            json = resultJson,
            keys = listOf("summary", "aiSummary", "ai_summary")
        ).replace("\n", " ").trim()

        val smartReplies = if (!isReplyableChat) {
            emptyList()
        } else {
            extractFlexibleStringList(
                json = resultJson,
                keys = listOf("smartReplies", "smart_replies", "replies")
            ).take(2)
        }

        val isVerificationCode = resultJson.optBoolean(
            "isAuthCodeOrPrompt",
            resultJson.optBoolean(
                "is_auth_code_or_prompt",
                resultJson.optBoolean(
                    "isVerificationCode",
                    resultJson.optBoolean("isAuthCode", false)
                )
            )
        )

        return LlmSessionAnalysisResult(
            aiScore = rawScore,
            summary = summary,
            smartReplies = smartReplies,
            isVerificationCode = isVerificationCode,
            modelUsed = actualModel,
            latencyMs = latencyMs
        )
    }

    /**
     * 剥离可能残留的 `<think>...</think>` 思考块与 Markdown 代码围栏，精准截取最外层 `{ ... }`
     */
    private fun extractPureJsonObject(rawContent: String): String {
        val withoutThink = rawContent
            .replace(THINK_BLOCK_REGEX, "")
            .trim()

        val firstBrace = withoutThink.indexOf('{')
        val lastBrace = withoutThink.lastIndexOf('}')
        if (firstBrace == -1 || lastBrace == -1 || lastBrace <= firstBrace) {
            throw IllegalStateException("No valid JSON object found in LLM output: ${rawContent.take(200)}")
        }
        return withoutThink.substring(firstBrace, lastBrace + 1)
    }

    private fun extractFlexibleInt(json: JSONObject, keys: List<String>, defaultVal: Int): Int {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val value = json.opt(key)
            when (value) {
                is Number -> return value.toInt()
                is String -> value.trim().toFloatOrNull()?.toInt()?.let { return it }
            }
        }
        return defaultVal
    }

    private fun extractFlexibleString(json: JSONObject, keys: List<String>): String {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val str = json.optString(key, "").trim()
            if (str.isNotEmpty()) return str
        }
        return ""
    }

    private fun extractFlexibleStringList(json: JSONObject, keys: List<String>): List<String> {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val raw = json.opt(key)
            when (raw) {
                is JSONArray -> {
                    val list = mutableListOf<String>()
                    for (i in 0 until raw.length()) {
                        val item = raw.optString(i, "").trim()
                        if (item.isNotEmpty()) list.add(item)
                    }
                    return list
                }
                is String -> {
                    val trimmed = raw.trim()
                    if (trimmed.isNotEmpty()) return listOf(trimmed)
                }
            }
        }
        return emptyList()
    }

    /**
     * 针对 2B / 8B 轻量模型高度凝练的系统提示词：
     * - 明确对齐四级色阶评分标尺；
     * - 强约束输出语言（防止 Llama 3.1 收到中文消息却回英文摘要）；
     * - 对 Qwen3/3.5 自动附加 `/no_think` 软开关，大幅压缩本地推理时延。
     */
    private fun buildSystemPrompt(
        targetLanguage: AppLanguage,
        isReplyableChat: Boolean,
        modelName: String
    ): String {
        val langInstruction = when (targetLanguage) {
            AppLanguage.ZH -> "你必须严格使用【简体中文】编写 summary 和 smartReplies（绝不允许输出英文摘要）。"
            AppLanguage.EN -> "Write 'summary' and 'smartReplies' strictly in concise English."
            AppLanguage.SV -> "Skriv 'summary' och 'smartReplies' strikt på kortfattad svenska."
        }

        val replyRule = if (isReplyableChat) {
            "Provide 1 or 2 ultra-short natural quick replies (<=12 chars each) in 'smartReplies', or [] if no reply is needed."
        } else {
            "This is a non-replyable system/service push; 'smartReplies' MUST be an empty array []."
        }

        val qwenNoThinkSuffix = if (isQwen3Family(modelName)) "\n/no_think" else ""

        return """
            You are InboxZero's calm notification triage engine. Analyze the mobile notification session and output ONLY a valid JSON object.
            $langInstruction

            Urgency Score Rubric (integer 0..100):
            - 85..98 (Critical/Red): Short-lived verification codes (验证码/OTP/2FA), urgent deadlines from mentor/boss/client, or @me production/lab emergencies.
            - 70..84 (High/Red): Direct personal/work requests needing action today, or express/locker parcel pickup codes (快递取件码).
            - 45..69 (Medium/Amber): Routine office/course announcements, or non-urgent casual private questions (e.g., friend/roommate asking a casual favor with no rush).
            - 20..44 (Low/Green): Group chat idle chatter, second-hand/group-buy posts, or passive social likes/bookmarks ("赞了/收藏了").
            - 5..19 (Noise/Gray): Commercial ads, e-commerce coupons/discounts ("满减/疯抢/百亿补贴/福利码/退订回T"), game sales, promotional broadcasts.

            Summary & Short-Lived Sign-in Auth Rules:
            - 'summary': 1 calm, objective sentence (<=28 Chinese chars or <=15 words), no exclamation spam. Keep exact code digits ONLY when a code actually exists in the text; if there is no code, NEVER append phrases like "验证码：无".
            - 'isAuthCodeOrPrompt': true ONLY when this notification is directly delivering a real short-lived security verification code (OTP/2FA/动态验证码) OR an active login approval request waiting for user confirmation right now (新设备请求登录确认 / Authenticator 批准登录).
            - STRICT EXCLUSIONS: 'isAuthCodeOrPrompt' MUST be false for ALL other messages — including urgent work/thesis deadlines, server alerts, parcel/food pickup codes (快递取件码/取餐码), promo codes ("福利码/优惠码"), post-login warnings ("已在异地登录成功"), or human chats merely complaining about codes (e.g., "收不到验证码").
            - $replyRule

            Exact JSON Schema:
            {"urgencyScore": 85, "isAuthCodeOrPrompt": false, "summary": "...", "smartReplies": ["...", "..."]}$qwenNoThinkSuffix
        """.trimIndent()
    }

    private fun buildUserPrompt(
        appDisplayName: String,
        contextMessages: List<MessageEntity>,
        modelName: String
    ): String {
        val latest = contextMessages.last()
        val typeLabel = when (latest.senderInfo.messageType) {
            1 -> "Private Chat"
            2 -> "Group Chat (${latest.senderInfo.groupName ?: latest.title})"
            else -> "System/Service Notification"
        }
        val hasUnreadMention = contextMessages.any { !it.interactionState.isRead && it.senderInfo.isMentioned }

        val timeline = contextMessages.joinToString("\n") { msg ->
            val tag = if (msg.aiMetadata.aiProcessStatus == 0) "[NEW]" else "[CONTEXT]"
            val attach = when (msg.attachmentType) {
                1 -> "[Image] "
                2 -> "[Voice] "
                else -> ""
            }
            "$tag ${msg.senderInfo.senderName}: $attach${msg.content}"
        }

        val qwenNoThinkSuffix = if (isQwen3Family(modelName)) "\n/no_think" else ""

        return """
            App: $appDisplayName
            Type: $typeLabel
            Mentioned (@me): $hasUnreadMention
            Messages:
            $timeline$qwenNoThinkSuffix
        """.trimIndent()
    }

    private fun isQwen3Family(modelName: String): Boolean {
        val lower = modelName.lowercase(Locale.ROOT)
        // 仅初代 qwen3 使用文本后缀 /no_think；qwen3.5 / qwen3.6 已升级为协议层 reasoning_effort="none"
        return lower.contains("qwen3") && !lower.contains("qwen3.5") && !lower.contains("qwen3.6")
    }

    private fun isHybridThinkingModel(modelName: String): Boolean {
        val lower = modelName.lowercase(Locale.ROOT)
        return lower.contains("qwen3") || lower.contains("qwq")
    }

    private class HttpStatusException(
        val statusCode: Int,
        override val message: String
    ) : Exception(message)

    companion object {
        private const val TAG = "InboxZero_AiClient"
        private const val TAG_BENCHMARK = "InboxZero_AI_Benchmark"
        private val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
        private val DATA_ARRAY_REGEX = Regex(""""data"\s*:\s*\[""")
        private val MODELS_ARRAY_REGEX = Regex(""""models"\s*:\s*\[""")
        private val MODEL_ID_FIELD_REGEX = Regex(""""id"\s*:\s*"([^"]+)"""")
        private val MODEL_NAME_FIELD_REGEX = Regex(""""name"\s*:\s*"([^"]+)"""")
    }
}
