package com.example.inboxzero.ui.screens.settings.rules

import com.example.inboxzero.core.ai.rules.RuleEngineEvaluator
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.messages.UserFeedbackRecord
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.RuleRepository
import com.example.inboxzero.ui.components.inbox.SourceRuleCardArchetype
import com.example.inboxzero.ui.components.inbox.resolveSourceRuleCardArchetype
import com.example.inboxzero.ui.theme.EnStrings
import com.example.inboxzero.ui.theme.SvStrings
import com.example.inboxzero.ui.theme.ZhStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
        assertEquals("加入白名单", ZhStrings.sourceRuleBtnWhitelist)
        assertEquals("已在白名单", ZhStrings.sourceRuleBtnWhitelisted)
        assertEquals("静默此推送", ZhStrings.sourceRuleBtnMuteAppPush)
        assertEquals("静默此应用", ZhStrings.sourceRuleBtnMuteApp)
        assertTrue(ZhStrings.dialogMuteAppBtnPushOnlyRecommended.isNotBlank())
        assertTrue(EnStrings.dialogMuteAppBtnPushOnlyRecommended.isNotBlank())
        assertTrue(SvStrings.dialogMuteAppBtnPushOnlyRecommended.isNotBlank())
    }

    private fun buildOneWaySession(
        packageName: String,
        appDisplayName: String,
        senderName: String,
        senderId: String?,
        groupName: String? = null
    ): InboxSession {
        return InboxSession(
            sessionId = "$packageName|conv|$senderName",
            packageName = packageName,
            appDisplayName = appDisplayName,
            appCategory = AppCategory.SERVICE,
            latestPostTime = 20_000L,
            messageType = 3,
            groupName = groupName,
            senderName = senderName,
            senderId = senderId,
            messages = listOf(
                InboxMessage(
                    id = 2L,
                    systemKey = "k2",
                    packageName = packageName,
                    appCategory = AppCategory.SERVICE.code,
                    postTime = 20_000L,
                    title = senderName,
                    content = "内容",
                    messageType = 3,
                    groupName = groupName,
                    senderName = senderName,
                    senderId = senderId
                )
            )
        )
    }

    private fun buildOneWayEntity(
        packageName: String,
        title: String,
        senderName: String,
        senderId: String?,
        groupName: String? = null
    ): MessageEntity {
        return MessageEntity(
            id = 100L,
            dedupKey = "dk_${packageName}_${senderName}_$title",
            sessionId = "$packageName|conv|$senderName",
            systemKey = "sys_$packageName",
            packageName = packageName,
            appCategory = AppCategory.FEED.code,
            postTime = 30_000L,
            title = title,
            content = "正文内容",
            senderInfo = SenderInfo(
                messageType = 3,
                groupName = groupName,
                senderName = senderName,
                senderId = senderId
            ),
            aiMetadata = AiMetadata(aiProcessStatus = 0),
            interactionState = InteractionState(),
            feedbackRecord = UserFeedbackRecord()
        )
    }

    @Test
    fun `resolveSourceRuleCardArchetype maps all card categories and keeps entire-app mute on non-protected apps`() {
        // 1. 第三方 App 推送卡 -> 静默此App推送 + 静默此App（带三按钮引导弹窗）
        val ctripPush = buildOneWaySession(
            packageName = "ctrip.android.view",
            appDisplayName = "携程旅行",
            senderName = "携程旅行的推送通知",
            senderId = FeedAndServiceParser.FEED_PUSH_TRACK_MARKER
        )
        val ctripPushArchetype = resolveSourceRuleCardArchetype(ctripPush)
        assertEquals(SourceRuleCardArchetype.THIRD_PARTY_APP_PUSH, ctripPushArchetype)
        assertTrue(ctripPushArchetype.showsSessionLevelMuteButton)
        assertTrue(ctripPushArchetype.showsEntireAppMuteButton)
        assertTrue(ctripPushArchetype.isFromPushCard)

        // 1b. 受保护通讯底座的低优推送桶（如 QQ的推送通知）-> 仅单按钮静默推送，绝不暴露静默整款 QQ
        val qqPush = buildOneWaySession(
            packageName = "com.tencent.mobileqq",
            appDisplayName = "QQ",
            senderName = "QQ的推送通知",
            senderId = FeedAndServiceParser.FEED_PUSH_OS_LOW_MARKER
        )
        val qqPushArchetype = resolveSourceRuleCardArchetype(qqPush)
        assertEquals(SourceRuleCardArchetype.PROTECTED_APP_PUSH, qqPushArchetype)
        assertTrue(qqPushArchetype.showsSessionLevelMuteButton)
        assertFalse(qqPushArchetype.showsEntireAppMuteButton)

        // 2. 短信品牌促销推送卡 -> 仅单按钮静默品牌短信
        val smsPromo = buildOneWaySession(
            packageName = "com.hihonor.mms",
            appDisplayName = "短信",
            senderName = "浙江体彩的推送短信",
            senderId = SmsParser.SMS_PROMO_PUSH_MARKER
        )
        val smsPromoArchetype = resolveSourceRuleCardArchetype(smsPromo)
        assertEquals(SourceRuleCardArchetype.SMS_PROMO_BRAND, smsPromoArchetype)
        assertTrue(smsPromoArchetype.showsSessionLevelMuteButton)
        assertFalse(smsPromoArchetype.showsEntireAppMuteButton)

        // 3. 通讯底座单聊与群聊 -> 不显示静默此App；非通讯底座第三方 App 内对话 -> 保留静默此App
        val directChat = buildDummySession(packageName = "com.tencent.mm", senderName = "闵霞")
        val groupChat = buildDummySession(packageName = "com.tencent.mm", senderName = "闵霞", groupName = "Family")
        val shoppingDm = buildDummySession(packageName = "com.taobao.taobao", senderName = "旗舰店客服")
        assertEquals(SourceRuleCardArchetype.DIRECT_CONTACT, resolveSourceRuleCardArchetype(directChat))
        assertEquals(SourceRuleCardArchetype.GROUP_CHAT, resolveSourceRuleCardArchetype(groupChat))
        assertFalse(resolveSourceRuleCardArchetype(directChat).showsEntireAppMuteButton)
        assertFalse(resolveSourceRuleCardArchetype(groupChat).showsEntireAppMuteButton)
        assertEquals(SourceRuleCardArchetype.THIRD_PARTY_DIRECT_CHAT, resolveSourceRuleCardArchetype(shoppingDm))
        assertTrue(resolveSourceRuleCardArchetype(shoppingDm).showsEntireAppMuteButton)

        // 4. 电子邮件卡 -> 仅静默此发件人
        val emailCard = buildOneWaySession(
            packageName = "com.netease.mail",
            appDisplayName = "网易邮箱",
            senderName = "Facebook",
            senderId = "MAIL_ROOT|abc",
            groupName = "Security alert"
        )
        assertEquals(SourceRuleCardArchetype.EMAIL_SENDER, resolveSourceRuleCardArchetype(emailCard))
        assertFalse(resolveSourceRuleCardArchetype(emailCard).showsEntireAppMuteButton)

        // 5. 通讯软件内的公众号 / 播报频道 -> 仅静默此频道
        val wechatOa = buildOneWaySession(
            packageName = "com.tencent.mm",
            appDisplayName = "微信",
            senderName = "唯品会福利官",
            senderId = FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER
        )
        assertEquals(SourceRuleCardArchetype.COMM_CHANNEL, resolveSourceRuleCardArchetype(wechatOa))
        assertFalse(resolveSourceRuleCardArchetype(wechatOa).showsEntireAppMuteButton)

        // 6a. 带明确子栏目的第三方/系统服务卡（如“负一屏 · 蓝色预警”）-> 同时保留 🔕 静默此栏目 + 🚫 静默此App（标准双按钮确认弹窗）
        val baiduCommute = buildOneWaySession(
            packageName = "com.hihonor.hiboard",
            appDisplayName = "负一屏",
            senderName = "负一屏 · 蓝色预警",
            senderId = FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER
        )
        val subColArchetype = resolveSourceRuleCardArchetype(baiduCommute)
        assertEquals(SourceRuleCardArchetype.SERVICE_SUB_COLUMN, subColArchetype)
        assertTrue(subColArchetype.showsSessionLevelMuteButton)
        assertTrue(subColArchetype.showsEntireAppMuteButton)
        assertFalse(subColArchetype.isFromPushCard)

        // 6b. 无子栏目、标题直接等于 App 名的服务主卡 -> 仅展示 1 个带警告弹窗的 🚫 静默此App
        val ctripMain = buildOneWaySession(
            packageName = "ctrip.android.view",
            appDisplayName = "携程旅行",
            senderName = "携程旅行",
            senderId = FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER
        )
        val assistantMain = buildOneWaySession(
            packageName = "com.hihonor.hiboard",
            appDisplayName = "智慧助手·今天",
            senderName = "智慧助手·今天",
            senderId = FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER
        )
        val mainArchetype = resolveSourceRuleCardArchetype(ctripMain)
        assertEquals(SourceRuleCardArchetype.SERVICE_APP_MAIN, mainArchetype)
        assertFalse(mainArchetype.showsSessionLevelMuteButton)
        assertTrue(mainArchetype.showsEntireAppMuteButton)
        assertEquals(SourceRuleCardArchetype.SERVICE_APP_MAIN, resolveSourceRuleCardArchetype(assistantMain))
    }

    @Test
    fun `scoped SESSION_SOURCE blacklist isolates same-named channels across apps and stops single-headline push oscillation`() {
        // 1. 同名“服务通知”包名隔离：静默微信“服务通知”绝不误伤建行“服务通知”
        val wechatServiceRule = InterceptRule(
            id = 21L,
            actionType = RuleActionType.BLACKLIST,
            targetType = RuleTargetType.SESSION_SOURCE,
            matchValue = "服务通知",
            displayLabel = "服务通知",
            scopePackageName = "com.tencent.mm",
            isEnabled = true
        )
        assertNotEquals(
            RuleRepository.buildNormalizedRuleKey(RuleTargetType.SESSION_SOURCE.code, "服务通知", "com.tencent.mm"),
            RuleRepository.buildNormalizedRuleKey(RuleTargetType.SESSION_SOURCE.code, "服务通知", "com.chinamworld.main")
        )

        val wechatServiceMsg = buildOneWayEntity(
            packageName = "com.tencent.mm",
            title = "服务通知",
            senderName = "服务通知",
            senderId = FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER
        )
        val ccbServiceMsg = buildOneWayEntity(
            packageName = "com.chinamworld.main",
            title = "服务通知",
            senderName = "服务通知",
            senderId = FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER
        )
        assertTrue(RuleEngineEvaluator.matchSessionRules(listOf(wechatServiceMsg), listOf(wechatServiceRule)).shouldShortCircuitHardBlacklist)
        assertFalse(RuleEngineEvaluator.matchSessionRules(listOf(ccbServiceMsg), listOf(wechatServiceRule)).shouldShortCircuitHardBlacklist)

        // 2. 单向推送桶不再因单篇动态标题 (latest.title = "财经早班车") 触发横跳；收敛为 <App>的推送通知 后稳定命中且跨厂商应用名兼容
        val legacySingleArticleRule = InterceptRule(
            id = 22L,
            actionType = RuleActionType.BLACKLIST,
            targetType = RuleTargetType.SESSION_SOURCE,
            matchValue = "财经早班车",
            displayLabel = "财经早班车",
            scopePackageName = "com.foundersc.app.xf",
            isEnabled = true
        )
        val xiaofangPushMsg = buildOneWayEntity(
            packageName = "com.foundersc.app.xf",
            title = "财经早班车",
            senderName = "小方的推送通知",
            senderId = FeedAndServiceParser.FEED_PUSH_TRACK_MARKER
        )
        assertFalse(RuleEngineEvaluator.matchSessionRules(listOf(xiaofangPushMsg), listOf(legacySingleArticleRule)).shouldShortCircuitHardBlacklist)

        val migratedPushRule = InterceptRule(
            id = 23L,
            actionType = RuleActionType.BLACKLIST,
            targetType = RuleTargetType.SESSION_SOURCE,
            matchValue = "浏览器的推送通知",
            displayLabel = "浏览器的推送通知",
            scopePackageName = "com.honor.browser",
            isEnabled = true
        )
        val honorBrowserPushMsg = buildOneWayEntity(
            packageName = "com.honor.browser",
            title = "今日热点资讯",
            senderName = "荣耀浏览器的推送通知",
            senderId = FeedAndServiceParser.FEED_PUSH_TRACK_MARKER
        )
        val honorBrowserServiceMsg = buildOneWayEntity(
            packageName = "com.honor.browser",
            title = "下载完成",
            senderName = "荣耀浏览器 · 下载通知",
            senderId = FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER
        )
        assertTrue(RuleEngineEvaluator.matchSessionRules(listOf(honorBrowserPushMsg), listOf(migratedPushRule)).shouldShortCircuitHardBlacklist)
        assertFalse(RuleEngineEvaluator.matchSessionRules(listOf(honorBrowserServiceMsg), listOf(migratedPushRule)).shouldShortCircuitHardBlacklist)

        // 3. 邮件卡片严格按发件人匹配，绝不误伤主题恰好同名的其他发件人邮件
        val muteFacebookMailRule = InterceptRule(
            id = 24L,
            actionType = RuleActionType.BLACKLIST,
            targetType = RuleTargetType.SESSION_SOURCE,
            matchValue = "Facebook",
            displayLabel = "Facebook",
            scopePackageName = "com.netease.mail",
            isEnabled = true
        )
        val facebookMail = buildOneWayEntity(
            packageName = "com.netease.mail",
            title = "Facebook",
            senderName = "Facebook",
            senderId = "MAIL_ROOT|1",
            groupName = "Security alert"
        )
        val colleagueMailAboutFacebook = buildOneWayEntity(
            packageName = "com.netease.mail",
            title = "导师",
            senderName = "导师",
            senderId = "MAIL_ROOT|2",
            groupName = "Facebook"
        )
        assertTrue(RuleEngineEvaluator.matchSessionRules(listOf(facebookMail), listOf(muteFacebookMailRule)).shouldShortCircuitHardBlacklist)
        assertFalse(RuleEngineEvaluator.matchSessionRules(listOf(colleagueMailAboutFacebook), listOf(muteFacebookMailRule)).shouldShortCircuitHardBlacklist)
    }
}
