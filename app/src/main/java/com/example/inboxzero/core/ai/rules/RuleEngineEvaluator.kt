package com.example.inboxzero.core.ai.rules

import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.RuleRepository
import java.util.Locale

/**
 * 会话级规则匹配快照（同时服务于阶段 1 前置短路、阶段 3 话题提示词筛选与阶段 4 神经符号融合裁决）
 */
data class SessionRuleMatchSummary(
    /** 是否命中显式高优白名单（白名单会话容器、白名单关键词、白名单应用） */
    val hasExplicitWhitelistHit: Boolean,
    /** 是否命中硬来源黑名单（黑名单联系人/群组 或 黑名单应用包名，不含需语义甄别的屏蔽词） */
    val hasHardSourceBlacklistHit: Boolean,
    /** 是否在字面上命中了启用态的黑名单屏蔽词（需结合大模型 `isPromoOrSpam` 或离线「四不拦」确认后才可降权） */
    val hasBlacklistKeywordHit: Boolean,
    /** 当前全局所有启用态的 `✦ 关注话题` 词条列表（按需注入大模型 User Prompt，上限 8 条） */
    val activeFocusTopics: List<String>,
    /** 会话文本是否在字面上直接包含了某个启用态关注话题（供断网兜底与新增话题 0 Token 即时预览使用） */
    val hasLexicalFocusTopicHit: Boolean
) {
    /**
     * 阶段 1 是否满足 `0ms` 硬黑名单前置短路条件：
     * 命中硬来源黑名单，且未被更高优先级的显式白名单豁免。
     * （注：短效登录验证码信号在调用处拥有最高绝对豁免权）
     */
    val shouldShortCircuitHardBlacklist: Boolean
        get() = hasHardSourceBlacklistHit && !hasExplicitWhitelistHit
}

/**
 * 在线神经符号融合裁决结果
 */
data class FinalScoreDecision(
    val finalScore: Int,
    val appliedPolicyTag: String
)

/**
 * 存量活跃会话在规则增删改开关后的本地 0-Token 即时重算结果
 */
data class LiveSessionRescoreOutcome(
    val updatedUrgencyScore: Int,
    val updatedRuleScore: Int,
    val updatedStatus: Int,
    /** 若该会话原本因硬黑名单短路 (`status=2, aiScore=null`) 而从未经过 AI 评估，用户解除拉黑后可排入后台补做 AI 摘要 */
    val needsFreshAiEvaluation: Boolean
)

/**
 * 神经符号规则匹配与优先级融合裁决器 (Neuro-Symbolic Rule Engine Evaluator)
 *
 * 严格优先级契约（P0 -> P5）：
 * - P0 短效安全金卡（登录验证码 / 二次确认）：固定 `100` 分；
 * - 硬来源黑名单短路（拉黑联系人/群组、静默整包应用，且无白名单覆盖）：固定 `10` 分 (`status = 2`)；
 * - P1 硬性白名单（VIP 联系人/群组穿透、必看关键词、白名单应用）：保底提分至 `86..96`（绝不折叠）；
 * - P2 软性白名单 `✦ 关注话题`（`matchesFocusTopic == true && spamConfidence < 0.50`）：保底提分至 `78..88`（绝不折叠）；
 * - P3 软性黑名单「屏蔽关键词」双重确认：
 *   - `hasBlacklistKeywordHit && spamConfidence >= 0.50` -> 压降至 `10` 分折叠；
 *   - `hasBlacklistKeywordHit && spamConfidence < 0.50` -> 100% 正事豁免，分文不扣；
 * - P4 纯 AI 高置信度商业广告/营销号折叠门控：
 *   - `spamConfidence >= spamFoldThreshold (0.94 / 0.90 / 0.85 / 0.75)` 且满足免误伤护栏 -> 压入 `5..18` 分进杂音折叠舱；
 * - P5 常规非垃圾会话：叠加未接来电与突发频率微调后保底 `>= 22` 分，始终留在主看板按分排序，绝不误折。
 */
object RuleEngineEvaluator {

