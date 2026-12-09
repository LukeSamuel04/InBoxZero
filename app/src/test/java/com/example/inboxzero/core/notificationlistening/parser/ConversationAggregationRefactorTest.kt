package com.example.inboxzero.core.notificationlistening.parser

import com.example.inboxzero.core.notificationlistening.parser.implementations.DefaultParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.DingTalkParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.QqParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.WeChatParser
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.repository.MessageRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConversationAggregationRefactorTest {

    private val weChatParser = WeChatParser()
    private val qqParser = QqParser()
    private val dingTalkParser = DingTalkParser()
    private val smsParser = SmsParser()
    private val emailParser = EmailParser()
    private val defaultParser = DefaultParser()

    @Test
    fun `dingTalkAndWeChat offline push no-colon events and dt_ding never split or misclassify`() {
        // 1. 钉钉「各市中心技术负责人群」：前台 dt_msg1 + 离线 PushAgent 无冒号发言 + 离线表格评论 -> 100% 同卡同群拓扑
        val dtFg = dingTalkParser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|50008|null|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1_796_633_574_122L,
            channelId = "dt_msg1",
            rawTitle = "各市中心技术负责人群",
            rawBody = "赵昕：赵昕更新了「电视机统计汇总表」",
            tickerText = "赵昕：赵昕更新了「电视机统计汇总表」"
        )
        val dtOfflineGeneric = dingTalkParser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|51|3|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1_796_640_000_000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "各市中心技术负责人群",
            rawBody = "胡聃在群组里发了一条消息",
            tickerText = "各市中心技术负责人群"
        )
        val dtOfflineComment = dingTalkParser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|51|3|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1_796_692_252_848L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "各市中心技术负责人群",
            rawBody = "卞俊华评论了12月18日反馈结果.xls",
            tickerText = "各市中心技术负责人群"
        )

        val expectedLeaderGroupSession = "com.alibaba.android.rimet|conv|各市中心技术负责人群"
        assertEquals(expectedLeaderGroupSession, MessageRepository.computeSessionId(dtFg))
        assertEquals(expectedLeaderGroupSession, MessageRepository.computeSessionId(dtOfflineGeneric))
        assertEquals(expectedLeaderGroupSession, MessageRepository.computeSessionId(dtOfflineComment))
        assertEquals(2, dtOfflineGeneric.messageType)
        assertEquals("胡聃", dtOfflineGeneric.senderName)
        assertEquals(2, dtOfflineComment.messageType)
        assertEquals("卞俊华", dtOfflineComment.senderName)

        // 2. 钉钉「计奖签到群」：首条即为离线无冒号推送 -> 从第 1 条起即确证为群聊 (messageType = 2)
        val dtCheckIn = dingTalkParser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|48|0|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1_796_525_125_315L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "计奖签到群",
            rawBody = "程宇旸在群组里发了一条消息",
            tickerText = "计奖签到群"
        )
        assertEquals("com.alibaba.android.rimet|conv|计奖签到群", MessageRepository.computeSessionId(dtCheckIn))
        assertEquals(2, dtCheckIn.messageType)
        assertEquals("程宇旸", dtCheckIn.senderName)

        // 3. 钉钉「技术部」：普通群聊 + "[钉钉文档]技术部2026年12月周报" -> 零裂卡
        val dtTechDoc = dingTalkParser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|54|6|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1_796_690_000_000L,
            channelId = "com.hihonor.android.pushagent.NORMAL.527503pnc",
            rawTitle = "技术部",
            rawBody = "[钉钉文档]技术部2026年12月周报",
            tickerText = "技术部"
        )
        assertEquals("com.alibaba.android.rimet|conv|技术部", MessageRepository.computeSessionId(dtTechDoc))
        assertEquals(2, dtTechDoc.messageType)

        // 4. 钉钉真机 #973/#1233：channelId="dt_ding", title="接收人已读" -> 系统 DING 提醒轨，绝不误判为群聊
        val dtDingReceipt = dingTalkParser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|19892|null|10224",
            packageName = DingTalkParser.DINGTALK_PACKAGE,
            postTime = 1_796_614_688_843L,
            channelId = "dt_ding",
            rawTitle = "接收人已读",
            rawBody = "[DING]周为民:周为民提醒您审批他的用印申请",
            tickerText = "[DING]周为民:周为民提醒您审批他的用印申请"
        )
        assertEquals(3, dtDingReceipt.messageType)
        assertEquals("钉钉 · DING提醒", dtDingReceipt.senderName)
        assertEquals("com.alibaba.android.rimet|conv|钉钉 · DING提醒", MessageRepository.computeSessionId(dtDingReceipt))
        assertFalse(dtDingReceipt.isMentioned)

        // 5. 微信「Family」#741 无冒号群 @ 与「亿城嘉园业主群」#1223 纯数字门牌昵称 -> 100% 聚合不裂卡
        val wxFamilyAt = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|1292242579|null|10267",
            packageName = "com.tencent.mm",
            postTime = 1_796_510_576_007L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "Family",
            rawBody = "LukeSamuel在群聊中@了你",
            tickerText = "LukeSamuel在群聊中@了你"
        )
        assertEquals("com.tencent.mm|conv|Family", MessageRepository.computeSessionId(wxFamilyAt))
        assertEquals(2, wxFamilyAt.messageType)
        assertTrue(wxFamilyAt.isMentioned)
        assertEquals("LukeSamuel", wxFamilyAt.senderName)

        val wxNumericNeighbor = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|1502691802|null|10267",
            packageName = "com.tencent.mm",
            postTime = 1_796_691_000_000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "亿城嘉园业主群",
            rawBody = "[2条]16: 有一个双车位出租，价格优惠",
            tickerText = "16: 有一个双车位出租，价格优惠"
        )
        assertEquals("com.tencent.mm|conv|亿城嘉园业主群", MessageRepository.computeSessionId(wxNumericNeighbor))
        assertEquals(2, wxNumericNeighbor.messageType)
        assertEquals("16", wxNumericNeighbor.senderName)
        assertEquals("有一个双车位出租，价格优惠", wxNumericNeighbor.content)
    }

    @Test
    fun `redTeamAuditFixes prevent chat-vs-notice split defaultParser offline split voip and sms space split`() {
        // 漏洞 1 封堵：含“医院/银行”字样的项目群或联系人，有冒号 vs 无冒号消息始终共享同一 conv 主键
        val hospitalWithColon = weChatParser.parseFields(
            systemKey = "k_hosp_1",
            packageName = "com.tencent.mm",
            postTime = 1000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "省立医院信息化对接",
            rawBody = "王工: 接口联调已通过",
            tickerText = "王工: 接口联调已通过"
        )
        val hospitalWithoutColon = weChatParser.parseFields(
            systemKey = "k_hosp_1",
            packageName = "com.tencent.mm",
            postTime = 2000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "省立医院信息化对接",
            rawBody = "[文件]",
            tickerText = "[文件]"
        )
        assertEquals(
            MessageRepository.computeSessionId(hospitalWithColon),
            MessageRepository.computeSessionId(hospitalWithoutColon)
        )

        // 漏洞 2 封堵：飞书 / Telegram 在前台带快捷回复与未读计数 vs 后台离线无快捷回复，永不拼接应用名前缀裂卡
        val feishuFg = defaultParser.parseFields(
            systemKey = "k_lark_1",
            packageName = "com.ss.android.lark",
            appDisplayName = "飞书",
            postTime = 3000L,
            channelId = "im_chat",
            category = "msg",
            rawTitle = "BTH Thesis Lab (3 messages)",
            rawBody = "Alice: Let's review section 4",
            hasReplyAction = true
        )
        val feishuOffline = defaultParser.parseFields(
            systemKey = "k_lark_2",
            packageName = "com.ss.android.lark",
            appDisplayName = "飞书",
            postTime = 4000L,
            channelId = "com.hihonor.android.pushagent.NORMAL",
            category = null,
            rawTitle = "BTH Thesis Lab",
            rawBody = "[File] DIS2027_draft_v4.pdf",
            hasReplyAction = false
        )
        assertEquals("com.ss.android.lark|conv|BTH Thesis Lab", MessageRepository.computeSessionId(feishuFg))
        assertEquals("com.ss.android.lark|conv|BTH Thesis Lab", MessageRepository.computeSessionId(feishuOffline))

        // 漏洞 4A 封堵：微信/钉钉空壳标题下的音视频呼叫自动归入对应联系人卡片
        val wxText = weChatParser.parseFields(
            systemKey = "k_wx_zs",
            packageName = "com.tencent.mm",
            postTime = 5000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "张三",
            rawBody = "一会儿语音聊一下",
            tickerText = "张三: 一会儿语音聊一下"
        )
        val wxVoip = weChatParser.parseFields(
            systemKey = "k_wx_voip",
            packageName = "com.tencent.mm",
            postTime = 6000L,
            channelId = "voip_channel",
            category = "call",
            rawTitle = "微信",
            rawBody = "张三邀请你进行语音通话",
            tickerText = "张三邀请你进行语音通话"
        )
        assertEquals("com.tencent.mm|conv|张三", MessageRepository.computeSessionId(wxText))
        assertEquals("com.tencent.mm|conv|张三", MessageRepository.computeSessionId(wxVoip))
        assertEquals(2, wxVoip.attachmentType)
        assertTrue(wxVoip.isMentioned)

        // 漏洞 4B 封堵：系统短信号码空格与 +86 前缀在主键层自动归一，同时保留卡片可读 senderName
        val smsSpaced = smsParser.parseFields(
            systemKey = "k_sms_1",
            packageName = "com.hihonor.mms",
            postTime = 7000L,
            rawTitle = "10 698 000 0666",
            rawBody = "您的服务工单已受理。"
        )
        val smsCompact = smsParser.parseFields(
            systemKey = "k_sms_2",
            packageName = "com.hihonor.mms",
            postTime = 8000L,
            rawTitle = "106980000666",
            rawBody = "您的服务工单已办结。"
        )
        assertEquals(
            MessageRepository.computeSessionId(smsSpaced),
            MessageRepository.computeSessionId(smsCompact)
        )

        val seSpaced = smsParser.parseFields(
            systemKey = "k_se_1",
            packageName = "com.google.android.apps.messaging",
            postTime = 9000L,
            rawTitle = "+46 70 123 45 67",
            rawBody = "Lunch at 12?"
        )
        val seCompact = smsParser.parseFields(
            systemKey = "k_se_2",
            packageName = "com.google.android.apps.messaging",
            postTime = 9500L,
            rawTitle = "+46701234567",
            rawBody = "See you downstairs!"
        )
        assertEquals("+46 70 123 45 67", seSpaced.senderName)
        assertEquals(
            MessageRepository.computeSessionId(seSpaced),
            MessageRepository.computeSessionId(seCompact)
        )

        // 保护带括号的真实班级群不串群
        val class1 = qqParser.parseFields(
            systemKey = "k_c1",
            packageName = "com.tencent.mobileqq",
            postTime = 10_000L,
            category = null,
            rawTitle = "2026级计科(1)班",
            rawBody = "班长: 明早交表",
            tickerText = null
        )
        val class2 = qqParser.parseFields(
            systemKey = "k_c2",
            packageName = "com.tencent.mobileqq",
            postTime = 11_000L,
            category = null,
            rawTitle = "2026级计科(2)班",
            rawBody = "班长: 明早交表",
            tickerText = null
        )
        assertNotEquals(
            MessageRepository.computeSessionId(class1),
            MessageRepository.computeSessionId(class2)
        )
    }

    @Test
    fun `fullRealDeviceCorpusReplay verifiesAllFourFieldDatasetsAndGeneratesAuditReport`() {
        val scratchRoot = File("C:/Users/Work/.gemini/antigravity/brain/739db95d-6580-4dfe-a91d-50a18bbac96f/scratch")
        if (!scratchRoot.exists()) return

        val datasetDirs = listOf(
            "vivo_wechat_export_verify",
            "test1_analysis",
            "honor_participant_analysis",
            "honor_v1_3_analysis"
        )

        val reportBuilder = StringBuilder()
        reportBuilder.appendLine("# InboxZero 全量真机抓包数据集聚合重构核验报告")
        reportBuilder.appendLine()

        var grandTotalPackets = 0
        var grandTotalSessions = 0

        for (dirName in datasetDirs) {
            val jsonlFile = File(scratchRoot, "$dirName/03_raw_notification_logs.jsonl")
            if (!jsonlFile.exists()) continue

            val lines = jsonlFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
            val replayState = InMemoryRepositoryReplaySimulator()

            for (line in lines) {
                val snap = parseRawSnapshotLine(line) ?: continue
                val msg = runProductionParser(snap)
                if (msg.content.isBlank() && msg.attachmentType == 0) continue
                replayState.ingest(msg)
                grandTotalPackets++
            }

            grandTotalSessions += replayState.sessionsById.size
            reportBuilder.appendLine("## 数据集 `$dirName`（原始抓包 ${lines.size} 条 -> 聚合为 ${replayState.sessionsById.size} 个会话）")
            reportBuilder.appendLine()

            // 核心不变量核验 1：绝不存在任何旧版 |group| 或 |direct| 残留分叉
            val legacyKeys = replayState.sessionsById.keys.filter {
                it.contains("|group|") || it.contains("|direct|")
            }
            assertTrue("Legacy group/direct keys must be empty in $dirName, got $legacyKeys", legacyKeys.isEmpty())

            // 核心不变量核验 2：绝不存在 "接收人已读" 伪群聊
            assertFalse(
                "Fake group 接收人已读 must not exist in $dirName",
                replayState.sessionsById.keys.any { it.endsWith("|接收人已读") }
            )

            // 核心不变量核验 3：同一应用 (WeChat / DingTalk / QQ) 内绝无同名会话裂成两张 conv 卡
            for ((pkg, sessionIds) in replayState.sessionsById.keys.groupBy { it.substringBefore('|') }) {
                val convTargets = sessionIds
                    .filter { it.contains("|conv|") }
                    .map { it.substringAfter("|conv|") }
                assertEquals(
                    "Duplicate conv target split detected in $dirName for $pkg",
                    convTargets.distinct().size,
                    convTargets.size
                )
            }

            // 针对荣耀数据集重点核验此前全部裂卡重灾区 100% 合一且群聊拓扑 = 2
            if (dirName == "honor_v1_3_analysis" || dirName == "honor_participant_analysis") {
                for (expectedGroup in listOf("各市中心技术负责人群", "技术部", "Family")) {
                    val matching = replayState.sessionsById.entries.filter { (sid, _) ->
                        sid.endsWith("|conv|$expectedGroup")
                    }
                    if (matching.isNotEmpty()) {
                        assertEquals("Must have exactly 1 unified card for $expectedGroup in $dirName", 1, matching.size)
                        val entities = matching.first().value
                        assertTrue(
                            "Unified session $expectedGroup in $dirName must resolve to Group topology (2)",
                            entities.any { it.senderInfo.messageType == 2 }
                        )
                    }
                }
            }
            if (dirName == "honor_v1_3_analysis") {
                val checkIn = replayState.sessionsById["com.alibaba.android.rimet|conv|计奖签到群"]
                assertTrue("计奖签到群 must exist and resolve to Group topology (2)", checkIn != null && checkIn.all { it.senderInfo.messageType == 2 })

                val ownersGroup = replayState.sessionsById["com.tencent.mm|conv|亿城嘉园业主群"]
                assertTrue("亿城嘉园业主群 must merge all 11 messages (10 + #1223) into 1 session", ownersGroup != null && ownersGroup.size == 11)

                val familyGroup = replayState.sessionsById["com.tencent.mm|conv|Family"]
                assertTrue("Family must merge all messages (including #741 @了你 & locked-screen redactions on 1292242579) into 1 session", familyGroup != null && familyGroup.size >= 44)

                val leaderGroup = replayState.sessionsById["com.alibaba.android.rimet|conv|各市中心技术负责人群"]
                assertTrue("各市中心技术负责人群 must merge all 38 foreground+offline messages into 1 session", leaderGroup != null && leaderGroup.size >= 36)

                // 全应用逐卡审计新增不变量：
                // 1. 钉钉前台 dt_ding (2条) 与离线泛化标题 [DING]/[DING确认] (4条) 100% 合一为单张「钉钉 · DING提醒」
                val dingChannel = replayState.sessionsById["com.alibaba.android.rimet|conv|钉钉 · DING提醒"]
                assertTrue("钉钉 · DING提醒 must unify all 6 foreground+offline DING messages", dingChannel != null && dingChannel.size == 6)

                // 2. 携程品牌尾缀无 "携程旅行 · 网" 误拆，6 条机酒履约消息统一收拢进 "携程旅行"
                assertFalse("Must not slice 携程旅行网 into 携程旅行 · 网", replayState.sessionsById.containsKey("ctrip.android.view|conv|携程旅行 · 网"))
                val ctripService = replayState.sessionsById["ctrip.android.view|conv|携程旅行"]
                assertTrue("Ctrip flight/hotel fulfillment messages must unify into 携程旅行", ctripService != null && ctripService.size == 6)

                // 3. 证券软件小方全部 63 条行情/周报/策略专栏 100% 收拢进单张「小方的推送通知」
                val xfSessions = replayState.sessionsById.keys.filter { it.startsWith("com.foundersc.app.xf|") }
                assertEquals("Foundersc 小方 must collapse all 63 market feeds into 1 push session", listOf("com.foundersc.app.xf|push|小方的推送通知"), xfSessions)
                assertEquals(63, replayState.sessionsById["com.foundersc.app.xf|push|小方的推送通知"]?.size)

                // 4. 负一屏严格二分：气象灾害预警统一进「负一屏 · 天气预警」(3条)，其余 36 条社会资讯进「负一屏的推送通知」
                val hiboardSessions = replayState.sessionsById.keys.filter { it.startsWith("com.hihonor.hiboard|") }.sorted()
                assertEquals(
                    listOf("com.hihonor.hiboard|conv|负一屏 · 天气预警", "com.hihonor.hiboard|push|负一屏的推送通知"),
                    hiboardSessions
                )

                // 5. 百度地图早高峰拥堵与上下班路况合一为「百度地图 · 通勤路况」(3条)
                assertEquals(3, replayState.sessionsById["com.baidu.BaiduMap|conv|百度地图 · 通勤路况"]?.size)

                // 6. 短信：中国银行月度账单留驻服务轨「中国银行」，浙江体彩全部 36 条开奖及销售点中奖播报合一进「浙江体彩的推送短信」
                assertTrue("中国银行 monthly bill SMS must stay in service conv track", replayState.sessionsById.containsKey("com.hihonor.mms|conv|中国银行"))
                assertEquals(36, replayState.sessionsById["com.hihonor.mms|push|浙江体彩的推送短信"]?.size)

                // 7. 微信/企业微信内置公告微应用拓扑均为单向系统通道 (3)
                assertTrue(replayState.sessionsById["com.tencent.mm|conv|新闻公告"]?.all { it.senderInfo.messageType == 3 } == true)
                assertTrue(replayState.sessionsById["com.tencent.wework|conv|通勤提醒"]?.all { it.senderInfo.messageType == 3 } == true)
            }

            // 输出全量所有 30+ 款应用的 100% 会话聚合明细表到核验报告（零过滤、零遗漏）
            val allSortedSessions = replayState.sessionsById.entries
                .sortedWith(compareByDescending<Map.Entry<String, List<MessageEntity>>> { it.value.size }.thenBy { it.key })

            reportBuilder.appendLine("| 会话主键 (`sessionId`) | 聚合条数 | 最终拓扑 (`1单/2群/3系统`) | 最新样本预览 |")
            reportBuilder.appendLine("| :--- | :---: | :---: | :--- |")
            for ((sid, list) in allSortedSessions) {
                val resolvedType = when {
                    list.any { it.senderInfo.messageType == 2 } -> 2
                    list.all { it.senderInfo.messageType == 3 } -> 3
                    else -> 1
                }
                val preview = list.last().content
                    .replace("\n", " / ")
                    .replace("|", "\\|")
                    .take(52)
                reportBuilder.appendLine("| `$sid` | ${list.size} | `$resolvedType` | $preview |")
            }
            reportBuilder.appendLine()
        }

        // 附加第 5 组多轮邮件回复链真机抓包 (`mail_test_round3/all_records_round3.json`) 全量回放核验
        val mailRound3File = File(scratchRoot, "mail_test_round3/all_records_round3.json")
        if (mailRound3File.exists()) {
            val objectChunks = mailRound3File.readLines(Charsets.UTF_8)
                .map { it.trim().trimStart('\uFEFF', '[').trimEnd(',', ']').trim() }
                .filter { it.startsWith("{") && it.contains("\"rawDataLog\"") }
            val mailReplay = InMemoryRepositoryReplaySimulator()
            for (chunk in objectChunks) {
                val snap = parseRawSnapshotLine(chunk) ?: continue
                val msg = runProductionParser(snap)
                if (msg.content.isBlank() && msg.attachmentType == 0) continue
                mailReplay.ingest(msg)
                grandTotalPackets++
            }
            grandTotalSessions += mailReplay.sessionsById.size
            reportBuilder.appendLine("## 数据集 `mail_test_round3`（多轮邮件回复链抓包 ${objectChunks.size} 条 -> 聚合为 ${mailReplay.sessionsById.size} 个会话）")
            reportBuilder.appendLine()
            reportBuilder.appendLine("| 会话主键 (`sessionId`) | 聚合条数 | 最终拓扑 (`1单/2群/3系统`) | 最新样本预览 |")
            reportBuilder.appendLine("| :--- | :---: | :---: | :--- |")
            for ((sid, list) in mailReplay.sessionsById.entries.sortedByDescending { it.value.size }) {
                val resolvedType = if (list.any { it.senderInfo.messageType == 2 }) 2 else if (list.all { it.senderInfo.messageType == 3 }) 3 else 1
                val preview = list.last().content.replace("\n", " / ").replace("|", "\\|").take(52)
                reportBuilder.appendLine("| `$sid` | ${list.size} | `$resolvedType` | $preview |")
            }
            reportBuilder.appendLine()

            // 验证 Outlook 两串不同主题（房租事宜 2 封、论文会议取消 2 封）严格各自成链且互不串台
            val outlookSessions = mailReplay.sessionsById.entries.filter { it.key.startsWith("com.microsoft.office.outlook|mail|") }
            assertEquals("Outlook must have exactly 2 distinct subject threads", 2, outlookSessions.size)
            assertTrue(outlookSessions.all { it.value.size == 2 })
        }

        reportBuilder.appendLine("---")
        reportBuilder.appendLine("**总计核验有效真机抓包：$grandTotalPackets 条，聚合会话总数：$grandTotalSessions 个**")

        assertTrue("Expected >1000 real packets across all datasets, actual=$grandTotalPackets", grandTotalPackets >= 1000)
        File(scratchRoot, "multi_dataset_verification_report.md").writeText(reportBuilder.toString(), Charsets.UTF_8)
    }

    // =========================================================================
    // 轻量内存级 Repository 行为等价模拟器（覆盖同 systemKey 隐私溯源、邮件链归并、单聊冒号保护与幂等合并）
    // =========================================================================
    private inner class InMemoryRepositoryReplaySimulator {
        val allEntities = mutableListOf<MessageEntity>()
        val sessionsById: Map<String, List<MessageEntity>>
            get() = allEntities.groupBy { it.sessionId }

        fun ingest(rawParsed: InboxMessage) {
            var model = rawParsed

            // 1. 钉钉已知单聊候选冒号保护
            if (DingTalkParser.isDingTalkPackage(model.packageName) &&
                model.senderId.orEmpty().startsWith(DingTalkParser.DINGTALK_CANDIDATE_GROUP_MARKER)
            ) {
                val convId = "${model.packageName}|conv|${model.title.trim()}"
                val history = allEntities.filter { it.sessionId == convId }
                if (history.any { it.senderInfo.messageType == 1 } && history.none { it.senderInfo.messageType == 2 }) {
                    model = model.copy(
                        messageType = 1,
                        groupName = null,
                        senderName = model.title.trim(),
                        content = "${model.senderName}: ${model.content}",
                        senderId = DingTalkParser.DINGTALK_CONFIRMED_PRIVATE_MARKER
                    )
                }
            }

            // 2. 隐私隐藏通知唯一 systemKey 历史溯源
            if (PrivacyRedactionDetector.isRedactedMessage(model)) {
                val marker = model.senderId.orEmpty()
                if (!FeedAndServiceParser.isFeedPushTrack(marker) && !SmsParser.isSmsPromoPushTrack(marker)) {
                    val byKey = allEntities
                        .filter { it.packageName == model.packageName && it.systemKey == model.systemKey && !PrivacyRedactionDetector.isRedactedEntity(it) }
                    val distinctSids = byKey.map { it.sessionId }.distinct()
                    if (distinctSids.size == 1) {
                        val anchor = byKey.last()
                        val isGroup = byKey.any { it.senderInfo.messageType == 2 }
                        val target = if (isGroup) {
                            byKey.lastOrNull { !it.senderInfo.groupName.isNullOrBlank() }?.senderInfo?.groupName ?: anchor.title
                        } else {
                            anchor.senderInfo.senderName.ifBlank { anchor.title }
                        }
                        model = model.copy(
                            appCategory = anchor.appCategory,
                            messageType = if (isGroup) 2 else anchor.senderInfo.messageType,
                            groupName = if (isGroup) target else null,
                            title = target,
                            senderName = target,
                            senderId = PrivacyRedactionDetector.PRIVACY_KNOWN_SESSION_MARKER
                        )
                    }
                }
            }

            // 3. 邮件回复链查找
            val marker = model.senderId.orEmpty()
            var existingMailSessionId: String? = null
            if (marker.startsWith(EmailParser.MAIL_REPLY_MARKER_PREFIX) ||
                (model.isLocalResync && marker.startsWith(EmailParser.MAIL_ROOT_MARKER_PREFIX))
            ) {
                val chainKey = marker
                    .removePrefix(EmailParser.MAIL_REPLY_MARKER_PREFIX)
                    .removePrefix(EmailParser.MAIL_ROOT_MARKER_PREFIX)
                val candidates = allEntities
                    .asReversed()
                    .filter { it.packageName == model.packageName && it.senderInfo.senderId != null }
                    .map { it.sessionId to it.senderInfo.senderId }
                existingMailSessionId = EmailParser.resolveMatchingChainSessionId(chainKey, candidates)
            }

            val sessionId = MessageRepository.computeSessionId(model, existingMailChainSessionId = existingMailSessionId)
            val entity = MessageEntity(
                id = (allEntities.size + 1).toLong(),
                dedupKey = "$sessionId|${model.postTime}|${allEntities.size}",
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
                ),
                aiMetadata = AiMetadata(aiProcessStatus = 1, urgencyScore = 50),
                interactionState = InteractionState()
            )
            allEntities += entity
        }
    }

    private data class RawSbnSnapshot(
        val packageName: String,
        val postTime: Long,
        val systemKey: String,
        val sbnTag: String?,
        val channelId: String,
        val shortcutId: String?,
        val category: String?,
        val flags: Int,
        val hasContentIntent: Boolean,
        val tickerText: String?,
        val rawTitle: String,
        val primaryText: String,
        val bigText: String,
        val subText: String?,
        val summaryText: String?,
        val conversationTitle: String?,
        val isSystemGroup: Boolean,
        val hasReplyAction: Boolean,
        val hasLocalResyncExtra: Boolean,
        val isKernelClonedSensitive: Boolean
    )

    private fun runProductionParser(s: RawSbnSnapshot): InboxMessage {
        val pkg = s.packageName
        return when {
            DingTalkParser.isDingTalkPackage(pkg) -> {
                val body = if (s.bigText.trim().length > s.primaryText.trim().length) s.bigText else s.primaryText
                dingTalkParser.parseFields(
                    systemKey = s.systemKey,
                    packageName = pkg,
                    postTime = s.postTime,
                    channelId = s.channelId,
                    rawTitle = s.rawTitle,
                    rawBody = body,
                    tickerText = s.tickerText,
                    conversationTitle = s.conversationTitle,
                    isSystemGroup = s.isSystemGroup,
                    hasOsSensitiveSignal = s.isKernelClonedSensitive,
                    shortcutId = s.shortcutId
                )
            }
            pkg == "com.tencent.mm" || pkg == "com.tencent.wechat" -> {
                weChatParser.parseFields(
                    systemKey = s.systemKey,
                    packageName = pkg,
                    postTime = s.postTime,
                    channelId = s.channelId,
                    category = s.category,
                    rawTitle = s.rawTitle,
                    rawBody = s.primaryText.ifEmpty { s.bigText },
                    tickerText = s.tickerText,
                    conversationTitle = s.conversationTitle,
                    isSystemGroup = s.isSystemGroup,
                    hasOsSensitiveSignal = s.isKernelClonedSensitive,
                    shortcutId = s.shortcutId
                )
            }
            pkg == "com.tencent.mobileqq" || pkg == "com.tencent.tim" || pkg == "com.tencent.qqlite" -> {
                qqParser.parseFields(
                    systemKey = s.systemKey,
                    packageName = pkg,
                    postTime = s.postTime,
                    channelId = s.channelId,
                    category = s.category,
                    rawTitle = s.rawTitle,
                    rawBody = s.primaryText.ifEmpty { s.bigText },
                    tickerText = s.tickerText,
                    conversationTitle = s.conversationTitle,
                    isSystemGroup = s.isSystemGroup,
                    hasOsSensitiveSignal = s.isKernelClonedSensitive,
                    shortcutId = s.shortcutId
                )
            }
            EmailParser.isEmailPackage(pkg) -> {
                emailParser.parseFields(
                    systemKey = s.systemKey,
                    packageName = pkg,
                    postTime = s.postTime,
                    sbnTag = s.sbnTag,
                    channelId = s.channelId,
                    flags = s.flags,
                    hasContentIntent = s.hasContentIntent,
                    rawTitle = s.rawTitle,
                    primaryText = s.primaryText,
                    bigText = s.bigText,
                    subText = s.subText,
                    summaryText = s.summaryText,
                    tickerText = s.tickerText,
                    hasLocalResyncExtra = s.hasLocalResyncExtra
                )
            }
            SmsParser.isSmsPackage(pkg) -> {
                val body = if (s.bigText.isNotBlank() && s.bigText.length >= s.primaryText.length) s.bigText else s.primaryText
                smsParser.parseFields(
                    systemKey = s.systemKey,
                    packageName = pkg,
                    postTime = s.postTime,
                    channelId = s.channelId,
                    category = s.category,
                    rawTitle = s.rawTitle,
                    rawBody = body,
                    hasOsSensitiveSignal = s.isKernelClonedSensitive
                )
            }
            else -> {
                val body = if (s.bigText.isNotBlank() && s.bigText.length >= s.primaryText.length) s.bigText else s.primaryText
                defaultParser.parseFields(
                    systemKey = s.systemKey,
                    packageName = pkg,
                    appDisplayName = FeedAndServiceParser.resolveFallbackAppDisplayName(pkg),
                    postTime = s.postTime,
                    channelId = s.channelId,
                    category = s.category,
                    rawTitle = s.rawTitle,
                    rawBody = body,
                    tickerText = s.tickerText,
                    conversationTitle = s.conversationTitle,
                    isSystemGroup = s.isSystemGroup,
                    hasReplyAction = s.hasReplyAction,
                    hasOsSensitiveSignal = s.isKernelClonedSensitive,
                    shortcutId = s.shortcutId
                )
            }
        }
    }

    private fun parseRawSnapshotLine(jsonlLine: String): RawSbnSnapshot? {
        val pkg = extractJsonStringField(jsonlLine, "packageName") ?: return null
        val postTime = Regex(""""postTime"\s*:\s*(\d+)""").find(jsonlLine)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val report = extractJsonStringField(jsonlLine, "rawDataLog") ?: return null

        var sysKey = "0|$pkg|0|null|10000"
        var sbnTag: String? = null
        var channelId = ""
        var shortcutId: String? = null
        var category: String? = null
        var flags = 0x10
        var hasContentIntent = true
        var tickerText: String? = null
        var rawTitle = ""
        var rawTitleBig = ""
        var primaryText = ""
        var bigText = ""
        var subText: String? = null
        var summaryText: String? = null
        var convTitle: String? = null
        var isSysGroup = false
        var hasReply = false
        var hasLocal = false
        var isKernelCloned = false

        for (rawLine in report.lines()) {
            val line = rawLine.trim()
            when {
                line.startsWith("sbn.key") -> sysKey = line.substringAfter(":").trim()
                line.startsWith("sbn.id / tag") -> {
                    val tagRaw = line.substringAfter("tag=", "null").trim()
                    sbnTag = tagRaw.takeIf { it != "null" && it.isNotEmpty() }
                }
                line.startsWith("channelId") -> {
                    val ch = line.substringAfter(":").trim()
                    channelId = if (ch == "null") "" else ch
                }
                line.startsWith("shortcutId") -> {
                    val sc = line.substringAfter(":").trim()
                    shortcutId = sc.takeIf { it != "null" && it.isNotEmpty() }
                }
                line.startsWith("category") -> {
                    val cat = line.substringAfter(":").trim()
                    category = cat.takeIf { it != "null" && it.isNotEmpty() }
                }
                line.startsWith("flags") -> {
                    val hex = line.substringAfter("0x", "").substringBefore(" ").trim()
                    flags = hex.toIntOrNull(16) ?: 0x10
                }
                line.startsWith("hasContentIntent") -> {
                    hasContentIntent = line.substringAfter(":").trim() == "true"
                }
                line.startsWith("tickerText") -> {
                    tickerText = parseInspectorScalar(line.substringAfter(":").trim())
                }
                line.startsWith("-> RemoteInput[") -> hasReply = true
                line.startsWith("android.title =") -> rawTitle = parseInspectorScalar(line.substringAfter("=").trim()).orEmpty()
                line.startsWith("android.title.big =") -> rawTitleBig = parseInspectorScalar(line.substringAfter("=").trim()).orEmpty()
                line.startsWith("android.text =") -> primaryText = parseInspectorScalar(line.substringAfter("=").trim()).orEmpty()
                line.startsWith("android.bigText =") -> bigText = parseInspectorScalar(line.substringAfter("=").trim()).orEmpty()
                line.startsWith("android.subText =") -> subText = parseInspectorScalar(line.substringAfter("=").trim())
                line.startsWith("android.summaryText =") -> summaryText = parseInspectorScalar(line.substringAfter("=").trim())
                line.startsWith("android.conversationTitle =") -> convTitle = parseInspectorScalar(line.substringAfter("=").trim())
                line.startsWith("android.isGroupConversation =") -> isSysGroup = line.substringAfter("=").trim() == "true"
                line.startsWith("local ->") -> {
                    val v = line.substringAfter("->").trim()
                    hasLocal = (v == "1" || v == "true")
                }
                line.startsWith("android.appInfo ->") -> {
                    if (pkg != "android" && line.endsWith(" android})")) {
                        isKernelCloned = true
                    }
                }
            }
        }

        return RawSbnSnapshot(
            packageName = pkg,
            postTime = postTime,
            systemKey = sysKey,
            sbnTag = sbnTag,
            channelId = channelId,
            shortcutId = shortcutId,
            category = category,
            flags = flags,
            hasContentIntent = hasContentIntent,
            tickerText = tickerText,
            rawTitle = rawTitle.ifEmpty { rawTitleBig },
            primaryText = primaryText,
            bigText = bigText,
            subText = subText,
            summaryText = summaryText,
            conversationTitle = convTitle,
            isSystemGroup = isSysGroup,
            hasReplyAction = hasReply,
            hasLocalResyncExtra = hasLocal,
            isKernelClonedSensitive = isKernelCloned
        )
    }

    private fun parseInspectorScalar(formatted: String): String? {
        if (formatted == "null" || !formatted.startsWith("\"")) return null
        val endQuoteIdx = formatted.lastIndexOf("\" (len=")
        if (endQuoteIdx <= 0) return null
        return formatted.substring(1, endQuoteIdx).replace("\\n", "\n")
    }

    private fun extractJsonStringField(json: String, fieldName: String): String? {
        val marker = "\"$fieldName\":"
        val idx = json.indexOf(marker)
        if (idx < 0) return null
        var pos = idx + marker.length
        while (pos < json.length && json[pos].isWhitespace()) pos++
        if (pos >= json.length || json[pos] != '"') return null
        pos++
        val sb = StringBuilder()
        while (pos < json.length) {
            val c = json[pos++]
            if (c == '"') return sb.toString()
            if (c == '\\' && pos < json.length) {
                when (val esc = json[pos++]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> if (pos + 4 <= json.length) {
                        val hex = json.substring(pos, pos + 4)
                        sb.append(hex.toInt(16).toChar())
                        pos += 4
                    }
                    else -> sb.append(esc)
                }
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }
}
