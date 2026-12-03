package com.example.inboxzero.core.notificationlistening.parser

import com.example.inboxzero.core.ai.rules.InstantNotificationDetector
import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.ai.rules.RuleEngineEvaluator
import com.example.inboxzero.core.notificationlistening.parser.implementations.DefaultParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.QqParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.WeChatParser
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.repository.MessageRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 针对 vivo 真机实测捕获的微信 (`com.tencent.mm`) 与 QQ (`com.tencent.mobileqq`) 真实报文结构回归测试集
 */
class WeChatAndQqParserTest {

    private val weChatParser = WeChatParser()
    private val qqParser = QqParser()

    @Test
    fun parserFactory_routesExactTencentImPackagesWithoutCollidingWithQqMailOrWeWork() {
        assertTrue(ParserFactory.getParser("com.tencent.mm") is WeChatParser)
        assertTrue(ParserFactory.getParser("com.tencent.wechat") is WeChatParser)
        assertTrue(ParserFactory.getParser("com.tencent.mobileqq") is QqParser)
        assertTrue(ParserFactory.getParser("com.tencent.tim") is QqParser)
        assertTrue(ParserFactory.getParser("com.tencent.androidqqmail") is EmailParser)
        assertTrue(ParserFactory.getParser("com.tencent.wework") is DefaultParser)
    }

    @Test
    fun qqGroupChat_stripsDynamicUnreadSuffixesAndMerges100PlusBurstIntoSingleGroupSession() {
        val rawSamples = listOf(
            Triple("塔科夫和平军团交流会所", "懷世懷曦: [QQ小程序]嗶哩嗶哩", 7),
            Triple("塔科夫和平军团交流会所(2条新消息)", "群杯子: [动画表情]", 5),
            Triple("塔科夫和平军团交流会所(74条新消息)", "逃离塔克夫但是暗区剪辑版（史: 比你直接买蓝边性价比差太多了", 0),
            Triple("塔科夫和平军团交流会所(100条新消息)", "Roland: [图片]", 1),
            Triple("塔科夫和平军团交流会所(100条以上新消息)", "今日成: 还能当尼基塔爹爹", 0)
        )

        val parsedMessages = rawSamples.mapIndexed { idx, (rawTitle, rawBody, expectedAttach) ->
            val msg = qqParser.parseFields(
                systemKey = "0|com.tencent.mobileqq|519|null|10218",
                packageName = "com.tencent.mobileqq",
                postTime = 1_796_043_900_000L + idx * 2_000L,
                category = null,
                rawTitle = rawTitle,
                rawBody = rawBody,
                tickerText = "$rawTitle: $rawBody"
            )
            assertEquals(2, msg.messageType)
            assertEquals("塔科夫和平军团交流会所", msg.groupName)
            assertEquals("塔科夫和平军团交流会所", msg.title)
            assertEquals(expectedAttach, msg.attachmentType)
            assertFalse(msg.isMentioned)
            msg
        }

        val distinctSessionIds = parsedMessages.map { MessageRepository.computeSessionId(it) }.toSet()
        assertEquals(
            setOf("com.tencent.mobileqq|group|塔科夫和平军团交流会所"),
            distinctSessionIds
        )
        assertEquals("逃离塔克夫但是暗区剪辑版（史", parsedMessages[2].senderName)
        assertEquals("比你直接买蓝边性价比差太多了", parsedMessages[2].content)

        // 验证纠偏为 messageType=2 后，15 条刷屏触发 -15 泊松降噪扣分（而非此前误判单聊时的 +14 加分）
        val entities = parsedMessages.mapIndexed { i, m -> toEntity(i + 1L, m) }
        val eval = LocalRuleScoringEngine.evaluate(
            chronologicalMessages = entities,
            recentCountIn3m = 15,
            ruleMatch = RuleEngineEvaluator.matchSessionRules(entities, emptyList())
        )
        assertEquals(-15, eval.poissonScore)
    }