    const val HARD_BLACKLIST_SCORE: Int = 10
    const val NOISE_VAULT_SCORE_CEILING: Int = 20
    const val NON_FOLDED_MIN_SCORE: Int = 22
    const val WHITELIST_MIN_SCORE: Int = 86
    const val FOCUS_TOPIC_MIN_SCORE: Int = 78
    const val MISSED_CALL_MIN_SCORE: Int = 78
    const val PERSONAL_MENTION_MIN_SCORE: Int = 78
    const val SOFT_MUTE_SPAM_THRESHOLD: Float = 0.50f
    const val DEFAULT_AI_SPAM_FOLD_THRESHOLD: Float = 0.90f
    const val MAX_PROMPT_FOCUS_TOPICS: Int = 8
    private const val MAX_TOPIC_CHAR_LEN: Int = 28

    /**
     * P1 显式白名单「保底 + 保留原始轻重微梯度」映射函数 (`86..96`)：
     * 既确保 100% 进入高优红卡顶层，又严格维持白名单内部的紧急度先后次序（例如今日加急件 `ai=72 -> 93` 排在周五常规单据 `ai=40 -> 90` 之前）。
     */
    fun computeWhitelistBoostScore(rawBaseScore: Int): Int {
        val clamped = rawBaseScore.coerceIn(0, 100)
        val mapped = (WHITELIST_MIN_SCORE + (clamped * 10) / 100).coerceIn(WHITELIST_MIN_SCORE, 96)
        return maxOf(clamped, mapped)
    }

    /**
     * P2 `✦ 关注话题`「保底 + 保留原始轻重微梯度」映射函数 (`78..88`)：
     * 确保语义相关正事稳进高优红卡区，保留话题内部缓急次序，且自然承接在 P1 显式 VIP 白名单之下。
     */
    fun computeFocusTopicBoostScore(rawBaseScore: Int): Int {
        val clamped = rawBaseScore.coerceIn(0, 100)
        val mapped = (FOCUS_TOPIC_MIN_SCORE + (clamped * 10) / 100).coerceIn(FOCUS_TOPIC_MIN_SCORE, 88)
        return maxOf(clamped, mapped)
    }

