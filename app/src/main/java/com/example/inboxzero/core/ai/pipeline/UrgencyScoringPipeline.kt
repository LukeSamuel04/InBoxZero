package com.example.inboxzero.core.ai.pipeline

import android.util.Log
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiConfigProvider
import com.example.inboxzero.core.ai.config.InstantCardConstants
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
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
    @Volatile
    private var lastConfirmedLocalModel: String? = null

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

        // 本地/局域网单卡串行锁内：任务启动前若检测到显存驻留异构旧模型，先同步清空释放，再装载目标模型防 OOM
        if (endpoint.isLocalOrLanEndpoint) {
            llmClient.prepareCleanLocalVramForTask(
                endpoint = endpoint,
                lastTaskModel = lastConfirmedLocalModel
            )
        }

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
                if (endpoint.isLocalOrLanEndpoint) {
                    lastConfirmedLocalModel = endpoint.modelName
                }
                val hasAuthSignal = InstantNotificationDetector.hasSuspectedAuthSignal(
                    packageName = latestEntity.packageName,
                    title = latestEntity.title,
                    content = latestEntity.content
                )
                val numericOtp = chronologicalContext.asReversed().firstNotNullOfOrNull { msg ->
                    InstantNotificationDetector.extractNumericOtpCode("${msg.title} ${msg.content}")
                }

                val isDedicatedAuthApp = InstantNotificationDetector.isDedicatedAuthenticatorApp(
                    latestEntity.packageName
                ) && hasAuthSignal

                // 双重保险锁：
                // 1. 专职身份验证器 App（如 Google Authenticator 新设备登录确认）确定性保底升格金卡；
                // 2. 其余应用需同时满足 AI 确认为短效验证 (isAuthCodeOrPrompt) + 非群聊 + 具备验证特征或数字码 -> 0% 死线误判。
                val isGoldenAuth = (latestEntity.senderInfo.messageType != 2) && (
                    isDedicatedAuthApp ||
                        (llmOutput.isVerificationCode && (hasAuthSignal || numericOtp != null))
                )

                val finalScore = if (isGoldenAuth) 100 else llmOutput.aiScore
                val expireAt = if (isGoldenAuth) {
                    System.currentTimeMillis() + InstantCardConstants.DEFAULT_TTL_MILLIS
                } else null

                // 金卡提取短效数字验证码；常规高/中优通知（如顺丰驿站通知）提取长效取件码供常驻复制按钮使用（不倒计时）
                val extractedCode = when {
                    isGoldenAuth -> numericOtp
                    llmOutput.aiScore >= 40 -> {
                        chronologicalContext.asReversed().firstNotNullOfOrNull { msg ->
                            InstantNotificationDetector.extractParcelPickupCode("${msg.title} ${msg.content}")
                        }
                    }
                    else -> null
                }

                repository.updateSessionAiResult(
                    sessionId = sessionId,
                    status = 1,
                    summary = llmOutput.summary.ifBlank { null },
                    score = finalScore,
                    aiScore = llmOutput.aiScore,
                    ruleScore = null,
                    poissonScore = null,
                    smartReplies = if (isGoldenAuth) emptyList() else llmOutput.smartReplies,
                    isTimeSensitive = isGoldenAuth,
                    expireAt = expireAt,
                    extractedCode = extractedCode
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
            lower.contains("authenticator") -> "Google Authenticator"
            lower.contains("github") -> "GitHub"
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
