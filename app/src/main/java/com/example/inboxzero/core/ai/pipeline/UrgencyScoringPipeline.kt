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
import com.example.inboxzero.core.ai.rules.LocalRuleEvaluation
import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.ai.rules.RuleEngineEvaluator
import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.core.notificationlistening.service.NotificationInterceptService
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.EndpointHealthStatus
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.data.repository.RuleRepository
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * 紧急度评分神经符号混合编排管线 (Neuro-Symbolic Urgency Scoring Pipeline)
 *
 * 五阶段核心契约：
 * 1. 读取当前启用态黑白名单与关注话题规则快照；若命中硬来源黑名单（且无短效登录验证豁免信号），0ms 直通 `status = 2, score = 10`；
 * 2. 本地引擎同步计算四维启发式分 `ruleScore` 与 3 分钟突发到达修正分 `poissonScore`；
 * 3. 在线推理仅注入 `✦ 关注话题`（绝不向 Prompt 暴露黑名单屏蔽词防幻觉），提取 `isPromoOrSpam` 与 `matchesFocusTopic` 纯布尔判断；
 * 4. 本地确定性裁决器按 `P0 金卡 -> P1 显式白名单 (>=88) -> P2 关注话题 (>=82) -> P3 屏蔽词+促销双重确认 (10 vs 正事豁免) -> P4 混合突发微调` 生成最终 `urgencyScore`；
 * 5. 断网或端点失效时采用带「四不拦」正事保护伞的 `ruleScore` 降级落盘 (`status = 3`)，完整保留 `aiScore / ruleScore / poissonScore` 独立科研列。
 */
