package com.example.inboxzero.core.notificationlistening.parser

import com.example.inboxzero.core.notificationlistening.parser.implementations.DingTalkParser
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.repository.MessageRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DingTalkParserTest {

    private val parser = DingTalkParser()

    @Test
    fun parserFactory_routesDingTalkPackageToDingTalkParser() {
        val resolved = ParserFactory.getParser("com.alibaba.android.rimet")
        assertTrue(resolved is DingTalkParser)
        assertTrue(ParserFactory.getParser("com.alibaba.android.rimet.aliding") is DingTalkParser)
    }

    @Test
    fun departmentGroups_handleFullAndHalfWidthColonsUnreadBadgesAndAtAll() {
        // 样本 #41：全角冒号群聊
        val m41 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|54|6|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796195592193L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "工会商讨组",
            rawBody = "朱嘉：快来参加我发起的群接龙，今年体检做过#胃肠镜#的领导、同事于下方接龙！",
            tickerText = "工会商讨组"
        )
        assertEquals(2, m41.messageType)
        assertEquals(AppCategory.WORK.code, m41.appCategory)
        assertEquals("工会商讨组", m41.groupName)
        assertEquals("朱嘉", m41.senderName)
        assertEquals("快来参加我发起的群接龙，今年体检做过#胃肠镜#的领导、同事于下方接龙！", m41.content)
        assertEquals("com.alibaba.android.rimet|group|工会商讨组", MessageRepository.computeSessionId(m41))

        // 样本 #64：本地 dt_msg1 通道携带 [5条] 未读前缀 + 全角冒号
        val m64 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|50001|null|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796200597312L,
            channelId = "dt_msg1",
            rawTitle = "工会商讨组",
            rawBody = "[5条]林莹：17429",
            tickerText = "[5条]林莹：17429"
        )
        assertEquals(2, m64.messageType)
        assertEquals("工会商讨组", m64.groupName)
        assertEquals("林莹", m64.senderName)
        assertEquals("17429", m64.content)
        assertTrue(m64.isLocalResync)

        // 样本 #180：前导 [@所有人] 紧贴发言人姓名 + 正文含 @杜老师
        val m180 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|54|6|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796261558855L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "技术部",
            rawBody = "[@所有人]程宇旸: @杜老师让问下 明天下午谁想去大华参观 群里报名 请尽快反馈@所有人 ",
            tickerText = "技术部"
        )
        assertEquals(2, m180.messageType)
        assertEquals("技术部", m180.groupName)
        assertEquals("程宇旸", m180.senderName)
        assertFalse(m180.isMentioned)
        assertEquals("@杜老师让问下 明天下午谁想去大华参观 群里报名 请尽快反馈@所有人", m180.content)
    }

    @Test
    fun multilineGroupAndSecondColon_preserveParagraphsAndAvoidDoubleMediaTag() {
        // 样本 #149：正文内含第二个全角冒号 + [图片]
        val m149 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|56|8|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796256989000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "开奖值班群",
            rawBody = "陈桂玲: 执行总监有调整：[图片]\n",
            tickerText = "开奖值班群"
        )
        assertEquals(2, m149.messageType)
        assertEquals("开奖值班群", m149.groupName)
        assertEquals("陈桂玲", m149.senderName)
        assertEquals("执行总监有调整：[图片]", m149.content)
        assertEquals(0, m149.attachmentType)

        // 样本 #290：多段带换行的 @所有人 长通知
        val rawMultiline = "[@所有人]许立新: @所有人 各位同事，接总局中心通知，以下两项工作请在近期完成。\n1.开展各业务风险领域检查。\n[图片]\n\n2.提交年度报告。"
        val m290 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|49|1|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796286084000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "风险防控工作群",
            rawBody = rawMultiline,
            tickerText = "风险防控工作群"
        )
        assertEquals(2, m290.messageType)
        assertEquals("许立新", m290.senderName)
        assertFalse(m290.isMentioned)
        assertTrue(m290.content.contains("\n1.开展各业务风险领域检查。\n[图片]\n\n2.提交年度报告。"))
    }

    @Test
    fun colonFreeGroupAndPrivateMediaActions_extractSpeakerAndAttachmentTypes() {
        // 样本 #291：无冒号群发文件动作句式
        val m291 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|49|1|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796286096790L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "风险防控工作群",
            rawBody = "许立新在群组里发了一个文件",
            tickerText = "风险防控工作群"
        )
        assertEquals(2, m291.messageType)
        assertEquals("风险防控工作群", m291.groupName)
        assertEquals("许立新", m291.senderName)
        assertEquals(3, m291.attachmentType)
        assertTrue(m291.content.startsWith("[文件]"))

        // 样本 #7：单聊发视频动作句式
        val m7 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|48|0|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796184730240L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "洪欢腾",
            rawBody = "洪欢腾给你发来一个视频",
            tickerText = "洪欢腾"
        )
        assertEquals(1, m7.messageType)
        assertNull(m7.groupName)
        assertEquals("洪欢腾", m7.senderName)
        assertEquals(4, m7.attachmentType)
        assertEquals("[视频] 发来一个视频", m7.content)

        // 样本 #253 + #254：单聊模糊占位符与紧随其后的 [审批] 卡片
        val m253 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|50|2|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796281712595L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "闵霞",
            rawBody = "闵霞给你发来一条消息",
            tickerText = "闵霞"
        )
        assertEquals(1, m253.messageType)
        assertEquals(DingTalkParser.DINGTALK_PRIVATE_PLACEHOLDER_MARKER, m253.senderId)

        val m254 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|50|2|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796281712800L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "闵霞",
            rawBody = "[审批]周为民提交的合同会签单",
            tickerText = "闵霞"
        )
        assertEquals(1, m254.messageType)
        assertEquals("闵霞", m254.senderName)
        assertEquals("[审批]周为民提交的合同会签单", m254.content)
        assertEquals(DingTalkParser.DINGTALK_CONFIRMED_PRIVATE_MARKER, m254.senderId)
    }

    @Test
    fun privateColleagueWithColonFieldLabels_neverMisclassifiedAsGroup() {
        val mPrivateForm = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|53|5|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796184708537L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "沈希杭",
            rawBody = "会议地点：3楼 307房",
            tickerText = "沈希杭"
        )
        assertEquals(1, mPrivateForm.messageType)
        assertNull(mPrivateForm.groupName)
        assertEquals("沈希杭", mPrivateForm.senderName)
        assertEquals("会议地点：3楼 307房", mPrivateForm.content)
    }

    @Test
    fun workNoticesAndApprovalAssistants_aggregateCleanlyAndFormatCounters() {
        // 样本 #31：企业工作通知
        val m31 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|51|3|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796194736460L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "工作通知:浙江省体育彩票管理中心",
            rawBody = "[审批]闵霞提交的公检法调取数据台账",
            tickerText = "工作通知:浙江省体育彩票管理中心"
        )
        assertEquals(3, m31.messageType)
        assertEquals(AppCategory.WORK.code, m31.appCategory)
        assertEquals("工作通知 · 浙江省体育彩票管理中心", m31.senderName)
        assertEquals("[审批]闵霞提交的公检法调取数据台账", m31.content)
        assertTrue(m31.senderId!!.startsWith(DingTalkParser.DINGTALK_OA_APPROVAL_MARKER))

        // 样本 #219 (离线泛化标题 "钉钉") 与 #231 (本地 "企业审批统计已生成") 及 #288 ("OA审批助手") 归一为同一频道
        val m219 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|1569|12|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796268558650L,
            channelId = "com.hihonor.android.pushagent.LOW.674603pnc",
            rawTitle = "钉钉",
            rawBody = "Hi，周为民，11.26-12.02 审批统计已生成，请查收",
            tickerText = "钉钉"
        )
        val m231 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|1960|null|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796271246807L,
            channelId = "dt_msg1",
            rawTitle = "企业审批统计已生成",
            rawBody = "Hi，周为民，11.26-12.02 审批统计已生成，请查收",
            tickerText = "Hi，周为民，11.26-12.02 审批统计已生成，请查收"
        )
        val m288 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|50008|null|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796285872000L,
            channelId = "dt_msg1",
            rawTitle = "OA审批助手",
            rawBody = "[3条]今日待处理审批单",
            tickerText = "[3条]今日待处理审批单"
        )
        assertEquals("钉钉 · 审批助手", m219.senderName)
        assertEquals("钉钉 · 审批助手", m231.senderName)
        assertEquals("钉钉 · 审批助手", m288.senderName)
        assertEquals("今日待处理审批单", m288.content)
        assertEquals(MessageRepository.computeSessionId(m219), MessageRepository.computeSessionId(m231))

        // 验证同审批单流转计数格式化辅助函数（议题 2.4 选项 A）
        val base = "[审批]韩云儿提交的补偿票申请"
        val step2 = DingTalkParser.formatApprovalFlowUpdatedContent(base, 2)
        assertEquals("[审批]韩云儿提交的补偿票申请 (×2次流转更新)", step2)
        assertEquals(2, DingTalkParser.extractApprovalFlowCount(step2))
        assertEquals(base, DingTalkParser.normalizeBaseApprovalContent(step2))
    }

    @Test
    fun marketingPluginsBroadcastBotsAndLockscreenMask_routeAccurately() {
        // 样本 #304：钉钉运动带 "💔TA说："，绝不误拆为群聊
        val m304 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|50011|null|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796297734000L,
            channelId = "dt_msg1",
            rawTitle = "钉钉运动",
            rawBody = "[17条]💔TA说：再不来，就要把心碎给你看",
            tickerText = "[17条]💔TA说：再不来，就要把心碎给你看"
        )
        assertEquals(3, m304.messageType)
        assertEquals(AppCategory.FEED.code, m304.appCategory)
        assertNull(m304.groupName)
        assertEquals("钉钉运动", m304.senderName)
        assertEquals("💔TA说：再不来，就要把心碎给你看", m304.content)
        assertFalse(m304.isMentioned)

        // 样本 #32：播报类频道仅剥除结构冗余前缀并标为系统服务通知 (messageType=3)，保持钉钉中立 WORK 分类（零业务词硬编码）
        val m32 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|56|8|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796194773000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "开奖公告",
            rawBody = "开奖公告讯息: 【浙江体彩】胜负游戏第26175期，开奖号码：3 3 0",
            tickerText = "开奖公告"
        )
        assertEquals(3, m32.messageType)
        assertEquals(AppCategory.WORK.code, m32.appCategory)
        assertEquals("开奖公告", m32.senderName)
        assertEquals("【浙江体彩】胜负游戏第26175期，开奖号码：3 3 0", m32.content)

        // 样本 #95：锁屏隐私遮罩从 tickerText 还原回 "开奖公告" 会话
        val m95 = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|56|8|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796210973054L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "钉钉",
            rawBody = "敏感数据已隐藏",
            tickerText = "开奖公告"
        )
        assertEquals(3, m95.messageType)
        assertEquals("开奖公告", m95.senderName)
        assertEquals("[锁屏已隐藏详情]", m95.content)
        assertEquals(MessageRepository.computeSessionId(m32), MessageRepository.computeSessionId(m95))
    }

    @Test
    fun dingAlertTag_preservesBadgeWhenNotInBodyAndSetsMentioned() {
        val dingMsg = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|54|6|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796300000000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "技术部",
            rawBody = "[DING]程宇旸：服务器负载告警，请立即查看",
            tickerText = "技术部"
        )
        assertEquals(2, dingMsg.messageType)
        assertEquals("技术部", dingMsg.groupName)
        assertEquals("程宇旸", dingMsg.senderName)
        assertTrue(dingMsg.isMentioned)
        assertEquals("[DING] 服务器负载告警，请立即查看", dingMsg.content)
    }

    @Test
    fun ambiguousTitleWithoutOrgCue_emitsCandidateMarkerForRepositoryStateMachine() {
        // 标题不含 "群/组/部/管理/中心" 等显式词根且首行带 "人名: 内容"：输出 DT_GROUP_CANDIDATE 供 Repository 核查历史单聊表
        val candidate = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|54|6|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796300100000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "周末球局",
            rawBody = "王磊：今晚八点老地方集合",
            tickerText = "周末球局"
        )
        assertEquals(2, candidate.messageType)
        assertEquals("周末球局", candidate.groupName)
        assertEquals("王磊", candidate.senderName)
        assertTrue(candidate.senderId!!.startsWith(DingTalkParser.DINGTALK_CANDIDATE_GROUP_MARKER))

        // 含“会”字的同事姓名（如“王会”）发来非黑名单冒号句时，同样输出 DT_GROUP_CANDIDATE，交由历史单聊状态机保护
        val colleagueNamedWangHui = parser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|53|5|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1796300200000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "王会",
            rawBody = "甲方案：明天上午汇报",
            tickerText = "王会"
        )
        assertTrue(colleagueNamedWangHui.senderId!!.startsWith(DingTalkParser.DINGTALK_CANDIDATE_GROUP_MARKER))
        assertTrue(DingTalkParser.hasExplicitGroupTitleCue("后勤组"))
        assertTrue(DingTalkParser.hasExplicitGroupTitleCue("技术部"))
        assertTrue(DingTalkParser.hasExplicitGroupTitleCue("研发管理中心"))
        assertFalse(DingTalkParser.hasExplicitGroupTitleCue("浙江体彩技术管理"))
        assertFalse(DingTalkParser.hasExplicitGroupTitleCue("王会"))
    }
}
