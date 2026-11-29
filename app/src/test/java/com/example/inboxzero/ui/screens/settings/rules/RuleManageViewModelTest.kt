package com.example.inboxzero.ui.screens.settings.rules

import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.RuleRepository
import com.example.inboxzero.ui.theme.EnStrings
import com.example.inboxzero.ui.theme.SvStrings
import com.example.inboxzero.ui.theme.ZhStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleManageViewModelTest {

    private fun buildDummySession(
        packageName: String = "com.tencent.mm",
        senderName: String = "导师·李教授",
        groupName: String? = null
    ): InboxSession {
        val messageType = if (groupName != null) 2 else 1
        return InboxSession(
            sessionId = "$packageName|$senderName",
            packageName = packageName,
            appDisplayName = "微信",
            appCategory = AppCategory.CHAT,
            latestPostTime = 10_000L,
            messageType = messageType,
            groupName = groupName,
            senderName = senderName,
            messages = listOf(
                InboxMessage(
                    id = 1L,
                    systemKey = "k1",
                    packageName = packageName,
                    appCategory = AppCategory.CHAT.code,
                    postTime = 10_000L,
                    title = groupName ?: senderName,
                    content = "测试通知内容",
                    messageType = messageType,
                    groupName = groupName,
                    senderName = senderName
                )
            )
        )
    }

    @Test
    fun `partitionRulesByAction separates whitelist and blacklist with enabled items first`() {
        val disabledOldWhite = InterceptRule(
            id = 1L,
            actionType = RuleActionType.WHITELIST,
            targetType = RuleTargetType.SESSION_SOURCE,
            matchValue = "助教",
            displayLabel = "助教",
            isEnabled = false,
            createdAt = 9_000L
        )
        val enabledWhite = InterceptRule(
            id = 2L,
            actionType = RuleActionType.WHITELIST,
            targetType = RuleTargetType.SESSION_SOURCE,
            matchValue = "导师·李教授",
            displayLabel = "导师·李教授",
            isEnabled = true,
            createdAt = 5_000L
        )
        val enabledBlack = InterceptRule(
            id = 3L,
            actionType = RuleActionType.BLACKLIST,
            targetType = RuleTargetType.KEYWORD,
            matchValue = "百亿补贴",
            displayLabel = "百亿补贴",
            isEnabled = true,
            createdAt = 8_000L
        )

        val (whitelist, blacklist) = RuleManageViewModel.partitionRulesByAction(
            listOf(disabledOldWhite, enabledWhite, enabledBlack)
        )

        assertEquals(listOf(2L, 1L), whitelist.map { it.id })
        assertEquals(listOf(3L), blacklist.map { it.id })
    }

    @Test
    fun `resolveSessionSourceRuleAction prioritizes contact rule over app rule and ignores disabled rules`() {
        val profSession = buildDummySession(
            packageName = "com.tencent.mm",
            senderName = "导师·李教授"
        )
        val normalFriendSession = buildDummySession(
            packageName = "com.tencent.mm",
            senderName = "普通好友"
        )

        val appMutedRule = InterceptRule(
            id = 10L,
            actionType = RuleActionType.BLACKLIST,
            targetType = RuleTargetType.APP_PACKAGE,
            matchValue = "com.tencent.mm",
            displayLabel = "微信",
            isEnabled = true
        )
        val profVipRule = InterceptRule(
            id = 11L,
            actionType = RuleActionType.WHITELIST,
            targetType = RuleTargetType.SESSION_SOURCE,
            matchValue = "导师·李教授",
            displayLabel = "导师·李教授",
            isEnabled = true
        )
        val disabledVipRule = profVipRule.copy(isEnabled = false)

        // 联系人白名单优先于整包静默
        assertEquals(
            RuleActionType.WHITELIST,
            RuleRepository.resolveSessionSourceRuleAction(
                session = profSession,
                enabledRules = listOf(appMutedRule, profVipRule)
            )
        )

        // 同应用下未单独加白的普通好友命中应用级静默规则
        assertEquals(
            RuleActionType.BLACKLIST,
            RuleRepository.resolveSessionSourceRuleAction(
                session = normalFriendSession,
                enabledRules = listOf(appMutedRule, profVipRule)
            )
        )

        // 停用态规则不再生效
        assertNull(
            RuleRepository.resolveSessionSourceRuleAction(
                session = profSession,
                enabledRules = listOf(disabledVipRule)
            )
        )
    }

    @Test
    fun `modular AppStrings initializes Zh En and Sv dictionaries cleanly`() {
        assertTrue(ZhStrings.ruleManageTitle.isNotBlank())
        assertTrue(EnStrings.ruleManageTitle.isNotBlank())
        assertTrue(SvStrings.ruleManageTitle.isNotBlank())
        assertEquals(2, ZhStrings.ruleActionTabs.size)
        // 白名单支持 4 类（会话 / ✦ 话题 / 关键词 / 应用），黑名单仅保留 3 类确定性目标（会话 / 屏蔽词 / 应用）
        assertEquals(4, ZhStrings.ruleWhitelistTargetTabs.size)
        assertEquals(3, ZhStrings.ruleBlacklistTargetTabs.size)
        assertEquals(4, EnStrings.ruleWhitelistTargetTabs.size)
        assertEquals(3, EnStrings.ruleBlacklistTargetTabs.size)
        assertEquals(RuleTargetType.FOCUS_TOPIC, RuleTargetType.fromCode(4))
    }
}
