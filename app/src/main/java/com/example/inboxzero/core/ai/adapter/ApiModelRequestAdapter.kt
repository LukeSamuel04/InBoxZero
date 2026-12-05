package com.example.inboxzero.core.ai.adapter

import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.data.model.CloudAccountTier
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 模型思考链与协议方言枚举
 */
enum class ModelThinkingDialect {
    /** 常规非思考对话模型（标准低温度 + JSON 格式锁） */
    STANDARD_DIRECT,

    /** 可控混合思考模型（如 Qwen3 / Gemini Flash 系列，自动注入关闭思考指令实现亚秒级直出） */
    HYBRID_DISABLE_THINKING,

    /** 强制深思考推理模型（如 Gemini Pro / DeepSeek-R1 / OpenAI o1·o3·o4，保留思考并扩容输出配额） */
    MANDATORY_REASONING
}

/**
 * 单次出站请求参数方言规格
 */
data class OutboundRequestSpec(
    val normalizedModelName: String,
    val dialect: ModelThinkingDialect,
    val maxOutputTokens: Int,
    val useMaxCompletionTokensField: Boolean,
    val includeTemperature: Boolean,
    val includeJsonObjectFormat: Boolean,
    val includeReasoningEffortNone: Boolean,
    val appendQwenLegacyNoThinkPromptTag: Boolean
)

/**
 * 发送侧适配器：模型请求方言构造与基于确定性账户等级的无碰撞令牌桶节流器
 *
 * 工业级确定性限流策略（已彻底移除旧版盲猜式连续 200 OK 升档逻辑）：
 * 1. **[CloudAccountTier.PAID_COMMERCIAL]（商业付费账户）**：
 *    直接固定解锁 `6` 路满血并发，零人为节流延迟（`0ms`）。
 * 2. **[CloudAccountTier.FREE_RESTRICTED]（免费受限账户）**：
 *    限制为 `2` 路并发 + **无碰撞令牌桶节流（Token-Bucket Pacer）**：
 *    - 闲时累积 `3` 个突发令牌，日常零星 1~3 条通知 `0ms` 瞬发；
 *    - 批量涌入超出突发额度时，自动为后续请求分配严格错峰的时间槽（默认每 `5.5s` 放行 1 条，稳居 `~10.9 RPM` 安全线内），从根源杜绝撞上 `429`；
 *    - 若因连续跨轮压测收到服务端 `Retry-After`，令牌桶游标自动对齐至冷却结束点之后并依次错峰排队，杜绝多协程同时苏醒踩踏。
 * 3. **[CloudAccountTier.STANDARD_UNVERIFIED]（标准稳态网关）**：
 *    固定 `3` 路稳健并发；运行中若收到明确 `x-ratelimit-limit-requests` 头部或 `FreeTier` 报文，自动升级/收敛至对应确定性等级。
 */
