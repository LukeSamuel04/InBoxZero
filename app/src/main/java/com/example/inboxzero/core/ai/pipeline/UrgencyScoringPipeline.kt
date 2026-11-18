package com.example.inboxzero.core.ai.pipeline

import android.util.Log
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiConfigProvider
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.repository.MessageRepository
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * 紧急度评分混合编排管线 (Urgency Scoring Pipeline)
 *
 * 完整评分与降级规范参见项目文档 `docs/scoring_logic.md`。
 */
class UrgencyScoringPipeline(
    private val repository: MessageRepository,
    private val configProvider: AiConfigProvider,
    private val userPreferenceSettings: UserPreferenceSettings,
    private val llmClient: OpenAiCompatibleClient = OpenAiCompatibleClient()
) {

    suspend fun evaluateAndPersistSession(sessionId: String) {
        val recentDesc = repository.getRecentSessionMessages(sessionId = sessionId, limit = 8)
        if (recentDesc.isEmpty()) return

        val hasPending = recentDesc.any { it.aiMetadata.aiProcessStatus == 0 }
        if (!hasPending) return

        val chronologicalContext = recentDesc.sortedBy { it.postTime }
        val latestEntity = chronologicalContext.last()
        val endpoint = configProvider.currentEndpointConfig()
        val currentLanguage = userPreferenceSettings.language.value
        val appName = resolveSimpleAppName(latestEntity.packageName)

        // 发起大模型评估（瞬时错误最多快速重试 1 次）
        var analysisResult = llmClient.analyzeSession(
            endpoint = endpoint,
            sessionId = sessionId,
            appDisplayName = appName,
            contextMessages = chronologicalContext,
            targetLanguage = currentLanguage
        )

        if (analysisResult.isFailure) {
            Log.w(
                TAG,
                "⚠️ 首次调用模型 [${endpoint.modelName}] 失败，800ms 后重试一次: ${analysisResult.exceptionOrNull()?.message}"
            )
            delay(800L)
            analysisResult = llmClient.analyzeSession(
                endpoint = endpoint,
                sessionId = sessionId,
                appDisplayName = appName,
                contextMessages = chronologicalContext,
                targetLanguage = currentLanguage
            )
        }

        analysisResult.fold(
            onSuccess = { llmOutput ->
                val finalScore = llmOutput.aiScore
                repository.updateSessionAiResult(
                    sessionId = sessionId,
                    status = 1,
                    summary = llmOutput.summary.ifBlank { null },
                    score = finalScore,
                    aiScore = llmOutput.aiScore,
                    ruleScore = null,
                    poissonScore = null,
                    smartReplies = llmOutput.smartReplies
                )
            },
            onFailure = { error ->
                when (configProvider.offlineFallbackMode) {
                    OfflineFallbackMode.KEEP_PENDING -> {
                        Log.w(
                            TAG,
                            "⏸️ 模型不可达 (${error.message})，当前策略为 KEEP_PENDING，保留 status=0 等待后续重试: $sessionId"
                        )
                    }

                    OfflineFallbackMode.LOCAL_HEURISTIC -> {
                        val fallbackScore = computeLocalFallbackScore(chronologicalContext)
                        Log.e(
                            TAG,
                            "🛡️ 模型调用最终失败 (${error.message})，触发本地启发式降级 (status=3, fallbackScore=$fallbackScore): $sessionId"
                        )
                        repository.updateSessionAiResult(
                            sessionId = sessionId,
                            status = 3,
                            summary = null,
                            score = fallbackScore,
                            aiScore = null,
                            smartReplies = emptyList()
                        )
                    }
                }
            }
        )
    }

    /**
     * 离线/断连状态下的确定性启发式兜底评分器 (status = 3)
     * 详见 `docs/scoring_logic.md` 第 4 节。
     */
    internal fun computeLocalFallbackScore(messages: List<MessageEntity>): Int {
        val latest = messages.last()
        val combinedText = "${latest.title} ${latest.content}".lowercase(Locale.ROOT)
        val hasMention = messages.any { !it.interactionState.isRead && it.senderInfo.isMentioned }
        val category = AppCategory.fromCode(latest.appCategory)

        // 1. 强时效安全凭证 / 取件码关键词优先保底高分，防止断网漏看关键验证码
        if (CRITICAL_CREDENTIAL_KEYWORDS.any { combinedText.contains(it) }) {
            return 88
        }

        // 2. 明确包含营销退订/促销狂欢特征词，断网下直接压入噪音区间 (<20)
        if (PROMO_NOISE_KEYWORDS.any { combinedText.contains(it) }) {
            return 12
        }

        // 3. 常规会话拓扑与软件性质先验分
        return when {
            hasMention -> 76
            latest.senderInfo.messageType == 1 && category == AppCategory.WORK -> 64
            latest.senderInfo.messageType == 1 -> 56
            latest.senderInfo.messageType == 2 && category == AppCategory.WORK -> 48
            latest.senderInfo.messageType == 2 -> 28
            else -> 22
        }
    }

    private fun resolveSimpleAppName(packageName: String): String {
        val lower = packageName.lowercase(Locale.ROOT)
        return when {
            lower.contains("tencent.mm") || lower.contains("wechat") -> "WeChat"
            lower.contains("rimet") || lower.contains("ding") -> "DingTalk"
            lower.contains("mobileqq") || lower.contains(".qq") -> "QQ"
            lower.contains("outlook") -> "Outlook"
            lower.contains("canvas") -> "Canvas"
            lower.contains("telegram") -> "Telegram"
            lower.contains("xhs") || lower.contains("xingin") -> "Xiaohongshu"
            lower.contains("jingdong") || lower.contains(".jd.") -> "JD"
            lower.contains("taobao") -> "Taobao"
            lower.contains("cmbchina") -> "CMB Bank"
            lower.contains("sf.activity") -> "SF Express"
            lower.contains("steam") -> "Steam"
            else -> packageName.substringAfterLast('.')
        }
    }

    companion object {
        private const val TAG = "InboxZero_Pipeline"

        private val CRITICAL_CREDENTIAL_KEYWORDS = listOf(
            "验证码", "动态码", "校验码", "取件码", "提货码",
            "verification code", "security code", "authentication code", "two-factor"
        )

        private val PROMO_NOISE_KEYWORDS = listOf(
            "退订", "回t", "满减", "限时疯抢", "百亿补贴",
            "优惠券", "神券", "折扣特惠", "戳此抢购", "unsubscribe"
        )
    }
}