    @Test
    fun qqUnreadStripper_preservesLegitimateParenthesesInClassAndDepartmentGroupNames() {
        val classGroup = qqParser.parseFields(
            systemKey = "k1",
            packageName = "com.tencent.mobileqq",
            postTime = 1000L,
            category = null,
            rawTitle = "2026级计科(1)班(12条新消息)",
            rawBody = "学习委员: 明早八点交实验报告",
            tickerText = "2026级计科(1)班(12条新消息): 学习委员: 明早八点交实验报告"
        )
        assertEquals(2, classGroup.messageType)
        assertEquals("2026级计科(1)班", classGroup.groupName)
        assertEquals(AppCategory.WORK.code, classGroup.appCategory)

        val deptGroup = qqParser.parseFields(
            systemKey = "k2",
            packageName = "com.tencent.mobileqq",
            postTime = 2000L,
            category = null,
            rawTitle = "研发项目组(深圳)（99+条新消息）",
            rawBody = "张工: 接口联调通过了",
            tickerText = null
        )
        assertEquals("研发项目组(深圳)", deptGroup.groupName)

        val roomGroup = qqParser.parseFields(
            systemKey = "k3",
            packageName = "com.tencent.mobileqq",
            postTime = 3000L,
            category = null,
            rawTitle = "智能硬件实验室(302)",
            rawBody = "师兄: 示波器关一下",
            tickerText = null
        )
        assertEquals("智能硬件实验室(302)", roomGroup.groupName)
    }

    @Test
    fun mentionDetection_distinguishesPeerMentionFromOfficialAtMeAndGroupAllBroadcast() {
        // 1. 群友 A @ 群友 B（无 [有人@我] 官方前缀）-> 绝不误判为 @我
        val peerMention = qqParser.parseFields(
            systemKey = "k_peer",
            packageName = "com.tencent.mobileqq",
            postTime = 1000L,
            category = null,
            rawTitle = "塔科夫和平军团交流会所(74条新消息)",
            rawBody = "群杯子: @今日成 啥意思😡😡😡",
            tickerText = "塔科夫和平军团交流会所(74条新消息): 群杯子: @今日成 啥意思😡😡😡"
        )
        assertFalse(peerMention.isMentioned)
        assertEquals("群杯子", peerMention.senderName)
        assertEquals("@今日成 啥意思😡😡😡", peerMention.content)
        assertEquals(
            Pair(false, false),
            LocalRuleScoringEngine.resolveMentionSignals(listOf(toEntity(1L, peerMention)))
        )

        // 2. 微信群真 @我（携带 [3条][有人@我] 官方前缀）-> isMentioned = true
        val officialAtMe = weChatParser.parseFields(
            systemKey = "k_me",
            packageName = "com.tencent.mm",
            postTime = 2000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "项目日常报账群",
            rawBody = "[3条][有人@我]林会计: @王明 发票缺一张抬头",
            tickerText = "[有人@我]林会计: @王明 发票缺一张抬头"
        )
        assertEquals(2, officialAtMe.messageType)
        assertEquals("项目日常报账群", officialAtMe.groupName)
        assertEquals("林会计", officialAtMe.senderName)
        assertEquals("@王明 发票缺一张抬头", officialAtMe.content)
        assertTrue(officialAtMe.isMentioned)
        assertEquals(
            Pair(true, false),
            LocalRuleScoringEngine.resolveMentionSignals(listOf(toEntity(2L, officialAtMe)))
        )

        // 3. QQ 群 [@全体成员] / [群公告] 广播 -> 非个人 @我，归入群广播
        val massBroadcast = qqParser.parseFields(
            systemKey = "k_all",
            packageName = "com.tencent.mobileqq",
            postTime = 3000L,
            category = null,
            rawTitle = "门店排班通知群(4条新消息)",
            rawBody = "[有全体消息]店长: 下周排班表已上传群文件",
            tickerText = null
        )
        assertFalse(massBroadcast.isMentioned)
        assertTrue(massBroadcast.content.startsWith("[群公告]"))
        assertEquals(
            Pair(false, true),
            LocalRuleScoringEngine.resolveMentionSignals(listOf(toEntity(3L, massBroadcast)))
        )
    }

