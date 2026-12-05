package com.example.inboxzero.core.notificationlistening.parser

import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.ai.rules.RuleEngineEvaluator
import com.example.inboxzero.core.notificationlistening.parser.implementations.DefaultParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.DingTalkParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.QqParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.WeChatParser
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.ui.components.inbox.resolveLocalizedTitle
import com.example.inboxzero.ui.theme.EnStrings
import com.example.inboxzero.ui.theme.SvStrings
import com.example.inboxzero.ui.theme.ZhStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模块 2（`SmsParser` 全品牌系统短信解析器：单聊/端口拓扑纠偏、跨号同签名归一、伪签名防误合护栏、同品牌双轨隔离）回归测试集
 */
class SmsParserTest {

    private val smsParser = SmsParser()

    @Test
    fun parserFactory_routesAllMajorOemSmsPackagesToSmsParserWithoutAffectingImOrApps() {
        val smsPackages = listOf(
            "com.hihonor.mms",
            "com.huawei.message",
            "com.android.mms",
            "com.coloros.mms",
            "com.oneplus.mms",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging"
        )
        for (pkg in smsPackages) {
            assertTrue("Expected SmsParser for $pkg", ParserFactory.getParser(pkg) is SmsParser)
        }

        assertTrue(ParserFactory.getParser("com.tencent.mm") is WeChatParser)
        assertTrue(ParserFactory.getParser("com.tencent.mobileqq") is QqParser)
        assertTrue(ParserFactory.getParser("com.alibaba.android.rimet") is DingTalkParser)
        assertTrue(ParserFactory.getParser("cmb.pb") is DefaultParser)
    }

    @Test
    fun multiNumberLotteryBroadcast_collapsesAcrossGatewaysStripsRedundantTagAndEliminatesPrivateBurstScore() {
        val gatewayA = smsParser.parseFields(
            systemKey = "k_lotto_1",
            packageName = "com.hihonor.mms",
            postTime = 1_796_300_000_000L,
            channelId = "mms_sim1_channel",
            rawTitle = "\u202D10692613392200207755\u202C (2条新信息)",
            rawBody = "【浙江体彩】2025年12月03日排列3第25323期开奖号码：7 1 5，全国销售额45261194元。"
        )
        val gatewayB = smsParser.parseFields(
            systemKey = "k_lotto_2",
            packageName = "com.hihonor.mms",
            postTime = 1_796_300_030_000L,
            channelId = "mms_sim1_channel",
            rawTitle = "10692690390003604",
            rawBody = "【浙江体彩】2025年12月03日超级大乐透第25138期开奖号码：01 03 19 21 23+07 11，全国销售额3.16亿元，奖池滚存8.4亿元。"
        )

        assertEquals(3, gatewayA.messageType)
        assertEquals(3, gatewayB.messageType)
        assertEquals("浙江体彩的推送短信", gatewayA.senderName)
        assertEquals("浙江体彩的推送短信", gatewayB.senderName)
        assertEquals(SmsParser.SMS_PROMO_PUSH_MARKER, gatewayA.senderId)
        assertEquals(AppCategory.FEED.code, gatewayA.appCategory)
        assertEquals(
            "2025年12月03日排列3第25323期开奖号码：7 1 5，全国销售额45261194元。",
            gatewayA.content
        )
        assertEquals(
            "com.hihonor.mms|direct|浙江体彩的推送短信",
            MessageRepository.computeSessionId(gatewayA)
        )
        assertEquals(
            MessageRepository.computeSessionId(gatewayA),
            MessageRepository.computeSessionId(gatewayB)
        )

        // 3 分钟内连续到达 5 条端口开奖短信，绝不触发真人私聊泊松连发加分 (poissonScore == 0)
        val burstEntities = (1..5).map { idx ->
            toEntity(
                id = idx.toLong(),
                model = gatewayA.copy(
                    systemKey = "k_lotto_burst_$idx",
                    postTime = 1_796_300_000_000L + idx * 15_000L
                )
            )
        }
        val match = RuleEngineEvaluator.matchSessionRules(burstEntities, emptyList())
        val eval = LocalRuleScoringEngine.evaluate(burstEntities, recentCountIn3m = 5, ruleMatch = match)
        assertEquals(0, eval.poissonScore)
        assertTrue(eval.ruleScore < 40)
    }

