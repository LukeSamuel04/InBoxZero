package com.example.inboxzero.data.repository

import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.data.local.rules.InterceptRuleEntity
import com.example.inboxzero.data.local.rules.RuleDao
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

/**
 * 黑白名单规则数据仓库：
 * 提供管理界面的增删改查，以及首页看板卡片按具体宾语切换白名单、静默来源或静默整款App的状态同步。
 */
class RuleRepository(
    private val ruleDao: RuleDao
) {
    /**
     * 规则增删改开关事件钩子（由 Application 层绑定至 AiAnalysisCoordinator，实现看板存量卡片 0-Token 即时重算）
     */
    @Volatile
    var onRulesChanged: (() -> Unit)? = null

    fun getAllRulesFlow(): Flow<List<InterceptRule>> {
        return ruleDao.getAllRulesFlow().map { list ->
            list.map { it.toDomainModel() }
        }
    }

    fun getEnabledRuleCountFlow(): Flow<Int> {
        return ruleDao.getEnabledRuleCountFlow()
    }

    suspend fun addOrUpdateRule(
        actionType: RuleActionType,
        targetType: RuleTargetType,
        rawMatchValue: String,
        displayLabel: String = rawMatchValue,
        scopePackageName: String? = null
    ): Boolean {
        val cleanMatch = rawMatchValue.trim()
        if (cleanMatch.isEmpty()) return false

        // 非对称语义引导护栏：✦ 关注话题 (FOCUS_TOPIC) 严格限定为正向白名单提权，永不写入负向黑名单
        val safeActionType = if (targetType == RuleTargetType.FOCUS_TOPIC) {
            RuleActionType.WHITELIST
        } else {
            actionType
        }

        val cleanScope = when (targetType) {
            RuleTargetType.APP_PACKAGE -> cleanMatch
            else -> scopePackageName?.trim()?.ifEmpty { null }
        }
        val normalizedKey = buildNormalizedRuleKey(
            targetTypeCode = targetType.code,
            rawMatchValue = cleanMatch,
            scopePackageName = cleanScope
        )
        val existing = ruleDao.findRuleByTargetAndKey(
            targetType = targetType.code,
            normalizedKey = normalizedKey
        )

        val entity = InterceptRuleEntity(
            id = existing?.id ?: 0L,
            actionType = safeActionType.code,
            targetType = targetType.code,
            matchValue = cleanMatch,
            normalizedMatchKey = normalizedKey,
            displayLabel = displayLabel.trim().ifEmpty { cleanMatch },
            scopePackageName = cleanScope ?: existing?.scopePackageName,
            isEnabled = true,
            createdAt = System.currentTimeMillis()
        )
        ruleDao.upsertRule(entity)
        onRulesChanged?.invoke()
        return true
    }

    /**
     * 供后续评分管线一次性读取当前启用的全部黑白名单与关注话题规则快照
     */
    suspend fun getEnabledRulesSnapshot(): List<InterceptRule> {
        return ruleDao.getEnabledRulesSnapshot().map { it.toDomainModel() }
    }

    /**
     * 首页看板卡片展开态一键切换联系人/群聊/发件人/频道/栏目/App推送的白名单或静默状态：
     * - 严格按 `scopePackageName` 隔离同应用来源，杜绝微信“服务通知”误伤建行“服务通知”；
     * - 若当前已处于启用态的同一 [targetAction]，再次点击则移除该规则（取消加白/取消静默）；
     * - 否则写入或切换为目标 [targetAction]。
     *
     * @return 切换完成后的生效动作（null 表示已取消规则）
     */
    suspend fun toggleSessionSourceRule(
        sourceTitle: String,
        packageName: String,
        targetAction: RuleActionType,
        isFeedPushTrack: Boolean = false
    ): RuleActionType? {
        val cleanTitle = sourceTitle.trim()
        if (cleanTitle.isEmpty()) return null
        val cleanPkg = packageName.trim()
        val effectiveScope = cleanPkg.ifEmpty { null }
        val scopedKey = buildNormalizedRuleKey(
            targetTypeCode = RuleTargetType.SESSION_SOURCE.code,
            rawMatchValue = cleanTitle,
            scopePackageName = effectiveScope
        )

        var existing = ruleDao.findRuleByTargetAndKey(
            targetType = RuleTargetType.SESSION_SOURCE.code,
            normalizedKey = scopedKey
        )

        // 兼容应用推送桶在切换界面语言或厂商包名标签变化后仍能一键解除同一应用的推送静默规则
        if (existing == null && isFeedPushTrack && cleanPkg.isNotEmpty()) {
            existing = ruleDao.findRulesByTargetAndScope(
                targetType = RuleTargetType.SESSION_SOURCE.code,
                normalizedScopePkg = normalizeMatchKey(cleanPkg)
            ).firstOrNull { isFeedPushBucketTitle(it.matchValue) }
        }

        // 兼容用户在规则管理页手动添加的无包名全局规则：若当前点击的是同一启用动作，允许直接在卡片上一键取消
        if (existing == null && effectiveScope != null) {
            val unscoped = ruleDao.findRuleByTargetAndKey(
                targetType = RuleTargetType.SESSION_SOURCE.code,
                normalizedKey = normalizeMatchKey(cleanTitle)
            )?.takeIf { it.scopePackageName.isNullOrBlank() }

            if (unscoped != null && unscoped.isEnabled && unscoped.actionType == targetAction.code) {
                ruleDao.deleteRuleById(unscoped.id)
                onRulesChanged?.invoke()
                return null
            }
        }

        if (existing != null && existing.isEnabled && existing.actionType == targetAction.code) {
            ruleDao.deleteRuleById(existing.id)
            onRulesChanged?.invoke()
            return null
        }

        val updated = InterceptRuleEntity(
            id = existing?.id ?: 0L,
            actionType = targetAction.code,
            targetType = RuleTargetType.SESSION_SOURCE.code,
            matchValue = cleanTitle,
            normalizedMatchKey = scopedKey,
            displayLabel = cleanTitle,
            scopePackageName = effectiveScope,
            isEnabled = true,
            createdAt = System.currentTimeMillis()
        )
        ruleDao.upsertRule(updated)
        onRulesChanged?.invoke()
        return targetAction
    }

    /**
     * 幂等确保某个会话来源处于指定的 [targetAction]（例如警告弹窗中点击「仅静默此App推送」时，无论此前是否已静默都保持静默态，绝不反向误取消）。
     */
    suspend fun ensureSessionSourceRule(
        sourceTitle: String,
        packageName: String,
        targetAction: RuleActionType,
        isFeedPushTrack: Boolean = false
    ): Boolean {
        val cleanTitle = sourceTitle.trim()
        if (cleanTitle.isEmpty()) return false
        val cleanPkg = packageName.trim()
        val effectiveScope = cleanPkg.ifEmpty { null }
        val scopedKey = buildNormalizedRuleKey(
            targetTypeCode = RuleTargetType.SESSION_SOURCE.code,
            rawMatchValue = cleanTitle,
            scopePackageName = effectiveScope
        )

        var existing = ruleDao.findRuleByTargetAndKey(
            targetType = RuleTargetType.SESSION_SOURCE.code,
            normalizedKey = scopedKey
        )
        if (existing == null && isFeedPushTrack && cleanPkg.isNotEmpty()) {
            existing = ruleDao.findRulesByTargetAndScope(
                targetType = RuleTargetType.SESSION_SOURCE.code,
                normalizedScopePkg = normalizeMatchKey(cleanPkg)
            ).firstOrNull { isFeedPushBucketTitle(it.matchValue) }
        }

        if (existing != null && existing.isEnabled && existing.actionType == targetAction.code) {
            return true
        }

        val updated = InterceptRuleEntity(
            id = existing?.id ?: 0L,
            actionType = targetAction.code,
            targetType = RuleTargetType.SESSION_SOURCE.code,
            matchValue = cleanTitle,
            normalizedMatchKey = scopedKey,
            displayLabel = cleanTitle,
            scopePackageName = effectiveScope,
            isEnabled = true,
            createdAt = System.currentTimeMillis()
        )
        ruleDao.upsertRule(updated)
        onRulesChanged?.invoke()
        return true
    }

    /**
     * 当用户在无子栏目的服务主卡（6b）解除静默时，顺带清理可能遗留的同名 `SESSION_SOURCE` 黑名单，确保一键恢复主卡显示。
     */
    suspend fun clearSessionSourceBlacklistIfPresent(
        sourceTitle: String,
        packageName: String
    ): Boolean {
        val cleanTitle = sourceTitle.trim()
        if (cleanTitle.isEmpty()) return false
        val cleanPkg = packageName.trim()
        val effectiveScope = cleanPkg.ifEmpty { null }
        val scopedKey = buildNormalizedRuleKey(
            targetTypeCode = RuleTargetType.SESSION_SOURCE.code,
            rawMatchValue = cleanTitle,
            scopePackageName = effectiveScope
        )
        val existing = ruleDao.findRuleByTargetAndKey(
            targetType = RuleTargetType.SESSION_SOURCE.code,
            normalizedKey = scopedKey
        )
        if (existing != null && existing.actionType == RuleActionType.BLACKLIST.code) {
            ruleDao.deleteRuleById(existing.id)
            onRulesChanged?.invoke()
            return true
        }
        return false
    }

    /**
     * 幂等设置或解除「🚫 静默此App」整包黑名单规则：
     * - [muted] == true：写入并启用整包黑名单；
     * - [muted] == false：若当前存在整包黑名单则删除（绝不误删用户的整包白名单）。
     */
    suspend fun setAppPackageMuted(
        packageName: String,
        appDisplayName: String,
        muted: Boolean
    ): Boolean {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return false

        val normalizedKey = buildNormalizedRuleKey(
            targetTypeCode = RuleTargetType.APP_PACKAGE.code,
            rawMatchValue = cleanPkg,
            scopePackageName = cleanPkg
        )
        val existing = ruleDao.findRuleByTargetAndKey(
            targetType = RuleTargetType.APP_PACKAGE.code,
            normalizedKey = normalizedKey
        )

        if (!muted) {
            if (existing != null && existing.actionType == RuleActionType.BLACKLIST.code) {
                ruleDao.deleteRuleById(existing.id)
                onRulesChanged?.invoke()
            }
            return false
        }

        val updated = InterceptRuleEntity(
            id = existing?.id ?: 0L,
            actionType = RuleActionType.BLACKLIST.code,
            targetType = RuleTargetType.APP_PACKAGE.code,
            matchValue = cleanPkg,
            normalizedMatchKey = normalizedKey,
            displayLabel = appDisplayName.trim().ifEmpty { cleanPkg },
            scopePackageName = cleanPkg,
            isEnabled = true,
            createdAt = System.currentTimeMillis()
        )
        ruleDao.upsertRule(updated)
        onRulesChanged?.invoke()
        return true
    }

    /**
     * 切换「🚫 静默此App」整包黑名单规则（保留供直接切换调用）。
     */
    suspend fun toggleAppPackageMuteRule(
        packageName: String,
        appDisplayName: String
    ): Boolean {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return false

        val normalizedKey = buildNormalizedRuleKey(
            targetTypeCode = RuleTargetType.APP_PACKAGE.code,
            rawMatchValue = cleanPkg,
            scopePackageName = cleanPkg
        )
        val existing = ruleDao.findRuleByTargetAndKey(
            targetType = RuleTargetType.APP_PACKAGE.code,
            normalizedKey = normalizedKey
        )

        val isCurrentlyMuted = existing != null &&
            existing.isEnabled &&
            existing.actionType == RuleActionType.BLACKLIST.code

        return setAppPackageMuted(
            packageName = cleanPkg,
            appDisplayName = appDisplayName,
            muted = !isCurrentlyMuted
        )
    }

    suspend fun setRuleEnabled(ruleId: Long, enabled: Boolean) {
        ruleDao.setRuleEnabled(ruleId, enabled)
        onRulesChanged?.invoke()
    }

    suspend fun deleteRule(ruleId: Long) {
        ruleDao.deleteRuleById(ruleId)
        onRulesChanged?.invoke()
    }

    suspend fun clearAllRules() {
        ruleDao.clearAllRules()
        onRulesChanged?.invoke()
    }

    companion object {
        fun normalizeMatchKey(raw: String): String {
            return raw.trim().lowercase(Locale.ROOT)
        }

        /**
         * 构造规则表内部唯一键：
         * - 带 `scopePackageName` 的 `SESSION_SOURCE` 规则编码为 `<pkgLower>::<matchLower>`，实现跨应用同名频道严格隔离；
         * - 无包名全局规则、关键词、关注话题与应用包名规则维持 `<matchLower>`。
         */
        fun buildNormalizedRuleKey(
            targetTypeCode: Int,
            rawMatchValue: String,
            scopePackageName: String?
        ): String {
            val baseKey = normalizeMatchKey(rawMatchValue)
            if (targetTypeCode != RuleTargetType.SESSION_SOURCE.code) {
                return baseKey
            }
            val scopeKey = scopePackageName?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return if (scopeKey.isNotEmpty()) "$scopeKey::$baseKey" else baseKey
        }

        fun isFeedPushBucketTitle(raw: String): Boolean {
            val clean = raw.trim().lowercase(Locale.ROOT)
            return clean.endsWith("的推送通知") ||
                clean.endsWith(" push notifications") ||
                clean.endsWith(" pushnotiser")
        }

        fun isRuleScopeMatched(ruleScopePackage: String?, sessionPackageName: String): Boolean {
            val scopeKey = ruleScopePackage?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return scopeKey.isEmpty() || scopeKey == normalizeMatchKey(sessionPackageName)
        }

        fun resolveCanonicalSourceTitle(session: InboxSession): String {
            return if (session.messageType == 2 && !session.groupName.isNullOrBlank()) {
                session.groupName.trim()
            } else {
                session.senderName.trim()
            }
        }

        private fun matchesSessionContainer(
            rule: InterceptRule,
            session: InboxSession,
            normalizedCanonicalTitle: String,
            isFeedPushSession: Boolean
        ): Boolean {
            if (!isRuleScopeMatched(rule.scopePackageName, session.packageName)) return false
            val ruleKey = normalizeMatchKey(rule.matchValue)
            if (ruleKey == normalizedCanonicalTitle) return true
            if (isFeedPushSession &&
                !rule.scopePackageName.isNullOrBlank() &&
                isFeedPushBucketTitle(rule.matchValue)
            ) {
                return true
            }
            return false
        }

        /**
         * 纯函数计算某个会话当前命中的【显式来源或整包应用】规则状态（用于看板卡片展开态胶囊高亮与标题星标展示）
         */
        fun resolveSessionSourceRuleAction(
            session: InboxSession,
            enabledRules: List<InterceptRule>
        ): RuleActionType? {
            if (enabledRules.isEmpty()) return null

            val canonicalTitle = resolveCanonicalSourceTitle(session)
            val normalizedCanonicalTitle = normalizeMatchKey(canonicalTitle)
            val normalizedSender = normalizeMatchKey(session.senderName)
            val normalizedPkg = normalizeMatchKey(session.packageName)
            val isFeedPushSession = FeedAndServiceParser.isFeedPushTrack(session.senderId)
            val isChatSession = (session.messageType == 1 || session.messageType == 2)

            // 优先级 1：会话来源规则（白名单在聊天中支持近期 VIP 发言人穿透；黑名单仅匹配当前会话容器防误标整群）
            val recentSpeakers = if (isChatSession) {
                session.messages
                    .takeLast(8)
                    .map { normalizeMatchKey(it.senderName) }
                    .filter { it.isNotEmpty() }
                    .toSet()
            } else {
                emptySet()
            }

            val hasSourceWhitelist = enabledRules.any { rule ->
                rule.isEnabled &&
                    rule.actionType == RuleActionType.WHITELIST &&
                    rule.targetType == RuleTargetType.SESSION_SOURCE &&
                    isRuleScopeMatched(rule.scopePackageName, session.packageName) &&
                    (
                        matchesSessionContainer(rule, session, normalizedCanonicalTitle, isFeedPushSession) ||
                            (isChatSession && (
                                normalizeMatchKey(rule.matchValue) == normalizedSender ||
                                    normalizeMatchKey(rule.matchValue) in recentSpeakers
                                ))
                        )
            }
            if (hasSourceWhitelist) {
                return RuleActionType.WHITELIST
            }

            val hasSourceBlacklist = enabledRules.any { rule ->
                rule.isEnabled &&
                    rule.actionType == RuleActionType.BLACKLIST &&
                    rule.targetType == RuleTargetType.SESSION_SOURCE &&
                    matchesSessionContainer(rule, session, normalizedCanonicalTitle, isFeedPushSession)
            }
            if (hasSourceBlacklist) {
                return RuleActionType.BLACKLIST
            }

            // 优先级 2：整款应用级规则
            val appHits = enabledRules.filter { rule ->
                rule.isEnabled &&
                    rule.targetType == RuleTargetType.APP_PACKAGE &&
                    normalizeMatchKey(rule.matchValue) == normalizedPkg
            }
            if (appHits.any { it.actionType == RuleActionType.WHITELIST }) {
                return RuleActionType.WHITELIST
            }
            if (appHits.any { it.actionType == RuleActionType.BLACKLIST }) {
                return RuleActionType.BLACKLIST
            }

            return null
        }

        /**
         * 仅解析单向通知会话自身（`SESSION_SOURCE` 粒度，不含整包黑名单穿透）的常驻规则动作，
         * 确保展开态下「🔕 静默此App推送」与「🚫 静默此App」两个胶囊的选中态彼此独立、互不串亮。
         */
        fun resolveDirectSessionOnlyRuleAction(
            session: InboxSession,
            enabledRules: List<InterceptRule>
        ): RuleActionType? {
            if (enabledRules.isEmpty()) return null
            val canonicalTitle = resolveCanonicalSourceTitle(session)
            val normalizedCanonicalTitle = normalizeMatchKey(canonicalTitle)
            val normalizedSender = normalizeMatchKey(session.senderName)
            val normalizedPkg = normalizeMatchKey(session.packageName)
            val isFeedPushSession = FeedAndServiceParser.isFeedPushTrack(session.senderId)
            val isChatSession = (session.messageType == 1 || session.messageType == 2)
            val recentSpeakers = if (isChatSession) {
                session.messages
                    .takeLast(8)
                    .map { normalizeMatchKey(it.senderName) }
                    .filter { it.isNotEmpty() }
                    .toSet()
            } else {
                emptySet()
            }

            val hasSourceWhitelist = enabledRules.any { rule ->
                rule.isEnabled &&
                    rule.actionType == RuleActionType.WHITELIST &&
                    (
                        (rule.targetType == RuleTargetType.SESSION_SOURCE &&
                            isRuleScopeMatched(rule.scopePackageName, session.packageName) &&
                            (matchesSessionContainer(rule, session, normalizedCanonicalTitle, isFeedPushSession) ||
                                (isChatSession && (
                                    normalizeMatchKey(rule.matchValue) == normalizedSender ||
                                        normalizeMatchKey(rule.matchValue) in recentSpeakers
                                    )))) ||
                            (rule.targetType == RuleTargetType.APP_PACKAGE &&
                                normalizeMatchKey(rule.matchValue) == normalizedPkg)
                        )
            }
            if (hasSourceWhitelist) return RuleActionType.WHITELIST

            val hasSourceBlacklist = enabledRules.any { rule ->
                rule.isEnabled &&
                    rule.actionType == RuleActionType.BLACKLIST &&
                    rule.targetType == RuleTargetType.SESSION_SOURCE &&
                    matchesSessionContainer(rule, session, normalizedCanonicalTitle, isFeedPushSession)
            }
            return if (hasSourceBlacklist) RuleActionType.BLACKLIST else null
        }

        fun isAppPackageBlacklisted(
            packageName: String,
            enabledRules: List<InterceptRule>
        ): Boolean {
            if (enabledRules.isEmpty()) return false
            val normalizedPkg = normalizeMatchKey(packageName)
            return enabledRules.any { rule ->
                rule.isEnabled &&
                    rule.targetType == RuleTargetType.APP_PACKAGE &&
                    rule.actionType == RuleActionType.BLACKLIST &&
                    normalizeMatchKey(rule.matchValue) == normalizedPkg
            }
        }

        private fun InterceptRuleEntity.toDomainModel(): InterceptRule {
            return InterceptRule(
                id = id,
                actionType = RuleActionType.fromCode(actionType),
                targetType = RuleTargetType.fromCode(targetType),
                matchValue = matchValue,
                displayLabel = displayLabel,
                scopePackageName = scopePackageName,
                isEnabled = isEnabled,
                createdAt = createdAt
            )
        }
    }
}
