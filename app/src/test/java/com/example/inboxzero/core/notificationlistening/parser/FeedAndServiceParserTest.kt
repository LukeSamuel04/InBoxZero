package com.example.inboxzero.core.notificationlistening.parser

import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.rules.RuleEngineEvaluator
import com.example.inboxzero.core.notificationlistening.parser.implementations.DefaultParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.QqParser
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.model.InterceptRule
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.data.repository.RuleRepository
import com.example.inboxzero.ui.screens.settings.rules.RuleManageViewModel
import com.example.inboxzero.ui.theme.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模块 1（单向服务履约轨 vs 推送通知轨双轨聚合、防伪装借贷/标题党提示词、双粒度静默隔离）回归测试集
 */
class FeedAndServiceParserTest {

    private val defaultParser = DefaultParser()
    private val qqParser = QqParser()
    private val aiClient = OpenAiCompatibleClient()

    @Test
    fun bankDualTrack_isolatesRealAccountDebitsFromLowChannelAndLoanCouponPromos() {
        val realDebit = defaultParser.parseFields(
            systemKey = "k_ccb_1",
            packageName = "com.chinamworld.main",
            postTime = 1_796_100_000_000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.213603pnc",
            rawTitle = "动账提醒",
            rawBody = "您尾号3394的储蓄账户12月3日10时51分支出人民币23.20元。点击查看>>"
        )
        val promoPush = defaultParser.parseFields(
            systemKey = "k_ccb_2",
            packageName = "com.chinamworld.main",
            postTime = 1_796_100_010_000L,
            channelId = "com.hihonor.android.pushagent.LOW.240303pnc",
            rawTitle = "话费充值福利",
            rawBody = "龙积分充话费，充1笔至高可抵5元！"
        )

        assertEquals("中国建设银行 · 动账提醒", realDebit.senderName)
        assertEquals(FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER, realDebit.senderId)
        assertEquals("您尾号3394的储蓄账户12月3日10时51分支出人民币23.20元。", realDebit.content)
        assertEquals(AppCategory.SERVICE.code, realDebit.appCategory)

        assertEquals("中国建设银行的推送通知", promoPush.senderName)
        assertEquals(FeedAndServiceParser.FEED_PUSH_OS_LOW_MARKER, promoPush.senderId)
        assertEquals("【话费充值福利】龙积分充话费，充1笔至高可抵5元！", promoPush.content)
        assertEquals(AppCategory.FEED.code, promoPush.appCategory)
        assertNotEquals(
            MessageRepository.computeSessionId(realDebit),
            MessageRepository.computeSessionId(promoPush)
        )

        // 同通道同名标题（如招商银行 NORMAL 通道）下，真实信用卡消费与“闪电贷利率券”广告严格分轨隔离
        val cmbRealSpend = defaultParser.parseFields(
            systemKey = "k_cmb_spend",
            packageName = "cmb.pb",
            postTime = 1_796_100_100_000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.757603pnc",
            rawTitle = "招商银行",
            rawBody = "信用卡通知：您尾号0465的招行信用卡消费228.61瑞典克朗。"
        )
        val cmbLoanCouponAd = defaultParser.parseFields(
            systemKey = "k_cmb_ad",
            packageName = "cmb.pb",
            postTime = 1_796_100_200_000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.757603pnc",
            rawTitle = "招商银行",
            rawBody = "您的奖品“3%闪电贷利率券（3次券）”已发放，请及时查看。"
        )

        assertEquals("招商银行", cmbRealSpend.senderName)
        assertTrue(FeedAndServiceParser.isNonCollapsibleLedgerNotice(cmbRealSpend.content))
        assertEquals("招商银行的推送通知", cmbLoanCouponAd.senderName)
        assertFalse(FeedAndServiceParser.isNonCollapsibleLedgerNotice(cmbLoanCouponAd.content))
        assertNotEquals(
            MessageRepository.computeSessionId(cmbRealSpend),
            MessageRepository.computeSessionId(cmbLoanCouponAd)
        )
    }