    @Test
    fun sameBrandDualTrack_isolatesOtpPickupAndLedgerServiceFromPromoSmsAndMutesIndependently() {
        // 1. 淘宝：验证码留驻「淘宝」服务轨，双12促销进「淘宝的推送短信」动态轨
        val taobaoOtp = smsParser.parseFields(
            systemKey = "k_tb_otp",
            packageName = "com.hihonor.mms",
            postTime = 10_000L,
            rawTitle = "10690001",
            rawBody = "【淘宝】您的验证码 839201，15分钟内有效，请勿泄露给他人。"
        )
        val taobaoPromo = smsParser.parseFields(
            systemKey = "k_tb_ad",
            packageName = "com.hihonor.mms",
            postTime = 20_000L,
            rawTitle = "10698888",
            rawBody = "【淘宝】双12服饰百亿补贴满300减50，戳 c.tb.cn/h.xx 领神券，拒收请回复R"
        )

        assertEquals("淘宝", taobaoOtp.senderName)
        assertEquals(SmsParser.SMS_SERVICE_TRACK_MARKER, taobaoOtp.senderId)
        assertEquals(AppCategory.SERVICE.code, taobaoOtp.appCategory)

        assertEquals("淘宝的推送短信", taobaoPromo.senderName)
        assertEquals(SmsParser.SMS_PROMO_PUSH_MARKER, taobaoPromo.senderId)
        assertEquals(AppCategory.FEED.code, taobaoPromo.appCategory)
        assertNotEquals(
            MessageRepository.computeSessionId(taobaoOtp),
            MessageRepository.computeSessionId(taobaoPromo)
        )

        val promoEntities = listOf(toEntity(2L, taobaoPromo))
        val promoEval = LocalRuleScoringEngine.evaluate(
            promoEntities,
            recentCountIn3m = 1,
            ruleMatch = RuleEngineEvaluator.matchSessionRules(promoEntities, emptyList())
        )
        assertTrue("Commercial SMS with 拒收请回复R should score <= 14 offline", promoEval.ruleScore <= 14)

        // 静默「淘宝的推送短信」时，真实「淘宝」服务轨不受任何连带影响
        val muteTaobaoPromoRule = InterceptRule(
            id = 10L,
            actionType = RuleActionType.BLACKLIST,
            targetType = RuleTargetType.SESSION_SOURCE,
            matchValue = "淘宝的推送短信",
            displayLabel = "淘宝的推送短信",
            scopePackageName = "com.hihonor.mms",
            isEnabled = true
        )
        assertTrue(
            RuleEngineEvaluator.matchSessionRules(promoEntities, listOf(muteTaobaoPromoRule)).shouldShortCircuitHardBlacklist
        )
        assertFalse(
            RuleEngineEvaluator.matchSessionRules(listOf(toEntity(1L, taobaoOtp)), listOf(muteTaobaoPromoRule)).shouldShortCircuitHardBlacklist
        )

        // 2. 招商银行：境外漫游离线信用卡消费 (#324) 留驻「招商银行」且离线保底 >= 72；闪电贷营销进「招商银行的推送短信」
        val cmbRoamingSpend = smsParser.parseFields(
            systemKey = "k_cmb_324",
            packageName = "com.hihonor.mms",
            postTime = 30_000L,
            rawTitle = "招商银行",
            rawBody = "【招商银行】您尾号0465的招行信用卡12月04日01:39消费228.61瑞典克朗"
        )
        val cmbLoanSms = smsParser.parseFields(
            systemKey = "k_cmb_loan",
            packageName = "com.hihonor.mms",
            postTime = 40_000L,
            rawTitle = "95555",
            rawBody = "【招商银行】恭喜获批3%闪电贷利率券，最高可借20万（以审核为准），回T退订"
        )

        assertEquals("招商银行", cmbRoamingSpend.senderName)
        assertEquals("您尾号0465的招行信用卡12月04日01:39消费228.61瑞典克朗", cmbRoamingSpend.content)
        assertEquals(AppCategory.SERVICE.code, cmbRoamingSpend.appCategory)
        val spendEntities = listOf(toEntity(3L, cmbRoamingSpend))
        val spendEval = LocalRuleScoringEngine.evaluate(
            spendEntities,
            recentCountIn3m = 1,
            ruleMatch = RuleEngineEvaluator.matchSessionRules(spendEntities, emptyList())
        )
        assertTrue("Offline credit-card roaming spend SMS must score >= 72", spendEval.ruleScore >= 72)

        assertEquals("招商银行的推送短信", cmbLoanSms.senderName)
        assertEquals(AppCategory.FEED.code, cmbLoanSms.appCategory)
    }

