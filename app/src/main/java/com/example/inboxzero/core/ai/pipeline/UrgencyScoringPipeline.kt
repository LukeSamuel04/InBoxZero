package com.example.inboxzero.core.ai.pipeline

import android.util.Log
import com.example.inboxzero.core.ai.adapter.CloudErrorCategory
import com.example.inboxzero.core.ai.client.AiClientHttpException
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiConfigProvider
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.config.InstantCardConstants
import com.example.inboxzero.core.ai.config.OfflineFallbackMode
import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.EndpointHealthStatus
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
    private val llmClient: OpenAiCompatibleClient = OpenAiCompatibleClient(
        requestAdapter = configProvider.requestAdapter,
        responseSanitizer = configProvider.responseSanitizer,
        tierProber = configProvider.tierProber
    )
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

        // 若当前选中局域网或线上 API 但尚未配置任何有效端点，0ms 直接走离线降级策略，绝不回连其他通道或空转重试
        if (endpoint.isUnconfiguredSentinel) {
            applyOfflineFallback(
                sessionId = sessionId,
                chronologicalContext = chronologicalContext,
                reason = "当前算力通道尚未完成端点配置"
            )
            return
        }

        val currentLanguage = userPreferenceSettings.language.value
        val appName = resolveSimpleAppName(latestEntity.packageName)

        // 本地/局域网单卡串行锁内：任务启动前若检测到显存驻留异构旧模型，先同步清空释放，再装载目标模型防 OOM
        if (endpoint.isLocalOrLanEndpoint) {
            llmClient.prepareCleanLocalVramForTask(
                endpoint = endpoint,
                lastTaskModel = lastConfirmedLocalModel
            )
        }

        var analysisResult = llmClient.analyzeSession(
            endpoint = endpoint,
            sessionId = sessionId,
            appDisplayName = appName,
            contextMessages = chronologicalContext,
            targetLanguage = currentLanguage
        )

        var retryAttempt = 0
        while (analysisResult.isFailure) {
            val currentError = analysisResult.exceptionOrNull()
            val retryDelayMs = computeAdaptiveRetryDelay(
                endpoint = endpoint,
                error = currentError,
                attemptIndex = retryAttempt
            ) ?: break

            val slotDelayMs = configProvider.requestAdapter.reserveDispatchDelayMillis(endpoint)
            val effectiveWaitMs = maxOf(retryDelayMs, slotDelayMs)

            Log.w(
                TAG,
                "⚠️ 第 ${retryAttempt + 1} 次调用模型 [${endpoint.modelName}] 遇阻，${effectiveWaitMs}ms 后执行错峰重试: ${currentError?.message}"
            )
            delay(effectiveWaitMs)
            retryAttempt++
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
                endpoint.cloudProfileId?.let { profileId ->
                    userPreferenceSettings.updateCloudProfileHealth(
                        profileId = profileId,
                        status = EndpointHealthStatus.ONLINE,
                        latencyMs = llmOutput.latencyMs,
                        updatedTier = configProvider.requestAdapter.currentEffectiveTier(endpoint)
                    )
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

                val isGoldenAuth = (latestEntity.senderInfo.messageType != 2) && (
                    isDedicatedAuthApp ||
                        (llmOutput.isVerificationCode && (hasAuthSignal || numericOtp != null))
                    )

                val finalScore = if (isGoldenAuth) 100 else llmOutput.aiScore
                val expireAt = if (isGoldenAuth) {
                    System.currentTimeMillis() + InstantCardConstants.DEFAULT_TTL_MILLIS
                } else null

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
                endpoint.cloudProfileId?.let { profileId ->
                    val category = extractErrorCategory(error)
                    userPreferenceSettings.updateCloudProfileHealth(
                        profileId = profileId,
                        status = category.toHealthStatus(),
                        latencyMs = null,
                        updatedTier = configProvider.requestAdapter.currentEffectiveTier(endpoint)
                    )
                }
                applyOfflineFallback(
                    sessionId = sessionId,
                    chronologicalContext = chronologicalContext,
                    reason = error.message ?: "Unknown AI error"
                )
            }
        )
    }

    private fun computeAdaptiveRetryDelay(
        endpoint: AiEndpointConfig,
        error: Throwable?,
        attemptIndex: Int
    ): Long? {
        if (error is AiClientHttpException) {
            return configProvider.requestAdapter.computeRetryDelayMillis(
                endpoint = endpoint,
                errorCategory = error.errorCategory,
                attemptIndex = attemptIndex,
                feedback = error.quotaFeedback
            )
        }
        val category = configProvider.responseSanitizer.classifyHttpFailure(
            statusCode = null,
            throwable = error
        )
        return configProvider.requestAdapter.computeRetryDelayMillis(
            endpoint = endpoint,
            errorCategory = category,
            attemptIndex = attemptIndex
        )
    }

    private fun extractErrorCategory(error: Throwable?): CloudErrorCategory {
        if (error is AiClientHttpException) return error.errorCategory
        return configProvider.responseSanitizer.classifyHttpFailure(
            statusCode = null,
            throwable = error
        )
    }

    private suspend fun applyOfflineFallback(
        sessionId: String,
        chronologicalContext: List<MessageEntity>,
        reason: String
    ) {
        when (configProvider.offlineFallbackMode) {
            OfflineFallbackMode.KEEP_PENDING -> {
                Log.w(
                    TAG,
                    "⏸️ 模型不可达 ($reason)，当前策略为 KEEP_PENDING，保留 status=0 等待后续重试: $sessionId"
                )
            }

            OfflineFallbackMode.LOCAL_HEURISTIC -> {
                val fallbackScore = computeLocalFallbackScore(chronologicalContext)
                Log.e(
                    TAG,
                    "🛡️ 模型调用最终失败 ($reason)，触发本地启发式降级 (status=3, fallbackScore=$fallbackScore): $sessionId"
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

    /**
     * 离线/断连状态下的确定性启发式兜底评分器 (status = 3)
     */
    internal fun computeLocalFallbackScore(messages: List<MessageEntity>): Int {
        val latest = messages.last()
        val combinedText = "${latest.title} ${latest.content}".lowercase(Locale.ROOT)
        val hasMention = messages.any { !it.interactionState.isRead && it.senderInfo.isMentioned }
        val category = AppCategory.fromCode(latest.appCategory)

        if (CRITICAL_CREDENTIAL_KEYWORDS.any { combinedText.contains(it) }) {
            return 88
        }

        if (PROMO_NOISE_KEYWORDS.any { combinedText.contains(it) }) {
            return 12
        }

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