    /**
     * 对会话上下文执行全量启用态规则匹配
     */
    fun matchSessionRules(
        chronologicalMessages: List<MessageEntity>,
        enabledRules: List<InterceptRule>
    ): SessionRuleMatchSummary {
        require(chronologicalMessages.isNotEmpty()) { "chronologicalMessages must not be empty" }

        val activeRules = enabledRules.filter { it.isEnabled }
        if (activeRules.isEmpty()) {
            return SessionRuleMatchSummary(
                hasExplicitWhitelistHit = false,
                hasHardSourceBlacklistHit = false,
                hasBlacklistKeywordHit = false,
                activeFocusTopics = emptyList(),
                hasLexicalFocusTopicHit = false
            )
        }

        val latest = chronologicalMessages.last()
        val unreadOrLatest = chronologicalMessages.filter { !it.interactionState.isRead }
            .ifEmpty { listOf(latest) }

        val pkgKey = normalizeKey(latest.packageName)
        val isGroupChat = chronologicalMessages.any { it.senderInfo.messageType == 2 }
        val isEmailSession = EmailParser.isEmailPackage(latest.packageName) ||
            latest.senderInfo.senderId?.startsWith("MAIL_") == true
        val isFeedPushSession = FeedAndServiceParser.isFeedPushTrack(latest.senderInfo.senderId)
        val isOneWaySession = !isGroupChat && latest.senderInfo.messageType == 3

        val sessionContainerKeys = buildSet {
            when {
                isEmailSession -> {
                    val senderOrFallback = latest.senderInfo.senderName.ifBlank { latest.title }
                    if (senderOrFallback.isNotBlank()) add(normalizeKey(senderOrFallback))
                }
                isOneWaySession -> {
                    // 单向通知（App推送桶 / 品牌短信推送 / 公众号频道 / 服务栏目 / 服务主卡）：
                    // 严格只锚定规范容器名 senderName，绝不将单篇动态标题 latest.title 纳入匹配，消除 10/30 分横跳
                    val canonicalContainer = latest.senderInfo.senderName.ifBlank { latest.title }
                    if (canonicalContainer.isNotBlank()) add(normalizeKey(canonicalContainer))
                }
                isGroupChat -> {
                    val groupTitle = chronologicalMessages
                        .lastOrNull { !it.senderInfo.groupName.isNullOrBlank() }
                        ?.senderInfo?.groupName
                        ?: latest.title
                    if (groupTitle.isNotBlank()) add(normalizeKey(groupTitle))
                }
                else -> {
                    latest.senderInfo.senderName.takeIf { it.isNotBlank() }?.let { add(normalizeKey(it)) }
                    latest.title.takeIf { it.isNotBlank() }?.let { add(normalizeKey(it)) }
                }
            }
        }

        val combinedActiveTextLower = unreadOrLatest.joinToString("\n") { msg ->
            "${msg.title} ${msg.senderInfo.senderName} ${msg.content}"
        }.lowercase(Locale.ROOT)

        var whitelistSourceOrAppHit = false
        var blacklistSourceOrAppHit = false
        var whitelistKeywordHit = false
        var blacklistKeywordHit = false
        val focusTopics = ArrayList<String>()
        var lexicalTopicHit = false

        for (rule in activeRules) {
            val ruleKey = normalizeKey(rule.matchValue)
            if (ruleKey.isEmpty()) continue

            when (rule.targetType) {
                RuleTargetType.SESSION_SOURCE -> {
                    val ruleScopeKey = rule.scopePackageName?.let(::normalizeKey).orEmpty()
                    if (ruleScopeKey.isNotEmpty() && ruleScopeKey != pkgKey) {
                        continue
                    }
                    val matchesPushBucketByScope = isFeedPushSession &&
                        ruleScopeKey.isNotEmpty() &&
                        RuleRepository.isFeedPushBucketTitle(rule.matchValue)
                    val matchesContainer = (ruleKey in sessionContainerKeys) || matchesPushBucketByScope

                    if (matchesContainer) {
                        if (rule.actionType == RuleActionType.WHITELIST) {
                            whitelistSourceOrAppHit = true
                        } else {
                            blacklistSourceOrAppHit = true
                        }
                    }
                }

                RuleTargetType.APP_PACKAGE -> {
                    if (ruleKey == pkgKey) {
                        if (rule.actionType == RuleActionType.WHITELIST) {
                            whitelistSourceOrAppHit = true
                        } else {
                            blacklistSourceOrAppHit = true
                        }
                    }
                }

                RuleTargetType.KEYWORD -> {
                    if (combinedActiveTextLower.contains(ruleKey)) {
                        if (rule.actionType == RuleActionType.WHITELIST) {
                            whitelistKeywordHit = true
                        } else {
                            blacklistKeywordHit = true
                        }
                    }
                }

                RuleTargetType.FOCUS_TOPIC -> {
                    if (rule.actionType == RuleActionType.WHITELIST) {
                        val cleanTopic = rule.matchValue.trim().take(MAX_TOPIC_CHAR_LEN)
                        if (cleanTopic.isNotEmpty() &&
                            focusTopics.size < MAX_PROMPT_FOCUS_TOPICS &&
                            focusTopics.none { it.equals(cleanTopic, ignoreCase = true) }
                        ) {
                            focusTopics.add(cleanTopic)
                        }
                        if (combinedActiveTextLower.contains(ruleKey)) {
                            lexicalTopicHit = true
                        }
                    }
                }
            }
        }

        val hasExplicitWhitelist = whitelistSourceOrAppHit || whitelistKeywordHit

        return SessionRuleMatchSummary(
            hasExplicitWhitelistHit = hasExplicitWhitelist,
            hasHardSourceBlacklistHit = blacklistSourceOrAppHit && !hasExplicitWhitelist,
            hasBlacklistKeywordHit = blacklistKeywordHit && !hasExplicitWhitelist,
            activeFocusTopics = focusTopics,
            hasLexicalFocusTopicHit = lexicalTopicHit
        )
    }

