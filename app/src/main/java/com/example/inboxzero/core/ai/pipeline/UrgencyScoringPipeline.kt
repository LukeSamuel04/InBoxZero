package com.example.inboxzero.core.ai.pipeline

import android.util.Log
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiConfigProvider
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.repository.MessageRepository
import kotlinx.coroutines.delay

/**
 * 紧急度评分混合编排管线 (Urgency Scoring Pipeline)
 *
 * 架构扩展性设计（已预留后续插槽）：
 * - [Stage 1 · 预留前置规则拦截]：后续接入黑名单/高频营销词直通时可直接在此短路返回 (status = 2)；
 * - [Stage 2 · 当前核心 LLM 语义评估]：调用兼容接口获取 aiScore、无焦虑摘要与快捷回复；
 * - [Stage 3 · 预留泊松突发与规则融合]：后续在此读取 countSessionMessagesSince 计算 poissonScore 并融合为最终 urgencyScore；
 * - [Fallback · 断网/超时优雅降级]：当宿主机未启动 Ollama 或手机断网时，自动以本地客观先验分兜底 (status = 3)，绝不死锁顶部待处理进度块。
 */
class UrgencyScoringPipeline(
    private val repository: MessageRepository,
    private val configProvider: AiConfigProvider,
    private val userPreferenceSettings: UserPreferenceSettings,
    private val llmClient: OpenAiCompatibleClient = OpenAiCompatibleClient()
) {

    suspend fun evaluateAndPersistSession(sessionId: String) {
        // 1. 拉取该会话近期最多 8 条活跃上下文（数据库返回为 postTime DESC，反转为时间正序供模型阅读）
        val recentDesc = repository.getRecentSessionMessages(sessionId = sessionId, limit = 8)
        if (recentDesc.isEmpty()) return

        // 若该会话所有待分析消息已被用户提前归档或已由前序批次处理完毕，直接跳过
        val hasPending = recentDesc.any { it.aiMetadata.aiProcessStatus == 0 }
        if (!hasPending) return

        val chronologicalContext = recentDesc.sortedBy { it.postTime }
        val latestEntity = chronologicalContext.last()
        val endpoint = configProvider.currentEndpointConfig()
        val currentLanguage = userPreferenceSettings.language.value
        val appName = resolveSimpleAppName(latestEntity.packageName)

        // 2. 调用大模型推理（若遇瞬时网络抖动，最多自动重试 1 次）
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
                "⚠️ 首次调用模型 [${endpoint.modelName}] 失败，1.2s 后自动重试一次: ${analysisResult.exceptionOrNull()?.message}"
            )
            delay(1_200L)
            analysisResult = llmClient.analyzeSession(
                endpoint = endpoint,
                sessionId = sessionId,
                appDisplayName = appName,
                contextMessages = chronologicalContext,
                targetLanguage = currentLanguage
            )
        }

        // 3. 结果落盘（或触发断网本地先验兜底）
        analysisResult.fold(
            onSuccess = { llmOutput ->
                // 现阶段纯 AI 引擎模式：综合生效总分 urgencyScore 直接等于 aiScore
                // 后续阶段在此插入 ruleScore 与 poissonScore 融合计算即可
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
                val fallbackScore = computeLocalFallbackScore(chronologicalContext)
                Log.e(
                    TAG,
                    "🛡️ 模型调用最终失败 (${error.message})，触发本地兜底降级 (status=3, fallbackScore=$fallbackScore): $sessionId"
                )
                repository.updateSessionAiResult(
                    sessionId = sessionId,
                    status = 3,
                    summary = null, // 置空摘要，UI 自动无缝回退展示原始通知文本
                    score = fallbackScore,
                    aiScore = null,
                    smartReplies = emptyList()
                )
            }
        )
    }

    /**
     * 当本地 Ollama 未开启或手机处于离线环境时的客观特征降级评分器
     */
    private fun computeLocalFallbackScore(messages: List<MessageEntity>): Int {
        val latest = messages.last()
        val hasMention = messages.any { !it.interactionState.isRead && it.senderInfo.isMentioned }
        val category = AppCategory.fromCode(latest.appCategory)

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
        val lower = packageName.lowercase()
        return when {
            lower.contains("tencent.mm") || lower.contains("wechat") -> "WeChat"
            lower.contains("rimet") || lower.contains("ding") -> "DingTalk"
            lower.contains("mobileqq") || lower.contains(".qq") -> "QQ"
            lower.contains("outlook") -> "Outlook"
            lower.contains("canvas") -> "Canvas"
            lower.contains("telegram") -> "Telegram"
            lower.contains("xhs") || lower.contains("xingin") -> "Xiaohongshu"
            lower.contains("jingdong") || lower.contains(".jd.") -> "JD"
            lower.contains("steam") -> "Steam"
            else -> packageName.substringAfterLast('.')
        }
    }

    companion object {
        private const val TAG = "InboxZero_Pipeline"
    }
}
