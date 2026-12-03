package com.example.inboxzero.core.notificationlistening.parser

import android.app.Notification
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.repository.MessageRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 基于 vivo V2443BA 真机捕获的 8 条真实邮件报文 (#822 ~ #831, Outlook + QQ邮箱) 全量回归测试集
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
        // 真机样本 #822：Outlook "正在优化数据库..." (channelId = v2.info, tag = HxCore) -> 空内容静默丢弃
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

        // 真机样本 #829：QQ邮箱 "邮件发送成功" (channelId = SEND_MAIL) -> 空内容静默丢弃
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

        // 反向保护：若是 "邮件发送失败"，必须保留提醒不可误丢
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
    fun outlookRealCaptures_stripsSafetyBannerAndSignature_retainsShortReplyQuote_andMergesOnlyReplies() {
        // 真机样本 #823：Fw:Re: 多层转发邮件（最外层为 Fw:，应开启独立卡片，绝不与 #824/#830 串台）
        val mail823Forward = emailParser.parseFields(
            systemKey = "k_823",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_243_245_156L,
            channelId = "v2.MAIL:account_lezh25@student.bth.se",
            rawTitle = "Samuel Luke",
            primaryText = "Fw:Re: [LukeSamuel04/InBoxZero] QQ and Wechat parsers modified. (PR #14) • 你通常不会收到来自 3489130766@qq.com 的电子邮件。了解为什么这一点很重要 Samuel Luke 3489130766@qq.com Original From:sonarqubecloud[bot] <notifications@github.com> Sent Time:Dec 1, 2026 16:02 To:LukeSamuel04/InBoxZero <InBoxZero@noreply",
            bigText = "Fw:Re: [LukeSamuel04/InBoxZero] QQ and Wechat parsers modified. (PR #14)\n你通常不会收到来自 3489130766@qq.com 的电子邮件。了解为什么这一点很重要 Samuel Luke 3489130766@qq.com Original From:sonarqubecloud[bot] <notifications@github.com> Sent Time:Dec 1, 2026 16:02 To:LukeSamuel04/InBoxZero <InBoxZero@noreply",
            subText = "lezh25@student.bth.se"
        )
        assertFalse("Email @ address must never trigger @me mention", mail823Forward.isMentioned)
        assertEquals("[LukeSamuel04/InBoxZero] QQ and Wechat parsers modified. (PR #14)", mail823Forward.groupName)
        assertTrue(mail823Forward.senderId!!.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX))
        assertFalse(mail823Forward.content.contains("你通常不会收到来自"))

        // 真机样本 #824：首封单发长邮件《安卓开发者大会》（MAIL_ROOT）
        val mail824Root = emailParser.parseFields(
            systemKey = "k_824",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_796_243_452_306L,
            channelId = "v2.MAIL:account_lezh25@student.bth.se",
            rawTitle = "Samuel Luke",
            primaryText = "安卓开发者大会 • 你通常不会收到来自 3489130766@qq.com 的电子邮件。了解为什么这一点很重要 2026 年 Android 开发者峰会圆满落幕",
            bigText = "安卓开发者大会\n你通常不会收到来自 3489130766@qq.com 的电子邮件。了解为什么这一点很重要 2026 年 Android 开发者峰会圆满落幕 今年，我们推出了许多新工具，帮助您更智能、更快速地构建应用。",
            subText = "lezh25@student.bth.se"
        )
        assertFalse(mail824Root.isMentioned)
        assertEquals("安卓开发者大会", mail824Root.groupName)
        assertEquals("Samuel Luke", mail824Root.senderName)
        assertEquals("Samuel Luke · 安卓开发者大会", mail824Root.title)
        assertFalse(mail824Root.content.contains("你通常不会收到来自"))
        assertTrue(mail824Root.content.contains("2026 年 Android 开发者峰会圆满落幕"))
        val session823 = MessageRepository.computeSessionId(mail823Forward)
        val session824 = MessageRepository.computeSessionId(mail824Root)
        assertNotEquals("Different subjects from same sender must NOT share sessionId", session823, session824)

        // 真机样本 #825：重要学术邮件《会议取消》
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
        assertFalse(mail825Academic.isMentioned)
        assertEquals(AppCategory.WORK.code, mail825Academic.appCategory)
        assertEquals("周乐田 · 会议取消", mail825Academic.title)
        assertEquals(
            "【会议取消】胡妍教授让我转达你，由于她今天刚刚去看牙齿，并进行了一个小手术，头疼得厉害，因此原定于明天下午两点的论文会议取消了。请你和她沟通会议更新后的具体时间。 Alex",
            mail825Academic.content
        )

        // 真机样本 #830：《回复：安卓开发者大会》（短回复 + ---原始邮件--- 引用 + 获取Outlook尾巴）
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
        assertTrue(mail830Reply.senderId!!.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX))
        assertFalse(mail830Reply.content.contains("获取Outlook"))
        assertTrue(mail830Reply.content.contains("我目前在开发一个安卓app，有空可以和你聊一下。"))
        assertTrue(
            "Short reply should retain cleaned original quote to preserve outgoing context, got: ${mail830Reply.content}",
            mail830Reply.content.contains("[前文: 你对于安卓开发有经验吗，我有些想法，我们一起合作，也许明年可以一起参加。]")
        )

        // 验证回复链聚合：#830 命中已存在的 #824 活跃卡片 sessionId 并精准合并
        val session830Merged = MessageRepository.computeSessionId(
            model = mail830Reply,
            existingMailChainSessionId = session824
        )
        assertEquals(session824, session830Merged)
    }

    @Test
    fun qqMailOfflinePush_peelsNestedMixedLanguageReplyPrefixes_andIsolatesNonReplyDuplicatesAndDifferentAccounts() {
        // 真机样本 #828：QQ邮箱单层 "Re: 安卓开发者大会"
        val qq828 = emailParser.parseFields(
            systemKey = "k_828",
            packageName = "com.tencent.androidqqmail",
            postTime = 1_796_251_626_052L,
            channelId = "VPushChannel_1",
            rawTitle = "Letian Zhou",
            primaryText = "Re: 安卓开发者大会",
            bigText = "Re: 安卓开发者大会"
        )
        assertEquals(AppCategory.WORK.code, qq828.appCategory)
        assertEquals("安卓开发者大会", qq828.groupName)
        assertEquals("Letian Zhou", qq828.senderName)
        assertEquals("[回复邮件] 主题：安卓开发者大会", qq828.content)
        val session828 = MessageRepository.computeSessionId(qq828, existingMailChainSessionId = null)

        // 真机样本 #831：QQ邮箱双层中英混合 "Re: 回复：安卓开发者大会" -> 剥离后与 #828 链键完全一致并合入同一卡片
        val qq831 = emailParser.parseFields(
            systemKey = "k_831",
            packageName = "com.tencent.androidqqmail",
            postTime = 1_796_252_113_632L,
            channelId = "VPushChannel_1",
            rawTitle = "Letian Zhou",
            primaryText = "Re: 回复：安卓开发者大会",
            bigText = "Re: 回复：安卓开发者大会"
        )
        assertEquals(qq828.senderId, qq831.senderId)
        val session831 = MessageRepository.computeSessionId(qq831, existingMailChainSessionId = session828)
        assertEquals(session828, session831)

        // 边界 1：同一人连续发两封【同名但都不是回复】的独立新邮件（如两次独立《月度账单》） -> 绝不合并！
        val standaloneBill1 = emailParser.parseFields(
            systemKey = "b1",
            packageName = "com.microsoft.office.outlook",
            postTime = 1_000_000L,
            rawTitle = "招商银行",
            primaryText = "信用卡电子账单\n11月账单已出",
            bigText = "信用卡电子账单\n11月账单已出",
            subText = "lezh25@student.bth.se"
        )
        val standaloneBill2 = emailParser.parseFields(
            systemKey = "b2",
            packageName = "com.microsoft.office.outlook",
            postTime = 2_000_000L,
            rawTitle = "招商银行",
            primaryText = "信用卡电子账单\n12月账单已出",
            bigText = "信用卡电子账单\n12月账单已出",
            subText = "lezh25@student.bth.se"
        )
        assertNotEquals(
            MessageRepository.computeSessionId(standaloneBill1),
            MessageRepository.computeSessionId(standaloneBill2)
        )

        // 边界 2：Outlook 绑定多个收件邮箱时，同一发件人+同一主题发往不同收件箱 -> 链键严格物理隔离！
        val schoolAccountReply = emailParser.parseFields(
            systemKey = "m1",
            packageName = "com.microsoft.office.outlook",
            postTime = 3_000_000L,
            rawTitle = "Samuel Luke",
            primaryText = "",
            bigText = "Re: 项目周报\n收到",
            subText = "lezh25@student.bth.se"
        )
        val personalAccountReply = emailParser.parseFields(
            systemKey = "m2",
            packageName = "com.microsoft.office.outlook",
            postTime = 3_005_000L,
            rawTitle = "Samuel Luke",
            primaryText = "",
            bigText = "Re: 项目周报\n收到",
            subText = "personal@outlook.com"
        )
        assertNotEquals(schoolAccountReply.senderId, personalAccountReply.senderId)
    }
}