    /**
     * 阶段 4：在线神经符号融合裁决（解耦排序分数 `urgencyScore` 与静默折叠门控 `spamConfidence`）
     */
    fun arbitrateOnlineScore(
        aiScore: Int,
        isGoldenAuth: Boolean,
        isPromoOrSpam: Boolean = false,
        matchesFocusTopic: Boolean,
        ruleMatch: SessionRuleMatchSummary,
        localEval: LocalRuleEvaluation,
        spamConfidence: Float? = null,
        spamFoldThreshold: Float = DEFAULT_AI_SPAM_FOLD_THRESHOLD
    ): FinalScoreDecision {
        val clampedAi = aiScore.coerceIn(0, 100)
        val effectiveSpamConfidence = (spamConfidence ?: if (isPromoOrSpam) 0.95f else 0.0f)
            .coerceIn(0.0f, 1.0f)
        val effectiveFoldCutoff = spamFoldThreshold.coerceIn(0.50f, 1.0f)
        val isLikelyPromo = effectiveSpamConfidence >= SOFT_MUTE_SPAM_THRESHOLD

        // P0：短效安全验证码 / 登录二次确认最高特权置顶
        if (isGoldenAuth) {
            return FinalScoreDecision(
                finalScore = 100,
                appliedPolicyTag = "P0_GOLDEN_AUTH"
            )
        }

        // 硬来源黑名单兜底防线（防止防抖排队期间刚新增拉黑）
        if (ruleMatch.shouldShortCircuitHardBlacklist) {
            return FinalScoreDecision(
                finalScore = HARD_BLACKLIST_SCORE,
                appliedPolicyTag = "HARD_SOURCE_BLACKLIST"
            )
        }

        // P1：硬性高优白名单保底微梯度提权（VIP 联系人/群组、群内 VIP 发言穿透、必看关键词、白名单应用 -> 86..96，绝不折叠）
        if (ruleMatch.hasExplicitWhitelistHit) {
            return FinalScoreDecision(
                finalScore = computeWhitelistBoostScore(clampedAi),
                appliedPolicyTag = "P1_EXPLICIT_WHITELIST"
            )
        }

        // P2：软性白名单 ✦ 关注话题 AI 语义命中微梯度提权（要求非商业垃圾推销 spamConfidence < 0.50 -> 78..88，绝不折叠）
        if (ruleMatch.activeFocusTopics.isNotEmpty() && matchesFocusTopic && !isLikelyPromo) {
            return FinalScoreDecision(
                finalScore = computeFocusTopicBoostScore(clampedAi),
                appliedPolicyTag = "P2_FOCUS_TOPIC"
            )
        }

        // P3：软性黑名单「屏蔽关键词」双重确认拦截（仅当 spamConfidence >= 0.50 且非隐私遮蔽时降为 10 分折叠，正事 100% 豁免！）
        if (ruleMatch.hasBlacklistKeywordHit) {
            if (isLikelyPromo && !localEval.isPrivacyMasked) {
                return FinalScoreDecision(
                    finalScore = HARD_BLACKLIST_SCORE,
                    appliedPolicyTag = "P3_PROMO_MUTE_KEYWORD"
                )
            }
            // spamConfidence < 0.50 -> 如“研究生国家助研补贴通知”，触发正事自动豁免，不扣任何分数
        }

        // P4：纯 AI 极高置信度商业广告/营销号折叠门控（spamConfidence >= 0.98 / 0.94 / 0.90 且通过本地免误伤护栏）
        if (localEval.isEligibleForAiAutoFold && effectiveSpamConfidence >= effectiveFoldCutoff) {
            val foldedNoiseScore = minOf(clampedAi, NOISE_VAULT_SCORE_CEILING - 2).coerceIn(5, NOISE_VAULT_SCORE_CEILING - 2)
            return FinalScoreDecision(
                finalScore = foldedNoiseScore,
                appliedPolicyTag = "P4_HIGH_CONF_SPAM_FOLD"
            )
        }

        // P5：常规非折叠会话（未接来电保底 + 未读个人 @我 保底 + 隐私遮蔽保护 + 3 分钟突发频率温和微调 + 强制 >= 22 分可见区保底）
        var adjusted = clampedAi
        if (localEval.isPrivacyMasked) {
            adjusted = maxOf(adjusted, 48)
        }
        if (localEval.isMissedCall) {
            adjusted = maxOf(adjusted, MISSED_CALL_MIN_SCORE)
        }
        if (localEval.hasPersonalMention) {
            adjusted = maxOf(adjusted, PERSONAL_MENTION_MIN_SCORE)
        }

        if (localEval.poissonScore >= 8 && !isLikelyPromo) {
            val boost = (localEval.poissonScore / 2).coerceIn(4, 8)
            adjusted = minOf(95, adjusted + boost)
        } else if (localEval.poissonScore <= -8 && adjusted < 70) {
            val penalty = (localEval.poissonScore / 2).coerceIn(-8, -4)
            adjusted = maxOf(NON_FOLDED_MIN_SCORE, adjusted + penalty)
        }

        adjusted = maxOf(adjusted, NON_FOLDED_MIN_SCORE)

        val tag = when {
            ruleMatch.hasBlacklistKeywordHit -> "P3_EXEMPT_LEGIT_KEYWORD"
            localEval.isPrivacyMasked -> "P5_PRIVACY_MASK_PROTECTED"
            localEval.isMissedCall && adjusted > clampedAi -> "P5_MISSED_CALL_FLOOR"
            localEval.hasPersonalMention && adjusted > clampedAi -> "P5_PERSONAL_MENTION_FLOOR"
            adjusted > clampedAi && clampedAi < NON_FOLDED_MIN_SCORE -> "P5_VISIBLE_FLOOR_GUARD"
            adjusted != clampedAi -> "P5_POISSON_ADJUSTED"
            else -> "P5_STANDARD_AI"
        }

        return FinalScoreDecision(
            finalScore = adjusted.coerceIn(NON_FOLDED_MIN_SCORE, 100),
            appliedPolicyTag = tag
        )
    }

