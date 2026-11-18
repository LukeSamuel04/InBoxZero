package com.example.inboxzero.core.ai.config

import com.example.inboxzero.BuildConfig
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.AppCategory
import java.util.Locale

/**
 * 断网或模型不可达时的降级策略枚举
 * - [LOCAL_HEURISTIC]: 当前默认启用。网络不可达时使用确定性关键词与会话拓扑赋本地兜底分 (status = 3)，避免待处理块长期积压；
 * - [KEEP_PENDING]: 预留策略。严格不做模棱两可的本地猜测，保持 `status = 0` 留在待处理队列，等待网络恢复后重新由大模型评估。
 */
enum class OfflineFallbackMode {
    LOCAL_HEURISTIC,
    KEEP_PENDING
}

/**
 * 大模型网络端点快照配置
 * - [connectTimeoutMs]: 缩短至 2500ms，本机或正常网络握手毫秒级完成；一旦服务未启动可快速感知，不再白等 20 秒；
 * - [readTimeoutMs]: 保持 60000ms，宽裕兼容本地显卡首次将 4.9GB 模型加载进显存的冷启动耗时。
 */
data class AiEndpointConfig(
    val baseUrl: String,
    val apiKey: String,
    val modelName: String,
    val connectTimeoutMs: Int = 2_500,
    val readTimeoutMs: Int = 60_000
) {
    val isLocalOrLanEndpoint: Boolean
        get() {
            val lower = baseUrl.lowercase(Locale.ROOT)
            return lower.contains("127.0.0.1") ||
                lower.contains("10.0.2.2") ||
                lower.contains("localhost") ||
                lower.contains("192.168.") ||
                lower.contains("10.0.") ||
                lower.contains(":11434")
        }
}

/**
 * 分层动态防抖策略 (Adaptive Debounce Policy)
 */
data class DebouncePolicy(
    val systemNotificationDelayMs: Long = 0L,
    val mentionedFastTrackDelayMs: Long = 1_500L,
    val privateChatDelayMs: Long = 2_500L,
    val workGroupDelayMs: Long = 4_500L,
    val casualGroupDelayMs: Long = 9_000L,
    val maxWaitCapMs: Long = 18_000L
) {
    fun computeDebounceMillis(
        messageType: Int,
        appCategory: AppCategory,
        isMentioned: Boolean
    ): Long {
        return when {
            messageType == 3 -> systemNotificationDelayMs
            isMentioned -> mentionedFastTrackDelayMs
            messageType == 1 -> privateChatDelayMs
            messageType == 2 && appCategory == AppCategory.WORK -> workGroupDelayMs
            else -> casualGroupDelayMs
        }
    }
}

/**
 * AI 引擎运行时配置提供器
 */
class AiConfigProvider(
    private val userPreferenceSettings: UserPreferenceSettings,
    val debouncePolicy: DebouncePolicy = DebouncePolicy(),
    val offlineFallbackMode: OfflineFallbackMode = OfflineFallbackMode.LOCAL_HEURISTIC
) {
    fun currentEndpointConfig(): AiEndpointConfig {
        val rawBaseUrl = BuildConfig.AI_BASE_URL.trim().trimEnd('/')
        val effectiveBaseUrl = rawBaseUrl.ifEmpty { "http://127.0.0.1:11434/v1" }
        val effectiveApiKey = BuildConfig.AI_API_KEY.trim().ifEmpty { "ollama" }
        val activeModel = userPreferenceSettings.selectedAiModel.value
            .trim()
            .ifEmpty { BuildConfig.AI_DEFAULT_MODEL.ifBlank { "llama3.1:latest" } }

        return AiEndpointConfig(
            baseUrl = effectiveBaseUrl,
            apiKey = effectiveApiKey,
            modelName = activeModel
        )
    }
}
