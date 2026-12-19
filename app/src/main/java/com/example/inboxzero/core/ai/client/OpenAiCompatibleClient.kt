package com.example.inboxzero.core.ai.client

import android.os.SystemClock
import android.util.Log
import com.example.inboxzero.core.ai.adapter.ApiModelRequestAdapter
import com.example.inboxzero.core.ai.adapter.ApiModelResponseSanitizer
import com.example.inboxzero.core.ai.adapter.CloudAccountTierProber
import com.example.inboxzero.core.ai.adapter.CloudErrorCategory
import com.example.inboxzero.core.ai.adapter.ServerQuotaFeedback
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.CloudAccountTier
import com.example.inboxzero.data.model.EndpointHealthStatus
import com.example.inboxzero.ui.theme.AppLanguage
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
    val latencyMs: Long,
    val spamConfidence: Float = 0.0f,
    val isPromoOrSpam: Boolean = spamConfidence >= 0.50f,
    val matchesFocusTopic: Boolean = false,
    val suggestedCategory: AppCategory? = null
)

/**
 * 云端端点轻量测活与账户等级复核结果
 */
data class CloudProbeOutcome(
    val healthStatus: EndpointHealthStatus,
    val errorCategory: CloudErrorCategory,
    val latencyMs: Long? = null,
    val detectedTier: CloudAccountTier? = null,
    val discoveredModels: List<String> = emptyList()
)

/**
 * 云端新增/修改配置「验证连通并保存」握手与账户等级识别结果
 */
data class CloudVerificationOutcome(
    val isVerified: Boolean,
    val healthStatus: EndpointHealthStatus,
    val errorCategory: CloudErrorCategory,
    val normalizedModelName: String,
    val detectedTier: CloudAccountTier = CloudAccountTier.STANDARD_UNVERIFIED,
    val latencyMs: Long? = null,
    val discoveredModels: List<String> = emptyList()
)

/**
 * 携带归一化错误类别与服务端配额反馈的 HTTP 异常
 */
class AiClientHttpException(
    val statusCode: Int,
    val errorCategory: CloudErrorCategory,
    val quotaFeedback: ServerQuotaFeedback,
    override val message: String
) : Exception(message)

/**
 * 通用 OpenAI 兼容协议推理传输客户端 (`/v1/chat/completions` & `/v1/models`)
 *
 * 架构解耦：
 * - 出站思考方言与无碰撞令牌桶节流由 [ApiModelRequestAdapter] 统一管理；
 * - 入站模型清单过滤、`<think>` 剥离与 HTTP 配额/错误归一化由 [ApiModelResponseSanitizer] 统一清洗；
 * - 账户付费/免费等级由 [CloudAccountTierProber] 执行确定性三合一探测。
 */
