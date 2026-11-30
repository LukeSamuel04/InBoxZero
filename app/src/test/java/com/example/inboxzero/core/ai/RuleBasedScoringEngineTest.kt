package com.example.inboxzero.core.ai

import com.example.inboxzero.core.ai.adapter.ApiModelResponseSanitizer
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.ai.rules.RuleEngineEvaluator
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.messages.UserFeedbackRecord
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.ui.theme.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleBasedScoringEngineTest {

    private val sanitizer = ApiModelResponseSanitizer()
    private val client = OpenAiCompatibleClient(responseSanitizer = sanitizer)

    private fun buildEntity(
        id: Long = 1L,
        sessionId: String = "com.tencent.mm|direct|sender",
        packageName: String = "com.tencent.mm",
        appCategory: Int = AppCategory.CHAT.code,
        postTime: Long = 1_000_000L,
        title: String = "测试会话",
        content: String = "测试内容",
        messageType: Int = 1,
        isMentioned: Boolean = false,
        groupName: String? = null,
        senderName: String = "张三",
        aiProcessStatus: Int = 0,
        urgencyScore: Int? = null,
        aiScore: Int? = null,
        userFeedbackState: Int = 0
    ): MessageEntity {
        return MessageEntity(
            id = id,
            dedupKey = "dedup_${id}_$postTime",
            sessionId = sessionId,
            systemKey = "sys_$id",
            packageName = packageName,
            appCategory = appCategory,
            postTime = postTime,
            title = title,
            content = content,
            senderInfo = SenderInfo(
                messageType = messageType,
                isMentioned = isMentioned,
                groupName = groupName,
                senderName = senderName
            ),
            aiMetadata = AiMetadata(
                aiProcessStatus = aiProcessStatus,
                urgencyScore = urgencyScore,
                aiScore = aiScore
            ),
            interactionState = InteractionState(isRead = false),
            feedbackRecord = UserFeedbackRecord(userFeedbackState = userFeedbackState)
        )
    }

    private fun buildRule(
        id: Long = 1L,
        action: RuleActionType,
        target: RuleTargetType,
        value: String,
        enabled: Boolean = true
    ): InterceptRule {
        return InterceptRule(
            id = id,
            actionType = action,
            targetType = target,
            matchValue = value,
            displayLabel = value,
            isEnabled = enabled,
            createdAt = 1_000L
        )
    }

    @Test
    fun muteKeyword_crushesPinduoduoAd_butExemptsLegitimateSubsidyAndHighClosureNotices() {
        val muteSubsidyRule = listOf(
            buildRule(action = RuleActionType.BLACKLIST, target = RuleTargetType.KEYWORD, value = "补贴")
        )

        // 1. 拼多多百亿补贴促销 -> 本地命中“补贴” + LLM isPromoOrSpam = true -> 压死至 10 分
        val adMsg = listOf(
            buildEntity(
                packageName = "com.xunmeng.pinduoduo",
                appCategory = AppCategory.FEED.code,
                messageType = 3,
                senderName = "拼多多",
                title = "百亿补贴限时疯抢",
                content = "iPhone 16 百亿补贴直降 800 元，点击领券抢购，退订回T"
            )
        )
        val adMatch = RuleEngineEvaluator.matchSessionRules(adMsg, muteSubsidyRule)
        assertTrue(adMatch.hasBlacklistKeywordHit)
        assertFalse(adMatch.shouldShortCircuitHardBlacklist)

        val adLocalEval = LocalRuleScoringEngine.evaluate(adMsg, recentCountIn3m = 1, ruleMatch = adMatch)
        assertFalse(adLocalEval.isMuteKeywordExemptedOffline)
        assertTrue(adLocalEval.ruleScore <= 12)

        val adOnlineDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 15,
            isGoldenAuth = false,
            isPromoOrSpam = true,
            matchesFocusTopic = false,
            ruleMatch = adMatch,
            localEval = adLocalEval
        )
        assertEquals(10, adOnlineDecision.finalScore)
        assertEquals("P3_PROMO_MUTE_KEYWORD", adOnlineDecision.appliedPolicyTag)

        // 2. 财务/社保补贴发放通知（安心确认型高价值通知） -> 在线正事豁免保留高分，离线同样享 >=70 高优基准分！
        val stipendMsg = listOf(
            buildEntity(
                packageName = "com.google.android.apps.messaging",
                appCategory = AppCategory.SERVICE.code,
                messageType = 3,
                senderName = "政务人社服务",
                title = "待遇入账通知",
                content = "您申请的本季度企业职工高温与稳岗补贴 600.00 元已发放至社保金融卡，请注意查收。"
            )
        )
        val stipendMatch = RuleEngineEvaluator.matchSessionRules(stipendMsg, muteSubsidyRule)
        val stipendLocalEval = LocalRuleScoringEngine.evaluate(stipendMsg, recentCountIn3m = 1, ruleMatch = stipendMatch)
        assertTrue(stipendLocalEval.isMuteKeywordExemptedOffline)
        assertTrue(stipendLocalEval.ruleScore >= 70)

        val stipendOnlineDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 76,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = false,
            ruleMatch = stipendMatch,
            localEval = stipendLocalEval
        )
        assertEquals(76, stipendOnlineDecision.finalScore)
        assertEquals("P3_EXEMPT_LEGIT_KEYWORD", stipendOnlineDecision.appliedPolicyTag)
    }

    @Test
    fun universalCivicLocalEngine_scoresSalaryMedicalOutageAndStoreShiftNoticesAppropriately() {
        val emptyMatch = RuleEngineEvaluator.matchSessionRules(listOf(buildEntity()), emptyList())

        // 商超店员代发工资入账 -> 离线高优安心确认 (>=70)
        val salarySms = listOf(
            buildEntity(
                packageName = "com.cmbchina.ccd.pluto.cmbActivity",
                appCategory = AppCategory.SERVICE.code,
                messageType = 3,
                content = "您尾号3092账户入账人民币6480.00元（11月门店实发工资）。"
            )
        )
        assertTrue(LocalRuleScoringEngine.evaluate(salarySms, 1, emptyMatch).ruleScore >= 70)

        // 医院检验报告已出 + 物业停水通知 -> 离线高优安心确认/预警 (>=70)
        val hospitalMsg = listOf(
            buildEntity(messageType = 3, appCategory = AppCategory.SERVICE.code, content = "您的血常规检验报告已出，请前往小程序查看。")
        )
        val outageMsg = listOf(
            buildEntity(messageType = 3, appCategory = AppCategory.SERVICE.code, content = "紧急停水通知：今日14:00至18:00全小区暂停供水。")
        )
        assertTrue(LocalRuleScoringEngine.evaluate(hospitalMsg, 1, emptyMatch).ruleScore >= 70)
        assertTrue(LocalRuleScoringEngine.evaluate(outageMsg, 1, emptyMatch).ruleScore >= 70)

        // 微信群内的超市门店排班通知（无 @我） -> 识别为集体正事 (>=52)，绝不落入 <40 闲聊折叠区
        val shiftGroupMsg = listOf(
            buildEntity(
                packageName = "com.tencent.mm",
                appCategory = AppCategory.CHAT.code,
                messageType = 2,
                groupName = "生鲜超市门店群",
                content = "下周一至周日的早晚班排班表已上传，有调休需求周四前登记。"
            )
        )
        assertTrue(LocalRuleScoringEngine.evaluate(shiftGroupMsg, 1, emptyMatch).ruleScore >= 52)
    }

    @Test
    fun gradientPreservingBoost_keepsUrgentVipAboveRoutineWhitelistedKeywordAndBlocksGroupFalseMute() {
        val rules = listOf(
            buildRule(id = 1, action = RuleActionType.WHITELIST, target = RuleTargetType.SESSION_SOURCE, value = "课题组陈老师"),
            buildRule(id = 2, action = RuleActionType.WHITELIST, target = RuleTargetType.KEYWORD, value = "报销单"),
            buildRule(id = 3, action = RuleActionType.BLACKLIST, target = RuleTargetType.SESSION_SOURCE, value = "微商甲")
        )

        // 1. 陈老师下午三点半加急代收件 (ai=72) vs 周五常规报销单 (ai=40)：同属 P1 白名单，但陈老师分数严格更高！
        val urgentVipGroup = listOf(
            buildEntity(
                messageType = 2,
                groupName = "2026级学院综合通知大群",
                senderName = "课题组陈老师",
                content = "下午三点半谁在工位？帮代收顺丰加急材料"
            )
        )
        val routineKeywordGroup = listOf(
            buildEntity(
                messageType = 2,
                groupName = "项目日常报账群",
                senderName = "林姐",
                content = "本周报销单周五下午交"
            )
        )
        val vipMatch = RuleEngineEvaluator.matchSessionRules(urgentVipGroup, rules)
        val kwMatch = RuleEngineEvaluator.matchSessionRules(routineKeywordGroup, rules)

        val vipDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 72,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = false,
            ruleMatch = vipMatch,
            localEval = LocalRuleScoringEngine.evaluate(urgentVipGroup, 1, vipMatch)
        )
        val kwDecision = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 40,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = false,
            ruleMatch = kwMatch,
            localEval = LocalRuleScoringEngine.evaluate(routineKeywordGroup, 1, kwMatch)
        )
        assertEquals(93, vipDecision.finalScore)
        assertEquals(90, kwDecision.finalScore)
        assertTrue(vipDecision.finalScore > kwDecision.finalScore)

        // 2. 被拉黑个人在正常群发言绝不误杀整群，私聊则 0ms 短路
        val mutedInGroup = listOf(
            buildEntity(messageType = 2, groupName = "正常业主群", title = "正常业主群", senderName = "微商甲", content = "收到")
        )
        assertFalse(RuleEngineEvaluator.matchSessionRules(mutedInGroup, rules).shouldShortCircuitHardBlacklist)

        val mutedPrivate = listOf(
            buildEntity(messageType = 1, title = "微商甲", senderName = "微商甲", content = "看看产品")
        )
        assertTrue(RuleEngineEvaluator.matchSessionRules(mutedPrivate, rules).shouldShortCircuitHardBlacklist)
    }

    @Test
    fun goldenAuthVerificationCode_alwaysExemptsHardAppBlacklist() {
        val appBlacklist = listOf(
            buildRule(action = RuleActionType.BLACKLIST, target = RuleTargetType.APP_PACKAGE, value = "com.taobao.taobao")
        )
        val otpMsg = buildEntity(
            packageName = "com.taobao.taobao",
            messageType = 3,
            senderName = "淘宝",
            title = "安全验证",
            content = "【淘宝】您的登录验证码 839201，10分钟内有效，切勿泄露。"
        )
        assertTrue(InstantNotificationDetector.hasSuspectedAuthSignal(otpMsg.packageName, otpMsg.title, otpMsg.content))
        val match = RuleEngineEvaluator.matchSessionRules(listOf(otpMsg), appBlacklist)
        val localEval = LocalRuleScoringEngine.evaluate(listOf(otpMsg), 1, match)
        assertTrue(localEval.ruleScore >= 90)

        val online = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 95,
            isGoldenAuth = true,
            isPromoOrSpam = false,
            matchesFocusTopic = false,
            ruleMatch = match,
            localEval = localEval
        )
        assertEquals(100, online.finalScore)
    }

    @Test
    fun focusTopic_preservesInternalGradientAndBlocksCommercialHijacking() {
        val topicRules = listOf(
            buildRule(action = RuleActionType.WHITELIST, target = RuleTargetType.FOCUS_TOPIC, value = "驾照考试")
        )
        val examNotice = listOf(
            buildEntity(
                packageName = "com.google.android.apps.messaging",
                messageType = 3,
                senderName = "交管12123",
                content = "您的科目三道路驾驶技能预约已审核通过，下周三上午参考。"
            )
        )
        val match = RuleEngineEvaluator.matchSessionRules(examNotice, topicRules)
        val localEval = LocalRuleScoringEngine.evaluate(examNotice, 1, match)

        val highTopic = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 76,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = true,
            ruleMatch = match,
            localEval = localEval
        )
        val lightTopic = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 48,
            isGoldenAuth = false,
            isPromoOrSpam = false,
            matchesFocusTopic = true,
            ruleMatch = match,
            localEval = localEval
        )
        assertEquals(85, highTopic.finalScore)
        assertEquals(82, lightTopic.finalScore)
        assertTrue(highTopic.finalScore > lightTopic.finalScore)

        // 卖车险/驾校广告碰瓷 (isPromoOrSpam = true) -> 严禁提权！
        val adHijack = RuleEngineEvaluator.arbitrateOnlineScore(
            aiScore = 12,
            isGoldenAuth = false,
            isPromoOrSpam = true,
            matchesFocusTopic = true,
            ruleMatch = match,
            localEval = localEval
        )
        assertEquals(12, adHijack.finalScore)
    }

    @Test
    fun liveSessionRescore_appliesMuteRestoresOriginalAiScoreAndRespectsManualUserSlider() {
        val evaluatedMsg = buildEntity(
            sessionId = "com.tencent.mm|direct|邻居张姐",
            senderName = "邻居张姐",
            title = "邻居张姐",
            content = "周末团购的鸡蛋好吃吗",
            aiProcessStatus = 1,
            urgencyScore = 54,
            aiScore = 54
        )

        val muteRule = listOf(
            buildRule(action = RuleActionType.BLACKLIST, target = RuleTargetType.SESSION_SOURCE, value = "邻居张姐")
        )
        val mutedOutcome = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = listOf(evaluatedMsg),
            recentCountIn3m = 1,
            enabledRules = muteRule
        )
        assertNotNull(mutedOutcome)
        assertEquals(10, mutedOutcome!!.updatedUrgencyScore)

        val afterMutedEntity = evaluatedMsg.copy(
            aiMetadata = evaluatedMsg.aiMetadata.copy(urgencyScore = 10, ruleScore = 10)
        )
        val restoredOutcome = RuleEngineEvaluator.recomputeExistingSessionScore(
            chronologicalMessages = listOf(afterMutedEntity),
            recentCountIn3m = 1,
            enabledRules = emptyList()
        )
        assertNotNull(restoredOutcome)
        assertEquals(54, restoredOutcome!!.updatedUrgencyScore)

        val manualCorrectedEntity = evaluatedMsg.copy(
            feedbackRecord = UserFeedbackRecord(userFeedbackState = 2, userTargetTier = 3)
        )
        assertNull(
            RuleEngineEvaluator.recomputeExistingSessionScore(
                chronologicalMessages = listOf(manualCorrectedEntity),
                recentCountIn3m = 1,
                enabledRules = muteRule
            )
        )
    }

    @Test
    fun universalPrompt_hasZeroTestSetLeakageAndDistinguishesMassMentionFromPersonalMention() {
        val sysWithTopic = client.buildSystemPrompt(AppLanguage.ZH, isReplyableChat = true, hasFocusTopics = true)

        // 严格防测试集泄题断言：System Prompt 绝不包含任何校园/特定考题专有词汇
        assertFalse(sysWithTopic.contains("研究生"))
        assertFalse(sysWithTopic.contains("秋招面试"))
        assertFalse(sysWithTopic.contains("lab emergencies"))
        assertFalse(sysWithTopic.contains("mentor"))
        assertTrue(sysWithTopic.contains("peace-of-mind"))
        assertTrue(sysWithTopic.contains("isPromoOrSpam"))
        assertTrue(sysWithTopic.contains("matchesFocusTopic"))

        // 验证 @所有人 广播与精确个人 @me 在 User Prompt 中的三态区分
        val massBroadcastMsg = listOf(
            buildEntity(
                messageType = 2,
                groupName = "社区通知群",
                isMentioned = true,
                content = "@所有人 今晚广场露天电影放映"
            )
        )
        val massPrompt = client.buildUserPrompt("WeChat", massBroadcastMsg)
        assertTrue(massPrompt.contains("Mention Status: Group-wide @all broadcast (not personal)"))

        val directMentionMsg = listOf(
            buildEntity(
                messageType = 2,
                groupName = "三年级家校群",
                isMentioned = true,
                content = "@乐乐家长 麻烦回个电话"
            )
        )
        val directPrompt = client.buildUserPrompt(
            appDisplayName = "WeChat",
            contextMessages = directMentionMsg,
            focusTopics = listOf("体检复查"),
            recentBurstCount3m = 3
        )
        assertTrue(directPrompt.contains("Mention Status: Direct @me (personal mention)"))
        assertTrue(directPrompt.contains("User Focus Topics: [体检复查]"))
        assertTrue(directPrompt.contains("Recent 3m Activity: 3 messages"))

        val rawCompletion = """
            {
              "model": "models/gemini-flash-latest",
              "choices": [{
                "message": {
                  "content": "{\"urgencyScore\": 76, \"category\": \"SERVICE\", \"isAuthCodeOrPrompt\": false, \"isPromoOrSpam\": false, \"matchesFocusTopic\": true, \"summary\": \"消化内科检测报告已出，可在线查看\", \"smartReplies\": []}"
                }
              }]
            }
        """.trimIndent()
        val parsed = sanitizer.sanitizeCompletionResponse(
            rawHttpBody = rawCompletion,
            fallbackModelName = "gemini-flash-latest",
            isReplyableChat = false
        )
        assertEquals(76, parsed.aiScore)
        assertEquals(AppCategory.SERVICE, parsed.suggestedCategory)
        assertFalse(parsed.isPromoOrSpam)
        assertTrue(parsed.matchesFocusTopic)
    }

    @Test
    fun semanticCategoryClassifier_mapsTabsToChatWorkServiceFeedAndPenetratesWeChatSuperApp() {
        // 校验顶栏顺序：1=聊天, 2=办公, 3=服务, 4=动态
        assertEquals(1, AppCategory.CHAT.tabIndex)
        assertEquals(2, AppCategory.WORK.tabIndex)
        assertEquals(3, AppCategory.SERVICE.tabIndex)
        assertEquals(4, AppCategory.FEED.tabIndex)

        // 1. 微信公众号“市第一人民医院”检验报告 -> 穿透微信外壳归入「服务」(SERVICE)，绝不混入「聊天」！
        assertEquals(
            AppCategory.SERVICE,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 3,
                senderName = "市第一人民医院",
                content = "【检验报告提醒】您昨日提交的血常规及肝功能全套检查报告已出。"
            )
        )

        // 2. 微信内的工作报账群、学院群、超市排班群 -> 穿透微信外壳归入「办公」(WORK)
        assertEquals(
            AppCategory.WORK,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 2,
                groupName = "项目日常报账群",
                senderName = "行政助理林姐",
                content = "大家这周采购耗材的报销单周五送财务处。"
            )
        )

        // 3. 微信内的私域领券导购号与外卖红包号 -> 归入「动态」(FEED)
        assertEquals(
            AppCategory.FEED,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 1,
                senderName = "瑞幸福利官小鹿",
                content = "点下方小程序免费领券立享 9.9 元一杯！"
            )
        )

        // 4. 微信内的同学朋友私聊与宠物闲聊群 -> 保持纯净「聊天」(CHAT)
        assertEquals(
            AppCategory.CHAT,
            AppCategory.inferCategory(
                packageName = "com.tencent.mm",
                messageType = 1,
                senderName = "同学周凯",
                content = "明天上午去不去东区自习室？顺便还你折叠伞。"
            )
        )

        // 5. 短信通道：银行入账归「服务」，运营商流量推销归「动态」
        assertEquals(
            AppCategory.SERVICE,
            AppCategory.inferCategory(
                packageName = "com.google.android.apps.messaging",
                messageType = 3,
                senderName = "工商银行",
                content = "您尾号8819账户入账人民币5860.00元（实发工资）。"
            )
        )
        assertEquals(
            AppCategory.FEED,
            AppCategory.inferCategory(
                packageName = "com.google.android.apps.messaging",
                messageType = 3,
                senderName = "中国移动10086",
                content = "本月20GB流量包5折补贴权益，回复Y办理，退订回T"
            )
        )
    }
}