    /**
     * 规则增删改开关或「自动折叠严格度 (0.98 / 0.94 / 0.90)」切换时，对看板存量活跃会话执行 0-Token 毫秒级无损重算：
     * - 完整保留 `aiScore` 与 `spamConfidence` 原判快照；
     * - 用户取消拉黑、删除白名单或调高折叠严格度后，立即精准恢复回主看板可见区或折叠舱。
     */
    fun recomputeExistingSessionScore(
        chronologicalMessages: List<MessageEntity>,
        recentCountIn3m: Int,
        enabledRules: List<InterceptRule>,
        nowMillis: Long = System.currentTimeMillis(),
        spamFoldThreshold: Float = DEFAULT_AI_SPAM_FOLD_THRESHOLD
    ): LiveSessionRescoreOutcome? {
        if (chronologicalMessages.isEmpty()) return null
        val latest = chronologicalMessages.last()
        val meta = latest.aiMetadata

        // 正在待处理队列 (status = 0) 或已由用户手动滑块改判 (userFeedbackState == 2) 的卡片不干预
        if (meta.aiProcessStatus == 0 || latest.feedbackRecord.userFeedbackState == 2) {
            return null
        }

        // 仍在倒计时有效期内的短效登录验证金卡始终保持 100 分不受规则覆盖
        if (meta.isTimeSensitive && !meta.isExpiredDemoted && (meta.expireAt == null || meta.expireAt > nowMillis)) {
            return null
        }

        val ruleMatch = matchSessionRules(chronologicalMessages, enabledRules)
        val localEval = LocalRuleScoringEngine.evaluate(
            chronologicalMessages = chronologicalMessages,
            recentCountIn3m = recentCountIn3m,
            ruleMatch = ruleMatch
        )

        val savedAiScore = meta.aiScore
        val savedSpamConfidence = meta.spamConfidence
        val hasAuthSignal = InstantNotificationDetector.hasSuspectedAuthSignal(
            packageName = latest.packageName,
            title = latest.title,
            content = latest.content
        )

        // 1. 当前命中硬来源黑名单 -> 立即压降至 10 分
        if (ruleMatch.shouldShortCircuitHardBlacklist && !hasAuthSignal) {
            return LiveSessionRescoreOutcome(
                updatedUrgencyScore = HARD_BLACKLIST_SCORE,
                updatedRuleScore = HARD_BLACKLIST_SCORE,
                updatedStatus = if (savedAiScore != null) meta.aiProcessStatus else 2,
                needsFreshAiEvaluation = false
            )
        }

        val isLatestPrivacyRedacted = PrivacyRedactionDetector.isRedactedEntity(latest)

        // 2. 当前命中显式白名单 -> 立即按微梯度公式提权至 86..96（隐私隐藏空壳通知保持 status = 2，不触发无效 AI 补评）
        if (ruleMatch.hasExplicitWhitelistHit) {
            if (isLatestPrivacyRedacted && savedAiScore == null) {
                val redactedBase = resolveDeterministicRedactedScore(
                    chronologicalMessages = chronologicalMessages,
                    latest = latest,
                    nowMillis = nowMillis
                )
                return LiveSessionRescoreOutcome(
                    updatedUrgencyScore = computeWhitelistBoostScore(redactedBase),
                    updatedRuleScore = redactedBase,
                    updatedStatus = 2,
                    needsFreshAiEvaluation = false
                )
            }
            val base = savedAiScore ?: localEval.ruleScore
            val wasShortCircuitedWithoutAi = (savedAiScore == null && meta.aiProcessStatus == 2)
            return LiveSessionRescoreOutcome(
                updatedUrgencyScore = computeWhitelistBoostScore(base),
                updatedRuleScore = localEval.ruleScore,
                updatedStatus = if (savedAiScore != null) 1 else 3,
                needsFreshAiEvaluation = wasShortCircuitedWithoutAi
            )
        }

        // 隐私隐藏空壳通知无明文可发给大模型，绝不翻转为 status = 3 降级态进入联网补评队列
        if (isLatestPrivacyRedacted && savedAiScore == null) {
            val deterministicScore = resolveDeterministicRedactedScore(
                chronologicalMessages = chronologicalMessages,
                latest = latest,
                nowMillis = nowMillis
            )
            val wasPreviouslyHardMuted = (meta.urgencyScore == HARD_BLACKLIST_SCORE)
            val wasMisclassifiedDegraded = (meta.aiProcessStatus == 3)
            if (!wasPreviouslyHardMuted && !wasMisclassifiedDegraded) {
                return null
            }
            val restoredScore = if (wasPreviouslyHardMuted) {
                deterministicScore
            } else {
                meta.urgencyScore ?: deterministicScore
            }
            return LiveSessionRescoreOutcome(
                updatedUrgencyScore = restoredScore,
                updatedRuleScore = restoredScore,
                updatedStatus = 2,
                needsFreshAiEvaluation = false
            )
        }

        // 3. 当前字面命中关注话题（且非明显商业推销）-> 0 Token 即时按微梯度公式提权至 78..88
        val combinedLower = chronologicalMessages.joinToString("\n") { "${it.title} ${it.content}" }
            .lowercase(Locale.ROOT)
        val isSavedPromo = if (savedSpamConfidence != null) {
            savedSpamConfidence >= SOFT_MUTE_SPAM_THRESHOLD
        } else {
            LocalRuleScoringEngine.looksLikeObviousPromoNoise(combinedLower)
        }
        if (ruleMatch.hasLexicalFocusTopicHit && !isSavedPromo) {
            val base = savedAiScore ?: localEval.ruleScore
            return LiveSessionRescoreOutcome(
                updatedUrgencyScore = computeFocusTopicBoostScore(base),
                updatedRuleScore = localEval.ruleScore,
                updatedStatus = if (savedAiScore != null) 1 else meta.aiProcessStatus,
                needsFreshAiEvaluation = false
            )
        }

        // 4. 当前命中软性黑名单屏蔽词 -> 优先依据保存的 spamConfidence >= 0.50 判定；无快照时走离线「四不拦」兜底
        if (ruleMatch.hasBlacklistKeywordHit) {
            val isLikelyPromo = when {
                localEval.isPrivacyMasked -> false
                savedSpamConfidence != null -> savedSpamConfidence >= SOFT_MUTE_SPAM_THRESHOLD
                savedAiScore != null -> !localEval.isMuteKeywordExemptedOffline && savedAiScore <= 44
                else -> !localEval.isMuteKeywordExemptedOffline
            }
            if (isLikelyPromo) {
                return LiveSessionRescoreOutcome(
                    updatedUrgencyScore = HARD_BLACKLIST_SCORE,
                    updatedRuleScore = localEval.ruleScore,
                    updatedStatus = meta.aiProcessStatus,
                    needsFreshAiEvaluation = false
                )
            }
        }

        // 5. 当前未命中黑白名单规则（例如用户刚取消静默，或刚切换了 0.98 / 0.94 / 0.90 折叠严格度）-> 精确按新阈值重算！
        if (savedAiScore != null) {
            val effectiveSpamConf = savedSpamConfidence ?: if (
                savedAiScore < NOISE_VAULT_SCORE_CEILING &&
                LocalRuleScoringEngine.looksLikeObviousPromoNoise(combinedLower)
            ) {
                0.95f
            } else {
                0.0f
            }
            val restoredDecision = arbitrateOnlineScore(
                aiScore = savedAiScore,
                isGoldenAuth = false,
                spamConfidence = effectiveSpamConf,
                matchesFocusTopic = false,
                ruleMatch = ruleMatch,
                localEval = localEval,
                spamFoldThreshold = spamFoldThreshold
            )
            return LiveSessionRescoreOutcome(
                updatedUrgencyScore = if (meta.isTimeSensitive && meta.isExpiredDemoted) {
                    meta.urgencyScore ?: 15
                } else {
                    restoredDecision.finalScore
                },
                updatedRuleScore = localEval.ruleScore,
                updatedStatus = 1,
                needsFreshAiEvaluation = false
            )
        } else {
            val wasShortCircuited = (meta.aiProcessStatus == 2)
            return LiveSessionRescoreOutcome(
                updatedUrgencyScore = localEval.ruleScore,
                updatedRuleScore = localEval.ruleScore,
                updatedStatus = 3,
                needsFreshAiEvaluation = wasShortCircuited
            )
        }
    }