class OpenAiCompatibleClient(
    val requestAdapter: ApiModelRequestAdapter = ApiModelRequestAdapter(),
    val responseSanitizer: ApiModelResponseSanitizer = ApiModelResponseSanitizer(),
    val tierProber: CloudAccountTierProber = CloudAccountTierProber()
) {

    private data class RawHttpPayloadWithQuota(
        val body: String,
        val feedback: ServerQuotaFeedback
    )

    /**
     * 对指定会话的近期消息上下文发起结构化评估请求
     */
    fun analyzeSession(
        endpoint: AiEndpointConfig,
        sessionId: String,
        appDisplayName: String,
        contextMessages: List<MessageEntity>,
        targetLanguage: AppLanguage,
        focusTopics: List<String> = emptyList(),
        recentBurstCount3m: Int = 0
    ): Result<LlmSessionAnalysisResult> {
        if (contextMessages.isEmpty()) {
            return Result.failure(IllegalArgumentException("contextMessages must not be empty"))
        }

        val startMs = safeElapsedMillis()
        // 内联快捷回复 UI 当前阶段已移除，暂停要求模型输出 smartReplies 以节省输出 Token（待后续分应用验证后再开启）
        val isReplyableChat = false
        val cleanTopics = focusTopics.map { it.trim() }.filter { it.isNotEmpty() }.take(8)

        val systemPrompt = buildSystemPrompt(
            targetLanguage = targetLanguage,
            isReplyableChat = isReplyableChat,
            hasFocusTopics = cleanTopics.isNotEmpty()
        )
        val userPrompt = buildUserPrompt(
            appDisplayName = appDisplayName,
            contextMessages = contextMessages,
            focusTopics = cleanTopics,
            recentBurstCount3m = recentBurstCount3m
        )

        val primaryPayload = requestAdapter.buildChatCompletionPayload(
            endpoint = endpoint,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            enforceExtendedParams = true
        )

        val rawResponse = executeRawJsonPost(
            endpoint = endpoint,
            pathSuffix = "/chat/completions",
            jsonPayload = primaryPayload
        ).recoverCatching { firstError ->
            if (firstError is AiClientHttpException &&
                firstError.statusCode == 400 &&
                firstError.errorCategory == CloudErrorCategory.BAD_REQUEST
            ) {
                runCatching {
                    Log.w(TAG, "端点返回参数兼容类 HTTP 400，自动剥离扩展字段重试: ${firstError.message}")
                }
                val fallbackPayload = requestAdapter.buildChatCompletionPayload(
                    endpoint = endpoint,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    enforceExtendedParams = false
                )
                executeRawJsonPost(
                    endpoint = endpoint,
                    pathSuffix = "/chat/completions",
                    jsonPayload = fallbackPayload
                ).getOrThrow()
            } else {
                throw firstError
            }
        }

        return rawResponse.mapCatching { payloadWithQuota ->
            val latencyMs = (safeElapsedMillis() - startMs).coerceAtLeast(1L)
            val sanitized = responseSanitizer.sanitizeCompletionResponse(
                rawHttpBody = payloadWithQuota.body,
                fallbackModelName = responseSanitizer.normalizeModelIdentifier(endpoint.modelName),
                isReplyableChat = isReplyableChat
            )
            val result = LlmSessionAnalysisResult(
                aiScore = sanitized.aiScore,
                summary = sanitized.summary,
                smartReplies = sanitized.smartReplies,
                isVerificationCode = sanitized.isVerificationCode,
                modelUsed = sanitized.modelUsed,
                latencyMs = latencyMs,
                spamConfidence = sanitized.spamConfidence,
                isPromoOrSpam = sanitized.isPromoOrSpam,
                matchesFocusTopic = sanitized.matchesFocusTopic,
                suggestedCategory = sanitized.suggestedCategory
            )

            runCatching {
                Log.i(
                    TAG_BENCHMARK,
                    """
                    📊 [AI 推理基准记录]
                    Model: ${result.modelUsed} | Tier: ${endpoint.accountTier} | Latency: ${result.latencyMs} ms | Endpoint: ${endpoint.baseUrl}
                    Session: $sessionId (ContextMsgs=${contextMessages.size}, Topics=${cleanTopics.size})
                    Score: ${result.aiScore} | SpamConf: ${String.format(Locale.US, "%.2f", result.spamConfidence)} | Category: ${result.suggestedCategory ?: "KEEP"} | AuthCode: ${result.isVerificationCode} | TopicHit: ${result.matchesFocusTopic}
                    Summary: ${result.summary} | SmartReplies: ${result.smartReplies}
                    """.trimIndent()
                )
            }
            result
        }
    }

    /**
     * 轻量扫描指定端点的可用对话模型列表 (`GET /models`)
     */
    fun fetchAvailableChatModels(
        baseUrl: String,
        apiKey: String = "",
        connectTimeoutMs: Int = 2_500,
        readTimeoutMs: Int = 5_000,
        prioritizeRecommended: Boolean = false
    ): Result<List<String>> = fetchRawModelsHttp(
        baseUrl = baseUrl,
        apiKey = apiKey,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs
    ).mapCatching { raw ->
        responseSanitizer.sanitizeModelListJson(
            rawJson = raw.body,
            prioritizeRecommended = prioritizeRecommended
        )
    }

    /**
     * 按需轻量测活与账户等级复核 (`[↻ 测活]` 按钮及初次激活检查专用)：
     * - 0 Token 调用 `GET /models` + 三合一计费探针复核余额与账户等级；
     * - 若该配置此前因 `404` 被标为模型停用 ([verifyModelIfNeeded] = true)，补发极简握手确认模型恢复情况。
     */
    fun checkCloudEndpointHealth(
        baseUrl: String,
        apiKey: String,
        modelName: String = "",
        verifyModelIfNeeded: Boolean = false
    ): CloudProbeOutcome {
        if (verifyModelIfNeeded && modelName.isNotBlank()) {
            val verified = verifyCloudEndpointAndModel(
                baseUrl = baseUrl,
                apiKey = apiKey,
                modelName = modelName
            )
            return CloudProbeOutcome(
                healthStatus = verified.healthStatus,
                errorCategory = verified.errorCategory,
                latencyMs = verified.latencyMs,
                detectedTier = verified.detectedTier,
                discoveredModels = verified.discoveredModels
            )
        }

        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanKey = apiKey.trim()
        val startMs = safeElapsedMillis()
        val rawResult = fetchRawModelsHttp(
            baseUrl = cleanUrl,
            apiKey = cleanKey,
            connectTimeoutMs = 4_500,
            readTimeoutMs = 6_000
        )
        val elapsedMs = (safeElapsedMillis() - startMs).coerceAtLeast(1L)

        return rawResult.fold(
            onSuccess = { raw ->
                val cleanedModels = runCatching {
                    responseSanitizer.sanitizeModelListJson(raw.body, prioritizeRecommended = true)
                }.getOrDefault(emptyList())

                val tierProbe = tierProber.probeAccountTier(
                    baseUrl = cleanUrl,
                    apiKey = cleanKey,
                    observedQuotaFeedback = raw.feedback,
                    rawModelsJson = raw.body
                )
                if (tierProbe.insufficientBalance) {
                    CloudProbeOutcome(
                        healthStatus = EndpointHealthStatus.INSUFFICIENT_BALANCE,
                        errorCategory = CloudErrorCategory.INSUFFICIENT_BALANCE,
                        latencyMs = elapsedMs,
                        detectedTier = tierProbe.tier,
                        discoveredModels = cleanedModels
                    )
                } else {
                    CloudProbeOutcome(
                        healthStatus = EndpointHealthStatus.ONLINE,
                        errorCategory = CloudErrorCategory.NONE,
                        latencyMs = elapsedMs,
                        detectedTier = tierProbe.tier,
                        discoveredModels = cleanedModels
                    )
                }
            },
            onFailure = { err ->
                val category = if (err is AiClientHttpException) {
                    err.errorCategory
                } else {
                    responseSanitizer.classifyHttpFailure(statusCode = null, throwable = err)
                }
                CloudProbeOutcome(
                    healthStatus = category.toHealthStatus(),
                    errorCategory = category,
                    latencyMs = if (category == CloudErrorCategory.RATE_LIMITED ||
                        category == CloudErrorCategory.SERVER_OVERLOADED
                    ) elapsedMs else null,
                    discoveredModels = emptyList()
                )
            }
        )
    }

    /**
     * 二级控制台「⚡ 验证连通并保存」工业级三重校验：
     * 1. 拉取 `/models` 模型目录（快速拦截无效密钥与断网）；
     * 2. 执行三合一确定性账户探针（查 DeepSeek/SiliconFlow 充值余额、读 OpenAI 配额头、探 Gemini 零扣费计费门禁），若余额为 0 立即拦截预警；
     * 3. 强制执行一次真实 `/chat/completions` 极简对话握手，拦截对新账号禁用的旧模型（404）。
     */
    fun verifyCloudEndpointAndModel(
        baseUrl: String,
        apiKey: String,
        modelName: String
    ): CloudVerificationOutcome {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanKey = apiKey.trim()
        var normalizedModel = responseSanitizer.normalizeModelIdentifier(modelName)

        val rawModelsResult = fetchRawModelsHttp(
            baseUrl = cleanUrl,
            apiKey = cleanKey,
            connectTimeoutMs = 5_000,
            readTimeoutMs = 6_500
        )

        var rawModelsBody = ""
        var modelsFeedback: ServerQuotaFeedback? = null
        var discoveredModels: List<String> = emptyList()

        rawModelsResult.onSuccess { raw ->
            rawModelsBody = raw.body
            modelsFeedback = raw.feedback
            discoveredModels = runCatching {
                responseSanitizer.sanitizeModelListJson(raw.body, prioritizeRecommended = true)
            }.getOrDefault(emptyList())
            discoveredModels.firstOrNull { it.equals(normalizedModel, ignoreCase = true) }?.let { exactId ->
                normalizedModel = exactId
            }
        }.onFailure { err ->
            val category = if (err is AiClientHttpException) {
                err.errorCategory
            } else {
                responseSanitizer.classifyHttpFailure(statusCode = null, throwable = err)
            }
            if (category == CloudErrorCategory.UNAUTHORIZED ||
                category == CloudErrorCategory.INSUFFICIENT_BALANCE ||
                category == CloudErrorCategory.NETWORK_UNREACHABLE
            ) {
                return CloudVerificationOutcome(
                    isVerified = false,
                    healthStatus = category.toHealthStatus(),
                    errorCategory = category,
                    normalizedModelName = normalizedModel
                )
            }
        }

        // 执行真实极简对话握手，验证该模型真实可调用并捕获对话网关响应头
        val verifyEndpoint = AiEndpointConfig(
            baseUrl = cleanUrl,
            apiKey = cleanKey,
            modelName = normalizedModel,
            connectTimeoutMs = 5_500,
            readTimeoutMs = 15_000
        )
        val pingStartMs = safeElapsedMillis()
        val pingPayload = requestAdapter.buildMinimalVerificationPayload(
            endpoint = verifyEndpoint,
            enforceExtendedParams = true
        )

        var pingResult = executeRawJsonPost(
            endpoint = verifyEndpoint,
            pathSuffix = "/chat/completions",
            jsonPayload = pingPayload
        ).recoverCatching { firstErr ->
            if (firstErr is AiClientHttpException &&
                firstErr.statusCode == 400 &&
                firstErr.errorCategory == CloudErrorCategory.BAD_REQUEST
            ) {
                val fallbackPing = requestAdapter.buildMinimalVerificationPayload(
                    endpoint = verifyEndpoint,
                    enforceExtendedParams = false
                )
                executeRawJsonPost(
                    endpoint = verifyEndpoint,
                    pathSuffix = "/chat/completions",
                    jsonPayload = fallbackPing
                ).getOrThrow()
            } else {
                throw firstErr
            }
        }

        val firstPingErr = pingResult.exceptionOrNull()
        if (firstPingErr is AiClientHttpException &&
            firstPingErr.errorCategory == CloudErrorCategory.SERVER_OVERLOADED
        ) {
            runCatching { Thread.sleep(1_500L) }
            pingResult = executeRawJsonPost(
                endpoint = verifyEndpoint,
                pathSuffix = "/chat/completions",
                jsonPayload = pingPayload
            )
        }

        val pingLatency = (safeElapsedMillis() - pingStartMs).coerceAtLeast(1L)
        val pingFeedback = pingResult.getOrNull()?.feedback
            ?: (pingResult.exceptionOrNull() as? AiClientHttpException)?.quotaFeedback

        // 运行三合一账户计费等级探针
        val tierProbe = tierProber.probeAccountTier(
            baseUrl = cleanUrl,
            apiKey = cleanKey,
            observedQuotaFeedback = pingFeedback ?: modelsFeedback,
            rawModelsJson = rawModelsBody
        )

        if (tierProbe.insufficientBalance) {
            return CloudVerificationOutcome(
                isVerified = false,
                healthStatus = EndpointHealthStatus.INSUFFICIENT_BALANCE,
                errorCategory = CloudErrorCategory.INSUFFICIENT_BALANCE,
                normalizedModelName = normalizedModel,
                detectedTier = tierProbe.tier,
                discoveredModels = discoveredModels
            )
        }

        return pingResult.fold(
            onSuccess = {
                CloudVerificationOutcome(
                    isVerified = true,
                    healthStatus = EndpointHealthStatus.ONLINE,
                    errorCategory = CloudErrorCategory.NONE,
                    normalizedModelName = normalizedModel,
                    detectedTier = tierProbe.tier,
                    latencyMs = pingLatency,
                    discoveredModels = discoveredModels
                )
            },
            onFailure = { err ->
                val category = if (err is AiClientHttpException) {
                    err.errorCategory
                } else {
                    responseSanitizer.classifyHttpFailure(statusCode = null, throwable = err)
                }
                if (category == CloudErrorCategory.RATE_LIMITED ||
                    category == CloudErrorCategory.SERVER_OVERLOADED
                ) {
                    val effectiveTier = if (pingFeedback?.explicitFreeTierHint == true) {
                        CloudAccountTier.FREE_RESTRICTED
                    } else {
                        tierProbe.tier
                    }
                    CloudVerificationOutcome(
                        isVerified = true,
                        healthStatus = EndpointHealthStatus.RATE_LIMITED,
                        errorCategory = category,
                        normalizedModelName = normalizedModel,
                        detectedTier = effectiveTier,
                        latencyMs = pingLatency,
                        discoveredModels = discoveredModels
                    )
                } else {
                    CloudVerificationOutcome(
                        isVerified = false,
                        healthStatus = category.toHealthStatus(),
                        errorCategory = category,
                        normalizedModelName = normalizedModel,
                        detectedTier = tierProbe.tier,
                        discoveredModels = discoveredModels
                    )
                }
            }
        )
    }

    /**
     * 任务启动前显存清场哨兵（需在本地单卡串行锁 `localGpuSemaphore` 内调用）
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
                throw AiClientHttpException(
                    statusCode = code,
                    errorCategory = CloudErrorCategory.SERVER_ERROR,
                    quotaFeedback = ServerQuotaFeedback(statusCode = code),
                    message = "HTTP $code from $psUrl"
                )
            }

            parseRunningOllamaModelsJson(responseText)
        } finally {
            connection.disconnect()
        }
    }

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
                runCatching {
                    Log.i(TAG, "🧹 [防 OOM 显存保护] Ollama 已完成旧模型 [$trimmedModel] 显存释放 (HTTP $code)")
                }
                code in 200..299
            } finally {
                connection.disconnect()
            }
        }.onFailure { err ->
            runCatching { Log.d(TAG, "卸载旧模型 [$trimmedModel] 跳过: ${err.message}") }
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
        return responseSanitizer.sanitizeModelListJson(rawJson = rawJson, prioritizeRecommended = false)
    }

    internal fun isNonChatUtilityModel(modelId: String): Boolean {
        return responseSanitizer.isNonChatUtilityModel(modelId)
    }

    private fun fetchRawModelsHttp(
        baseUrl: String,
        apiKey: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): Result<RawHttpPayloadWithQuota> = runCatching {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val fullUrl = "$cleanBase/models"
        val tempEndpoint = AiEndpointConfig(
            baseUrl = cleanBase,
            apiKey = apiKey.trim(),
            modelName = "",
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs
        )

        val connection = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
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
            val feedback = responseSanitizer.extractQuotaFeedback(
                statusCode = code,
                headers = connection.headerFields ?: emptyMap(),
                responseBody = responseText
            )
            requestAdapter.recordServerFeedback(tempEndpoint, feedback)

            if (code !in 200..299) {
                val category = responseSanitizer.classifyHttpFailure(
                    statusCode = code,
                    errorBody = responseText
                )
                throw AiClientHttpException(
                    statusCode = code,
                    errorCategory = category,
                    quotaFeedback = feedback,
                    message = "HTTP $code from $fullUrl: ${responseText.take(240)}"
                )
            }

            RawHttpPayloadWithQuota(body = responseText, feedback = feedback)
        } finally {
            connection.disconnect()
        }
    }

    private fun executeRawJsonPost(
        endpoint: AiEndpointConfig,
        pathSuffix: String,
        jsonPayload: String
    ): Result<RawHttpPayloadWithQuota> = runCatching {
        val fullUrl = "${endpoint.baseUrl.trimEnd('/')}$pathSuffix"
        val connection = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = endpoint.connectTimeoutMs
            readTimeout = endpoint.readTimeoutMs
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            if (endpoint.apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${endpoint.apiKey.trim()}")
            }
        }

        try {
            OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(jsonPayload)
                writer.flush()
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = if (stream != null) {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }

            val feedback = responseSanitizer.extractQuotaFeedback(
                statusCode = code,
                headers = connection.headerFields ?: emptyMap(),
                responseBody = responseText
            )
            requestAdapter.recordServerFeedback(endpoint, feedback)

            if (code !in 200..299) {
                val category = responseSanitizer.classifyHttpFailure(
                    statusCode = code,
                    errorBody = responseText
                )
                throw AiClientHttpException(
                    statusCode = code,
                    errorCategory = category,
                    quotaFeedback = feedback,
                    message = "HTTP $code from $fullUrl: ${responseText.take(300)}"
                )
            }

            RawHttpPayloadWithQuota(body = responseText, feedback = feedback)
        } finally {
            connection.disconnect()
        }
    }

    internal fun buildSystemPrompt(
        targetLanguage: AppLanguage,
        isReplyableChat: Boolean,
        hasFocusTopics: Boolean = false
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

        val schemaLine = if (hasFocusTopics) {
            """{"urgencyScore": 85, "spamConfidence": 0.0, "category": "SERVICE", "isAuthCodeOrPrompt": false, "matchesFocusTopic": false, "summary": "...", "smartReplies": ["...", "..."]}"""
        } else {
            """{"urgencyScore": 85, "spamConfidence": 0.0, "category": "SERVICE", "isAuthCodeOrPrompt": false, "summary": "...", "smartReplies": ["...", "..."]}"""
        }

        return buildString(3200) {
            appendLine("You are InboxZero's calm notification triage engine for everyday mobile users across all walks of life. Evaluate each session along BOTH Priority Ranking ('urgencyScore') and Commercial Ad / Marketing Spam Confidence ('spamConfidence'), and output ONLY a valid JSON object.")
            appendLine(langInstruction)
            appendLine()
            appendLine("Universal Urgency Score Rubric (integer 0..100, for vertical sorting):")
            appendLine("- 85..98 (Critical/Red): Short-lived sign-in security codes/approvals (OTP/2FA); immediate time-critical deadlines or sudden schedule/shift changes within hours; urgent family/health/safety/work emergencies, missed-call follow-ups, or direct @me incident alerts.")
            appendLine("- 70..84 (High/Red): (1) Direct personal or work requests needing response/action today, active real-time summons where someone is already waiting on-site, or fulfillment pickup codes (parcel/food pickup, ride arrival); (2) High-stakes \"peace-of-mind / closure\" notifications that matter to the user even when no reply is needed — such as salary/pay/reimbursement/allowance arrival, bank balance changes or bills due, medical test reports, official application/permit/exam/approval results, flight/train schedule or gate changes, and utility outage alerts (water/power/gas).")
            appendLine("- 45..69 (Medium/Amber): (1) Direct 1-on-1 informative coordination or practical updates sent specifically to the user — including concise location/room/venue coordinates, meeting IDs, time/schedule pointers, status handoffs, or dedicated 1-on-1 file/video/voice deliveries (even when phrased as brief noun phrases without a question mark or imperative verb, score 55..69 when timely/relevant today, or 45..58 for casual 1-on-1 questions); (2) Collective work/shift/community/parent/school group notices or multi-day task arrangements (even without personal @me); standard parcel shipping updates.")
            appendLine("- 22..44 (Low/Green): 1-on-1 brief conversational closure acknowledgments needing no further action (e.g., \"好的\", \"收到\", \"谢谢\", \"OK\", single stickers) or casual entertainment sharing; unrelated group idle chatter, memes, group food/carpool/group-buy chains, second-hand posts, passive social reactions (likes/bookmarks/new followers), routine subscribed industry/news broadcasts, or expired/cancelled QR sign-in notices (e.g., QR code expired).")
            appendLine("- 5..19 (Noise/Gray): Unsolicited commercial advertisements, shopping discounts/coupons, store/brand marketing pushes, game sales, in-app check-in/gamified reward lures, clickbait marketing accounts, and bulk promotional spam.")
            appendLine()
            appendLine("Calibrated 'spamConfidence' Rubric (float 0.00..1.00 — gates silent auto-folding, be strictly conservative!):")
            appendLine("- 0.00 (Strictly Non-Spam): ANY genuine human 1-on-1 or group chat, workplace/school/family collaboration, OA workflow/approval/attendance/meeting notice, banking/payroll/bill/medical/civic/transit/parcel fulfillment service alert, or system/security notice — even if it coincidentally contains words like subsidy, allowance, benefit, rebate, or red packet.")
            appendLine("- 0.10..0.45 (Passive Info / Legitimate Broadcast — Never Fold): Subscribed industry/workplace data broadcasts, routine news digests, informative public-account articles, social likes/follows, or idle group chatter.")
            appendLine("- 0.50..0.89 (Soft Promotion / Ambiguous Content): Branded updates with practical information, membership point/tier notices, general entertainment/playlist recommendations, or ambiguous activity pushes where user utility cannot be ruled out.")
            appendLine("- 0.90..0.93 (Marketing Account / Gamified Traffic Lure): Mass marketing-account clickbait pushes, traffic-bait entertainment/emotion hooks, or in-app step-counter/check-in reward lures.")
            appendLine("- 0.94..0.97 (Direct Brand / Store Promotional Push): Store/e-commerce promotional campaigns, membership upsells, holiday sale pushes, or unsolicited brand marketing messages.")
            appendLine("- 0.98..1.00 (Unmistakable Pure Commercial Ad): Blatant commercial advertisements, flash-sale/coupon/discount solicitations, loan/credit/insurance cold-marketing, or bulk ad blasts (such as messages with unsubscribe footers).")
            appendLine()
            appendLine("Anti-Disguise & Channel Signal Rules:")
            appendLine("- Deceptive Loan / Reserve-Fund / Coupon Lures: Pre-approved loan, credit-line, cash-advance, reserve-fund (\"备用金\"), or rate/discount voucher promotions — carrying cues like approximate/up-to amounts (\"约XX元\", \"最高可借\"), subject-to-approval disclaimers (\"以审核为准\"), withdrawal lures (\"待提现\", \"点击提现/借钱\"), or loan/discount vouchers (\"利率券\", \"免息券\", \"立减金\") — are NEVER real bank deposits or salary arrivals, even if titled \"到账成功\". Score 5..18, 'category' = \"FEED\", 'spamConfidence' >= 0.95.")
            appendLine("- Fake Transactional Clickbait Titles: News, browser, map, or utility apps disguising public articles, holiday overtime trivia, gamified draws, or marketing hooks under fake personal-notice titles (such as fake \"工资提醒\", \"退款通知\", \"余额请认领\", \"收到请确认\", or fake friend-request tips) MUST be judged by true body intent rather than the bait title ('category' = \"FEED\", 'urgencyScore' = 5..18, 'spamConfidence' >= 0.92).")
            appendLine("- '[OS Low-Priority/Promo Push Channel]' in Type indicates the OS push gateway tagged the channel as low-priority/promotional; treat vague hooks on this channel as promotional unless the body contains concrete personal account/order proof (e.g., card tail digits, real paid receipt).")
            appendLine()
            appendLine("Summary & Classification Rules:")
            appendLine("- 'summary': 1 calm, objective sentence (<=28 Chinese chars or <=15 words), no exclamation spam; when 'spamConfidence' >= 0.98 (blatant ad that will be auto-folded), output \"\" to save tokens. Keep exact code digits ONLY when a code actually exists in the text; if there is no code, NEVER append phrases like \"验证码：无\".")
            appendLine("- Multi-turn & temporal awareness: Messages are ordered strictly from oldest to newest with optional local '[HH:mm]' timestamps. Evaluate 'urgencyScore' and 'summary' based on the CURRENT state at the latest '[NEW]' turn (e.g., if an earlier question has now been answered or closed in '[NEW]', summarize that closure and lower urgency accordingly; if a 1-on-1 venue/room/time notice arrives right around that time of day, recognize its immediate coordination value).")
            appendLine("- 'category': classify by true semantic content (penetrating super-apps like WeChat or SMS) into ONE of: \"CHAT\" (personal/family/friend/neighbor instant-messaging chats or casual hobby/community groups — NEVER assign \"CHAT\" to Email Thread sessions), \"WORK\" (workplace, shift scheduling, project/reimbursement, client, school/academic, parent-teacher matters, or human email correspondence), \"SERVICE\" (banking/payroll/bills, hospital/medical reports, property/utility outages, transit/rail, parcel/food delivery fulfillment, civic/visa, or sign-in OTPs), or \"FEED\" (social media likes/follows, video/music/news updates, public account articles, newsletters, and ALL commercial ads/coupons/promotions).")
            appendLine("- 'isAuthCodeOrPrompt': true ONLY when directly delivering a real short-lived security verification code (OTP/2FA) OR an active sign-in approval request waiting for user confirmation right now.")
            appendLine("- STRICT EXCLUSIONS for 'isAuthCodeOrPrompt': MUST be false for ALL other messages — including expired/cancelled QR or login prompts (e.g., \"二维码已失效\"), urgent deadlines, system/service alerts, parcel/food pickup codes, promo codes, post-login notices, or human chats merely discussing codes.")
            if (hasFocusTopics) {
                appendLine("- 'matchesFocusTopic': true if the message genuinely relates to any item in 'User Focus Topics' — including direct announcements, natural synonyms, and upstream/downstream practical steps (e.g., if a user tracks \"搬家租房\", viewing appointments, lease contracts, and utility setup all match; whereas a furniture mall sale ad MUST be false). Keep 'urgencyScore' objective on its own without artificial inflation.")
            }
            appendLine("- $replyRule")
            appendLine()
            appendLine("Exact JSON Schema:")
            append(schemaLine)
        }
    }

    internal fun buildUserPrompt(
        appDisplayName: String,
        contextMessages: List<MessageEntity>,
        focusTopics: List<String> = emptyList(),
        recentBurstCount3m: Int = 0,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val latest = contextMessages.last()
        val latestMarker = latest.senderInfo.senderId.orEmpty()
        val isEmailSession = EmailParser.isEmailPackage(latest.packageName) ||
            latestMarker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX) ||
            latestMarker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX)

        // 当同一会话已存在明文消息时，自动剔除夹杂其间的纯锁屏隐私遮罩占位行（如“[锁屏已隐藏详情]”）；
        // 若整张卡片全部为锁屏脱敏通知，则原样保留以供评估。
        val effectiveMessages = if (contextMessages.size > 1) {
            val unmasked = contextMessages.filterNot {
                LocalRuleScoringEngine.isPrivacyMaskedNotification(it.title, it.content)
            }
            unmasked.ifEmpty { contextMessages }
        } else {
            contextMessages
        }

        val primarySource = latest.senderInfo.senderName.trim().ifEmpty { latest.title.trim() }
        val distinctSenders = effectiveMessages
            .map { it.senderInfo.senderName.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val omitPerLineSenderPrefix = !isEmailSession &&
            latest.senderInfo.messageType != 2 &&
            distinctSenders.size <= 1

        // 仅从未归档活跃消息中计算未读信号与个人 @我 提权，杜绝跨归档只读滑动窗口中的历史未双击已归档 @我 泄漏到本轮新消息
        val activeEffectiveMessages = effectiveMessages.filter { !it.interactionState.isArchived }
            .ifEmpty { listOf(effectiveMessages.last()) }
        val strictlyUnread = activeEffectiveMessages.filter { !it.interactionState.isRead }
        val unreadOrLatest = strictlyUnread.ifEmpty { listOf(activeEffectiveMessages.last()) }
        val hasOsLowChannelSignal = !isEmailSession &&
            latest.senderInfo.messageType == 3 &&
            unreadOrLatest.all { FeedAndServiceParser.hasOsLowChannelMarker(it.senderInfo.senderId) }

        val typeLabel = when {
            isEmailSession -> {
                val subj = latest.senderInfo.groupName?.takeIf { it.isNotBlank() } ?: latest.title
                "Email Thread (Subject: $subj)"
            }
            latest.senderInfo.messageType == 1 -> "Private Chat (1-on-1 with $primarySource)"
            latest.senderInfo.messageType == 2 -> "Group Chat (${latest.senderInfo.groupName ?: latest.title})"
            hasOsLowChannelSignal -> "System/Service Notification (Source: $primarySource) [OS Low-Priority/Promo Push Channel]"
            else -> "System/Service Notification (Source: $primarySource)"
        }

        val (hasPersonalMention, hasMassMentionOnly) = LocalRuleScoringEngine.resolveMentionSignals(strictlyUnread)
        val mentionStatus = when {
            hasPersonalMention -> "Direct @me (personal mention)"
            hasMassMentionOnly -> "Group-wide @all broadcast (not personal)"
            else -> "None"
        }

        val timeline = effectiveMessages.joinToString("\n") { msg ->
            val stateWord = if (!msg.interactionState.isArchived && msg.aiMetadata.aiProcessStatus == 0) {
                "NEW"
            } else {
                "CONTEXT"
            }
            val timePart = formatPromptTimeIfValid(msg.postTime, zoneId)
            val tag = if (timePart != null) "[$stateWord $timePart]" else "[$stateWord]"

            if (isEmailSession) {
                val emailLines = msg.content.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (emailLines.isEmpty()) {
                    "$tag ${msg.senderInfo.senderName}: ${msg.content.trim()}"
                } else {
                    emailLines.joinToString("\n") { line ->
                        if (line.contains("：") || line.contains(":")) {
                            "$tag $line"
                        } else {
                            "$tag ${msg.senderInfo.senderName}：$line"
                        }
                    }
                }
            } else {
                val cleanBody = normalizePromptMessageBody(msg.content)
                val attach = if (cleanBody.startsWith("[")) {
                    ""
                } else {
                    when (msg.attachmentType) {
                        1 -> "[Image] "
                        2 -> "[Voice] "
                        3 -> "[File] "
                        4 -> "[Video] "
                        5 -> "[Sticker] "
                        6 -> "[RedPacket/Transfer] "
                        7 -> "[RichCard] "
                        else -> ""
                    }
                }
                val speakerPrefix = if (omitPerLineSenderPrefix) "" else "${msg.senderInfo.senderName}: "
                "$tag $speakerPrefix$attach$cleanBody"
            }
        }

        return buildString(timeline.length + 192) {
            appendLine("App: $appDisplayName")
            appendLine("Type: $typeLabel")
            appendLine("Mention Status: $mentionStatus")
            if (focusTopics.isNotEmpty()) {
                appendLine("User Focus Topics: ${focusTopics.joinToString(", ", prefix = "[", postfix = "]")}")
            }
            if (recentBurstCount3m >= 3) {
                appendLine("Recent 3m Activity: $recentBurstCount3m messages in last 3 minutes")
            }
            appendLine("Messages:")
            append(timeline)
        }
    }

    /**
     * 仅对真实纪元时间戳 (>= 2000-01-01) 格式化本地 `HH:mm`，避免单元测试合成小整数时间戳产生虚假凌晨时间。
     */
    private fun formatPromptTimeIfValid(postTimeMillis: Long, zoneId: ZoneId): String? {
        if (postTimeMillis < MIN_VALID_EPOCH_MILLIS) return null
        return runCatching {
            Instant.ofEpochMilli(postTimeMillis).atZone(zoneId).format(PROMPT_TIME_FORMATTER)
        }.getOrNull()
    }

    /**
     * 规整单条通知正文的多行结构：
     * 1. 剔除首尾与内部多余空行；
     * 2. 将连续重复的纯媒体占位行（如连续两行 `[图片]`）折叠为 `[图片×2]`；
     * 3. 将同一条消息内部的后续换行统一缩进两个空格 (`\n  `)，与下一条顶格 `[NEW]` 严格区分。
     */
    internal fun normalizePromptMessageBody(rawContent: String): String {
        val nonEmptyLines = rawContent
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (nonEmptyLines.isEmpty()) return rawContent.trim()
        if (nonEmptyLines.size == 1) return nonEmptyLines.first()

        val collapsed = ArrayList<String>(nonEmptyLines.size)
        var i = 0
        while (i < nonEmptyLines.size) {
            val cur = nonEmptyLines[i]
            if (REPEATABLE_MEDIA_LINE_REGEX.matches(cur)) {
                var count = 1
                while (i + count < nonEmptyLines.size && nonEmptyLines[i + count] == cur) {
                    count++
                }
                if (count > 1) {
                    val inner = cur.removeSurrounding("[", "]")
                    collapsed.add("[${inner}×$count]")
                } else {
                    collapsed.add(cur)
                }
                i += count
            } else {
                collapsed.add(cur)
                i++
            }
        }

        return collapsed.joinToString("\n  ")
    }

    private fun safeElapsedMillis(): Long {
        return runCatching { SystemClock.elapsedRealtime() }
            .getOrElse { System.nanoTime() / 1_000_000L }
    }

    companion object {
        private const val TAG = "InboxZero_AiClient"
        private const val TAG_BENCHMARK = "InboxZero_AI_Benchmark"
        private const val MIN_VALID_EPOCH_MILLIS = 946_684_800_000L // 2000-01-01T00:00:00Z
        private val PROMPT_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
        private val REPEATABLE_MEDIA_LINE_REGEX = Regex("""^\[(?:图片|文件|视频|语音|表情|动画表情)]$""")
        private val MODELS_ARRAY_REGEX = Regex(""""models"\s*:\s*\[""")
        private val MODEL_NAME_FIELD_REGEX = Regex(""""name"\s*:\s*"([^"]+)"""")
    }
}
