package com.example.inboxzero.core.notificationlistening.parser

import com.example.inboxzero.core.ai.rules.LocalRuleScoringEngine
import com.example.inboxzero.core.ai.rules.RuleEngineEvaluator
import com.example.inboxzero.core.notificationlistening.parser.implementations.DingTalkParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.FeedAndServiceParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.SmsParser
import com.example.inboxzero.core.notificationlistening.parser.implementations.WeChatParser
import com.example.inboxzero.data.local.messages.AiMetadata
import com.example.inboxzero.data.local.messages.InteractionState
import com.example.inboxzero.data.local.messages.MessageEntity
import com.example.inboxzero.data.local.messages.SenderInfo
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.InboxMessage
import com.example.inboxzero.data.model.InboxSession
import com.example.inboxzero.data.repository.MessageRepository
import com.example.inboxzero.ui.screens.inbox.InboxViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyRedactionTest {

    private val smsParser = SmsParser()
    private val weChatParser = WeChatParser()
    private val dingTalkParser = DingTalkParser()

    @Test
    fun `kernel flag and multilingual phrases are deterministically detected`() {
        // 1. Android 15+ Ranking.hasSensitiveContent() / appInfo=android kernel signal
        assertEquals(
            RedactionKind.OS_SENSITIVE_REDACTED,
            PrivacyRedactionDetector.detectFromText(
                rawTitle = "Meddelanden",
                rawBody = "Dold systemtext i annat språk",
                hasOsSensitiveSignal = true
            )
        )

        // 2. Simplified Chinese / English / Swedish OS sensitive redaction phrases
        assertEquals(
            RedactionKind.OS_SENSITIVE_REDACTED,
            PrivacyRedactionDetector.detectFromText("信息", "敏感数据已隐藏")
        )
        assertEquals(
            RedactionKind.OS_SENSITIVE_REDACTED,
            PrivacyRedactionDetector.detectFromText("Messages", "Sensitive notification content hidden")
        )
        assertEquals(
            RedactionKind.OS_SENSITIVE_REDACTED,
            PrivacyRedactionDetector.detectFromText("Meddelanden", "Känsligt aviseringsinnehåll har dolts")
        )

        // 3. App-Preview-Off / App-Lock generic hiding
        assertEquals(
            RedactionKind.APP_PREVIEW_OR_LOCK_HIDDEN,
            PrivacyRedactionDetector.detectFromText("微信", "你收到了一条消息")
        )

        // 4. Normal cleartext is never misclassified
        assertEquals(
            RedactionKind.NONE,
            PrivacyRedactionDetector.detectFromText("Family", "妈妈: 今晚回家吃饭吗？")
        )
    }

    @Test
    fun `category 1 feed and os_low redacted pushes fold directly without privacy immunity`() {
        // Real Honor #329: com.foundersc.app.xf, title="小方", body="敏感数据已隐藏", tickerText="财经早班车"
        val parsed329 = FeedAndServiceParser.parseOneWayNotification(
            packageName = "com.foundersc.app.xf",
            appDisplayName = "小方",
            channelId = "PUSH_CHANNEL_NORMAL",
            category = "msg",
            rawTitle = "小方",
            rawBody = "敏感数据已隐藏",
            tickerText = "财经早班车"
        )
        assertEquals("小方的推送通知", parsed329.senderName)
        assertEquals(PrivacyRedactionDetector.PRIVACY_FEED_PUSH_MARKER, parsed329.senderId)
        assertEquals(AppCategory.FEED, parsed329.resolvedCategory)
        assertTrue(parsed329.cleanContent.contains("【财经早班车】"))

        val entity329 = MessageEntity(
            dedupKey = "k_329",
            sessionId = "com.foundersc.app.xf|direct|小方的推送通知",
            systemKey = "0|com.foundersc.app.xf|329|null|10329",
            packageName = "com.foundersc.app.xf",
            appCategory = AppCategory.FEED.code,
            postTime = 1_700_000_000_000L,
            title = parsed329.cleanTitle,
            content = parsed329.cleanContent,
            attachmentType = 0,
            senderInfo = SenderInfo(
                messageType = 3,
                isMentioned = false,
                groupName = null,
                senderName = parsed329.senderName,
                senderId = parsed329.senderId
            ),
            aiMetadata = AiMetadata(aiProcessStatus = 0),
            interactionState = InteractionState()
        )
        val eval329 = LocalRuleScoringEngine.evaluate(
            chronologicalMessages = listOf(entity329),
            recentCountIn3m = 1,
            ruleMatch = RuleEngineEvaluator.matchSessionRules(listOf(entity329), emptyList())
        )
        assertTrue(
            "Feed/commentary redacted push must not get >=48 immunity, actual=${eval329.ruleScore}",
            eval329.ruleScore <= 18
        )
        assertFalse(MessageRepository.isPureCategory3BlindBoxEntities(listOf(entity329)))
    }

    @Test
    fun `category 2 3 and 4 markers distinguish blind box vs known session vs app lock`() {
        // Real Honor #978 / #1286: masked SMS OTP
        val smsBlindBox = smsParser.parseFields(
            systemKey = "0|com.hihonor.mms|978|null|10054",
            packageName = "com.hihonor.mms",
            postTime = 1_700_000_010_000L,
            channelId = "mms_HeadUp_channel_id",
            category = "msg",
            rawTitle = "信息",
            rawBody = "敏感数据已隐藏"
        )
        assertEquals("短信 · 隐私保护通知", smsBlindBox.senderName)
        assertEquals(PrivacyRedactionDetector.PRIVACY_BLIND_BOX_MARKER, smsBlindBox.senderId)

        val smsEntity = toEntity(smsBlindBox)
        assertTrue(MessageRepository.isPureCategory3BlindBoxEntities(listOf(smsEntity)))

        // Category 4: WeChat preview hidden ("你收到了一条消息")
        val weChatAppLock = weChatParser.parseFields(
            systemKey = "0|com.tencent.mm|4097|null|10267",
            packageName = "com.tencent.mm",
            postTime = 1_700_000_020_000L,
            channelId = "message_channel_new_id",
            category = "msg",
            rawTitle = "微信",
            rawBody = "你收到了一条消息",
            tickerText = null
        )
        assertEquals("微信 · 隐私保护通知", weChatAppLock.senderName)
        assertEquals(PrivacyRedactionDetector.PRIVACY_APP_LOCK_AGGREGATE_MARKER, weChatAppLock.senderId)
        assertFalse(MessageRepository.isPureCategory3BlindBoxEntities(listOf(toEntity(weChatAppLock))))

        // Category 2: Rebound known historical session (e.g., WeChat Family)
        val reboundFamilyEntity = smsEntity.copy(
            sessionId = "com.tencent.mm|group|Family",
            packageName = "com.tencent.mm",
            senderInfo = SenderInfo(
                messageType = 2,
                isMentioned = false,
                groupName = "Family",
                senderName = "Family",
                senderId = PrivacyRedactionDetector.PRIVACY_KNOWN_SESSION_MARKER
            )
        )
        assertFalse(MessageRepository.isPureCategory3BlindBoxEntities(listOf(reboundFamilyEntity)))

        // Real Honor #93: DingTalk masked body with surviving tickerText="开奖公告"
        val dt93 = dingTalkParser.parseFields(
            systemKey = "0|com.alibaba.android.rimet|56|8|10311",
            packageName = "com.alibaba.android.rimet",
            postTime = 1_700_000_030_000L,
            channelId = "dingtalk_msg",
            rawTitle = "钉钉",
            rawBody = "敏感数据已隐藏",
            tickerText = "开奖公告"
        )
        assertEquals("开奖公告", dt93.senderName)
        assertTrue(PrivacyRedactionDetector.isRedactedMessage(dt93))
    }

    @Test
    fun `tier top pinning places unread warning cards at top of their tier and unpins after read or decay`() {
        val highNormal92 = dummySession(id = "high_92", score = 92, postTime = 500L, isPinned = false)
        val highNormal75 = dummySession(id = "high_75", score = 75, postTime = 400L, isPinned = false)
        val medNormal68 = dummySession(id = "med_68", score = 68, postTime = 450L, isPinned = false)
        val lowNormal38 = dummySession(id = "low_38", score = 38, postTime = 480L, isPinned = false)

        // Phase 1 (0..3 min): Unread SMS blind box (78, pinned) + Unread Family known chat (62, pinned)
        val smsBlindHigh = dummySession(id = "sms_blind", score = 78, postTime = 100L, isPinned = true)
        val familyMedPinned = dummySession(id = "family_62", score = 62, postTime = 200L, isPinned = true)

        val sortedPhase1 = InboxViewModel.sortSessionsWithTierTopPinning(
            listOf(lowNormal38, medNormal68, highNormal75, familyMedPinned, highNormal92, smsBlindHigh)
        )
        assertEquals(
            listOf("sms_blind", "high_92", "high_75", "family_62", "med_68", "low_38"),
            sortedPhase1.map { it.sessionId }
        )

        // Phase 2 (>3 min, still unread): SMS blind box decays to 24 (still pinned at Low tier #1!)
        val smsBlindDecayedUnread = smsBlindHigh.copy(urgencyScore = 24, isPinnedAtTierTop = true)
        val sortedPhase2 = InboxViewModel.sortSessionsWithTierTopPinning(
            listOf(lowNormal38, medNormal68, highNormal75, familyMedPinned, highNormal92, smsBlindDecayedUnread)
        )
        assertEquals(
            listOf("high_92", "high_75", "family_62", "med_68", "sms_blind", "low_38"),
            sortedPhase2.map { it.sessionId }
        )

        // Phase 3 (Marked read): Both unpin and settle into their natural score positions
        val familyReadUnpinned = familyMedPinned.copy(isRead = true, isPinnedAtTierTop = false)
        val smsReadUnpinned = smsBlindDecayedUnread.copy(isRead = true, isPinnedAtTierTop = false)
        val sortedPhase3 = InboxViewModel.sortSessionsWithTierTopPinning(
            listOf(lowNormal38, medNormal68, highNormal75, familyReadUnpinned, highNormal92, smsReadUnpinned)
        )
        assertEquals(
            listOf("high_92", "high_75", "med_68", "family_62", "low_38", "sms_blind"),
            sortedPhase3.map { it.sessionId }
        )
    }

    private fun toEntity(msg: InboxMessage): MessageEntity {
        val sessionId = MessageRepository.computeSessionId(msg)
        return MessageEntity(
            dedupKey = "dedup_${msg.systemKey}_${msg.postTime}",
            sessionId = sessionId,
            systemKey = msg.systemKey,
            packageName = msg.packageName,
            appCategory = msg.appCategory,
            postTime = msg.postTime,
            title = msg.title,
            content = msg.content,
            attachmentType = msg.attachmentType,
            senderInfo = SenderInfo(
                messageType = msg.messageType,
                isMentioned = msg.isMentioned,
                groupName = msg.groupName,
                senderName = msg.senderName,
                senderId = msg.senderId
            ),
            aiMetadata = AiMetadata(aiProcessStatus = 2, urgencyScore = 78),
            interactionState = InteractionState()
        )
    }

    private fun dummySession(
        id: String,
        score: Int,
        postTime: Long,
        isPinned: Boolean,
        isRead: Boolean = false
    ): InboxSession {
        return InboxSession(
            sessionId = id,
            packageName = "com.tencent.mm",
            appDisplayName = "微信",
            appCategory = AppCategory.CHAT,
            latestPostTime = postTime,
            senderName = id,
            urgencyScore = score,
            isPinnedAtTierTop = isPinned,
            isRead = isRead,
            unreadCount = if (isRead) 0 else 1,
            messages = emptyList()
        )
    }
}