    private fun resolveDeterministicRedactedScore(
        chronologicalMessages: List<MessageEntity>,
        latest: MessageEntity,
        nowMillis: Long
    ): Int {
        val senderMarker = latest.senderInfo.senderId.orEmpty()
        val isFeedOrPromoTrack = FeedAndServiceParser.isFeedPushTrack(senderMarker) ||
            senderMarker == "sms_promo_push"
        if (isFeedOrPromoTrack) {
            return PrivacyRedactionDetector.REDACTED_FEED_FOLDED_SCORE
        }
        val previousCleartextScore = chronologicalMessages
            .dropLast(1)
            .lastOrNull { !PrivacyRedactionDetector.isRedactedEntity(it) && it.aiMetadata.urgencyScore != null }
            ?.aiMetadata
            ?.urgencyScore
        if (previousCleartextScore != null) {
            return previousCleartextScore
        }
        if (senderMarker == PrivacyRedactionDetector.PRIVACY_APP_LOCK_AGGREGATE_MARKER) {
            return PrivacyRedactionDetector.APP_LOCK_AGGREGATE_SCORE
        }
        val elapsedMs = (nowMillis - latest.postTime).coerceAtLeast(0L)
        val isWithin3m = !latest.interactionState.isRead &&
            elapsedMs < PrivacyRedactionDetector.BLIND_BOX_HIGH_TIER_TTL_MILLIS
        return if (isWithin3m) {
            PrivacyRedactionDetector.BLIND_BOX_INITIAL_HIGH_SCORE
        } else {
            PrivacyRedactionDetector.BLIND_BOX_DECAYED_LOW_SCORE
        }
    }

    fun normalizeKey(raw: String): String {
        return raw.trim().lowercase(Locale.ROOT)
    }
}
