package com.example.inboxzero.core.ai.client

import android.os.SystemClock
import android.util.Log
import com.example.inboxzero.core.ai.adapter.ApiModelRequestAdapter
import com.example.inboxzero.core.ai.adapter.ApiModelResponseSanitizer
import com.example.inboxzero.core.ai.adapter.CloudAccountTierProber
import com.example.inboxzero.core.ai.adapter.CloudErrorCategory
import com.example.inboxzero.core.ai.adapter.ServerQuotaFeedback
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.CloudAccountTier
import com.example.inboxzero.data.model.EndpointHealthStatus
import com.example.inboxzero.ui.theme.AppLanguage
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
        targetLanguage: AppLanguage
    ): Result<LlmSessionAnalysisResult> {
        if (contextMessages.isEmpty()) {
            return Result.failure(IllegalArgumentException("contextMessages must not be empty"))
        }

        val startMs = safeElapsedMillis()
        val latestMsg = contextMessages.last()
        val isReplyableChat = latestMsg.senderInfo.messageType != 3

        val systemPrompt = buildSystemPrompt(
            targetLanguage = targetLanguage,
            isReplyableChat = isReplyableChat
        )
        val userPrompt = buildUserPrompt(
            appDisplayName = appDisplayName,
            contextMessages = contextMessages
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
                latencyMs = latencyMs
            )

            runCatching {
                Log.i(
                    TAG_BENCHMARK,
                    """
                    📊 [AI 推理基准记录]
                    Model: ${result.modelUsed} | Tier: ${endpoint.accountTier} | Latency: ${result.latencyMs} ms | Endpoint: ${endpoint.baseUrl}
                    Session: $sessionId (ContextMsgs=${contextMessages.size})
                    Score: ${result.aiScore} | VerificationCode: ${result.isVerificationCode} | Summary: ${result.summary}
                    SmartReplies: ${result.smartReplies}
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

    private fun buildSystemPrompt(
        targetLanguage: AppLanguage,
        isReplyableChat: Boolean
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
            {"urgencyScore": 85, "isAuthCodeOrPrompt": false, "summary": "...", "smartReplies": ["...", "..."]}
        """.trimIndent()
    }

    private fun buildUserPrompt(
        appDisplayName: String,
        contextMessages: List<MessageEntity>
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

        return """
            App: $appDisplayName
            Type: $typeLabel
            Mentioned (@me): $hasUnreadMention
            Messages:
            $timeline
        """.trimIndent()
    }

    private fun safeElapsedMillis(): Long {
        return runCatching { SystemClock.elapsedRealtime() }
            .getOrElse { System.nanoTime() / 1_000_000L }
    }

    companion object {
        private const val TAG = "InboxZero_AiClient"
        private const val TAG_BENCHMARK = "InboxZero_AI_Benchmark"
        private val MODELS_ARRAY_REGEX = Regex(""""models"\s*:\s*\[""")
        private val MODEL_NAME_FIELD_REGEX = Regex(""""name"\s*:\s*"([^"]+)"""")
    }
}