    @Test
    fun antiCollisionGuards_preventDifferentClinicsOrPseudoSignaturesFromMergingAcrossNumbers() {
        // 1. 即使两家不同口腔机构共用同一个第三方 1069 通道号，也按各自主体签名严格独立建卡
        val clinicA = smsParser.parseFields(
            systemKey = "k_dent_a",
            packageName = "com.hihonor.mms",
            postTime = 1000L,
            rawTitle = "10690888",
            rawBody = "【瑞尔齿科】春季超声波洁牙套餐99元起，拒收请回复R"
        )
        val clinicB = smsParser.parseFields(
            systemKey = "k_dent_b",
            packageName = "com.hihonor.mms",
            postTime = 2000L,
            rawTitle = "10690888",
            rawBody = "【拜博口腔】进口种植牙限时特惠补贴，拒收请回复R"
        )
        assertEquals("瑞尔齿科的推送短信", clinicA.senderName)
        assertEquals("拜博口腔的推送短信", clinicB.senderName)
        assertNotEquals(
            MessageRepository.computeSessionId(clinicA),
            MessageRepository.computeSessionId(clinicB)
        )

        // 2. 护栏一（伪签名熔断）：不同号码使用【口腔福利】、【温馨提示】、【VIP专享】等泛词时绝不跨号误合！
        val pseudoDental1 = smsParser.parseFields(
            systemKey = "k_p1",
            packageName = "com.hihonor.mms",
            postTime = 3000L,
            rawTitle = "1069555501",
            rawBody = "【口腔福利】周末看牙享5折特惠，预约免挂号费，拒收请回复R"
        )
        val pseudoDental2 = smsParser.parseFields(
            systemKey = "k_p2",
            packageName = "com.hihonor.mms",
            postTime = 4000L,
            rawTitle = "1069666602",
            rawBody = "【口腔福利】儿童涂氟9.9元限时领，拒收请回复R"
        )
        val pseudoTip = smsParser.parseFields(
            systemKey = "k_p3",
            packageName = "com.hihonor.mms",
            postTime = 5000L,
            rawTitle = "1069777703",
            rawBody = "【温馨提示】冬季爱车保养5折起，回T退订"
        )

        assertEquals("1069555501的推送短信", pseudoDental1.senderName)
        assertEquals("1069666602的推送短信", pseudoDental2.senderName)
        assertEquals("1069777703的推送短信", pseudoTip.senderName)
        assertNotEquals(
            MessageRepository.computeSessionId(pseudoDental1),
            MessageRepository.computeSessionId(pseudoDental2)
        )

        // 3. 首尾双括号格式（#117）：忽略开头事由词【话费充值提醒】，精准提取末尾实名机构【中国电信】
        val telecomFromPort = smsParser.parseFields(
            systemKey = "k_tel_port",
            packageName = "com.hihonor.mms",
            postTime = 6000L,
            rawTitle = "10001",
            rawBody = "【话费充值提醒】您好！2025年12月03日11:46为189xxxx成功充值50.00元，当前可用余额为62.10元。【中国电信】"
        )
        val telecomFromYellowPage = smsParser.parseFields(
            systemKey = "k_tel_yp",
            packageName = "com.hihonor.mms",
            postTime = 7000L,
            rawTitle = "中国电信自助服务热线",
            rawBody = "【话费充值提醒】您好！2025年12月03日11:46为189xxxx成功充值50.00元，当前可用余额为62.10元。【中国电信】"
        )

        assertEquals("中国电信", telecomFromPort.senderName)
        assertEquals(AppCategory.SERVICE.code, telecomFromPort.appCategory)
        assertEquals("中国电信自助服务热线", telecomFromYellowPage.senderName)
        assertEquals(AppCategory.SERVICE.code, telecomFromYellowPage.appCategory)
    }

