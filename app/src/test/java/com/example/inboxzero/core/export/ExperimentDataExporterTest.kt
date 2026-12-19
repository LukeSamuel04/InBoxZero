package com.example.inboxzero.core.export

import com.example.inboxzero.core.notificationlistening.parser.PrivacyRedactionDetector
import com.example.inboxzero.core.notificationlistening.parser.implementations.EmailParser
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.ArchiveMethodCode
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.local.messages.UserFeedbackRecord
import com.example.inboxzero.data.local.rules.InterceptRuleEntity
import com.example.inboxzero.data.local.switches.CapabilitySwitchLogEntity
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.RuleActionType
import com.example.inboxzero.data.model.RuleTargetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class ExperimentDataExporterTest {

    @Test
    fun escapeCsvCell_leavesPlainTextAndChineseUntouched() {
        assertEquals("", ExperimentDataExporter.escapeCsvCell(""))
        assertEquals("com.tencent.mm", ExperimentDataExporter.escapeCsvCell("com.tencent.mm"))
        assertEquals("塔科夫开黑车队群", ExperimentDataExporter.escapeCsvCell("塔科夫开黑车队群"))
    }

    @Test
    fun escapeCsvCell_quotesCommasQuotesNewlinesAndEdgeSpaces() {
        assertEquals("\"你好, 世界\"", ExperimentDataExporter.escapeCsvCell("你好, 世界"))
        assertEquals("\"他说：\"\"收到\"\"\"", ExperimentDataExporter.escapeCsvCell("他说：\"收到\""))
        assertEquals(
            "\"第一轮邮件\n第二轮回复\"",
            ExperimentDataExporter.escapeCsvCell("第一轮邮件\n第二轮回复")
        )
        assertEquals("\" leadingSpace\"", ExperimentDataExporter.escapeCsvCell(" leadingSpace"))
    }

    @Test
    fun studyAnonymizedExport_stripsAllPiiWhilePreservingLongitudinalSessionTokensAndCharCounts() {
        val saltDeviceA = ByteArray(32) { idx -> (idx + 17).toByte() }
        val saltDeviceB = ByteArray(32) { idx -> (idx + 99).toByte() }
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

        val sensitiveMsg1 = MessageEntity(
            id = 42L,
            dedupKey = "com.microsoft.office.outlook|mail|lezh25@student.bth.se|杨桂霞|合同金额4823.90元#1796|1",
            sessionId = "com.microsoft.office.outlook|mail|lezh25@student.bth.se|杨桂霞|合同金额4823.90元#1796",
            systemKey = "0|com.microsoft.office.outlook|8891|lezh25@student.bth.se|10211",
            packageName = "com.microsoft.office.outlook",
            appCategory = AppCategory.WORK.code,
            postTime = 1796773000000L,
            title = "杨桂霞发来登录验证码 839201",
            content = "请帮忙存入宁波银行20000元，验证码839201",
            attachmentType = 0,
            senderInfo = SenderInfo(
                messageType = 3,
                isMentioned = true,
                groupName = "亿城嘉园业主群",
                senderName = "杨桂霞",
                senderId = "${EmailParser.MAIL_ROOT_MARKER_PREFIX}lezh25@student.bth.se|杨桂霞"
            ),
            aiMetadata = AiMetadata(
                aiProcessStatus = 1,
                urgencyScore = 78,
                aiScore = 75,
                spamConfidence = 0.02f,
                ruleScore = 62,
                poissonScore = 4,
                aiSummary = "杨桂霞请求存入20000元并提供验证码839201",
                smartRepliesRaw = "好的杨姐\n稍后处理",
                extractedCode = "839201"
            ),
            interactionState = InteractionState(
                isRead = true,
                readAt = 1796773050000L,
                viewDurationMs = 4320L
            ),
            feedbackRecord = UserFeedbackRecord(
                userFeedbackState = 1,
                feedbackAt = 1796773060000L
            )
        )

        val sensitiveMsg2SameSession = sensitiveMsg1.copy(
            id = 43L,
            content = "收到请回复确认",
            postTime = 1796773010000L,
            interactionState = sensitiveMsg1.interactionState.copy(
                isArchived = true,
                archivedAt = 1796773100000L,
                archiveMethod = ArchiveMethodCode.MODE_SWITCH_RESET
            )
        )

        val timelineLogs = listOf(
            CapabilitySwitchLogEntity(
                segmentId = 1L,
                switchedAt = 1796700000000L,
                usageTrackingEnabled = true,
                messageListeningEnabled = true,
                aiEngineEnabled = false,
                triggerSource = "STAGE_PRESET_STAGE_B"
            ),
            CapabilitySwitchLogEntity(
                segmentId = 2L,
                switchedAt = 1796773040000L,
                usageTrackingEnabled = true,
                messageListeningEnabled = true,
                aiEngineEnabled = true,
                triggerSource = "STAGE_PRESET_STAGE_C"
            )
        )

        val cols1 = ExperimentDataExporter.buildAnonymizedMessageCsvColumns(
            e = sensitiveMsg1,
            appDisplayName = "Outlook",
            isRealNotification = true,
            salt = saltDeviceA,
            fmt = fmt,
            timelineLogsAsc = timelineLogs
        )
        val cols2 = ExperimentDataExporter.buildAnonymizedMessageCsvColumns(
            e = sensitiveMsg2SameSession,
            appDisplayName = "Outlook",
            isRealNotification = true,
            salt = saltDeviceA,
            fmt = fmt,
            timelineLogsAsc = timelineLogs
        )
        val colsOtherDevice = ExperimentDataExporter.buildAnonymizedMessageCsvColumns(
            e = sensitiveMsg1,
            appDisplayName = "Outlook",
            isRealNotification = true,
            salt = saltDeviceB,
            fmt = fmt
        )

        assertEquals(ExperimentDataExporter.ANONYMIZED_MESSAGES_CSV_HEADER_LIST.size, cols1.size)
        val joinedLine = cols1.joinToString(",")

        // 1. 严苛零隐私泄露断言：人名、群名、邮箱、金额、银行名、提取码、原文、摘要、快捷回复均 0 残留
        val forbiddenPiiSubstrings = listOf(
            "杨桂霞", "亿城嘉园", "lezh25", "bth.se", "4823.90",
            "839201", "20000", "宁波银行", "好的杨姐", "稍后处理"
        )
        for (secret in forbiddenPiiSubstrings) {
            assertFalse("Anonymized row leaked PII: $secret", joinedLine.contains(secret))
        }

        // 2. 同一设备同一会话保持一致令牌（支持纵向会话统计），跨设备不同盐值令牌完全隔离（防彩虹表反查）
        val headerIdx = ExperimentDataExporter.ANONYMIZED_MESSAGES_CSV_HEADER_LIST
            .withIndex()
            .associate { it.value to it.index }
        val sessionToken1 = cols1[headerIdx.getValue("sessionToken")]
        val sessionToken2 = cols2[headerIdx.getValue("sessionToken")]
        val sessionTokenOtherDevice = colsOtherDevice[headerIdx.getValue("sessionToken")]

        assertTrue(sessionToken1.startsWith("SES_") && sessionToken1.length == 16)
        assertEquals(sessionToken1, sessionToken2)
        assertNotEquals(sessionToken1, sessionTokenOtherDevice)

        // 3. 结构代理特征与实验遥测数值 100% 精确保留
        assertEquals("MAIL_THREAD", cols1[headerIdx.getValue("trackType")])
        assertEquals("1", cols1[headerIdx.getValue("hasExtractedCode")])
        assertEquals("0", cols1[headerIdx.getValue("isPrivacyRedacted")])
        assertEquals(sensitiveMsg1.title.length.toString(), cols1[headerIdx.getValue("titleCharCount")])
        assertEquals(sensitiveMsg1.content.length.toString(), cols1[headerIdx.getValue("contentCharCount")])
        assertEquals(sensitiveMsg1.aiMetadata.aiSummary!!.length.toString(), cols1[headerIdx.getValue("summaryCharCount")])
        assertEquals("78", cols1[headerIdx.getValue("urgencyScore")])
        assertEquals("4320", cols1[headerIdx.getValue("viewDurationMs")])
        assertEquals("ACCURATE", cols1[headerIdx.getValue("userFeedbackLabel")])
        assertEquals("0", cols1[headerIdx.getValue("archiveMethod")])
        assertEquals("NONE", cols1[headerIdx.getValue("archiveMethodLabel")])
        // 到达时刻 (1796773000000) 位于 segment 1 (STAGE_B)，已读时刻 (1796773050000) 与归档时刻 (1796773100000) 位于 segment 2 (STAGE_C)
        assertEquals("1", cols1[headerIdx.getValue("arrivalSegmentId")])
        assertEquals("STAGE_B", cols1[headerIdx.getValue("arrivalStage")])
        assertEquals("2", cols1[headerIdx.getValue("readSegmentId")])
        assertEquals("STAGE_C", cols1[headerIdx.getValue("readStage")])
        assertEquals("", cols1[headerIdx.getValue("archivedSegmentId")])
        assertEquals("", cols1[headerIdx.getValue("archivedStage")])

        assertEquals("4", cols2[headerIdx.getValue("archiveMethod")])
        assertEquals("MODE_SWITCH_RESET", cols2[headerIdx.getValue("archiveMethodLabel")])
        assertEquals("2", cols2[headerIdx.getValue("archivedSegmentId")])
        assertEquals("STAGE_C", cols2[headerIdx.getValue("archivedStage")])

        val timelineHeaderIdx = ExperimentDataExporter.CAPABILITY_TIMELINE_CSV_HEADER_LIST
            .withIndex()
            .associate { it.value to it.index }
        val seg1Cols = ExperimentDataExporter.buildCapabilityTimelineCsvColumns(
            logsAsc = timelineLogs,
            index = 0,
            exportNowMillis = 1796773200000L,
            fmt = fmt
        )
        val seg2Cols = ExperimentDataExporter.buildCapabilityTimelineCsvColumns(
            logsAsc = timelineLogs,
            index = 1,
            exportNowMillis = 1796773200000L,
            fmt = fmt
        )
        assertEquals("STAGE_B", seg1Cols[timelineHeaderIdx.getValue("mappedStage")])
        assertEquals("0", seg1Cols[timelineHeaderIdx.getValue("isOngoing")])
        assertEquals("1796773040000", seg1Cols[timelineHeaderIdx.getValue("endTimeMs")])
        assertEquals("STAGE_C", seg2Cols[timelineHeaderIdx.getValue("mappedStage")])
        assertEquals("1", seg2Cols[timelineHeaderIdx.getValue("isOngoing")])
        assertEquals("", seg2Cols[timelineHeaderIdx.getValue("endTimeMs")])

        // 4. 系统隐私隐藏占位卡不虚报占位符字数
        val redactedMsg = sensitiveMsg1.copy(
            id = 44L,
            title = "短信",
            content = "敏感数据已隐藏",
            senderInfo = SenderInfo(
                messageType = 3,
                senderName = "短信 · 隐私保护通知",
                senderId = PrivacyRedactionDetector.PRIVACY_BLIND_BOX_MARKER
            ),
            aiMetadata = AiMetadata(aiProcessStatus = 2, urgencyScore = 78)
        )
        val redactedCols = ExperimentDataExporter.buildAnonymizedMessageCsvColumns(
            e = redactedMsg,
            appDisplayName = "信息",
            isRealNotification = true,
            salt = saltDeviceA,
            fmt = fmt
        )
        assertEquals("PRIVACY_REDACTED", redactedCols[headerIdx.getValue("trackType")])
        assertEquals("1", redactedCols[headerIdx.getValue("isPrivacyRedacted")])
        assertEquals("0", redactedCols[headerIdx.getValue("titleCharCount")])
        assertEquals("0", redactedCols[headerIdx.getValue("contentCharCount")])

        // 5. 黑白名单规则表脱敏核验：联系人与私人关注话题哈希化，推送桶标记与包名保留
        val contactRule = InterceptRuleEntity(
            id = 1L,
            actionType = RuleActionType.WHITELIST.code,
            targetType = RuleTargetType.SESSION_SOURCE.code,
            matchValue = "杨桂霞",
            normalizedMatchKey = "com.tencent.mm::杨桂霞",
            displayLabel = "杨桂霞",
            scopePackageName = "com.tencent.mm",
            isEnabled = true,
            createdAt = 1796770000000L
        )
        val pushBucketRule = InterceptRuleEntity(
            id = 2L,
            actionType = RuleActionType.BLACKLIST.code,
            targetType = RuleTargetType.SESSION_SOURCE.code,
            matchValue = "小方的推送通知",
            normalizedMatchKey = "com.foundersc.app.xf::小方的推送通知",
            displayLabel = "小方的推送通知",
            scopePackageName = "com.foundersc.app.xf",
            isEnabled = true,
            createdAt = 1796770001000L
        )
        val appRule = InterceptRuleEntity(
            id = 3L,
            actionType = RuleActionType.BLACKLIST.code,
            targetType = RuleTargetType.APP_PACKAGE.code,
            matchValue = "com.foundersc.app.xf",
            normalizedMatchKey = "com.foundersc.app.xf",
            displayLabel = "小方",
            scopePackageName = "com.foundersc.app.xf",
            isEnabled = true,
            createdAt = 1796770002000L
        )

        val ruleHeaderIdx = ExperimentDataExporter.ANONYMIZED_RULES_CSV_HEADER_LIST
            .withIndex()
            .associate { it.value to it.index }
        val cCols = ExperimentDataExporter.buildAnonymizedRuleCsvColumns(contactRule, saltDeviceA, fmt)
        val pCols = ExperimentDataExporter.buildAnonymizedRuleCsvColumns(pushBucketRule, saltDeviceA, fmt)
        val aCols = ExperimentDataExporter.buildAnonymizedRuleCsvColumns(appRule, saltDeviceA, fmt)

        assertFalse(cCols.joinToString(",").contains("杨桂霞"))
        assertTrue(cCols[ruleHeaderIdx.getValue("matchToken")].startsWith("RUL_"))
        assertEquals("0", cCols[ruleHeaderIdx.getValue("isPushBucketRule")])

        assertFalse(pCols.joinToString(",").contains("小方的推送通知"))
        assertEquals("1", pCols[ruleHeaderIdx.getValue("isPushBucketRule")])

        assertEquals("com.foundersc.app.xf", aCols[ruleHeaderIdx.getValue("matchToken")])
    }
}
