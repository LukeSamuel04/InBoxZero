package com.example.inboxzero.data.repository

import com.example.inboxzero.data.local.rules.InterceptRuleEntity
import com.example.inboxzero.data.local.rules.RuleDao
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.model.InterceptRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

/**
 * 黑白名单规则数据仓库：
 * 提供管理界面的增删改查，以及首页看板卡片一键切换“★ 高优白名单 / 🔕 静默此来源”的状态同步。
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

        val normalizedKey = normalizeMatchKey(cleanMatch)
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
            scopePackageName = scopePackageName ?: existing?.scopePackageName,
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
     * 首页看板卡片展开态一键切换联系人/群组的白名单或静默状态：
     * - 若当前已处于启用态的同一 [targetAction]，再次点击则移除该规则（取消加白/取消静默）；
     * - 否则写入或切换为目标 [targetAction]（例如从无规则设为白名单，或从静默直接改设为白名单）。
     *
     * @return 切换完成后的生效动作（null 表示已取消规则）
     */
    suspend fun toggleSessionSourceRule(
        sourceTitle: String,
        packageName: String,
        targetAction: RuleActionType
    ): RuleActionType? {
        val cleanTitle = sourceTitle.trim()
        if (cleanTitle.isEmpty()) return null

        val normalizedKey = normalizeMatchKey(cleanTitle)
        val existing = ruleDao.findRuleByTargetAndKey(
            targetType = RuleTargetType.SESSION_SOURCE.code,
            normalizedKey = normalizedKey
        )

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
            normalizedMatchKey = normalizedKey,
            displayLabel = cleanTitle,
            scopePackageName = packageName,
            isEnabled = true,
            createdAt = System.currentTimeMillis()
        )
        ruleDao.upsertRule(updated)
        onRulesChanged?.invoke()
        return targetAction
    }

    /**
     * 首页看板单向通知卡片展开态一键切换「🚫 静默应用」整包黑名单规则：
     * - 若该包名已处于启用态黑名单，再次点击则移除规则（解除整包静默，返回 false）；
     * - 否则写入或切换为整包黑名单（返回 true）。
     */
    suspend fun toggleAppPackageMuteRule(
        packageName: String,
        appDisplayName: String
    ): Boolean {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return false

        val normalizedKey = normalizeMatchKey(cleanPkg)
        val existing = ruleDao.findRuleByTargetAndKey(
            targetType = RuleTargetType.APP_PACKAGE.code,
            normalizedKey = normalizedKey
        )

        if (existing != null && existing.isEnabled && existing.actionType == RuleActionType.BLACKLIST.code) {
            ruleDao.deleteRuleById(existing.id)
            onRulesChanged?.invoke()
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
         * 纯函数计算某个会话当前命中的【显式联系人/群组或整包应用】规则状态（用于看板卡片展开态胶囊高亮与标题星标展示）
         */
        fun resolveSessionSourceRuleAction(
            session: InboxSession,
            enabledRules: List<InterceptRule>
        ): RuleActionType? {
            if (enabledRules.isEmpty()) return null

            val displayTitle = if (session.messageType == 2 && !session.groupName.isNullOrBlank()) {
                session.groupName
            } else {
                session.senderName
            }
            val normalizedTitle = normalizeMatchKey(displayTitle)
            val normalizedSender = normalizeMatchKey(session.senderName)
            val normalizedPkg = normalizeMatchKey(session.packageName)

            // 优先级 1：联系人/群组规则（白名单支持群内近期 VIP 发言人穿透；黑名单仅匹配当前会话容器防误标整群）
            val recentSpeakers = session.messages
                .takeLast(8)
                .map { normalizeMatchKey(it.senderName) }
                .filter { it.isNotEmpty() }
                .toSet()

            val hasSourceWhitelist = enabledRules.any { rule ->
                rule.isEnabled &&
                    rule.actionType == RuleActionType.WHITELIST &&
                    rule.targetType == RuleTargetType.SESSION_SOURCE &&
                    (normalizeMatchKey(rule.matchValue) == normalizedTitle ||
                        normalizeMatchKey(rule.matchValue) == normalizedSender ||
                        normalizeMatchKey(rule.matchValue) in recentSpeakers)
            }
            if (hasSourceWhitelist) {
                return RuleActionType.WHITELIST
            }

            val hasSourceBlacklist = enabledRules.any { rule ->
                rule.isEnabled &&
                    rule.actionType == RuleActionType.BLACKLIST &&
                    rule.targetType == RuleTargetType.SESSION_SOURCE &&
                    normalizeMatchKey(rule.matchValue) == normalizedTitle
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
         * 确保展开态下「🔕 静默推送」与「🚫 静默应用」两个胶囊的选中态彼此独立、互不串亮。
         */
        fun resolveDirectSessionOnlyRuleAction(
            session: InboxSession,
            enabledRules: List<InterceptRule>
        ): RuleActionType? {
            if (enabledRules.isEmpty()) return null
            val displayTitle = if (session.messageType == 2 && !session.groupName.isNullOrBlank()) {
                session.groupName
            } else {
                session.senderName
            }
            val normalizedTitle = normalizeMatchKey(displayTitle)
            val normalizedSender = normalizeMatchKey(session.senderName)
            val normalizedPkg = normalizeMatchKey(session.packageName)

            val hasSourceWhitelist = enabledRules.any { rule ->
                rule.isEnabled &&
                    rule.actionType == RuleActionType.WHITELIST &&
                    (
                        (rule.targetType == RuleTargetType.SESSION_SOURCE &&
                            (normalizeMatchKey(rule.matchValue) == normalizedTitle ||
                                normalizeMatchKey(rule.matchValue) == normalizedSender)) ||
                            (rule.targetType == RuleTargetType.APP_PACKAGE &&
                                normalizeMatchKey(rule.matchValue) == normalizedPkg)
                        )
            }
            if (hasSourceWhitelist) return RuleActionType.WHITELIST

            val hasSourceBlacklist = enabledRules.any { rule ->
                rule.isEnabled &&
                    rule.actionType == RuleActionType.BLACKLIST &&
                    rule.targetType == RuleTargetType.SESSION_SOURCE &&
                    normalizeMatchKey(rule.matchValue) == normalizedTitle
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