    @Test
    fun privacyMaskedAndHumanP2pSms_preserveOtpSafetyShieldGenuineChatAndMultilingualTitles() {
        // 1. 荣耀系统验证码安全保护遮蔽通知 (#248: title="信息", text="敏感数据已隐藏")
        val maskedOtp = smsParser.parseFields(
            systemKey = "k_mask_248",
            packageName = "com.hihonor.mms",
            postTime = 8000L,
            channelId = "do_not_disturb_channel",
            rawTitle = "信息",
            rawBody = "敏感数据已隐藏"
        )
        assertEquals(3, maskedOtp.messageType)
        assertEquals("短信 · 隐私保护通知", maskedOtp.senderName)
        assertEquals(AppCategory.SERVICE.code, maskedOtp.appCategory)

        val maskEntities = listOf(toEntity(8L, maskedOtp))
        val maskEval = LocalRuleScoringEngine.evaluate(
            maskEntities,
            recentCountIn3m = 1,
            ruleMatch = RuleEngineEvaluator.matchSessionRules(maskEntities, emptyList())
        )
        assertTrue(maskEval.isPrivacyMasked)
        assertFalse(maskEval.isEligibleForAiAutoFold)
        assertTrue(maskEval.ruleScore >= 48)

        // 2. 真人亲友联系人与国际手机号点对点短信 -> 保持 messageType = 1 与 CHAT 分类，剥除 Bidi 控制符
        val momSms = smsParser.parseFields(
            systemKey = "k_mom",
            packageName = "com.hihonor.mms",
            postTime = 9000L,
            rawTitle = "\u202D老妈\u202C",
            rawBody = "菜买好了放门口鞋柜上，回来记得拿进屋。"
        )
        val swedishPeerSms = smsParser.parseFields(
            systemKey = "k_se",
            packageName = "com.google.android.apps.messaging",
            postTime = 9500L,
            rawTitle = "+46 70 123 45 67",
            rawBody = "See you outside the lab at 14:15!"
        )

        assertEquals(1, momSms.messageType)
        assertEquals("老妈", momSms.senderName)
        assertEquals(SmsParser.SMS_HUMAN_PRIVATE_MARKER, momSms.senderId)
        assertEquals(AppCategory.CHAT.code, momSms.appCategory)

        assertEquals(1, swedishPeerSms.messageType)
        assertEquals("+46 70 123 45 67", swedishPeerSms.senderName)
        assertEquals(AppCategory.CHAT.code, swedishPeerSms.appCategory)

        // 3. 校验中/英/瑞三语推送短信卡片标题模板渲染
        val promoSession = InboxSession(
            sessionId = "com.hihonor.mms|direct|淘宝的推送短信",
            packageName = "com.hihonor.mms",
            appDisplayName = "信息",
            appCategory = AppCategory.FEED,
            latestPostTime = 10_000L,
            messageType = 3,
            senderName = "淘宝的推送短信",
            senderId = SmsParser.SMS_PROMO_PUSH_MARKER,
            messages = emptyList()
        )
        assertEquals("淘宝的推送短信", promoSession.resolveLocalizedTitle(ZhStrings))
        assertEquals("淘宝 Promo SMS", promoSession.resolveLocalizedTitle(EnStrings))
        assertEquals("淘宝 Reklam-SMS", promoSession.resolveLocalizedTitle(SvStrings))
    }

    private fun toEntity(id: Long, model: InboxMessage): MessageEntity {
        val sessionId = MessageRepository.computeSessionId(model)
        return MessageEntity(
            id = id,
            dedupKey = "dedup_$id",
            sessionId = sessionId,
            systemKey = model.systemKey,
            packageName = model.packageName,
            appCategory = model.appCategory,
            postTime = model.postTime,
            title = model.title,
            content = model.content,
            attachmentType = model.attachmentType,
            senderInfo = SenderInfo(
                messageType = model.messageType,
                isMentioned = model.isMentioned,
                groupName = model.groupName,
                senderName = model.senderName,
                senderId = model.senderId
            )
        )
    }
}
