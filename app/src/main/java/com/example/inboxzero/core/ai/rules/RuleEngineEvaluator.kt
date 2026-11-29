package com.example.inboxzero.core.ai.rules

import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import java.util.Locale

/**
 * 会话级规则匹配快照（同时服务于阶段 1 前置短路、阶段 3 话题提示词筛选与阶段 4 神经符号融合裁决）
 */
data class SessionRuleMatchSummary(
    /** 是否命中显式高优白名单（VIP 联系人/群组、群内 VIP 发言穿透、白名单关键词、白名单应用） */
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
 * 严格优先级契约（P0 -> P4）：
 * - P0 短效安全金卡（登录验证码 / 二次确认）：固定 `100` 分；
 * - 硬来源黑名单短路（拉黑联系人/群组、拉黑整包应用，且无白名单覆盖）：固定 `10` 分 (`status = 2`)；
 * - P1 显式白名单（含群聊内 VIP 发言人穿透、白名单关键词、白名单应用）：保底 `max(aiScore, 88)`；
 * - P2 `✦ 关注话题` 语义命中（`matchesFocusTopic == true && !isPromoOrSpam`）：保底 `max(aiScore, 82)`；
 * - P3 黑名单「屏蔽词」双重确认：
 *   - `hasBlacklistKeywordHit && isPromoOrSpam == true` -> 压降至 `10` 分；
 *   - `hasBlacklistKeywordHit && isPromoOrSpam == false` -> 100% 正事豁免，分文不扣；
 * - P4 常规会话混合微调：未接来电保底 `78` 分，私聊连发急事 / 无 `@我` 水群刷屏温和叠加突发修正。
 */
object RuleEngineEvaluator {

    const val HARD_BLACKLIST_SCORE: Int = 10
    const val WHITELIST_MIN_SCORE: Int = 86
    const val FOCUS_TOPIC_MIN_SCORE: Int = 78
    const val MISSED_CALL_MIN_SCORE: Int = 78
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
        val isGroupChat = (latest.senderInfo.messageType == 2)
        val sessionContainerKeys = buildSet {
            latest.senderInfo.groupName?.takeIf { it.isNotBlank() }?.let { add(normalizeKey(it)) }
            latest.title.takeIf { it.isNotBlank() }?.let { add(normalizeKey(it)) }
            if (!isGroupChat) {
                latest.senderInfo.senderName.takeIf { it.isNotBlank() }?.let { add(normalizeKey(it)) }
            }
        }

        // 群内发言人集合（专供白名单 VIP 联系人穿透：导师在大群发话可提权，但黑名单个人在大群发话绝不误杀整群）
        val unreadSpeakerKeys = unreadOrLatest
            .mapNotNull { it.senderInfo.senderName.takeIf(String::isNotBlank)?.let(::normalizeKey) }
            .toSet()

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
                    if (rule.actionType == RuleActionType.WHITELIST) {
                        if (ruleKey in sessionContainerKeys || ruleKey in unreadSpeakerKeys) {
                            whitelistSourceOrAppHit = true
                        }
                    } else {
                        if (ruleKey in sessionContainerKeys) {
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
     * 阶段 4：在线神经符号融合裁决（大模型只提供纯语义分与客观布尔判断，本地确定性执掌生杀大权）
     */
    fun arbitrateOnlineScore(
        aiScore: Int,
        isGoldenAuth: Boolean,
        isPromoOrSpam: Boolean,
        matchesFocusTopic: Boolean,
        ruleMatch: SessionRuleMatchSummary,
        localEval: LocalRuleEvaluation
    ): FinalScoreDecision {
        val clampedAi = aiScore.coerceIn(0, 100)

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

        // P1：显式高优白名单保底微梯度提权（VIP 联系人/群组、群内 VIP 发言穿透、白名单关键词、白名单应用 -> 86..96）
        if (ruleMatch.hasExplicitWhitelistHit) {
            return FinalScoreDecision(
                finalScore = computeWhitelistBoostScore(clampedAi),
                appliedPolicyTag = "P1_EXPLICIT_WHITELIST"
            )
        }

        // P2：✦ 关注话题 AI 语义命中微梯度提权（要求非商业垃圾推销 -> 78..88）
        if (ruleMatch.activeFocusTopics.isNotEmpty() && matchesFocusTopic && !isPromoOrSpam) {
            return FinalScoreDecision(
                finalScore = computeFocusTopicBoostScore(clampedAi),
                appliedPolicyTag = "P2_FOCUS_TOPIC"
            )
        }

        // P3：黑名单「屏蔽词」双重确认拦截（仅在确属广告/垃圾闲讯时降为 10 分，正事 100% 豁免！）
        if (ruleMatch.hasBlacklistKeywordHit) {
            if (isPromoOrSpam) {
                return FinalScoreDecision(
                    finalScore = HARD_BLACKLIST_SCORE,
                    appliedPolicyTag = "P3_PROMO_MUTE_KEYWORD"
                )
            }
            // isPromoOrSpam == false -> 如“研究生国家助研补贴通知”，触发正事自动豁免，不扣任何分数，继续走常规混合逻辑
        }

        // P4：常规会话（未接来电保底 + 3 分钟突发频率温和微调）
        var adjusted = clampedAi
        if (localEval.isMissedCall) {
            adjusted = maxOf(adjusted, MISSED_CALL_MIN_SCORE)
        }

        if (localEval.poissonScore >= 8 && !isPromoOrSpam) {
            val boost = (localEval.poissonScore / 2).coerceIn(4, 8)
            adjusted = minOf(95, adjusted + boost)
        } else if (localEval.poissonScore <= -8 && adjusted < 70) {
            val penalty = (localEval.poissonScore / 2).coerceIn(-8, -4)
            adjusted = maxOf(5, adjusted + penalty)
        }

        val tag = when {
            ruleMatch.hasBlacklistKeywordHit -> "P3_EXEMPT_LEGIT_KEYWORD"
            localEval.isMissedCall && adjusted > clampedAi -> "P4_MISSED_CALL_FLOOR"
            adjusted != clampedAi -> "P4_POISSON_ADJUSTED"
            else -> "P4_STANDARD_AI"
        }

        return FinalScoreDecision(
            finalScore = adjusted.coerceIn(0, 100),
            appliedPolicyTag = tag
        )
    }

    /**
     * 规则增删改开关时，对看板存量活跃会话执行 0-Token 毫秒级无损重算：
     * - 完整保留 `aiScore` 原判快照；
     * - 用户取消拉黑或删除白名单后，立即精准恢复回原本的 `aiScore`（若原本被短路从未调过 AI，则先用 `ruleScore` 恢复并标记后台补评）。
     */
    fun recomputeExistingSessionScore(
        chronologicalMessages: List<MessageEntity>,
        recentCountIn3m: Int,
        enabledRules: List<InterceptRule>,
        nowMillis: Long = System.currentTimeMillis()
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

        // 2. 当前命中显式白名单 -> 立即按微梯度公式提权至 86..96
        if (ruleMatch.hasExplicitWhitelistHit) {
            val base = savedAiScore ?: localEval.ruleScore
            val wasShortCircuitedWithoutAi = (savedAiScore == null && meta.aiProcessStatus == 2)
            return LiveSessionRescoreOutcome(
                updatedUrgencyScore = computeWhitelistBoostScore(base),
                updatedRuleScore = localEval.ruleScore,
                updatedStatus = if (savedAiScore != null) 1 else 3,
                needsFreshAiEvaluation = wasShortCircuitedWithoutAi
            )
        }

        // 3. 当前字面命中关注话题（且非明显商业推销）-> 0 Token 即时按微梯度公式提权至 78..88
        val combinedLower = chronologicalMessages.joinToString("\n") { "${it.title} ${it.content}" }
            .lowercase(Locale.ROOT)
        if (ruleMatch.hasLexicalFocusTopicHit && !LocalRuleScoringEngine.looksLikeObviousPromoNoise(combinedLower)) {
            val base = savedAiScore ?: localEval.ruleScore
            return LiveSessionRescoreOutcome(
                updatedUrgencyScore = computeFocusTopicBoostScore(base),
                updatedRuleScore = localEval.ruleScore,
                updatedStatus = if (savedAiScore != null) 1 else meta.aiProcessStatus,
                needsFreshAiEvaluation = false
            )
        }

        // 4. 当前命中黑名单屏蔽词 -> 仅当确认为促销杂音（未被「四不拦」豁免，且原 AI 分也非中高优正事）时压降至 10 分
        if (ruleMatch.hasBlacklistKeywordHit) {
            val isLikelyPromo = if (savedAiScore != null) {
                !localEval.isMuteKeywordExemptedOffline && savedAiScore <= 44
            } else {
                !localEval.isMuteKeywordExemptedOffline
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

        // 5. 当前未命中任何黑白名单规则（例如用户刚刚取消了静默或删除了白名单）-> 无损恢复原始评估分！
        if (savedAiScore != null) {
            val restoredDecision = arbitrateOnlineScore(
                aiScore = savedAiScore,
                isGoldenAuth = false,
                isPromoOrSpam = savedAiScore <= 22,
                matchesFocusTopic = false,
                ruleMatch = ruleMatch,
                localEval = localEval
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

    fun normalizeKey(raw: String): String {
        return raw.trim().lowercase(Locale.ROOT)
    }
}