class ApiModelRequestAdapter(
    private val clockMillis: () -> Long = System::currentTimeMillis
) {

    private class EndpointPacingState(
        var resolvedTier: CloudAccountTier,
        var burstTokens: Double,
        var lastRefillEpochMs: Long,
        var nextSlotEpochMs: Long = 0L,
        var refillIntervalMs: Long = DEFAULT_FREE_REFILL_INTERVAL_MS
    )

    private val pacingStates = ConcurrentHashMap<String, EndpointPacingState>()

    /**
     * 解析指定端点与模型的出站参数方言规格
     */
    fun resolveRequestSpec(
        endpoint: AiEndpointConfig,
        enforceExtendedParams: Boolean = true
    ): OutboundRequestSpec {
        val cleanModel = endpoint.modelName.trim().removePrefix("models/").trim()
        val lower = cleanModel.lowercase(Locale.ROOT)
        val isLocal = endpoint.isLocalOrLanEndpoint

        val isOpenAiOSeries = isOpenAiReasoningSeries(lower)
        val isDeepSeekReasoner = lower.contains("deepseek-reasoner") ||
            lower.contains("deepseek-r1") ||
            lower.endsWith("/r1")
        val isGeminiProReasoning = lower == "gemini-pro-latest" ||
            lower.startsWith("gemini-2.5-pro") ||
            (lower.startsWith("gemini-3") && lower.contains("pro"))

        val isModernGeminiFlash = lower.contains("gemini") &&
            lower.contains("flash") &&
            !lower.contains("1.5") &&
            !lower.contains("2.0")

        val isHybridControllable = !isOpenAiOSeries && !isDeepSeekReasoner && !isGeminiProReasoning && (
            lower.contains("qwen3") ||
                lower.contains("qwq") ||
                lower.contains("deepseek-flash") ||
                isModernGeminiFlash
            )

        val isLegacyQwen3PromptTag = lower.contains("qwen3") &&
            !lower.contains("qwen3.5") &&
            !lower.contains("qwen3.6")

        if (!enforceExtendedParams) {
            return OutboundRequestSpec(
                normalizedModelName = cleanModel,
                dialect = ModelThinkingDialect.STANDARD_DIRECT,
                maxOutputTokens = if (isLocal) 512 else 1_024,
                useMaxCompletionTokensField = isOpenAiOSeries,
                includeTemperature = false,
                includeJsonObjectFormat = false,
                includeReasoningEffortNone = false,
                appendQwenLegacyNoThinkPromptTag = isLegacyQwen3PromptTag
            )
        }

        return when {
            isOpenAiOSeries -> OutboundRequestSpec(
                normalizedModelName = cleanModel,
                dialect = ModelThinkingDialect.MANDATORY_REASONING,
                maxOutputTokens = 2_048,
                useMaxCompletionTokensField = true,
                includeTemperature = false,
                includeJsonObjectFormat = !lower.startsWith("o1-mini") && !lower.startsWith("o1-preview"),
                includeReasoningEffortNone = false,
                appendQwenLegacyNoThinkPromptTag = false
            )

            isDeepSeekReasoner -> OutboundRequestSpec(
                normalizedModelName = cleanModel,
                dialect = ModelThinkingDialect.MANDATORY_REASONING,
                maxOutputTokens = 2_048,
                useMaxCompletionTokensField = false,
                includeTemperature = false,
                includeJsonObjectFormat = false,
                includeReasoningEffortNone = false,
                appendQwenLegacyNoThinkPromptTag = false
            )

            isGeminiProReasoning -> OutboundRequestSpec(
                normalizedModelName = cleanModel,
                dialect = ModelThinkingDialect.MANDATORY_REASONING,
                maxOutputTokens = 2_048,
                useMaxCompletionTokensField = false,
                includeTemperature = true,
                includeJsonObjectFormat = true,
                includeReasoningEffortNone = false,
                appendQwenLegacyNoThinkPromptTag = false
            )

            isHybridControllable -> OutboundRequestSpec(
                normalizedModelName = cleanModel,
                dialect = ModelThinkingDialect.HYBRID_DISABLE_THINKING,
                maxOutputTokens = if (isLocal) 1_280 else 1_024,
                useMaxCompletionTokensField = false,
                includeTemperature = true,
                includeJsonObjectFormat = true,
                includeReasoningEffortNone = true,
                appendQwenLegacyNoThinkPromptTag = isLegacyQwen3PromptTag
            )

            else -> {
                val standardTokens = when {
                    isLocal -> 1_024
                    lower.contains("deepseek") || lower.contains("flash") -> 1_536
                    else -> 768
                }
                OutboundRequestSpec(
                    normalizedModelName = cleanModel,
                    dialect = ModelThinkingDialect.STANDARD_DIRECT,
                    maxOutputTokens = standardTokens,
                    useMaxCompletionTokensField = false,
                    includeTemperature = true,
                    includeJsonObjectFormat = true,
                    includeReasoningEffortNone = false,
                    appendQwenLegacyNoThinkPromptTag = false
                )
            }
        }
    }

    /**
     * 组装 `/chat/completions` JSON 请求体字符串（零 Android SDK 依赖）
     */
    fun buildChatCompletionPayload(
        endpoint: AiEndpointConfig,
        systemPrompt: String,
        userPrompt: String,
        enforceExtendedParams: Boolean = true
    ): String {
        val spec = resolveRequestSpec(endpoint, enforceExtendedParams)
        val suffix = if (spec.appendQwenLegacyNoThinkPromptTag) "\n/no_think" else ""
        val effectiveSystem = if (systemPrompt.endsWith("/no_think")) systemPrompt else "$systemPrompt$suffix"
        val effectiveUser = if (userPrompt.endsWith("/no_think")) userPrompt else "$userPrompt$suffix"

        val fields = mutableListOf<String>()
        fields.add(""""model":${jsonQuote(spec.normalizedModelName)}""")
        if (spec.includeTemperature) {
            fields.add(""""temperature":0.15""")
        }
        val tokenFieldKey = if (spec.useMaxCompletionTokensField) {
            "max_completion_tokens"
        } else {
            "max_tokens"
        }
        fields.add(""""$tokenFieldKey":${spec.maxOutputTokens}""")
        fields.add(""""stream":false""")

        if (spec.includeJsonObjectFormat) {
            fields.add(""""response_format":{"type":"json_object"}""")
        }
        if (spec.includeReasoningEffortNone) {
            fields.add(""""reasoning_effort":"none"""")
        }

        val messagesJson = """[{"role":"system","content":${jsonQuote(effectiveSystem)}},{"role":"user","content":${jsonQuote(effectiveUser)}}]"""
        fields.add(""""messages":$messagesJson""")

        return "{${fields.joinToString(",")}}"
    }

    /**
     * 构造控制台「验证连通并保存」专用真实极简对话握手请求体
     */
    fun buildMinimalVerificationPayload(
        endpoint: AiEndpointConfig,
        enforceExtendedParams: Boolean = true
    ): String {
        val spec = resolveRequestSpec(endpoint, enforceExtendedParams)
        val fields = mutableListOf<String>()
        fields.add(""""model":${jsonQuote(spec.normalizedModelName)}""")
        val tokenKey = if (spec.useMaxCompletionTokensField) "max_completion_tokens" else "max_tokens"
        val pingTokens = if (spec.dialect == ModelThinkingDialect.MANDATORY_REASONING) 64 else 12
        fields.add(""""$tokenKey":$pingTokens""")
        fields.add(""""stream":false""")
        if (enforceExtendedParams && spec.includeReasoningEffortNone) {
            fields.add(""""reasoning_effort":"none"""")
        }
        fields.add(""""messages":[{"role":"user","content":"Reply OK"}]""")
        return "{${fields.joinToString(",")}}"
    }

    /**
     * 按确定性账户等级返回最大并发路数：
     * - 本地 / 局域网 Ollama：`1` 路串行；
     * - 商业付费 (`PAID_COMMERCIAL`)：`6` 路高并发；
     * - 标准稳态 (`STANDARD_UNVERIFIED`)：`3` 路稳健并发；
     * - 免费受限 (`FREE_RESTRICTED`)：`2` 路并发（配合令牌桶错峰发车）。
     */
    fun currentMaxConcurrency(endpoint: AiEndpointConfig): Int {
        if (endpoint.isLocalOrLanEndpoint) return 1
        val state = getOrCreateState(endpoint)
        val tier = synchronized(state) { state.resolvedTier }
        return when (tier) {
            CloudAccountTier.PAID_COMMERCIAL -> PAID_COMMERCIAL_CONCURRENCY
            CloudAccountTier.STANDARD_UNVERIFIED -> STANDARD_UNVERIFIED_CONCURRENCY
            CloudAccountTier.FREE_RESTRICTED -> FREE_RESTRICTED_CONCURRENCY
        }
    }

    /**
     * 查询当前端点的有效账户等级（可能因运行时收到明确限流头或 FreeTier 指纹而动态校准）
     */
    fun currentEffectiveTier(endpoint: AiEndpointConfig): CloudAccountTier {
        if (endpoint.isLocalOrLanEndpoint) return CloudAccountTier.STANDARD_UNVERIFIED
        val state = getOrCreateState(endpoint)
        return synchronized(state) { state.resolvedTier }
    }

    /**
     * 为单次出站请求预约无碰撞发射时间槽，返回需等待的毫秒数（`0` 表示立即发车）：
     * - 商业付费账户：正常状态恒为 `0ms`；
     * - 免费受限账户：前 `3` 条突发请求 `0ms` 瞬发，后续批量请求严格按 `refillIntervalMs`（默认 `5.5s`）错峰排队。
     */
    fun reserveDispatchDelayMillis(endpoint: AiEndpointConfig): Long {
        if (endpoint.isLocalOrLanEndpoint) return 0L
        val state = getOrCreateState(endpoint)
        val now = clockMillis()

        synchronized(state) {
            return when (state.resolvedTier) {
                CloudAccountTier.PAID_COMMERCIAL,
                CloudAccountTier.STANDARD_UNVERIFIED -> {
                    if (state.nextSlotEpochMs <= now) {
                        0L
                    } else {
                        // 仅当刚经历过偶发 503/429 冷却时，按 400ms 微间隔错峰释放，避免同一毫秒齐射
                        val scheduled = state.nextSlotEpochMs
                        state.nextSlotEpochMs = scheduled + PAID_RECOVERY_STAGGER_MS
                        (scheduled - now).coerceAtLeast(0L)
                    }
                }

                CloudAccountTier.FREE_RESTRICTED -> {
                    if (now > state.lastRefillEpochMs) {
                        val elapsedMs = now - state.lastRefillEpochMs
                        val gained = elapsedMs.toDouble() / state.refillIntervalMs.toDouble()
                        state.burstTokens = (state.burstTokens + gained)
                            .coerceAtMost(FREE_BURST_CAPACITY.toDouble())
                        state.lastRefillEpochMs = now
                    }

                    if (now >= state.nextSlotEpochMs && state.burstTokens >= 1.0) {
                        state.burstTokens -= 1.0
                        state.nextSlotEpochMs = now
                        0L
                    } else {
                        val waitFromTokens = ((1.0 - state.burstTokens).coerceAtLeast(0.0) * state.refillIntervalMs)
                            .toLong()
                            .coerceAtLeast(state.refillIntervalMs)
                        val scheduledAt = if (state.nextSlotEpochMs <= now) {
                            now + waitFromTokens
                        } else {
                            state.nextSlotEpochMs + state.refillIntervalMs
                        }
                        state.burstTokens = 0.0
                        state.lastRefillEpochMs = scheduledAt
                        state.nextSlotEpochMs = scheduledAt
                        (scheduledAt - now).coerceAtLeast(0L)
                    }
                }
            }
        }
    }

    /**
     * 接收权威服务端反馈（标准 `x-ratelimit-*` 头部、`FreeTier` 指纹或 `Retry-After` 冷却指令）
     */
    fun recordServerFeedback(endpoint: AiEndpointConfig, feedback: ServerQuotaFeedback) {
        if (endpoint.isLocalOrLanEndpoint) return
        val state = getOrCreateState(endpoint)
        val now = clockMillis()

        synchronized(state) {
            // 1. 若响应头携带权威 RPM 上限，直接确定性锁定等级与精确间隔
            feedback.limitRequestsPerMin?.let { rpm ->
                if (rpm >= CloudAccountTierProber.COMMERCIAL_HEADER_RPM_THRESHOLD) {
                    state.resolvedTier = CloudAccountTier.PAID_COMMERCIAL
                } else if (rpm in 1 until CloudAccountTierProber.COMMERCIAL_HEADER_RPM_THRESHOLD) {
                    state.resolvedTier = CloudAccountTier.FREE_RESTRICTED
                    val safeRpm = (rpm - 1).coerceAtLeast(1)
                    state.refillIntervalMs = (60_000L / safeRpm).coerceIn(1_200L, 12_000L)
                }
            }

            // 2. 若 429 报错正文包含明确的 FreeTier 指纹，确定性收敛为免费受限等级
            if (feedback.explicitFreeTierHint) {
                state.resolvedTier = CloudAccountTier.FREE_RESTRICTED
            }

            // 3. 若服务端返回 429 或 503 冷却建议，同步推进错峰游标，防止后续请求在冷却期内撞墙
            when {
                feedback.statusCode == 429 -> {
                    state.burstTokens = 0.0
                    val cooldownMs = (feedback.retryAfterMillis ?: DEFAULT_RATE_LIMIT_BACKOFF_MS)
                        .coerceIn(MIN_RATE_LIMIT_BACKOFF_MS, MAX_RATE_LIMIT_BACKOFF_MS)
                    val resumeAt = now + cooldownMs + 500L
                    if (resumeAt > state.nextSlotEpochMs) {
                        state.nextSlotEpochMs = resumeAt
                        state.lastRefillEpochMs = resumeAt
                    }
                }

                feedback.statusCode == 503 || feedback.statusCode == 529 -> {
                    val breatherMs = (feedback.retryAfterMillis ?: DEFAULT_OVERLOAD_BREATHER_MS)
                        .coerceIn(1_200L, MAX_RATE_LIMIT_BACKOFF_MS)
                    val resumeAt = now + breatherMs
                    if (resumeAt > state.nextSlotEpochMs) {
                        state.nextSlotEpochMs = resumeAt
                    }
                }
            }
        }
    }

    /**
     * 计算第 [attemptIndex] 轮调用失败后的基础退避时长（重试发车前仍会通过 [reserveDispatchDelayMillis] 获取错峰槽位）：
     * - 确定性配置/鉴权/欠费/模型停用错误：返回 `null` 立即终止，0 无效重试；
     * - 429 / 503 瞬时受限：支持最多 3 轮阶梯退避。
     */
    fun computeRetryDelayMillis(
        endpoint: AiEndpointConfig,
        errorCategory: CloudErrorCategory,
        attemptIndex: Int = 0,
        feedback: ServerQuotaFeedback? = null
    ): Long? {
        if (attemptIndex < 0) return null

        return when (errorCategory) {
            CloudErrorCategory.UNAUTHORIZED,
            CloudErrorCategory.INSUFFICIENT_BALANCE,
            CloudErrorCategory.MODEL_NOT_FOUND,
            CloudErrorCategory.BAD_REQUEST -> null

            CloudErrorCategory.RATE_LIMITED -> {
                if (attemptIndex >= MAX_CONGESTION_RETRIES) return null
                // 对已启用令牌桶错峰的端点，若 nextSlotEpochMs 已由 recordServerFeedback 推进，此处仅需给最小衔接缓冲，实际排队由 reserveDispatchDelayMillis 接管
                val suggested = feedback?.retryAfterMillis
                if (suggested != null) {
                    suggested.coerceIn(MIN_RATE_LIMIT_BACKOFF_MS, MAX_RATE_LIMIT_BACKOFF_MS)
                } else {
                    RATE_LIMIT_STEP_DELAYS_MS[attemptIndex]
                }
            }

            CloudErrorCategory.SERVER_OVERLOADED -> {
                if (attemptIndex >= MAX_CONGESTION_RETRIES) return null
                feedback?.retryAfterMillis?.coerceIn(1_500L, MAX_RATE_LIMIT_BACKOFF_MS)
                    ?: OVERLOAD_STEP_DELAYS_MS[attemptIndex]
            }

            CloudErrorCategory.SERVER_ERROR,
            CloudErrorCategory.NETWORK_UNREACHABLE,
            CloudErrorCategory.NONE -> {
                if (endpoint.isLocalOrLanEndpoint) {
                    if (attemptIndex == 0) 800L else null
                } else {
                    if (attemptIndex >= 2) null
                    else if (attemptIndex == 0) 1_200L else 2_500L
                }
            }
        }
    }

    private fun getOrCreateState(endpoint: AiEndpointConfig): EndpointPacingState {
        val key = endpointBucketKey(endpoint)
        val state = pacingStates.computeIfAbsent(key) {
            EndpointPacingState(
                resolvedTier = endpoint.accountTier,
                burstTokens = FREE_BURST_CAPACITY.toDouble(),
                lastRefillEpochMs = clockMillis()
            )
        }
        // 若用户重新验证配置后持久化的确定性等级发生了变更（例如绑卡充值后重新验证升级为 PAID_COMMERCIAL），同步对齐
        synchronized(state) {
            if (endpoint.accountTier != CloudAccountTier.STANDARD_UNVERIFIED &&
                state.resolvedTier != endpoint.accountTier
            ) {
                state.resolvedTier = endpoint.accountTier
            }
        }
        return state
    }

    private fun isOpenAiReasoningSeries(lowerModel: String): Boolean {
        val bare = lowerModel.substringAfterLast('/')
        return bare == "o1" ||
            bare.startsWith("o1-") ||
            bare == "o3" ||
            bare.startsWith("o3-") ||
            bare == "o4-mini" ||
            bare.startsWith("o4-")
    }

    private fun endpointBucketKey(endpoint: AiEndpointConfig): String {
        val cleanUrl = endpoint.baseUrl.trim().trimEnd('/').lowercase(Locale.ROOT)
        val keyHash = endpoint.apiKey.trim().hashCode()
        return "$cleanUrl#$keyHash"
    }

    private fun jsonQuote(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        sb.append('"')
        for (ch in raw) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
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
        sb.append('"')
        return sb.toString()
    }

    companion object {
        const val PAID_COMMERCIAL_CONCURRENCY = 6
        const val STANDARD_UNVERIFIED_CONCURRENCY = 3
        const val FREE_RESTRICTED_CONCURRENCY = 2
        const val FREE_BURST_CAPACITY = 3
        const val DEFAULT_FREE_REFILL_INTERVAL_MS = 5_500L
        const val MAX_CONGESTION_RETRIES = 3

        private const val PAID_RECOVERY_STAGGER_MS = 400L
        private const val DEFAULT_RATE_LIMIT_BACKOFF_MS = 4_000L
        private const val DEFAULT_OVERLOAD_BREATHER_MS = 1_500L
        private const val MIN_RATE_LIMIT_BACKOFF_MS = 1_800L
        private const val MAX_RATE_LIMIT_BACKOFF_MS = 20_000L
        private val OVERLOAD_STEP_DELAYS_MS = longArrayOf(1_800L, 3_600L, 6_000L)
        private val RATE_LIMIT_STEP_DELAYS_MS = longArrayOf(2_500L, 4_500L, 7_000L)
    }
}