    @Test
    fun weChatParser_separatesPrivateChatsWithColonsFromGroupChatsAndStripsUnreadPrefixes() {
        // 1. 单聊第 1 条（即使正文自身含 ": "，因 tickerText 以 "董修瑜: " 开头，100% 保持单聊不拆错）
        val firstPrivate = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|927146928|null|10216",
            packageName = "com.tencent.mm",
            postTime = 1000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "董修瑜",
            rawBody = "会议时间: 今晚八点交论文",
            tickerText = "董修瑜: 会议时间: 今晚八点交论文"
        )
        assertEquals(1, firstPrivate.messageType)
        assertNull(firstPrivate.groupName)
        assertEquals("董修瑜", firstPrivate.senderName)
        assertEquals("会议时间: 今晚八点交论文", firstPrivate.content)

        // 2. 单聊第 3 条未读（剥除 "[3条]董修瑜: "，与第 1 条共享同一 sessionId）
        val thirdPrivate = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|927146928|null|10216",
            packageName = "com.tencent.mm",
            postTime = 2000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "董修瑜",
            rawBody = "[3条]董修瑜: 有个会议今晚要交，你论文写好了没",
            tickerText = "董修瑜: 有个会议今晚要交，你论文写好了没"
        )
        assertEquals(1, thirdPrivate.messageType)
        assertEquals("董修瑜", thirdPrivate.senderName)
        assertEquals("有个会议今晚要交，你论文写好了没", thirdPrivate.content)
        assertEquals(
            MessageRepository.computeSessionId(firstPrivate),
            MessageRepository.computeSessionId(thirdPrivate)
        )

        // 3. 单聊发送 PDF 文件附件（保留 [文件] 本体并标记 attachmentType = 3）
        val pdfFileMsg = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|927146928|null|10216",
            packageName = "com.tencent.mm",
            postTime = 3000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "董修瑜",
            rawBody = "[文件] Thesis idea pitch.pdf",
            tickerText = "董修瑜: [文件] Thesis idea pitch.pdf"
        )
        assertEquals(3, pdfFileMsg.attachmentType)
        assertEquals("[文件] Thesis idea pitch.pdf", pdfFileMsg.content)

        // 4. 微信群聊 Family（title="Family", ticker="WM: 发什么信息？" != "Family: ..." -> 精准识别为群聊）
        val familyGroup = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|1292242579|null|10216",
            packageName = "com.tencent.mm",
            postTime = 4000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "Family",
            rawBody = "WM: 发什么信息？",
            tickerText = "WM: 发什么信息？"
        )
        assertEquals(2, familyGroup.messageType)
        assertEquals("Family", familyGroup.groupName)
        assertEquals("WM", familyGroup.senderName)
        assertEquals("发什么信息？", familyGroup.content)
        assertEquals("com.tencent.mm|group|Family", MessageRepository.computeSessionId(familyGroup))
    }

    @Test
    fun weChatSystemReminder_distinguishesActiveDesktopLoginFromExpiredQrNotice() {
        val activeLogin = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|38|null|10216",
            packageName = "com.tencent.mm",
            postTime = 1000L,
            channelId = "reminder_channel_id",
            category = null,
            rawTitle = "微信",
            rawBody = "登录 Windows 电脑",
            tickerText = null
        )
        assertEquals(3, activeLogin.messageType)
        assertEquals(AppCategory.SERVICE.code, activeLogin.appCategory)
        assertTrue(
            InstantNotificationDetector.hasSuspectedAuthSignal(
                activeLogin.packageName,
                activeLogin.title,
                activeLogin.content
            )
        )

        val expiredQr = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|38|null|10216",
            packageName = "com.tencent.mm",
            postTime = 60_000L,
            channelId = "reminder_channel_id",
            category = null,
            rawTitle = "微信",
            rawBody = "二维码已失效,请重新扫码登录",
            tickerText = null
        )
        assertEquals(3, expiredQr.messageType)
        assertEquals(AppCategory.SERVICE.code, expiredQr.appCategory)
        assertFalse(
            InstantNotificationDetector.hasSuspectedAuthSignal(
                expiredQr.packageName,
                expiredQr.title,
                expiredQr.content
            )
        )
        assertTrue(InstantNotificationDetector.isExpiredOrClosedAuthNotice(expiredQr.title, expiredQr.content))

        val expiredEntities = listOf(toEntity(1L, activeLogin), toEntity(2L, expiredQr))
        val expiredEval = LocalRuleScoringEngine.evaluate(
            chronologicalMessages = expiredEntities,
            recentCountIn3m = 1,
            ruleMatch = RuleEngineEvaluator.matchSessionRules(expiredEntities, emptyList())
        )
        assertTrue("Expired QR notice offline ruleScore should be low (<=25), got ${expiredEval.ruleScore}", expiredEval.ruleScore <= 25)
    }

    @Test
    fun singleDirectionSystemAlertsAndMiniProgramLinks_mapToType3ServiceAndRichCard() {
        // 1. 真机样本 #265：QQ 下线通知（tickerText 直接等于正文，不带 "标题: " 前缀）
        val qqForcedLogoutBody = "iPhone16e 设备于 21:40 正在登录你的 QQ 号，当前设备已下线。如果这不是你本人操作，那么你的 QQ 密码可能已经泄露，请尽快重新登录并修改密码。"
        val qqKickOff = qqParser.parseFields(
            systemKey = "0|com.tencent.mobileqq|265|null|10218",
            packageName = "com.tencent.mobileqq",
            postTime = 1000L,
            category = null,
            rawTitle = "下线通知",
            rawBody = qqForcedLogoutBody,
            tickerText = qqForcedLogoutBody
        )
        assertEquals(3, qqKickOff.messageType)
        assertEquals(AppCategory.SERVICE.code, qqKickOff.appCategory)
        assertNull(qqKickOff.groupName)
        assertEquals("下线通知", qqKickOff.senderName)

        // 即使未来 QQ 更换弹窗标题（未知标题），只要满足 tickerText == rawBody 结构铁律，依然归为单向系统通知 (3)
        val unknownTitlePopup = qqParser.parseFields(
            systemKey = "0|com.tencent.mobileqq|266|null|10218",
            packageName = "com.tencent.mobileqq",
            postTime = 2000L,
            category = null,
            rawTitle = "设备登录异动提醒",
            rawBody = qqForcedLogoutBody,
            tickerText = qqForcedLogoutBody
        )
        assertEquals(3, unknownTitlePopup.messageType)
        assertEquals(AppCategory.SERVICE.code, unknownTitlePopup.appCategory)

        // 2. 微信异地顶号下线系统通知
        val weChatKickOff = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|38|null|10216",
            packageName = "com.tencent.mm",
            postTime = 3000L,
            channelId = "reminder_channel_id",
            category = null,
            rawTitle = "下线通知",
            rawBody = "你的微信帐号于 21:45 在另一台设备登录。如果这不是你的操作，你的微信密码可能已经泄露。",
            tickerText = null
        )
        assertEquals(3, weChatKickOff.messageType)
        assertEquals(AppCategory.SERVICE.code, weChatKickOff.appCategory)

        val kickOffEntity = listOf(toEntity(10L, qqKickOff))
        val kickOffEval = LocalRuleScoringEngine.evaluate(
            chronologicalMessages = kickOffEntity,
            recentCountIn3m = 1,
            ruleMatch = RuleEngineEvaluator.matchSessionRules(kickOffEntity, emptyList())
        )
        assertTrue("Forced logout offline ruleScore should be >=72, got ${kickOffEval.ruleScore}", kickOffEval.ruleScore >= 72)

        // 3. 真机样本 #269：微信校园群内嵌 #小程序:// 口令链接自动标记 attachmentType = 7
        val miniProgramPost = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|-492992731|null|10216",
            packageName = "com.tencent.mm",
            postTime = 4000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "工大校园论坛5",
            rawBody = "[2条]豚说机器人5号: 都去听方大同的Baby gir\n#小程序://豚说/MC0oY02pWBds9Hv",
            tickerText = "豚说机器人5号: 都去听方大同的Baby gir\n#小程序://豚说/MC0oY02pWBds9Hv"
        )
        assertEquals(2, miniProgramPost.messageType)
        assertEquals("工大校园论坛5", miniProgramPost.groupName)
        assertEquals("豚说机器人5号", miniProgramPost.senderName)
        assertEquals(7, miniProgramPost.attachmentType)
    }

    private fun toEntity(id: Long, model: com.example.inboxzero.data.model.InboxMessage): MessageEntity {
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
                senderName = model.senderName
            )
        )
    }
}