class UrgencyScoringPipeline(
    private val repository: MessageRepository,
    private val configProvider: AiConfigProvider,
    private val userPreferenceSettings: UserPreferenceSettings,
    private val ruleRepository: RuleRepository? = null,
    private val llmClient: OpenAiCompatibleClient = OpenAiCompatibleClient(
        requestAdapter = configProvider.requestAdapter,
        responseSanitizer = configProvider.responseSanitizer,
        tierProber = configProvider.tierProber
    )
) {
    @Volatile
    private var lastConfirmedLocalModel: String? = null

    suspend fun evaluateAndPersistSession(
        sessionId: String,
        allowReevaluatingDegraded: Boolean = false
    ) {
        val recentDesc = repository.getRecentSessionMessages(
            sessionId = sessionId,
            limit = SLIDING_WINDOW_MAX_MESSAGES
        )
        if (recentDesc.isEmpty()) return

        val hasPending = recentDesc.any { it.aiMetadata.aiProcessStatus == 0 }
        val hasDegraded = allowReevaluatingDegraded && recentDesc.any { it.aiMetadata.aiProcessStatus == 3 }
        if (!hasPending && !hasDegraded) return

        val chronologicalContext = recentDesc.sortedBy { it.postTime }
        val latestEntity = chronologicalContext.last()

        val enabledRules = ruleRepository?.getEnabledRulesSnapshot().orEmpty()
        val ruleMatch = RuleEngineEvaluator.matchSessionRules(
            chronologicalMessages = chronologicalContext,
            enabledRules = enabledRules
        )

        val hasAuthSignal = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = latestEntity.packageName,
            title = latestEntity.title,
            content = latestEntity.content
        )

        val recentCountIn3m = repository.countSessionMessagesSince(
            sessionId = sessionId,
            sinceMillis = latestEntity.postTime - LocalRuleScoringEngine.BURST_WINDOW_MILLIS
        )
        val localEval = LocalRuleScoringEngine.evaluate(
            chronologicalMessages = chronologicalContext,
            recentCountIn3m = recentCountIn3m,
            ruleMatch = ruleMatch
        )

        // 硬来源黑名单兜底防线（短效登录验证码信号始终优先豁免）
        if (ruleMatch.shouldShortCircuitHardBlacklist && !hasAuthSignal) {
            repository.updateSessionAiResult(
                sessionId = sessionId,
                status = 2,
                summary = null,
                score = RuleEngineEvaluator.HARD_BLACKLIST_SCORE,
                aiScore = null,
                ruleScore = RuleEngineEvaluator.HARD_BLACKLIST_SCORE,
                poissonScore = localEval.poissonScore,
                smartReplies = emptyList()
            )
            val safeToAutoDismiss = chronologicalContext.none { row ->
                row.senderInfo.isMentioned ||
                    PrivacyRedactionDetector.isRedactedEntity(row) ||
                    row.interactionState.isUserPromoted ||
                    row.feedbackRecord.userFeedbackState == 2
            }
            if (safeToAutoDismiss) {
                NotificationInterceptService.dismissFoldedNoiseFromShadeIfPresent(
                    chronologicalContext.map { it.systemKey }
                )
            }
            return
        }

        // 系统/应用隐私隐藏占位通知 0-Token 确定性四分类直通（不向大模型发送空壳占位文本，不编造虚假 AI 数字分）
        if (PrivacyRedactionDetector.isRedactedEntity(latestEntity)) {
            val senderMarker = latestEntity.senderInfo.senderId.orEmpty()
            val isFeedOrPromoTrack = FeedAndServiceParser.isFeedPushTrack(senderMarker) ||
                SmsParser.isSmsPromoPushTrack(senderMarker)
            val isAppLockAggregate = senderMarker == PrivacyRedactionDetector.PRIVACY_APP_LOCK_AGGREGATE_MARKER
            val previousCleartextScore = chronologicalContext
                .dropLast(1)
                .lastOrNull { !PrivacyRedactionDetector.isRedactedEntity(it) && it.aiMetadata.urgencyScore != null }
                ?.aiMetadata
                ?.urgencyScore
                ?: repository.findLatestHistoricalCleartextScore(sessionId)

            val deterministicScore = when {
                // 第 1 类：资讯/营销推送轨被系统误伤 -> 直归折叠区 (14 分)
                isFeedOrPromoTrack -> PrivacyRedactionDetector.REDACTED_FEED_FOLDED_SCORE
                // 第 2 类：已并入本地历史已知会话 -> 100% 继承该会话原优先级分数
                previousCleartextScore != null -> if (ruleMatch.hasExplicitWhitelistHit) {
                    RuleEngineEvaluator.computeWhitelistBoostScore(previousCleartextScore)
                } else {
                    previousCleartextScore
                }
                // 第 4 类：应用关闭详情预览或应用锁锁屏隐藏 -> 中等提醒区间 (52 分)
                isAppLockAggregate -> if (ruleMatch.hasExplicitWhitelistHit) {
                    RuleEngineEvaluator.computeWhitelistBoostScore(PrivacyRedactionDetector.APP_LOCK_AGGREGATE_SCORE)
                } else {
                    PrivacyRedactionDetector.APP_LOCK_AGGREGATE_SCORE
                }
                // 第 3 类：系统短信等全新未知盲盒 -> 前 3 分钟高优置顶 (78+ 分)，3 分钟后或已读后自动降级低优置顶 (24 分)
                else -> {
                    val elapsedMs = (System.currentTimeMillis() - latestEntity.postTime).coerceAtLeast(0L)
                    val isWithin3m = !latestEntity.interactionState.isRead &&
                        elapsedMs < PrivacyRedactionDetector.BLIND_BOX_HIGH_TIER_TTL_MILLIS
                    val rawBlindScore = if (isWithin3m) {
                        PrivacyRedactionDetector.BLIND_BOX_INITIAL_HIGH_SCORE
                    } else {
                        PrivacyRedactionDetector.BLIND_BOX_DECAYED_LOW_SCORE
                    }
                    if (ruleMatch.hasExplicitWhitelistHit) {
                        RuleEngineEvaluator.computeWhitelistBoostScore(rawBlindScore)
                    } else {
                        rawBlindScore
                    }
                }
            }

            val redactedSessionMsgType = when {
                chronologicalContext.any { it.senderInfo.messageType == 2 } -> 2
                chronologicalContext.all { it.senderInfo.messageType == 3 } -> 3
                else -> 1
            }
            val redactedBaseCategory = chronologicalContext
                .dropLast(1)
                .lastOrNull { !PrivacyRedactionDetector.isRedactedEntity(it) }
                ?.let { AppCategory.fromCode(it.appCategory) }
                ?: AppCategory.fromCode(latestEntity.appCategory)
            val redactedResolvedCategory = AppCategory.clampSessionCategoryByTopology(
                packageName = latestEntity.packageName,
                sessionMessageType = redactedSessionMsgType,
                candidateCategory = redactedBaseCategory,
                title = latestEntity.title,
                senderName = latestEntity.senderInfo.senderName,
                groupName = chronologicalContext.lastOrNull { !it.senderInfo.groupName.isNullOrBlank() }?.senderInfo?.groupName
            )

            repository.evaluatePendingPrivacyRedactedSession(
                sessionId = sessionId,
                finalScore = deterministicScore,
                ruleScore = deterministicScore,
                resolvedCategoryCode = redactedResolvedCategory.code
            )
            runCatching {
                Log.i(
                    TAG,
                    "🛡️ [0-Token 隐私隐藏四分类直通] [$sessionId] -> score=$deterministicScore (inherited=${previousCleartextScore != null}, feedTrack=$isFeedOrPromoTrack)"
                )
            }
            return
        }

        val endpoint = configProvider.currentEndpointConfig()

        // 若当前选中局域网或线上 API 但尚未配置任何有效端点，0ms 直接走离线降级策略，绝不回连其他通道或空转重试
        if (endpoint.isUnconfiguredSentinel) {
            if (hasPending) {
                applyOfflineFallback(
                    sessionId = sessionId,
                    localEval = localEval,
                    reason = "当前算力通道尚未完成端点配置"
                )
            }
            return
        }

        val currentLanguage = userPreferenceSettings.language.value
        val appName = repository.resolveAppDisplayName(latestEntity.packageName)
        val llmSlidingWindowContext = buildCrossArchiveSlidingWindowForLlm(
            sessionId = sessionId,
            activeChronological = chronologicalContext
        )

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
            contextMessages = llmSlidingWindowContext,
            targetLanguage = currentLanguage,
            focusTopics = ruleMatch.activeFocusTopics,
            recentBurstCount3m = recentCountIn3m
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

            runCatching {
                Log.w(
                    TAG,
                    "⚠️ 第 ${retryAttempt + 1} 次调用模型 [${endpoint.modelName}] 遇阻，${effectiveWaitMs}ms 后执行错峰重试: ${currentError?.message}"
                )
            }
            delay(effectiveWaitMs)
            retryAttempt++
            analysisResult = llmClient.analyzeSession(
                endpoint = endpoint,
                sessionId = sessionId,
                appDisplayName = appName,
                contextMessages = llmSlidingWindowContext,
                targetLanguage = currentLanguage,
                focusTopics = ruleMatch.activeFocusTopics,
                recentBurstCount3m = recentCountIn3m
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

                val numericOtp = chronologicalContext.asReversed().firstNotNullOfOrNull { msg ->
                    InstantNotificationDetector.extractNumericOtpFromTitleAndBody(msg.title, msg.content)
                }

                val isDedicatedAuthApp = InstantNotificationDetector.isDedicatedAuthenticatorApp(
                    latestEntity.packageName
                ) && hasAuthSignal

                val isGroupSession = chronologicalContext.any { it.senderInfo.messageType == 2 }
                val isGoldenAuth = !isGroupSession && (
                    isDedicatedAuthApp ||
                        (llmOutput.isVerificationCode && (hasAuthSignal || numericOtp != null))
                    )

                // 重新快照一次最新启用态规则，确保推理等待期间用户刚点的加白/静默也实时反映在结果上
                val latestRules = ruleRepository?.getEnabledRulesSnapshot() ?: enabledRules
                val freshRuleMatch = if (latestRules === enabledRules) {
                    ruleMatch
                } else {
                    RuleEngineEvaluator.matchSessionRules(chronologicalContext, latestRules)
                }

                val currentSpamCutoff = userPreferenceSettings.getCurrentSpamFoldThreshold()
                val finalDecision = RuleEngineEvaluator.arbitrateOnlineScore(
                    aiScore = llmOutput.aiScore,
                    isGoldenAuth = isGoldenAuth,
                    isPromoOrSpam = llmOutput.isPromoOrSpam,
                    matchesFocusTopic = llmOutput.matchesFocusTopic,
                    ruleMatch = freshRuleMatch,
                    localEval = localEval,
                    spamConfidence = llmOutput.spamConfidence,
                    spamFoldThreshold = currentSpamCutoff
                )
                val nowMillis = System.currentTimeMillis()
                val authExpireAt = if (isGoldenAuth) {
                    latestEntity.postTime + InstantCardConstants.DEFAULT_TTL_MILLIS
                } else {
                    null
                }
                val isStaleHistoricalAuth = authExpireAt != null && nowMillis >= authExpireAt
                val finalScore = if (isStaleHistoricalAuth && !freshRuleMatch.hasExplicitWhitelistHit) {
                    InstantCardConstants.EXPIRED_DEMOTED_SCORE
                } else {
                    finalDecision.finalScore
                }

                val expireAt = authExpireAt

                val extractedCode = when {
                    isGoldenAuth -> numericOtp
                    finalScore >= 40 || llmOutput.aiScore >= 40 -> {
                        chronologicalContext.asReversed().firstNotNullOfOrNull { msg ->
                            InstantNotificationDetector.extractParcelPickupCode("${msg.title} ${msg.content}")
                        }
                    }
                    else -> null
                }

                val sessionMessageType = when {
                    isGroupSession -> 2
                    chronologicalContext.all { it.senderInfo.messageType == 3 } -> 3
                    else -> 1
                }
                val effectiveGroupName = chronologicalContext
                    .lastOrNull { !it.senderInfo.groupName.isNullOrBlank() }
                    ?.senderInfo
                    ?.groupName
                val isEmailPkg = EmailParser.isEmailPackage(latestEntity.packageName)
                val isWorkImPkg = AppCategory.isDedicatedWorkImPackage(latestEntity.packageName)
                val rawResolvedCategory = when {
                    isGoldenAuth -> AppCategory.SERVICE
                    llmOutput.spamConfidence >= currentSpamCutoff -> AppCategory.FEED
                    isWorkImPkg && sessionMessageType == 3 &&
                        llmOutput.suggestedCategory == AppCategory.FEED &&
                        llmOutput.spamConfidence >= RuleEngineEvaluator.SOFT_MUTE_SPAM_THRESHOLD -> AppCategory.FEED
                    isWorkImPkg -> AppCategory.WORK
                    llmOutput.suggestedCategory == AppCategory.CHAT && isEmailPkg -> AppCategory.WORK
                    llmOutput.suggestedCategory != null -> llmOutput.suggestedCategory
                    else -> AppCategory.fromCode(latestEntity.appCategory)
                }
                val resolvedCategory = AppCategory.clampSessionCategoryByTopology(
                    packageName = latestEntity.packageName,
                    sessionMessageType = sessionMessageType,
                    candidateCategory = rawResolvedCategory,
                    title = latestEntity.title,
                    senderName = latestEntity.senderInfo.senderName,
                    groupName = effectiveGroupName
                )

                runCatching {
                    Log.i(
                        TAG,
                        "✅ 会话分级完成 [$sessionId]: category=$resolvedCategory, policy=${finalDecision.appliedPolicyTag}, final=$finalScore (ai=${llmOutput.aiScore}, spam=${String.format(Locale.US, "%.2f", llmOutput.spamConfidence)}, rule=${localEval.ruleScore}, poisson=${localEval.poissonScore})"
                    )
                }

                repository.updateSessionAiResult(
                    sessionId = sessionId,
                    status = 1,
                    summary = llmOutput.summary.ifBlank { null },
                    score = finalScore,
                    aiScore = llmOutput.aiScore,
                    spamConfidence = llmOutput.spamConfidence,
                    ruleScore = localEval.ruleScore,
                    poissonScore = localEval.poissonScore,
                    smartReplies = if (isGoldenAuth || finalScore < RuleEngineEvaluator.NOISE_VAULT_SCORE_CEILING) emptyList() else llmOutput.smartReplies,
                    isTimeSensitive = isGoldenAuth,
                    expireAt = expireAt,
                    isExpiredDemoted = isStaleHistoricalAuth,
                    extractedCode = extractedCode,
                    resolvedCategoryCode = resolvedCategory.code
                )

                val safeToAutoDismissShadeNoise = !isGoldenAuth &&
                    !hasAuthSignal &&
                    extractedCode.isNullOrBlank() &&
                    !freshRuleMatch.hasExplicitWhitelistHit &&
                    finalScore < RuleEngineEvaluator.NOISE_VAULT_SCORE_CEILING &&
                    chronologicalContext.none { row ->
                        row.senderInfo.isMentioned ||
                            PrivacyRedactionDetector.isRedactedEntity(row) ||
                            row.interactionState.isUserPromoted ||
                            row.feedbackRecord.userFeedbackState == 2
                    }
                if (safeToAutoDismissShadeNoise) {
                    NotificationInterceptService.dismissFoldedNoiseFromShadeIfPresent(
                        chronologicalContext.map { it.systemKey }
                    )
                }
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
                if (hasPending) {
                    applyOfflineFallback(
                        sessionId = sessionId,
                        localEval = localEval,
                        reason = error.message ?: "Unknown AI error"
                    )
                } else {
                    runCatching {
                        Log.w(TAG, "🌐 联网静默补评暂未成功，保留原 status=3 稳态显示 [$sessionId]: ${error.message}")
                    }
                }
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
        localEval: LocalRuleEvaluation,
        reason: String
    ) {
        when (configProvider.offlineFallbackMode) {
            OfflineFallbackMode.KEEP_PENDING -> {
                runCatching {
                    Log.w(
                        TAG,
                        "⏸️ 模型不可达 ($reason)，当前策略为 KEEP_PENDING，保留 status=0 等待后续重试: $sessionId"
                    )
                }
            }

            OfflineFallbackMode.LOCAL_HEURISTIC -> {
                runCatching {
                    Log.e(
                        TAG,
                        "🛡️ 模型调用最终失败 ($reason)，触发本地启发式降级 (status=3, ruleScore=${localEval.ruleScore}, poisson=${localEval.poissonScore}): $sessionId"
                    )
                }
                repository.updateSessionAiResult(
                    sessionId = sessionId,
                    status = 3,
                    summary = null,
                    score = localEval.ruleScore,
                    aiScore = null,
                    ruleScore = localEval.ruleScore,
                    poissonScore = localEval.poissonScore,
                    smartReplies = emptyList()
                )
            }
        }
    }

    /**
     * 供兼容旧调用的纯本地启发式评分入口
     */
    internal fun computeLocalFallbackScore(messages: List<MessageEntity>): Int {
        val emptyMatch = RuleEngineEvaluator.matchSessionRules(messages, emptyList())
        return LocalRuleScoringEngine.evaluate(
            chronologicalMessages = messages,
            recentCountIn3m = messages.size,
            ruleMatch = emptyMatch
        ).ruleScore
    }

    /**
     * 为复活的真人单聊/群聊/邮件链补齐最近 24 小时内的已归档前文，作为只读 `[CONTEXT]` 进入 8 条滑动窗口：
     * - 单向系统/服务/营销推送通知 (`messageType == 3` 且非邮件) 每条属于独立事件，不拼接已归档旧通知防串味；
     * - 已归档前文仅用于大模型语境理解，本地 `@我` 检测、提取码抓取、黑白名单规则与数据库写回仍严格限定于未归档活跃消息。
     */
    private suspend fun buildCrossArchiveSlidingWindowForLlm(
        sessionId: String,
        activeChronological: List<MessageEntity>
    ): List<MessageEntity> {
        if (activeChronological.isEmpty() || activeChronological.size >= SLIDING_WINDOW_MAX_MESSAGES) {
            return activeChronological
        }
        val latest = activeChronological.last()
        val marker = latest.senderInfo.senderId.orEmpty()
        val isEmailThread = EmailParser.isEmailPackage(latest.packageName) ||
            marker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX) ||
            marker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX)
        val isHumanConversation = isEmailThread ||
            activeChronological.any { it.senderInfo.messageType == 1 || it.senderInfo.messageType == 2 }
        if (!isHumanConversation) {
            return activeChronological
        }

        val remainingSlots = SLIDING_WINDOW_MAX_MESSAGES - activeChronological.size
        val oldestActivePostTime = activeChronological.first().postTime
        val lookbackSinceMillis = (latest.postTime - ARCHIVED_CONTEXT_LOOKBACK_MILLIS).coerceAtLeast(0L)
        val archivedContextDesc = repository.getRecentArchivedSessionContext(
            sessionId = sessionId,
            sinceMillis = lookbackSinceMillis,
            beforeOrAtMillis = oldestActivePostTime,
            limit = remainingSlots
        )
        if (archivedContextDesc.isEmpty()) {
            return activeChronological
        }

        val readOnlyArchivedContextAsc = archivedContextDesc
            .sortedBy { it.postTime }
            .map { row ->
                if (row.aiMetadata.aiProcessStatus == 0) {
                    row.copy(aiMetadata = row.aiMetadata.copy(aiProcessStatus = 2))
                } else {
                    row
                }
            }
        return readOnlyArchivedContextAsc + activeChronological
    }

    companion object {
        private const val TAG = "InboxZero_Pipeline"
        internal const val SLIDING_WINDOW_MAX_MESSAGES = 8
        internal const val ARCHIVED_CONTEXT_LOOKBACK_MILLIS = 24L * 3_600_000L
    }
}
