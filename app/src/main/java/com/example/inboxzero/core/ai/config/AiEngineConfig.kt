package com.example.inboxzero.core.ai.config

import com.example.inboxzero.BuildConfig
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.AppCategory
import java.util.Locale

/**
 * 大模型网络端点快照配置
 */
data class AiEndpointConfig(
    val baseUrl: String,
    val apiKey: String,
    val modelName: String,
    val connectTimeoutMs: Int = 10_000,
    val readTimeoutMs: Int = 60_000 // 宽裕超时，兼容本地 Ollama 首次冷启动将 4.9GB 模型加载进显存
) {
    /**
     * 判断当前端点是否指向本地宿主机或局域网私有 Ollama / 自建推理节点：
     * 本地单显卡节点默认采用串行低并发保护显存，云端商业 API 则允许适度并发。
     */
    val isLocalOrLanEndpoint: Boolean
        get() {
            val lower = baseUrl.lowercase(Locale.ROOT)
            return lower.contains("10.0.2.2") ||
                lower.contains("127.0.0.1") ||
                lower.contains("localhost") ||
                lower.contains("192.168.") ||
                lower.contains("10.0.") ||
                lower.contains(":11434")
        }
}

/**
 * 分层动态防抖策略 (Adaptive Debounce Policy)
 *
 * 设计原则：
 * 1. 系统/服务通知 (如验证码、取件码、账单提醒)：0ms 零延迟立即分析，绝不耽误强时效操作；
 * 2. 群聊 @我 点名消息：1.5s 紧急破窗快车道，不被常规群防抖拖慢；
 * 3. 普通私聊会话：2.5s 短窗口，合并对方连发的两三句短消息；
 * 4. 工作/学业群聊：4.5s 中等窗口；
 * 5. 普通社交/生活闲聊群：9.0s 长窗口，充分吸收刷屏废话与接龙消息；
 * 6. 最大等待封顶保护 (Max-Wait Cap = 18s)：防止超高频活跃群因持续刷屏导致无限重置、永远饿死不发车。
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
            // 系统通知 / 服务号推送 (验证码等)：立即发车
            messageType == 3 -> systemNotificationDelayMs
            // 被 @我 点名：紧急破窗缩短等待
            isMentioned -> mentionedFastTrackDelayMs
            // 私聊单聊
            messageType == 1 -> privateChatDelayMs
            // 群聊：按群软件性质区分工作群 vs 闲聊群
            messageType == 2 && appCategory == AppCategory.WORK -> workGroupDelayMs
            else -> casualGroupDelayMs
        }
    }
}

/**
 * AI 引擎运行时配置提供器：统一整合 BuildConfig (local.properties) 与手机端实时模型选择
 */
class AiConfigProvider(
    private val userPreferenceSettings: UserPreferenceSettings,
    val debouncePolicy: DebouncePolicy = DebouncePolicy()
) {
    fun currentEndpointConfig(): AiEndpointConfig {
        val rawBaseUrl = BuildConfig.AI_BASE_URL.trim().trimEnd('/')
        val effectiveBaseUrl = rawBaseUrl.ifEmpty { "http://10.0.2.2:11434/v1" }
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