    @Test
    fun mobilityApps_unifyAllRideStagesAndCommuteAlertsWhileIsolatingFakeSalaryClickbait() {
        val rideStages = listOf(
            Triple("COMMON_CHANNEL_ID", "司机已接单", "白色 广汽埃安 车牌 浙GAF7910 司机正在全力赶来"),
            Triple("COMMON_CHANNEL_ID", "司机即将到达提醒", "司机将在2分钟内到达，请提前做好出发准备"),
            Triple("COMMON_CHANNEL_ID", "司机已到达", "白色 广汽埃安 浙GAF7910 司机已到达"),
            Triple("COMMON_CHANNEL_ID", "风韵出行特选已完成本次服务", "下车请带好随身物品，本次行程共8.03元"),
            Triple("COMMON_CHANNEL_ID", "账单待确认", "你有一笔待支付订单，如有疑问请点击查看"),
            Triple("com.hihonor.android.pushagent.LOW.449203pnc", "支付成功", "已支付8.03元行程费，点击查看账单")
        )

        val rideSessionIds = rideStages.mapIndexed { idx, (ch, title, body) ->
            val msg = defaultParser.parseFields(
                systemKey = "k_ride_$idx",
                packageName = "com.autonavi.minimap",
                postTime = 1_796_110_000_000L + idx * 60_000L,
                channelId = ch,
                rawTitle = title,
                rawBody = body
            )
            assertEquals("高德地图 · 打车出行", msg.senderName)
            assertEquals(AppCategory.SERVICE.code, msg.appCategory)
            assertTrue(msg.content.startsWith("【$title】"))
            MessageRepository.computeSessionId(msg)
        }.toSet()

        assertEquals(setOf("com.autonavi.minimap|direct|高德地图 · 打车出行"), rideSessionIds)

        val fakeSalaryClickbait = defaultParser.parseFields(
            systemKey = "k_amap_bait",
            packageName = "com.autonavi.minimap",
            postTime = 1_796_120_000_000L,
            channelId = "com.hihonor.android.pushagent.LOW.449203pnc",
            rawTitle = "工资提醒（2027）",
            rawBody = "【通知】如您在2027年1月1日、1月2日上班，工资将增加…"
        )
        assertEquals("高德地图的推送通知", fakeSalaryClickbait.senderName)
        assertEquals(FeedAndServiceParser.FEED_PUSH_OS_LOW_MARKER, fakeSalaryClickbait.senderId)

        val commuteMorning = defaultParser.parseFields(
            systemKey = "k_commute_1",
            packageName = "com.baidu.BaiduMap",
            postTime = 1_796_130_000_000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.382503pnc",
            rawTitle = "去公司路况良好，放心出行！",
            rawBody = "预计27分钟抵达，点击查看路线>>"
        )
        val commuteEvening = defaultParser.parseFields(
            systemKey = "k_commute_2",
            packageName = "com.baidu.BaiduMap",
            postTime = 1_796_160_000_000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.382503pnc",
            rawTitle = "回家途经秋石高架路，有拥堵！",
            rawBody = "比往常多9分钟，查看实时路线>>"
        )
        assertEquals("百度地图 · 通勤路况", commuteMorning.senderName)
        assertEquals("百度地图 · 通勤路况", commuteEvening.senderName)
    }

