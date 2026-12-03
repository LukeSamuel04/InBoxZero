package com.example.inboxzero.core.notificationlistening.parser

import android.app.Notification
import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.repository.MessageRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 基于 vivo V2443BA 真机捕获的全量真实邮件报文 (#822~#831, #1141, #1154~#1158)
 * 及 163网易/Gmail/iOS 跨客户端引用模板回归测试集
 */
class EmailParserTest {

    private val emailParser = EmailParser()

    @Test
    fun parserFactory_routesMainstreamDomesticAndInternationalEmailClients() {
        assertTrue(ParserFactory.getParser("com.microsoft.office.outlook") is EmailParser)
        assertTrue(ParserFactory.getParser("com.tencent.androidqqmail") is EmailParser)
        assertTrue(ParserFactory.getParser("com.google.android.gm") is EmailParser)
        assertTrue(ParserFactory.getParser("com.netease.mobimail") is EmailParser)
        assertTrue(ParserFactory.getParser("com.vivo.email") is EmailParser)
    }

    @Test
    fun transientNonMailNoise_dropsOutlookDbOptimize822AndQqMailSent829WhileKeepingSendFailures() {
        val outlookDbOptimize = emailParser.parseFields(
            systemKey = "0|com.microsoft.office.outlook|3|HxCore|10243",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_243_162_796L,
            sbnTag = "HxCore",
            channelId = "v2.info",
            flags = Notification.FLAG_LOCAL_ONLY or Notification.FLAG_AUTO_CANCEL,
            hasContentIntent = false,
            rawTitle = "Outlook",
            primaryText = "正在优化数据库...",
            bigText = "",
            subText = null
        )
        assertTrue(outlookDbOptimize.content.isBlank())

        val qqMailSent = emailParser.parseFields(
            systemKey = "0|com.tencent.androidqqmail|12041680|null|10224",
            packageName = "com.tencent.androidqqmail",
            postTime = 1_796_252_026_306L,
            channelId = "SEND_MAIL",
            rawTitle = "邮件发送成功",
            primaryText = "邮件发送成功",
            bigText = ""
        )
        assertTrue(qqMailSent.content.isBlank())

        val sendFailed = emailParser.parseFields(
            systemKey = "0|com.tencent.androidqqmail|12041681|null|10224",
            packageName = "com.tencent.androidqqmail",
            postTime = 1_796_252_030_000L,
            channelId = "SEND_MAIL",
            rawTitle = "邮件发送失败",
            primaryText = "收件人地址无效，邮件发送失败",
            bigText = ""
        )
        assertTrue(sendFailed.content.contains("发送失败"))
    }

    @Test
    fun landlordTenantRealCaptures1156And1158_reversesQuoteStackToChronologicalChatAndStripsUnquotedHeadersAndQqCard() {
        // 真机样本 #1156：房东首封催租邮件（末尾带 QQ邮箱电子名片 "Samuel Luke 3489130766@qq.com"，前有正文落款 "Alex"）
        val mail1156Root = emailParser.parseFields(
            systemKey = "k_1156",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_311_515_505L,
            channelId = "v2.MAIL:account_lezh25@student.bth.se",
            rawTitle = "Samuel Luke",
            primaryText = "房租事宜 • 租客您好，我目前还没有收到您这个月的房租，请问您房租款项已经汇出了吗？ Alex Samuel Luke 3489130766@qq.com",
            bigText = "房租事宜\n租客您好，我目前还没有收到您这个月的房租，请问您房租款项已经汇出了吗？ Alex Samuel Luke 3489130766@qq.com",
            subText = "lezh25@student.bth.se"
        )
        assertEquals(
            "Samuel Luke（发起邮件）：租客您好，我目前还没有收到您这个月的房租，请问您房租款项已经汇出了吗？ Alex",
            mail1156Root.content
        )
        val session1156 = MessageRepository.computeSessionId(mail1156Root)

        // 真机样本 #1158：第 3 封回复邮件（无引号英文 Original From:... To:... Subject:... + QQ邮箱电子名片）
        // 期望翻转成时间正序：先展示我方发出的第 2 封（Letian Zhou 回复 Samuel Luke），再展示最新收到的第 3 封（Samuel Luke 回复 Letian Zhou）！
        val mail1158Reply = emailParser.parseFields(
            systemKey = "k_1158",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_311_656_182L,
            channelId = "v2.MAIL:account_lezh25@student.bth.se",
            rawTitle = "Samuel Luke",
            primaryText = "Re:回复: 房租事宜 • 好的，没问题。 Samuel Luke 3489130766@qq.com Original From:Letian Zhou <lezh25@student.bth.se> Sent Time:Dec 3, 2026 16:26 To:Samuel Luke <3489130766@qq.com> Subject:回复: 房租事宜 房东您好，我的房租款项于一日前已经汇出了，由于是跨境汇款，银行需要几天的资金转",
            bigText = "Re:回复: 房租事宜\n好的，没问题。 Samuel Luke 3489130766@qq.com Original From:Letian Zhou <lezh25@student.bth.se> Sent Time:Dec 3, 2026 16:26 To:Samuel Luke <3489130766@qq.com> Subject:回复: 房租事宜 房东您好，我的房租款项于一日前已经汇出了，由于是跨境汇款，银行需要几天的资金转",
            subText = "lezh25@student.bth.se"
        )
        assertEquals(
            "Letian Zhou（回复 Samuel Luke）：房东您好，我的房租款项于一日前已经汇出了，由于是跨境汇款，银行需要几天的资金转\n" +
                "Samuel Luke（回复 Letian Zhou）：好的，没问题。",
            mail1158Reply.content
        )
        assertFalse(mail1158Reply.content.contains("Original From"))
        assertFalse(mail1158Reply.content.contains("3489130766@qq.com"))
        assertEquals(
            session1156,
            MessageRepository.computeSessionId(mail1158Reply, existingMailChainSessionId = session1156)
        )
    }

    @Test
    fun outlookRealCaptures823To830And1141_cleansBannersFootersAndFlipsChineseQuoteStack() {
        // 真机样本 #823：Fw:Re: 多层转发邮件（在 To: 半途被系统截断，未到达 Subject:） -> 不残留半截信头乱码
        val mail823Forward = emailParser.parseFields(
            systemKey = "k_823",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_243_245_156L,
            channelId = "v2.MAIL:account_lezh25@student.bth.se",
            rawTitle = "Samuel Luke",
            primaryText = "",
            bigText = "Fw:Re: [LukeSamuel04/InBoxZero] QQ and Wechat parsers modified. (PR #14)\n你通常不会收到来自 3489130766@qq.com 的电子邮件。了解为什么这一点很重要 Samuel Luke 3489130766@qq.com Original From:sonarqubecloud[bot] <notifications@github.com> Sent Time:Dec 1, 2026 16:02 To:LukeSamuel04/InBoxZero <InBoxZero@noreply",
            subText = "lezh25@student.bth.se"
        )
        assertFalse(mail823Forward.isMentioned)
        assertTrue(mail823Forward.senderId!!.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX))
        assertEquals(
            "Samuel Luke（转发 sonarqubecloud[bot]）：[主题：[LukeSamuel04/InBoxZero] QQ and Wechat parsers modified. (PR #14)]",
            mail823Forward.content
        )

        // 真机样本 #825：《会议取消》学术邮件
        val mail825Academic = emailParser.parseFields(
            systemKey = "k_825",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_243_816_335L,
            channelId = "v2.MAIL:account_lezh25@student.bth.se",
            rawTitle = "周乐田",
            primaryText = "",
            bigText = "会议取消\n你通常不会收到来自 luke204@163.com 的电子邮件。了解为什么这一点很重要 胡妍教授让我转达你，由于她今天刚刚去看牙齿，并进行了一个小手术，头疼得厉害，因此原定于明天下午两点的论文会议取消了。请你和她沟通会议更新后的具体时间。 Alex",
            subText = "lezh25@student.bth.se"
        )
        assertEquals(AppCategory.WORK.code, mail825Academic.appCategory)
        assertEquals(
            "周乐田（发起邮件）：胡妍教授让我转达你，由于她今天刚刚去看牙齿，并进行了一个小手术，头疼得厉害，因此原定于明天下午两点的论文会议取消了。请你和她沟通会议更新后的具体时间。 Alex",
            mail825Academic.content
        )

        // 真机样本 #830：《回复：安卓开发者大会》（中文 ---原始邮件--- 四字段信头 + 获取Outlook尾巴） -> 翻转为正序两轮对话
        val mail830Reply = emailParser.parseFields(
            systemKey = "k_830",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_252_037_927L,
            channelId = "v2.MAIL:account_lezh25@student.bth.se",
            rawTitle = "Samuel Luke",
            primaryText = "",
            bigText = "回复：安卓开发者大会\n我目前在开发一个安卓app，有空可以和你聊一下。 ---原始邮件--- 发件人: \"Letian Zhou\"<lezh25@student.bth.se> 发送时间: 2026年12月2日(周三) 晚上11:47 收件人: \"Samuel Luke\"<3489130766@qq.com>; 主题: Re: 安卓开发者大会 你对于安卓开发有经验吗，我有些想法，我们一起合作，也许明年可以一起参加。 获取Outlook for Android",
            subText = "lezh25@student.bth.se"
        )
        assertEquals(
            "Letian Zhou（回复 Samuel Luke）：你对于安卓开发有经验吗，我有些想法，我们一起合作，也许明年可以一起参加。\n" +
                "Samuel Luke（回复 Letian Zhou）：我目前在开发一个安卓app，有空可以和你聊一下。",
            mail830Reply.content
        )

        // 真机样本 #1141：Canvas 课程通知自动页脚剥离
        val mail1141Canvas = emailParser.parseFields(
            systemKey = "k_1141",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_307_351_178L,
            channelId = "v2.MAIL:account_lezh25@student.bth.se",
            rawTitle = "PA2559 VT26 lp4 Software Metrics",
            primaryText = "",
            bigText = "About resubmission 2: PA2559 VT26 lp4 Software Metrics\nDear students, FYI: Resubmission opportunity 2 for the assignment and project will be open from 7 December to 11 December. \\Laiq Replies to this email will be posted as a reply to the announcement, which will be seen by everyone in the course.",
            subText = "lezh25@student.bth.se"
        )
        assertFalse(mail1141Canvas.content.contains("Replies to this email will be posted"))
        assertTrue(mail1141Canvas.content.contains("open from 7 December to 11 December"))
    }

    @Test
    fun domestic163NeteaseAndGmailWroteStyles_andMultiTurnDeduplication_produceCleanChronologicalDialogue() {
        // 1. 网易 163 网页/客户端中文引导行 ("在 2026-12-03 16:25:15，... 写道：" + "签名由 网易邮箱大师 定制")
        val neteaseZhReply = emailParser.parseFields(
            systemKey = "n_zh",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_000L,
            rawTitle = "周乐田",
            primaryText = "",
            bigText = "Re: 房租事宜\n款项已收到，感谢配合！ 签名由 网易邮箱大师 定制 在 2026-12-03 16:25:15，\"Letian Zhou\" <lezh25@student.bth.se> 写道： 房东您好，本月房租刚刚已经转过去了，请查收。 发自网易邮箱大师",
            subText = "lezh25@student.bth.se"
        )
        assertEquals(
            "Letian Zhou（回复 周乐田）：房东您好，本月房租刚刚已经转过去了，请查收。\n" +
                "周乐田（回复 Letian Zhou）：款项已收到，感谢配合！",
            neteaseZhReply.content
        )

        // 1b. 网易 163 另一四字段模板 ("---- 回复的原邮件 ---- 发件人：... 发送日期：... 收件人：... 主题：...")
        val neteaseFourField = emailParser.parseFields(
            systemKey = "n_4f",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_500L,
            rawTitle = "周乐田",
            primaryText = "",
            bigText = "回复：房租事宜\n合同附件我也发你了。 ---- 回复的原邮件 ---- 发件人：\"Letian Zhou\" <lezh25@student.bth.se> 发送日期：2026-12-03 16:25:15 收件人：\"周乐田\" <luke204@163.com> 主题：房租事宜 麻烦房东把收据或合同发我一份。",
            subText = "lezh25@student.bth.se"
        )
        assertEquals(
            "Letian Zhou（回复 周乐田）：麻烦房东把收据或合同发我一份。\n" +
                "周乐田（回复 Letian Zhou）：合同附件我也发你了。",
            neteaseFourField.content
        )

        // 2. Gmail 英文无逗号引导行 ("On Thu, Dec 3, 2026 at 4:25 PM Name <email> wrote:") + 163 英文 ("At 2026-... wrote:")
        val gmailNestedReply = emailParser.parseFields(
            systemKey = "g_en",
            packageName = "com.google.android.gm",
            postTime = 2_000L,
            rawTitle = "Samuel Luke",
            primaryText = "Re: 房租事宜",
            bigText = "Re: 房租事宜\n收到，下个月见！ On Thu, Dec 3, 2026 at 4:28 PM Letian Zhou <lezh25@student.bth.se> wrote: 到账了跟我说一声哈 At 2026-12-03 16:25:15, \"Samuel Luke\" <3489130766@qq.com> wrote: 租客您好，我目前还没有收到您这个月的房租",
            subText = "lezh25@student.bth.se"
        )
        // 未去重前，单封三层引用按时间正序排列为 T1 -> T2 -> T3
        assertEquals(
            "Samuel Luke（前序邮件）：租客您好，我目前还没有收到您这个月的房租\n" +
                "Letian Zhou（回复 Samuel Luke）：到账了跟我说一声哈\n" +
                "Samuel Luke（回复 Letian Zhou）：收到，下个月见！",
            gmailNestedReply.content
        )

        // 3. 验证跨轮次去重：当会话中已存有第 1 封 (T1) 时，自动剔除重复引用的 T1，仅保留缺失的中间轮 T2 与最新轮 T3！
        val existingT1 = "Samuel Luke（发起邮件）：租客您好，我目前还没有收到您这个月的房租，请问您房租款项已经汇出了吗？"
        val deduped = EmailParser.deduplicateEmailContentAgainstExisting(
            newFormattedContent = gmailNestedReply.content,
            existingContentsChronological = listOf(existingT1)
        )
        assertEquals(
            "Letian Zhou（回复 Samuel Luke）：到账了跟我说一声哈\n" +
                "Samuel Luke（回复 Letian Zhou）：收到，下个月见！",
            deduped
        )
    }

    @Test
    fun qqMailOfflinePush_andLlmUserPrompt_preserveCleanEmailThreadStructureWithoutDoubleSenderPrefix() {
        val qq1154 = emailParser.parseFields(
            systemKey = "k_1154",
            packageName = "com.tencent.androidqqmail",
            postTime = 1_796_311_007_162L,
            channelId = "VPushChannel_1",
            rawTitle = "周乐田",
            primaryText = "房租事宜",
            bigText = "房租事宜"
        )
        assertEquals("周乐田（发起邮件）：[主题：房租事宜]", qq1154.content)
        val session1154 = MessageRepository.computeSessionId(qq1154)

        val qq1155 = emailParser.parseFields(
            systemKey = "k_1155",
            packageName = "com.tencent.androidqqmail",
            postTime = 1_796_311_426_566L,
            channelId = "VPushChannel_1",
            rawTitle = "周乐田",
            primaryText = "Re:Re:房租事宜",
            bigText = "Re:Re:房租事宜"
        )
        assertEquals("周乐田（回复邮件）：[主题：房租事宜]", qq1155.content)
        assertEquals(
            session1154,
            MessageRepository.computeSessionId(qq1155, existingMailChainSessionId = session1154)
        )

        // 验证喂给大模型的 User Prompt：标为 Email Thread，且不会出现 "Samuel Luke: Letian Zhou（回复...）" 双重发言人前缀
        val client = OpenAiCompatibleClient()
        val msg1 = MessageEntity(
            id = 1L,
            dedupKey = "d1",
            sessionId = "s_mail",
            systemKey = "k1",
            packageName = "com.microsoft.office.outlook",
            appCategory = AppCategory.WORK.code,
            postTime = 1000L,
            title = "Samuel Luke · 房租事宜",
            content = "Samuel Luke（发起邮件）：租客您好，请问房租汇出了吗？",
            attachmentType = 0,
            senderInfo = SenderInfo(
                messageType = 3,
                isMentioned = false,
                groupName = "房租事宜",
                senderName = "Samuel Luke",
                senderId = "${EmailParser.MAIL_ROOT_MARKER_PREFIX}com.microsoft.office.outlook|mail|a@b.com|samuel luke|房租事宜"
            ),
            aiMetadata = AiMetadata(aiProcessStatus = 1)
        )
        val msg2 = MessageEntity(
            id = 2L,
            dedupKey = "d2",
            sessionId = "s_mail",
            systemKey = "k2",
            packageName = "com.microsoft.office.outlook",
            appCategory = AppCategory.WORK.code,
            postTime = 2000L,
            title = "Samuel Luke · 房租事宜",
            content = "Letian Zhou（回复 Samuel Luke）：昨天已经跨境汇出了。\nSamuel Luke（回复 Letian Zhou）：好的，没问题。",
            attachmentType = 0,
            senderInfo = SenderInfo(
                messageType = 3,
                isMentioned = false,
                groupName = "房租事宜",
                senderName = "Samuel Luke",
                senderId = "${EmailParser.MAIL_REPLY_MARKER_PREFIX}com.microsoft.office.outlook|mail|a@b.com|samuel luke|房租事宜"
            ),
            aiMetadata = AiMetadata(aiProcessStatus = 0)
        )
        val prompt = client.buildUserPrompt(
            appDisplayName = "Outlook",
            contextMessages = listOf(msg1, msg2),
            focusTopics = listOf("租房")
        )
        assertTrue(prompt.contains("Type: Email Thread (Subject: 房租事宜)"))
        assertTrue(
            prompt.contains(
                "[CONTEXT] Samuel Luke（发起邮件）：租客您好，请问房租汇出了吗？\n" +
                    "[NEW] Letian Zhou（回复 Samuel Luke）：昨天已经跨境汇出了。\n" +
                    "[NEW] Samuel Luke（回复 Letian Zhou）：好的，没问题。"
            )
        )
        assertFalse(prompt.contains("Samuel Luke: Letian Zhou"))

        // 验证多收件箱隔离不退化
        val schoolReply = emailParser.parseFields(
            systemKey = "m1",
            packageName = "com.microsoft.office.outlook",
            postTime = 3_000_000L,
            rawTitle = "Samuel Luke",
            primaryText = "",
            bigText = "Re: 项目周报\n收到",
            subText = "lezh25@student.bth.se"
        )
        val personalReply = emailParser.parseFields(
            systemKey = "m2",
            packageName = "com.microsoft.office.outlook",
            postTime = 3_005_000L,
            rawTitle = "Samuel Luke",
            primaryText = "",
            bigText = "Re: 项目周报\n收到",
            subText = "personal@outlook.com"
        )
        assertNotEquals(schoolReply.senderId, personalReply.senderId)
        // 两个明确且不同的收件账号绝不可跨账号回退合并
        val crossAccountMatch = EmailParser.resolveMatchingChainSessionId(
            incomingChainKey = personalReply.senderId!!.removePrefix(EmailParser.MAIL_REPLY_MARKER_PREFIX),
            candidatesNewestFirst = listOf("sess_school" to schoolReply.senderId)
        )
        assertEquals(null, crossAccountMatch)

        // 验证跨省电策略切换回退：第 1 封在 App 进程存活时带出 subText="3489130766@qq.com" 与 "[2封] Letian Zhou" 角标，
        // 第 2 封在后台冻结走厂商离线通道 (subText=null -> default_mailbox) 到达，仍能无缝接续同一会话！
        val alivePushRoot = emailParser.parseFields(
            systemKey = "p_alive",
            packageName = "com.tencent.androidqqmail",
            postTime = 4_000_000L,
            channelId = "qqmail_local_channel",
            rawTitle = "[2封] Letian Zhou (2封新邮件)",
            primaryText = "房租事宜\n款项已汇出",
            bigText = "房租事宜\n款项已汇出",
            subText = "3489130766@qq.com"
        )
        assertEquals("Letian Zhou", alivePushRoot.senderName)
        val aliveSessionId = MessageRepository.computeSessionId(alivePushRoot)

        val offlinePushReply = emailParser.parseFields(
            systemKey = "p_offline",
            packageName = "com.tencent.androidqqmail",
            postTime = 4_060_000L,
            channelId = "VPushChannel_1",
            rawTitle = "Letian Zhou",
            primaryText = "Re: 房租事宜",
            bigText = "Re: 房租事宜",
            subText = null
        )
        val matchedFromAliveToOffline = EmailParser.resolveMatchingChainSessionId(
            incomingChainKey = offlinePushReply.senderId!!.removePrefix(EmailParser.MAIL_REPLY_MARKER_PREFIX),
            candidatesNewestFirst = listOf(aliveSessionId to alivePushRoot.senderId)
        )
        assertEquals(aliveSessionId, matchedFromAliveToOffline)

        // 反向验证：第 1 封为厂商离线省电态 (default_mailbox)，第 2 封用户打开 App 后变为带账号本地推送 -> 同样无缝接续！
        val offlineRootSession = "sess_offline_root"
        val offlineRootMarker = "${EmailParser.MAIL_ROOT_MARKER_PREFIX}com.tencent.androidqqmail|mail|default_mailbox|letian zhou|房租事宜"
        val aliveReply = emailParser.parseFields(
            systemKey = "p_alive_reply",
            packageName = "com.tencent.androidqqmail",
            postTime = 4_120_000L,
            channelId = "qqmail_local_channel",
            rawTitle = "Letian Zhou",
            primaryText = "Re: 房租事宜\n收到",
            bigText = "Re: 房租事宜\n收到",
            subText = "3489130766@qq.com"
        )
        val matchedFromOfflineToAlive = EmailParser.resolveMatchingChainSessionId(
            incomingChainKey = aliveReply.senderId!!.removePrefix(EmailParser.MAIL_REPLY_MARKER_PREFIX),
            candidatesNewestFirst = listOf(offlineRootSession to offlineRootMarker)
        )
        assertEquals(offlineRootSession, matchedFromOfflineToAlive)
    }

    @Test
    fun qqMailColdStartResyncStorm1186To1192_marksLocalResyncAndMergesOutOfOrderRootWithoutBreakingNormalStandaloneBills() {
        // 1. VPushChannel_1 真实新推送 -> isLocalResync 必须为 false
        val vpush1179 = emailParser.parseFields(
            systemKey = "k_1179",
            packageName = "com.tencent.androidqqmail",
            postTime = 1_796_326_018_141L,
            channelId = "VPushChannel_1",
            rawTitle = "周乐田",
            primaryText = "房租事宜",
            bigText = "房租事宜",
            hasLocalResyncExtra = false
        )
        assertFalse(vpush1179.isLocalResync)

        // 2. 打开 QQ邮箱冷启动 157ms 风暴 (#1186 MAIL_NORMAL + local=1 与 #1187 NO_SOUND_VIBRATE) -> isLocalResync = true
        val resyncReply1186 = emailParser.parseFields(
            systemKey = "k_1186",
            packageName = "com.tencent.androidqqmail",
            postTime = 1_796_326_972_682L,
            channelId = "MAIL_NORMAL",
            rawTitle = "周乐田 ",
            primaryText = "Re:Re:房租事宜",
            bigText = "",
            hasLocalResyncExtra = true
        )
        assertTrue(resyncReply1186.isLocalResync)
        assertEquals("周乐田", resyncReply1186.senderName)

        val resyncRoot1187 = emailParser.parseFields(
            systemKey = "k_1187",
            packageName = "com.tencent.androidqqmail",
            postTime = 1_796_326_972_706L,
            channelId = "NO_SOUND_VIBRATE",
            rawTitle = "周乐田",
            primaryText = "房租事宜",
            bigText = "",
            hasLocalResyncExtra = false
        )
        assertTrue(resyncRoot1187.isLocalResync)

        // 若首次安装/刚清库尚无历史记录，倒序先到 #1186 (MAIL_REPLY) 建卡后，24ms 后补到的 #1187 (isLocalResync MAIL_ROOT) 应并入同卡绝不裂卡
        val firstResyncCardId = MessageRepository.computeSessionId(resyncReply1186)
        val mergedResyncRootCardId = MessageRepository.computeSessionId(
            model = resyncRoot1187,
            existingMailChainSessionId = firstResyncCardId
        )
        assertEquals(firstResyncCardId, mergedResyncRootCardId)

        // 反向验证：正常实时到达的独立新邮件 (isLocalResync == false)，即使同名也必须独立建卡，绝不误合并！
        val normalBillRoot = emailParser.parseFields(
            systemKey = "bill_2",
            packageName = "com.microsoft.office.outlook",
            postTime = 5_000_000L,
            rawTitle = "招商银行",
            primaryText = "信用卡账单\n12月账单已出",
            bigText = "信用卡账单\n12月账单已出",
            subText = "lezh25@student.bth.se",
            hasLocalResyncExtra = false
        )
        assertNotEquals(
            "sess_old_bill",
            MessageRepository.computeSessionId(normalBillRoot, existingMailChainSessionId = "sess_old_bill")
        )

        // 顺带回归真机 #1185（163 "在...写道：" + Outlook "发件人:..." 混合嵌套截断 + 极端句尾 "发件人: 周乐田 <luke" 截断兜底）
        val mail1185 = emailParser.parseFields(
            systemKey = "k_1185",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_326_732_764L,
            channelId = "v2.MAIL:account_lezh25@student.bth.se",
            rawTitle = "周乐田 ",
            primaryText = "",
            bigText = "Re:回复: 论文会议取消\n不好意思，我已经离开教学楼了，请你打电话 +46 764569333联系她吧！ 在 2026-12-04 03:37:49，\"Letian Zhou\" <lezh25@student.bth.se> 写道： 好的，谢谢转告。请问你能帮我现在问她一下周五她是否有空吗？ 发件人: 周乐田 <luke",
            subText = "lezh25@student.bth.se"
        )
        assertEquals(
            "Letian Zhou（回复 周乐田）：好的，谢谢转告。请问你能帮我现在问她一下周五她是否有空吗？\n" +
                "周乐田（回复 Letian Zhou）：不好意思，我已经离开教学楼了，请你打电话 +46 764569333联系她吧！",
            mail1185.content
        )
    }
}
