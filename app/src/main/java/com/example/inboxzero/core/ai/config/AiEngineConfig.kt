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
 * 强时效即时卡片（验证码 / 登录确认）默认置顶倒计时窗口与过期降级分常量
 * - 当前开发测试阶段设为 30 秒 (30_000L)，后续实机使用仅需修改此常量即可调整为 3~5 分钟；
 * - 倒计时归零后自动降级为 15 分，确保在所有过滤阈值档位 (20/40/60) 下均自动收折进底部杂音舱。
 */
object InstantCardConstants {
    const val DEFAULT_TTL_MILLIS: Long = 30_000L
    const val EXPIRED_DEMOTED_SCORE: Int = 15
}

/**
 * 大模型网络端点快照配置
 * - [connectTimeoutMs]: 2500ms，快速感知端口未开或断网；
 * - [readTimeoutMs]: 提升至 120000ms (120秒)，宽裕兼容 22GB 级 35B MoE 模型首次从磁盘冷启动装载进显存+内存的耗时 (实测约 55~60s)。
 */
data class AiEndpointConfig(
    val baseUrl: String,
    val apiKey: String,
    val modelName: String,
    val connectTimeoutMs: Int = 2_500,
    val readTimeoutMs: Int = 120_000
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
        isMentioned: Boolean,
        hasInstantSignal: Boolean = false
    ): Long {
        return when {
            // 1. 系统/服务推送 (messageType == 3) 或携带疑似强时效信号 (如短信/邮箱验证码)：0ms 零延迟立即送交 AI 终审
            messageType == 3 || hasInstantSignal -> systemNotificationDelayMs
            // 2. 群聊 @我 点名：1.5s 紧急破窗快车道
            isMentioned -> mentionedFastTrackDelayMs
            // 3. 普通私聊：2.5s
            messageType == 1 -> privateChatDelayMs
            // 4. 工作/学业群聊：4.5s
            messageType == 2 && appCategory == AppCategory.WORK -> workGroupDelayMs
            // 5. 其他普通社交/生活闲聊群：9.0s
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