    @Test
    fun browserStockWalletAndQqFeeds_collapseIntoSinglePushTrackAndCleanRedundantText() {
        // 1. 浏览器：标题正文完全重复 + 纯“详情>>”空尾巴 + 伪装农行余额认领
        val dupHeadline = defaultParser.parseFields(
            systemKey = "k_b1",
            packageName = "com.honor.browser",
            postTime = 1000L,
            channelId = "msg_center_channel_transmitted_notify",
            rawTitle = "黄海出大事了！解放军猛烈开炮84小时",
            rawBody = "黄海出大事了！解放军猛烈开炮84小时"
        )
        val emptyDetailTail = defaultParser.parseFields(
            systemKey = "k_b2",
            packageName = "com.honor.browser",
            postTime = 2000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.449103pnc",
            rawTitle = "贵州省原省长王朝文同志逝世",
            rawBody = "详情>>"
        )
        assertEquals("浏览器的推送通知", dupHeadline.senderName)
        assertEquals("黄海出大事了！解放军猛烈开炮84小时", dupHeadline.content)
        assertEquals("浏览器的推送通知", emptyDetailTail.senderName)
        assertEquals("贵州省原省长王朝文同志逝世", emptyDetailTail.content)

        // 2. 证券软件：行情评论栏目进“小方的推送通知”，锁屏“敏感数据已隐藏”保留在服务轨受保护
        val stockColumn = defaultParser.parseFields(
            systemKey = "k_xf1",
            packageName = "com.foundersc.app.xf",
            postTime = 3000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.152703pnc",
            rawTitle = "市场解读",
            rawBody = "临近上午收盘，A股直线拉升，商业航天领域催化不断。查看详情>>"
        )
        val maskedXf = defaultParser.parseFields(
            systemKey = "k_xf_mask",
            packageName = "com.foundersc.app.xf",
            postTime = 4000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.152703pnc",
            rawTitle = "小方",
            rawBody = "敏感数据已隐藏"
        )
        assertEquals("小方的推送通知", stockColumn.senderName)
        assertEquals("【市场解读】临近上午收盘，A股直线拉升，商业航天领域催化不断。", stockColumn.content)
        assertEquals("小方", maskedXf.senderName)
        assertEquals(FeedAndServiceParser.SERVICE_FULFILLMENT_MARKER, maskedXf.senderId)

        // 3. 钱包伪装备用金入账广告（含华为/荣耀低优通道与普通通道）全部打入推送轨
        val disguisedReserveLoan = defaultParser.parseFields(
            systemKey = "k_wallet_loan",
            packageName = "com.hihonor.wallet",
            postTime = 5000L,
            channelId = "com.hihonor.android.pushagent.LOW.242203pnc",
            rawTitle = "到账成功",
            rawBody = "您账户于今日15:00到账了1笔约63,700元备用金（具体以审核为准），点击>>"
        )
        assertEquals("荣耀钱包的推送通知", disguisedReserveLoan.senderName)
        assertEquals(FeedAndServiceParser.FEED_PUSH_OS_LOW_MARKER, disguisedReserveLoan.senderId)

        // 4. QQ CHANNEL_ID_OTHER 看点推荐归入单向“QQ的推送通知”而非私聊
        val qqFeed = qqParser.parseFields(
            systemKey = "k_qq_feed",
            packageName = "com.tencent.mobileqq",
            postTime = 6000L,
            channelId = "CHANNEL_ID_OTHER",
            category = null,
            rawTitle = "空友爱看推荐",
            rawBody = "你是谁？WT？",
            tickerText = null
        )
        assertEquals(3, qqFeed.messageType)
        assertEquals("QQ的推送通知", qqFeed.senderName)
        assertEquals("【空友爱看推荐】你是谁？WT？", qqFeed.content)
    }

    @Test
    fun promptBuilder_injectsOsLowChannelSignalAndAntiDisguiseRulesWithoutDataLeakage() {
        val osLowMsg = defaultParser.parseFields(
            systemKey = "k_low",
            packageName = "com.hihonor.wallet",
            postTime = 1_796_200_000_000L,
            channelId = "com.hihonor.android.pushagent.LOW.242203pnc",
            rawTitle = "到账成功",
            rawBody = "您账户于今日15:00到账了1笔约63,700元备用金（具体以审核为准）"
        )
        val normalServiceMsg = defaultParser.parseFields(
            systemKey = "k_norm",
            packageName = "com.chinamworld.main",
            postTime = 1_796_200_000_000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.213603pnc",
            rawTitle = "动账提醒",
            rawBody = "您尾号3394的储蓄账户支出人民币23.20元。"
        )

        val lowPrompt = aiClient.buildUserPrompt(
            appDisplayName = "荣耀钱包",
            contextMessages = listOf(toEntity(1L, osLowMsg))
        )
        val normalPrompt = aiClient.buildUserPrompt(
            appDisplayName = "中国建设银行",
            contextMessages = listOf(toEntity(2L, normalServiceMsg))
        )
        val sysPrompt = aiClient.buildSystemPrompt(
            targetLanguage = AppLanguage.ZH,
            isReplyableChat = false
        )

        assertTrue(lowPrompt.contains("[OS Low-Priority/Promo Push Channel]"))
        assertFalse(normalPrompt.contains("[OS Low-Priority/Promo Push Channel]"))
        assertTrue(sysPrompt.contains("备用金"))
        assertTrue(sysPrompt.contains("以审核为准"))
        assertTrue(sysPrompt.contains("'spamConfidence' >= 0.98"))
    }

    @Test
    fun dualGranularityMute_mutesPushTrackWithoutAffectingServiceTrackAndProtectsImApps() {
        val pushMsg = defaultParser.parseFields(
            systemKey = "k_ccb_push",
            packageName = "com.chinamworld.main",
            postTime = 10_000L,
            channelId = "com.hihonor.android.pushagent.LOW.240303pnc",
            rawTitle = "话费充值福利",
            rawBody = "龙积分充话费，充1笔至高可抵5元！"
        )
        val serviceMsg = defaultParser.parseFields(
            systemKey = "k_ccb_srv",
            packageName = "com.chinamworld.main",
            postTime = 20_000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.213603pnc",
            rawTitle = "动账提醒",
            rawBody = "您尾号3394的储蓄账户支出人民币23.20元。"
        )

        val mutePushOnlyRule = InterceptRule(
            id = 1L,
            actionType = RuleActionType.BLACKLIST,
            targetType = RuleTargetType.SESSION_SOURCE,
            matchValue = "中国建设银行的推送通知",
            displayLabel = "中国建设银行的推送通知",
            scopePackageName = "com.chinamworld.main",
            isEnabled = true
        )

        val pushMatch = RuleEngineEvaluator.matchSessionRules(
            chronologicalMessages = listOf(toEntity(1L, pushMsg)),
            enabledRules = listOf(mutePushOnlyRule)
        )
        val serviceMatch = RuleEngineEvaluator.matchSessionRules(
            chronologicalMessages = listOf(toEntity(2L, serviceMsg)),
            enabledRules = listOf(mutePushOnlyRule)
        )

        assertTrue("Push track should short-circuit when push session is muted", pushMatch.shouldShortCircuitHardBlacklist)
        assertFalse("Real debit service track MUST NOT be affected when muting push track", serviceMatch.shouldShortCircuitHardBlacklist)

        // 验证卡片展开态两个静默按钮的选中态独立解耦
        val appMuteRule = InterceptRule(
            id = 2L,
            actionType = RuleActionType.BLACKLIST,
            targetType = RuleTargetType.APP_PACKAGE,
            matchValue = "com.honor.browser",
            displayLabel = "浏览器",
            isEnabled = true
        )
        val browserSession = InboxSession(
            sessionId = "com.honor.browser|direct|浏览器的推送通知",
            packageName = "com.honor.browser",
            appDisplayName = "浏览器",
            appCategory = AppCategory.FEED,
            latestPostTime = 30_000L,
            messageType = 3,
            senderName = "浏览器的推送通知",
            senderId = FeedAndServiceParser.FEED_PUSH_TRACK_MARKER,
            messages = emptyList()
        )
        assertNull(
            "App-level mute should not falsely light up session-only mute pill",
            RuleRepository.resolveDirectSessionOnlyRuleAction(browserSession, listOf(appMuteRule))
        )
        assertTrue(RuleRepository.isAppPackageBlacklisted("com.honor.browser", listOf(appMuteRule)))

        // 验证核心通讯应用防呆保护与动态发现列表过滤
        assertTrue(FeedAndServiceParser.isProtectedCommunicationPackage("com.tencent.mm"))
        assertTrue(FeedAndServiceParser.isProtectedCommunicationPackage("com.alibaba.android.rimet"))
        assertTrue(FeedAndServiceParser.isProtectedCommunicationPackage("com.hihonor.mms"))
        assertTrue(FeedAndServiceParser.isProtectedCommunicationPackage("com.hihonor.contacts"))
        assertFalse(FeedAndServiceParser.isProtectedCommunicationPackage("com.honor.browser"))
        assertFalse(FeedAndServiceParser.isProtectedCommunicationPackage("com.foundersc.app.xf"))

        val dynamicApps = RuleManageViewModel.buildDynamicAppOptions(
            capturedPackages = listOf("com.honor.browser", "com.foundersc.app.xf", "com.tencent.mm")
        )
        assertEquals("com.honor.browser", dynamicApps[0].packageName)
        assertEquals("浏览器", dynamicApps[0].labelZh)
        assertEquals("com.foundersc.app.xf", dynamicApps[1].packageName)
        assertEquals("小方", dynamicApps[1].labelZh)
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
